package avmos.process;

/** What a process is doing. The blocked state (waiting for a lock) comes with locks. */
public enum ProcessState {
    /** Loaded and waiting for the CPU. */
    READY,
    /** On the CPU now. */
    RUNNING,
    /** Not ready until its wake-up time, or never (sleep 0). */
    SLEEPING
}
