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
}
