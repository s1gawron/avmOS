package avmos.kernel;

import avmos.BootConfig;
import avmos.Fault;
import avmos.asm.Assembler;
import avmos.asm.Operand;
import avmos.asm.Program;
import avmos.cpu.Cpu;
import avmos.cpu.CpuContext;
import avmos.cpu.Trap;
import avmos.io.Console;
import avmos.memory.AddressSpace;
import avmos.memory.FrameAllocator;
import avmos.memory.Heap;
import avmos.memory.MemoryBlock;
import avmos.memory.PageFault;
import avmos.memory.PageTable;
import avmos.memory.PagedAddressSpace;
import avmos.memory.PhysicalMemory;
import avmos.memory.ProcessLayout;
import avmos.memory.SharedMemory;
import avmos.process.Pcb;
import avmos.process.ProcessState;
import avmos.process.ProcessTable;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * The operating system. It loads all programs into the one memory of the machine, then lets the
 * processes take turns on the CPU until all of them have ended.
 *
 * <p>The CPU always goes to the ready process with the highest priority. Each turn (a time
 * quantum) is at most {@value #QUANTUM} clock cycles. When it is over and a process with the
 * same or a higher priority is waiting, the running process goes to the back of its queue: that
 * is a context switch. The idle process runs only when no other process is ready.
 */
public final class Kernel {

    /** Clock cycles a process may run before the scheduler can give the CPU to another one. */
    static final int QUANTUM = 10;
    /** The idle process gets shorter turns: it has nothing useful to do. */
    static final int IDLE_QUANTUM = 5;
    /** The idle process has pid 0. Programs from the command line start at 1. */
    static final int IDLE_PID = 0;

    private static final String IDLE_RESOURCE = "/sample_programs/idle.txt";

    /** How a turn on the CPU ended. */
    private enum TurnEnd { PROCESS_ENDED, QUANTUM_USED, PREEMPTED, WAITING, STOPPED }

    private final BootConfig config;
    private final Console console;
    private final Cpu cpu;
    private final PhysicalMemory memory;
    private final Pager pager;
    private final SharedMemory shared;
    private final ProcessTable processes = new ProcessTable();
    private final Scheduler scheduler = new Scheduler();
    private final SleepQueue sleepers = new SleepQueue();
    private final Locks locks = new Locks();
    private final Events events = new Events();
    private Pcb idle;

    /** The machine clock: instructions executed so far by all processes. */
    private long clock;

    public Kernel(BootConfig config, Console console) {
        this(config, console, new PhysicalMemory(config.memoryBytes()));
    }

    /** For tests: they can prepare the memory first, for example fill it with garbage. */
    Kernel(BootConfig config, Console console, PhysicalMemory memory) {
        if (memory.size() != config.memoryBytes()) {
            throw new IllegalArgumentException("memory has " + memory.size() + " bytes, the boot configuration says "
                    + config.memoryBytes());
        }
        this.config = config;
        this.console = console;
        this.cpu = new Cpu(console);
        this.memory = memory;
        // the memory is cut into frames; bytes after the last whole frame are not used
        this.pager = new Pager(memory, config.pageSize(), config.pageReplacement(),
                Path.of(System.getProperty("java.io.tmpdir")));
        this.shared = new SharedMemory(config.pageSize());
        if (config.trace()) {
            cpu.setTracer((ctx, address, text) ->
                    console.println(String.format("t=%d p%d %04x: %s", clock + 1, ctx.pid(), address, text)));
        }
    }

    public void run(List<Program> programs) {
        idle = loadIdle();
        loadAll(programs);

        // When only the idle process is left, there is nothing more to do: the OS halts.
        Pcb lastRun = null;
        while (processes.size() > 0) {
            Pcb process = scheduler.next();
            if (process == null) {
                if (!sleepers.hasTimedSleepers()) {
                    // Nobody is ready and nobody will ever wake up: idle would run forever.
                    reportEveryoneWaitsForever();
                    return;
                }
                process = idle;
            }
            if (process != lastRun) {
                trace("run p" + process.pid() + (process == idle ? " (idle)" : ""));
                lastRun = process;
            }
            TurnEnd end = runTurn(process);
            if (end == TurnEnd.STOPPED) {
                return;
            }
            if (end == TurnEnd.QUANTUM_USED) {
                endOfQuantum(process);
            }
        }
    }

    /** Bytes of memory that no process uses. */
    public int freeMemoryBytes() {
        return pager.freeFrames() * config.pageSize();
    }

    /** Number of processes from the command line that exist (loaded and not ended). Idle is not counted. */
    public int processCount() {
        return processes.size();
    }

    /**
     * Runs the process until its quantum is used up, it ends, or the cycle limit is reached.
     * Context switches happen only here, between two instructions.
     */
    private TurnEnd runTurn(Pcb process) {
        CpuContext context = process.context();
        String tag = "[p" + process.pid() + "]";
        int quantum = process == idle ? IDLE_QUANTUM : QUANTUM;
        process.setState(ProcessState.RUNNING);

        int used = 0;
        while (used < quantum) {
            if (config.maxCycles() > 0 && clock >= config.maxCycles()) {
                console.println("avmOS: stopped after " + clock + " clock cycles (--max-cycles)");
                return TurnEnd.STOPPED;
            }

            try {
                Trap trap = cpu.step(context);
                instructionDone(process);
                clock++;
                process.countCycle();
                used++;
                wakeSleepers();

                if (trap instanceof Trap.Exit) {
                    console.println(tag + " exited after " + stats(process));
                    return release(process);
                }
                if (trap instanceof Trap.Sleep request && sleep(process, request.cycles())) {
                    return TurnEnd.WAITING;
                }
                if (trap instanceof Trap.AcquireLock request && acquireLock(process, request.lock())) {
                    return TurnEnd.WAITING;
                }
                if (trap instanceof Trap.ReleaseLock request) {
                    releaseLock(process, request.lock());
                }
                if (trap instanceof Trap.WaitEvent request && waitEvent(process, request.event())) {
                    return TurnEnd.WAITING;
                }
                if (trap instanceof Trap.Alloc request) {
                    context.set(request.register(), allocate(process, request.size()));
                }
                if (trap instanceof Trap.FreeMemory request) {
                    freeMemory(process, request.address());
                }
                if (trap instanceof Trap.MapSharedMem request) {
                    context.set(request.register(), mapShared(process, request.region()));
                }
                if (trap instanceof Trap.SignalEvent request && process != idle) {
                    // every waiter becomes ready; one that is more important takes the CPU below
                    for (Pcb woken : events.signal(request.event())) {
                        trace("p" + woken.pid() + " wakes up (event " + request.event() + ")");
                        scheduler.add(woken);
                    }
                }
                if (trap instanceof Trap.SetPriority request && Pcb.isValidPriority(request.priority())) {
                    // A priority outside 0..31 is ignored, like the spec does with an invalid lock number.
                    if (request.priority() != process.basePriority()) {
                        trace("p" + process.pid() + " priority " + request.priority());
                    }
                    process.setPriority(request.priority());
                    updatePriorities(); // a lock owner keeps what it inherited
                }
                if (trap instanceof Trap.TerminateProcess request) {
                    Pcb victim = processes.find(request.pid());
                    if (victim == process) {
                        console.println(tag + " terminated by " + tag + " after " + stats(process));
                        return release(process);
                    }
                    if (victim != null && process != idle) {
                        terminate(victim, process);
                    }
                }

                // The CPU must always run the most important ready process. A process that just
                // woke up, or a running process that lowered its priority, can change that.
                if (moreImportantReady(process)) {
                    preempt(process);
                    return TurnEnd.PREEMPTED;
                }
            } catch (PageFault fault) {
                // Not an error: the instruction had no effect yet. Bring the page in and run the
                // same instruction again (eip still points at it). This takes no clock cycle.
                process.countPageFault();
                try {
                    tracePageIn(process, pager.pageFault(process, fault.page()));
                } catch (Fault outOfMemory) {
                    return terminateByFault(process, outOfMemory);
                }
            } catch (Fault fault) {
                return terminateByFault(process, fault);
            }
        }
        return TurnEnd.QUANTUM_USED;
    }

    /** A line of the trace, printed only with --trace, at the clock cycle that just ended. */
    private void trace(String text) {
        if (config.trace()) {
            console.println("t=" + clock + " os: " + text);
        }
    }

    /** A page fault happens during the instruction that is running: it belongs to the next cycle. */
    private void tracePageIn(Pcb process, Pager.PageIn in) {
        if (!config.trace()) {
            return;
        }
        StringBuilder text = new StringBuilder("p" + process.pid() + " page fault on page " + in.page()
                + " -> frame " + in.frame());
        if (in.victim() != null) {
            text.append(", page ").append(in.victimPage()).append(" of p").append(in.victim().pid())
                    .append(in.written() ? " out (written to swap)" : " out (clean, not written)");
        }
        text.append(in.fromSwap() ? ", read from swap" : ", zero-filled");
        console.println("t=" + (clock + 1) + " os: " + text);
    }

    /** The instruction is over: the pages it touched may leave memory again. */
    private void instructionDone(Pcb process) {
        pager.unpinAll();
        process.pageTable().clearTouched();
    }

    /** The instruction that faulted did not finish, so it does not count as a cycle. */
    private TurnEnd terminateByFault(Pcb process, Fault fault) {
        instructionDone(process);
        CpuContext context = process.context();
        String tag = "[p" + process.pid() + "]";
        console.println(String.format("%s fault at eip=0x%04x: %s", tag, context.eip(), fault.getMessage()));
        console.println(tag + " " + context.dump());
        console.println(tag + " terminated after " + stats(process));
        return release(process);
    }

    /**
     * The quantum is over. If a process with the same or a higher priority is waiting, it is its
     * turn now and this process goes to the back of its queue: a context switch. Otherwise the
     * process simply goes on, because nothing more important wants the CPU. The idle process
     * never goes into a queue: anybody who is ready comes before it.
     */
    private void endOfQuantum(Pcb process) {
        if (process == idle) {
            if (scheduler.hasReady()) {
                process.countContextSwitch();
            }
            return;
        }
        if (scheduler.hasReadyAtLeast(process.priority())) {
            process.countContextSwitch();
            trace("p" + process.pid() + " used its quantum");
        }
        scheduler.add(process);
    }

    /** Is a ready process more important than this one? Anybody who is ready is more important than idle. */
    private boolean moreImportantReady(Pcb process) {
        return process == idle ? scheduler.hasReady() : scheduler.hasReadyAtLeast(process.priority() + 1);
    }

    /** The process loses the CPU before its quantum is over and goes to the back of its queue. */
    private void preempt(Pcb process) {
        process.countContextSwitch();
        if (process != idle) {
            trace("p" + process.pid() + " is preempted by a more important process");
            scheduler.add(process);
        }
    }

    /**
     * The timer: after every clock cycle, the sleepers whose time has come become ready.
     */
    private void wakeSleepers() {
        for (Pcb process : sleepers.wakeUp(clock)) {
            trace("p" + process.pid() + " wakes up");
            scheduler.add(process);
        }
    }

    /**
     * Sleep: the process leaves the CPU until the clock has moved on by {@code cycles}, or for
     * ever if {@code cycles} is 0. A negative time is ignored. The idle process may not sleep:
     * the CPU always needs something to run.
     *
     * @return true if the process went to sleep
     */
    private boolean sleep(Pcb process, int cycles) {
        if (cycles < 0 || process == idle) {
            return false;
        }
        process.countContextSwitch();
        if (cycles == 0) {
            trace("p" + process.pid() + " sleeps forever");
            sleepers.addForever(process);
        } else {
            trace("p" + process.pid() + " sleeps until t=" + (clock + cycles));
            sleepers.add(process, clock + cycles);
        }
        return true;
    }

    /**
     * AcquireLock: if another process owns the lock, this process blocks and leaves the CPU
     * (one context switch) until the lock is handed to it. The idle process must never block, so
     * its lock requests are ignored.
     *
     * @return true if the process is blocked now
     */
    private boolean acquireLock(Pcb process, int number) {
        if (process == idle || locks.acquire(number, process) != Locks.Acquire.BLOCKED) {
            return false;
        }
        process.countContextSwitch();
        trace("p" + process.pid() + " waits for lock " + number + " (held by p" + locks.ownerOf(number).pid() + ")");
        updatePriorities(); // the owner of the lock may inherit this process's priority
        return true;
    }

    /**
     * WaitEvent: if the event is not signaled, the process blocks and leaves the CPU (one context
     * switch) until another process signals it. The idle process must never block, so its event
     * requests are ignored.
     *
     * @return true if the process is blocked now
     */
    private boolean waitEvent(Pcb process, int number) {
        if (process == idle || events.waitFor(number, process) != Events.Wait.BLOCKED) {
            return false;
        }
        process.countContextSwitch();
        trace("p" + process.pid() + " waits for event " + number);
        return true;
    }

    /**
     * ReleaseLock: the lock goes to the most important waiter, which becomes ready. If that
     * waiter is more important than this process, the check after the instruction takes the CPU
     * away from this process.
     */
    private void releaseLock(Pcb process, int number) {
        if (process == idle) {
            return;
        }
        Pcb next = locks.release(number, process);
        if (next != null) {
            trace("p" + next.pid() + " gets lock " + number);
            scheduler.add(next);
        }
        updatePriorities(); // the releaser gives back what it inherited for this lock
    }

    /**
     * Priority inheritance (spec: "the OS must take into account priority inversion"). A process
     * that owns a lock runs at least at the priority of the processes waiting for it, until it
     * releases the lock. Without this, a medium-priority process could keep the CPU from a
     * low-priority lock owner, and the high-priority waiter would wait for the medium one.
     * A ready process whose priority changes moves to the queue of its new priority.
     */
    private void updatePriorities() {
        if (!config.priorityInheritance()) {
            return;
        }
        Map<Pcb, Integer> effective = locks.effectivePriorities(processes.all());
        for (Pcb process : processes.all()) {
            int priority = effective.get(process);
            if (priority == process.priority()) {
                continue;
            }
            boolean queued = scheduler.remove(process);
            trace(priority > process.basePriority()
                    ? "p" + process.pid() + " inherits priority " + priority
                    : "p" + process.pid() + " priority back to " + priority);
            process.setEffectivePriority(priority);
            if (queued) {
                scheduler.add(process);
            }
        }
    }

    /**
     * TerminateProcess: any process may end any other one (the spec admits that this is not
     * safe). The victim may be ready, sleeping or blocked. It is cleaned up like a process that
     * exits, so its locks go to their waiters.
     */
    private void terminate(Pcb victim, Pcb killer) {
        console.println("[p" + victim.pid() + "] terminated by [p" + killer.pid() + "] after " + stats(victim));
        endProcess(victim);
    }

    /** No process can ever run again. The OS halts and says who is waiting for what. */
    private void reportEveryoneWaitsForever() {
        List<String> waiting = new ArrayList<>();
        for (Pcb process : processes.all()) {
            if (sleepers.sleepsForever(process)) {
                waiting.add("[p" + process.pid() + "] sleeps forever");
            }
            OptionalInt lock = locks.waitingFor(process);
            if (lock.isPresent()) {
                waiting.add("[p" + process.pid() + "] waits for lock " + lock.getAsInt()
                        + " (held by [p" + locks.ownerOf(lock.getAsInt()).pid() + "])");
            }
            OptionalInt event = events.waitingFor(process);
            if (event.isPresent()) {
                waiting.add("[p" + process.pid() + "] waits for event " + event.getAsInt());
            }
        }
        console.println("avmOS: halted, every process waits forever: " + String.join(", ", waiting));
    }

    private static String stats(Pcb process) {
        return process.cycles() + " clock cycles, " + process.contextSwitches() + " context switches, "
                + process.pageFaults() + " page faults";
    }

    /**
     * The idle process is part of the OS. It lives in OS memory, not in the memory given on the
     * command line, and it is not in the process table.
     */
    private Pcb loadIdle() {
        Program program = idleProgram();
        ProcessLayout layout = new ProcessLayout(program.code().length);
        int pages = pagesFor(layout);
        PhysicalMemory osMemory = new PhysicalMemory(pages * config.pageSize());
        PageTable table = new PageTable(pages);
        for (int page = 0; page < pages; page++) {
            table.map(page, page);
        }
        PagedAddressSpace space = new PagedAddressSpace(osMemory, table, config.pageSize(), layout.size());
        copyCode(program, space);

        CpuContext context = newContext(IDLE_PID, space, layout);
        if (config.memoryMap()) {
            console.println("[p" + IDLE_PID + "] idle loaded in OS memory (" + describe(layout) + ")");
        }
        Pcb process = new Pcb(program.name(), context, table);
        process.setPriority(Pcb.MIN_PRIORITY);
        return process;
    }

    /** The idle program comes with the OS: {@code idle.txt} from the sample programs. */
    static Program idleProgram() {
        try (InputStream in = Kernel.class.getResourceAsStream(IDLE_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("the idle program " + IDLE_RESOURCE + " is missing");
            }
            List<String> lines = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
            return Assembler.assemble("idle.txt", lines);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The process id is the position of the program on the command line, also when an earlier
     * program could not be loaded.
     */
    private void loadAll(List<Program> programs) {
        int pid = 1;
        for (Program program : programs) {
            load(pid++, program);
        }
        if (config.memoryMap()) {
            printFreeMemory();
        }
    }

    /**
     * The loader: builds the page table and address space of the program (code, global data,
     * stack) and creates the process with the registers a new process starts with. Its pages get
     * free frames while there are any (the frames are cleared: freed frames still hold the bytes
     * of their last owner). With virtual memory a program always loads, even if it is bigger than
     * the memory: the pages without a frame come in when they are first touched.
     */
    private void load(int pid, Program program) {
        ProcessLayout layout = new ProcessLayout(program.code().length);
        int pages = pagesFor(layout);
        PageTable table = new PageTable(pages);
        Heap heap = new Heap(layout.size(), SharedMemory.BASE);
        PagedAddressSpace space = new PagedAddressSpace(memory, table, config.pageSize(), layout.size(), heap, shared);
        CpuContext context = newContext(pid, space, layout);
        Pcb process = new Pcb(program.name(), context, table, heap);
        int missing = pager.load(process, pages, program.code());

        processes.add(process);
        scheduler.add(process);
        if (config.memoryMap()) {
            console.println("[p" + pid + "] loaded: " + layout.size() + " bytes (" + describe(layout) + ") in "
                    + pages + " pages of " + config.pageSize() + " bytes, frames " + describeFrames(table.frames())
                    + (missing > 0 ? ", " + missing + " pages not in memory" : ""));
        }
    }

    /**
     * Alloc: takes a block from the heap of the process. Its new pages get free frames at once if
     * there are enough for all of them; otherwise they come in when they are first touched
     * (virtual memory: a process can have more memory than the machine). The block is cleared.
     * Only a size of 0 or less (or a block that cannot fit in the address space) fails.
     *
     * @return the address of the block, or 0 if it failed
     */
    private int allocate(Pcb process, int size) {
        Heap heap = process.heap();
        Optional<MemoryBlock> block = heap == null ? Optional.empty() : heap.allocate(size);
        if (block.isEmpty()) {
            mapLine(process, "alloc " + size + " bytes failed");
            return 0;
        }
        PageTable table = process.pageTable();
        List<Integer> fresh = new ArrayList<>(); // pages that hold nothing yet
        for (int page = firstPage(block.get()); page <= lastPage(block.get()); page++) {
            if (table.frameOf(page) == PageTable.NOT_PRESENT && !table.isInSwap(page)) {
                fresh.add(page);
            }
        }
        List<Integer> newFrames = pager.mapIfFree(process, fresh);
        // memory handed to a process is always clear, also when its page was used before
        pager.clear(process, block.get());
        mapLine(process, "alloc " + size + " bytes: " + block.get() + " (" + block.get().size() + " bytes), new frames "
                + describeFrames(newFrames)
                + (newFrames.isEmpty() && !fresh.isEmpty() ? ", " + fresh.size() + " pages not in memory yet" : ""));
        return block.get().start();
    }

    /**
     * FreeMemory: gives the block back to the heap. Every page that no longer holds any part of
     * the process (its code, data and stack, or another block) leaves the page table, and its frame
     * becomes free. An address that is not the start of a block is ignored, like an invalid lock
     * number in the spec. That also covers freeing a block twice.
     */
    private void freeMemory(Pcb process, int address) {
        Heap heap = process.heap();
        Optional<MemoryBlock> block = heap == null ? Optional.empty() : heap.free(address);
        if (block.isEmpty()) {
            mapLine(process, "free " + address + ": not an allocated block, ignored");
            return;
        }
        List<Integer> freed = new ArrayList<>();
        for (int page = firstPage(block.get()); page <= lastPage(block.get()); page++) {
            if (!pageInUse(process, page)) {
                int frame = pager.releasePage(process, page);
                if (frame != PageTable.NOT_PRESENT) {
                    freed.add(frame);
                }
            }
        }
        mapLine(process, "free " + block.get() + ", frames given back " + describeFrames(freed));
    }

    /** Does the page hold any byte the process still owns: its code, data and stack, or a heap block? */
    private boolean pageInUse(Pcb process, int page) {
        long from = (long) page * config.pageSize();
        long to = from + config.pageSize();
        return from < process.context().memory().size() || process.heap().overlaps(from, to);
    }

    private int firstPage(MemoryBlock block) {
        return block.start() / config.pageSize();
    }

    private int lastPage(MemoryBlock block) {
        return (block.end() - 1) / config.pageSize();
    }

    private static String describeFrames(List<Integer> list) {
        return list.isEmpty() ? "none" : FrameAllocator.describe(list);
    }

    /** A line of the memory map, printed only with --memory-map. */
    private void mapLine(Pcb process, String text) {
        if (config.memoryMap()) {
            console.println("[p" + process.pid() + "] " + text);
        }
    }

    /**
     * MapSharedMem: puts the frames of the shared region into the page table of the process, at
     * the address the region has in every process. Its pages are always in memory and are never
     * freed when the process ends: they belong to the OS. Mapping a region again changes nothing.
     *
     * @return the address of the region, or 0 for a number outside 1..10
     */
    private int mapShared(Pcb process, int region) {
        if (process == idle || !SharedMemory.isValid(region)) {
            return 0;
        }
        MemoryBlock range = SharedMemory.range(region);
        int firstPage = range.start() / config.pageSize();
        for (int index = 0; index < shared.pagesPerRegion(); index++) {
            process.pageTable().mapShared(firstPage + index, shared.frame(region, index));
        }
        mapLine(process, "shared region " + region + " mapped at " + range);
        return range.start();
    }

    /** Pages needed for the process: the last one may be only partly used (internal fragmentation). */
    private int pagesFor(ProcessLayout layout) {
        return (layout.size() + config.pageSize() - 1) / config.pageSize();
    }

    /** The loader writes the code through the page table, like the process will read it. */
    private static void copyCode(Program program, PagedAddressSpace space) {
        byte[] code = program.code();
        for (int address = 0; address < code.length; address++) {
            space.writeByte(address, code[address]);
        }
    }

    /** The registers a new process starts with. All addresses are virtual. */
    private static CpuContext newContext(int pid, AddressSpace space, ProcessLayout layout) {
        CpuContext context = new CpuContext(pid, space, layout.stackBottom(), layout.stackTop());
        context.set(8, pid);
        context.set(9, layout.dataStart());
        context.set(Operand.SP, layout.stackTop());
        context.setEip(0);
        return context;
    }

    private static String describe(ProcessLayout layout) {
        return layout.codeSize() + " code + " + ProcessLayout.DATA_SIZE + " data + "
                + ProcessLayout.STACK_SIZE + " stack";
    }

    /**
     * The running process ended (exit, fault, or it terminated itself). The idle process must
     * never end. If it does, the OS cannot go on.
     */
    private TurnEnd release(Pcb process) {
        if (process == idle) {
            console.println("avmOS: the idle process ended, halting");
            return TurnEnd.STOPPED;
        }
        endProcess(process);
        return TurnEnd.PROCESS_ENDED;
    }

    /**
     * Everything the OS must do when a process ends, whatever the reason: take it out of any
     * queue it is in, hand its locks to their waiters (a lock held by a dead process would block
     * them forever), free its memory and remove its PCB.
     */
    private void endProcess(Pcb process) {
        scheduler.remove(process);
        sleepers.remove(process);
        locks.removeWaiter(process);
        events.removeWaiter(process);
        for (int lock : locks.releaseAll(process)) {
            Pcb next = locks.ownerOf(lock);
            trace("p" + next.pid() + " gets lock " + lock);
            scheduler.add(next);
        }
        List<Integer> released = pager.release(process); // also deletes its swap file
        processes.remove(process.pid());
        updatePriorities();
        if (config.memoryMap()) {
            if (process.pageOuts() + process.pageIns() > 0) {
                console.println("[p" + process.pid() + "] swap: " + process.pageOuts() + " pages written, "
                        + process.pageIns() + " pages read");
            }
            console.println("[p" + process.pid() + "] memory freed: frames " + describeFrames(released));
            printFreeMemory();
        }
    }

    private void printFreeMemory() {
        if (pager.freeFrames() == 0) {
            console.println("memory: no free frames");
            return;
        }
        console.println("memory: free frames " + pager.describeFree() + " (" + pager.freeFrames() + " of "
                + pager.frameCount() + ")");
    }
}
