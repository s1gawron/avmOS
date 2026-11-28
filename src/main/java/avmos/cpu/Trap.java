package avmos.cpu;

/**
 * A request from the running program to the operating system. The CPU cannot handle these
 * itself, so {@link Cpu#step} hands them back to the kernel.
 */
public sealed interface Trap {

    /** The program executed Exit. */
    record Exit() implements Trap {
    }

    /** The program asks for a new priority for itself (SetPriority). The OS decides what to do with it. */
    record SetPriority(int priority) implements Trap {
    }

    /** The program wants to sleep this many clock cycles (0 = forever). */
    record Sleep(int cycles) implements Trap {
    }

    /** The program wants to own one of the OS locks (AcquireLock). */
    record AcquireLock(int lock) implements Trap {
    }

    /** The program gives one of the OS locks back (ReleaseLock). */
    record ReleaseLock(int lock) implements Trap {
    }

    /** The program wants the process with this id to end (TerminateProcess). */
    record TerminateProcess(int pid) implements Trap {
    }

    /** The program signals one of the OS events (SignalEvent). */
    record SignalEvent(int event) implements Trap {
    }

    /** The program waits until one of the OS events is signaled (WaitEvent). */
    record WaitEvent(int event) implements Trap {
    }

    /** The program wants a block of {@code size} bytes; its address (or 0) goes into {@code register} (Alloc). */
    record Alloc(int size, int register) implements Trap {
    }

    /** The program gives back the block that starts at {@code address} (FreeMemory). */
    record FreeMemory(int address) implements Trap {
    }

    /** The program wants shared region {@code region}; its address (or 0) goes into {@code register} (MapSharedMem). */
    record MapSharedMem(int region, int register) implements Trap {
    }
}
