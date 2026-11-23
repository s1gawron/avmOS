package avmos.kernel;

import avmos.process.Pcb;
import avmos.process.ProcessState;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Decides which process gets the CPU next. For now this is round-robin: one first-in, first-out
 * queue of ready processes. A process that used up its time goes to the back of the queue.
 * The idle process is never in the queue: it runs only when the queue is empty.
 */
final class Scheduler {

    private final Deque<Pcb> ready = new ArrayDeque<>();

    /** Puts the process at the back of the queue. */
    void add(Pcb process) {
        process.setState(ProcessState.READY);
        ready.addLast(process);
    }

    /** Takes the process at the front of the queue, or returns {@code null} if nobody is ready. */
    Pcb next() {
        return ready.pollFirst();
    }

    boolean hasReady() {
        return !ready.isEmpty();
    }
}
