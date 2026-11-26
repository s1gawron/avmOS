package avmos.process;

/** What a process is doing. */
public enum ProcessState {
    /** Loaded and waiting for the CPU. */
    READY,
    /** On the CPU now. */
    RUNNING,
    /** Not ready until its wake-up time, or never (sleep 0). */
    SLEEPING,
    /** Waiting for a lock that another process owns, or for an event. */
    BLOCKED
}
