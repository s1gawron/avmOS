package avmos.kernel;

import avmos.process.Pcb;
import avmos.process.ProcessState;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Decides which process gets the CPU next. There is one first-in, first-out queue for each of
 * the 32 priorities. The next process is always the first one in the highest queue that is not
 * empty, so processes with the same priority take turns (round-robin) and a lower priority only
 * runs when nobody above it is ready.
 *
 * <p>The idle process is never in a queue: it runs only when all queues are empty.
 */
final class Scheduler {

    @SuppressWarnings("unchecked")
    private final Deque<Pcb>[] ready = new Deque[Pcb.MAX_PRIORITY + 1];

    Scheduler() {
        for (int priority = 0; priority < ready.length; priority++) {
            ready[priority] = new ArrayDeque<>();
        }
    }

    /** Puts the process at the back of the queue of its priority. */
    void add(Pcb process) {
        process.setState(ProcessState.READY);
        ready[process.priority()].addLast(process);
    }

    /** Takes the first process of the highest priority, or returns {@code null} if nobody is ready. */
    Pcb next() {
        for (int priority = Pcb.MAX_PRIORITY; priority >= Pcb.MIN_PRIORITY; priority--) {
            if (!ready[priority].isEmpty()) {
                return ready[priority].pollFirst();
            }
        }
        return null;
    }

    /** Takes the process out of its queue. Used when its priority changes or it is terminated. */
    boolean remove(Pcb process) {
        for (Deque<Pcb> queue : ready) {
            if (queue.remove(process)) {
                return true;
            }
        }
        return false;
    }

    boolean hasReady() {
        return hasReadyAtLeast(Pcb.MIN_PRIORITY);
    }

    /** Is any process with this priority or a higher one waiting? */
    boolean hasReadyAtLeast(int priority) {
        for (int level = Math.max(priority, Pcb.MIN_PRIORITY); level <= Pcb.MAX_PRIORITY; level++) {
            if (!ready[level].isEmpty()) {
                return true;
            }
        }
        return false;
    }
}
