package avmos.kernel;

import avmos.process.Pcb;
import avmos.process.ProcessState;

import java.util.ArrayList;
import java.util.List;

/**
 * The sleeping processes, ordered by wake-up time. Processes with the same wake-up time stay in
 * the order in which they fell asleep. A process that sleeps forever has no wake-up time and is
 * never woken here.
 */
final class SleepQueue {

    private static final long FOREVER = Long.MAX_VALUE;

    private record Sleeper(Pcb process, long wakeAt) {
    }

    private final List<Sleeper> sleepers = new ArrayList<>();

    /** The process sleeps until the clock reaches {@code wakeAt}. */
    void add(Pcb process, long wakeAt) {
        int index = 0;
        while (index < sleepers.size() && sleepers.get(index).wakeAt() <= wakeAt) {
            index++;
        }
        process.setState(ProcessState.SLEEPING);
        sleepers.add(index, new Sleeper(process, wakeAt));
    }

    void addForever(Pcb process) {
        add(process, FOREVER);
    }

    /** Removes and returns the processes whose wake-up time has come, earliest first. */
    List<Pcb> wakeUp(long clock) {
        List<Pcb> awake = new ArrayList<>();
        while (!sleepers.isEmpty() && sleepers.getFirst().wakeAt() <= clock && sleepers.getFirst().wakeAt() != FOREVER) {
            awake.add(sleepers.removeFirst().process());
        }
        return awake;
    }

    /** Will at least one sleeping process wake up some day? */
    boolean hasTimedSleepers() {
        return !sleepers.isEmpty() && sleepers.getFirst().wakeAt() != FOREVER;
    }

    boolean sleepsForever(Pcb process) {
        return sleepers.stream().anyMatch(sleeper -> sleeper.process() == process && sleeper.wakeAt() == FOREVER);
    }

    /** Takes the process out of the queue (it was terminated). */
    boolean remove(Pcb process) {
        return sleepers.removeIf(sleeper -> sleeper.process() == process);
    }

    int size() {
        return sleepers.size();
    }
}
