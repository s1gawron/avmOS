package avmos.process;

import avmos.cpu.CpuContext;
import avmos.memory.Heap;
import avmos.memory.PageTable;

/**
 * The process control block: everything the OS knows about one process. The registers, eip,
 * flags and address space are in the {@link CpuContext}. Switching to another process means
 * running the CPU on the context of another PCB.
 */
public final class Pcb {

    /** Priorities go from 0 (lowest) to 31 (highest). */
    public static final int MIN_PRIORITY = 0;
    public static final int MAX_PRIORITY = 31;
    /** The priority a new process starts with. It can go up or down from here. */
    public static final int DEFAULT_PRIORITY = 8;

    private final String name;
    private final CpuContext context;
    private final PageTable pageTable;
    private final Heap heap;
    private ProcessState state = ProcessState.READY;
    private int basePriority = DEFAULT_PRIORITY;
    private int priority = DEFAULT_PRIORITY;
    private long cycles;
    private long contextSwitches;
    private long pageFaults;
    private long pageOuts;
    private long pageIns;

    /**
     * @param name   the program this process runs
     * @param pageTable which frames of physical memory hold the pages of the process
     */
    public Pcb(String name, CpuContext context, PageTable pageTable) {
        this(name, context, pageTable, null);
    }

    /** @param heap the heap of the process, or {@code null} if it has none (the idle process) */
    public Pcb(String name, CpuContext context, PageTable pageTable, Heap heap) {
        this.name = name;
        this.context = context;
        this.pageTable = pageTable;
        this.heap = heap;
    }

    public int pid() {
        return context.pid();
    }

    public String name() {
        return name;
    }

    public CpuContext context() {
        return context;
    }

    /** Where the pages of the process are in physical memory. The process itself only sees addresses from 0. */
    public PageTable pageTable() {
        return pageTable;
    }

    /** The heap of the process, or {@code null}. */
    public Heap heap() {
        return heap;
    }

    public ProcessState state() {
        return state;
    }

    public void setState(ProcessState state) {
        this.state = state;
    }

    /**
     * The priority the scheduler uses. It is the process's own priority, or a higher one it
     * inherited from a process that waits for one of its locks (priority inheritance).
     */
    public int priority() {
        return priority;
    }

    /** The priority the process asked for (SetPriority), without anything inherited. */
    public int basePriority() {
        return basePriority;
    }

    /** Sets the process's own priority. Anything inherited is dropped until the OS works it out again. */
    public void setPriority(int priority) {
        checkPriority(priority);
        this.basePriority = priority;
        this.priority = priority;
    }

    /** Priority inheritance: the OS raises the priority, or gives the raise back. Never below the own priority. */
    public void setEffectivePriority(int priority) {
        checkPriority(priority);
        if (priority < basePriority) {
            throw new IllegalArgumentException("effective priority " + priority + " is below the own priority " + basePriority);
        }
        this.priority = priority;
    }

    private static void checkPriority(int priority) {
        if (!isValidPriority(priority)) {
            throw new IllegalArgumentException("priority must be " + MIN_PRIORITY + ".." + MAX_PRIORITY + ", got " + priority);
        }
    }

    public static boolean isValidPriority(int priority) {
        return priority >= MIN_PRIORITY && priority <= MAX_PRIORITY;
    }

    /** Clock cycles used by this process so far. */
    public long cycles() {
        return cycles;
    }

    public void countCycle() {
        cycles++;
    }

    /** How many times the OS took the CPU away from this process and gave it to another one. */
    public long contextSwitches() {
        return contextSwitches;
    }

    public void countContextSwitch() {
        contextSwitches++;
    }

    /** How many times the process touched one of its pages that was not in memory. */
    public long pageFaults() {
        return pageFaults;
    }

    public void countPageFault() {
        pageFaults++;
    }

    /** Pages of this process written to its swap file. */
    public long pageOuts() {
        return pageOuts;
    }

    public void countPageOut() {
        pageOuts++;
    }

    /** Pages of this process read back from its swap file. */
    public long pageIns() {
        return pageIns;
    }

    public void countPageIn() {
        pageIns++;
    }
}
