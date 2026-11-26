package avmos.kernel;

import avmos.process.Pcb;
import avmos.process.ProcessState;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

/**
 * The 10 events of the OS, numbered 1 to 10. An event lets one process tell others that
 * something has happened. Unlike a lock it has no owner. An event is either signaled or not, and
 * starts not signaled.
 *
 * <ul>
 *     <li>A signal wakes every process waiting on the event, and the event is not signaled any
 *     more. If nobody waits, the event stays signaled.</li>
 *     <li>A wait on a signaled event passes at once and resets the event. A wait on an event that
 *     is not signaled blocks until the next signal.</li>
 * </ul>
 * The event is a flag, not a counter: two signals with nobody waiting let only one wait through.
 */
final class Events {

    static final int FIRST = 1;
    static final int LAST = 10;

    /** What a WaitEvent did. */
    enum Wait { PASSED, BLOCKED, INVALID }

    private final boolean[] signaled = new boolean[LAST + 1]; // index 0 is not used
    private final List<List<Pcb>> waiters = new ArrayList<>();

    Events() {
        for (int number = 0; number <= LAST; number++) {
            waiters.add(new ArrayList<>());
        }
    }

    static boolean isValid(int number) {
        return number >= FIRST && number <= LAST;
    }

    Wait waitFor(int number, Pcb process) {
        if (!isValid(number)) {
            return Wait.INVALID;
        }
        if (signaled[number]) {
            signaled[number] = false;
            return Wait.PASSED;
        }
        process.setState(ProcessState.BLOCKED);
        waiters.get(number).add(process);
        return Wait.BLOCKED;
    }

    /**
     * Signals the event.
     *
     * @return the processes that were waiting and must be made ready, in the order they came.
     * Empty if nobody was waiting (the event then stays signaled) or the number is invalid.
     */
    List<Pcb> signal(int number) {
        if (!isValid(number)) {
            return List.of();
        }
        List<Pcb> woken = new ArrayList<>(waiters.get(number));
        if (woken.isEmpty()) {
            signaled[number] = true;
        } else {
            waiters.get(number).clear(); // the waiters got the signal: the event is not signaled any more
        }
        return woken;
    }

    boolean isSignaled(int number) {
        return isValid(number) && signaled[number];
    }

    /** The number of the event the process waits for, if it waits for one. */
    OptionalInt waitingFor(Pcb process) {
        for (int number = FIRST; number <= LAST; number++) {
            if (waiters.get(number).contains(process)) {
                return OptionalInt.of(number);
            }
        }
        return OptionalInt.empty();
    }

    /** Takes the process out of every wait queue (it was terminated). */
    boolean removeWaiter(Pcb process) {
        boolean removed = false;
        for (List<Pcb> queue : waiters) {
            removed |= queue.remove(process);
        }
        return removed;
    }
}
