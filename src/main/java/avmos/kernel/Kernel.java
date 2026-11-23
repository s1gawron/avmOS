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
import avmos.memory.BaseLimitAddressSpace;
import avmos.memory.FreeList;
import avmos.memory.MemoryBlock;
import avmos.memory.PhysicalMemory;
import avmos.memory.ProcessLayout;
import avmos.process.Pcb;
import avmos.process.ProcessState;
import avmos.process.ProcessTable;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.OptionalInt;
import java.util.stream.Collectors;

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
    private enum TurnEnd { PROCESS_ENDED, QUANTUM_USED, PREEMPTED, STOPPED }

    private final BootConfig config;
    private final Console console;
    private final Cpu cpu;
    private final PhysicalMemory memory;
    private final FreeList freeMemory;
    private final ProcessTable processes = new ProcessTable();
    private final Scheduler scheduler = new Scheduler();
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
        this.freeMemory = new FreeList(0, memory.size());
    }

    public void run(List<Program> programs) {
        idle = loadIdle();
        loadAll(programs);

        // When only the idle process is left, there is nothing more to do: the OS halts.
        while (processes.size() > 0) {
            Pcb process = scheduler.next();
            if (process == null) {
                process = idle;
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
        return freeMemory.freeBytes();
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

        for (int used = 0; used < quantum; used++) {
            if (config.maxCycles() > 0 && clock >= config.maxCycles()) {
                console.println("avmOS: stopped after " + clock + " clock cycles (--max-cycles)");
                return TurnEnd.STOPPED;
            }

            try {
                Trap trap = cpu.step(context);
                clock++;
                process.countCycle();
                if (trap instanceof Trap.Exit) {
                    console.println(tag + " exited after " + stats(process));
                    return release(process);
                }
                if (trap instanceof Trap.SetPriority request && setPriority(process, request.priority())) {
                    return TurnEnd.PREEMPTED;
                }
            } catch (Fault fault) {
                // The instruction that faulted did not finish, so it does not count as a cycle.
                console.println(String.format("%s fault at eip=0x%04x: %s", tag, context.eip(), fault.getMessage()));
                console.println(tag + " " + context.dump());
                console.println(tag + " terminated after " + stats(process));
                return release(process);
            }
        }
        return TurnEnd.QUANTUM_USED;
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
        }
        scheduler.add(process);
    }

    /**
     * SetPriority: a priority outside 0..31 is ignored, like the spec does with an invalid lock
     * number. If the process lowered itself below a process that is waiting, it gives up the CPU
     * at once, because the CPU must always run the most important ready process.
     *
     * @return true if the process lost the CPU
     */
    private boolean setPriority(Pcb process, int priority) {
        if (!Pcb.isValidPriority(priority)) {
            return false;
        }
        process.setPriority(priority);
        boolean moreImportantWaiting = process == idle
                ? scheduler.hasReady()
                : scheduler.hasReadyAtLeast(priority + 1);
        if (!moreImportantWaiting) {
            return false;
        }
        process.countContextSwitch();
        if (process != idle) {
            scheduler.add(process);
        }
        return true;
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
        PhysicalMemory osMemory = new PhysicalMemory(layout.size());
        osMemory.write(0, program.code());

        CpuContext context = newContext(IDLE_PID, new BaseLimitAddressSpace(osMemory, 0, layout.size()), layout);
        if (config.memoryMap()) {
            console.println("[p" + IDLE_PID + "] idle loaded in OS memory (" + describe(layout) + ")");
        }
        Pcb process = new Pcb(program.name(), context, new MemoryBlock(0, layout.size()));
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
     * The loader: finds room for the program in the memory, builds its address space (code,
     * global data, stack), creates the process with the registers a new process starts with and
     * puts it in the ready queue. A program that does not fit is reported and skipped.
     */
    private void load(int pid, Program program) {
        ProcessLayout layout = new ProcessLayout(program.code().length);
        OptionalInt start = freeMemory.allocate(layout.size());
        if (start.isEmpty()) {
            console.println("avmOS: " + program.name() + " does not fit in memory (needs " + layout.size()
                    + " bytes: " + describe(layout) + "; free: " + freeMemory.freeBytes()
                    + " bytes, largest block: " + freeMemory.largestBlock() + " bytes)");
            return;
        }
        MemoryBlock block = new MemoryBlock(start.getAsInt(), layout.size());

        // Freed memory still holds the bytes of its last owner. A new process must start clean.
        memory.clear(block.start(), block.size());
        memory.write(block.start(), program.code());

        CpuContext context = newContext(pid, new BaseLimitAddressSpace(memory, block.start(), block.size()), layout);
        Pcb process = new Pcb(program.name(), context, block);
        processes.add(process);
        scheduler.add(process);
        if (config.memoryMap()) {
            console.println("[p" + pid + "] loaded at " + block + " (" + describe(layout) + ")");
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
     * A process ended: its memory goes back to the free list and its PCB is removed. The idle
     * process must never end. If it does, the OS cannot go on.
     */
    private TurnEnd release(Pcb process) {
        if (process == idle) {
            console.println("avmOS: the idle process ended, halting");
            return TurnEnd.STOPPED;
        }
        freeMemory.free(process.memory().start(), process.memory().size());
        processes.remove(process.pid());
        if (config.memoryMap()) {
            console.println("[p" + process.pid() + "] memory freed " + process.memory());
            printFreeMemory();
        }
        return TurnEnd.PROCESS_ENDED;
    }

    private void printFreeMemory() {
        List<MemoryBlock> blocks = freeMemory.blocks();
        if (blocks.isEmpty()) {
            console.println("memory: no free memory");
            return;
        }
        console.println("memory: free " + blocks.stream()
                .map(block -> block + " (" + block.size() + " bytes)")
                .collect(Collectors.joining(", ")));
    }
}
