package avmos.kernel;

import avmos.process.Pcb;
import avmos.process.ProcessState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

/**
 * The 10 locks (mutexes) of the OS, numbered 1 to 10. A lock has at most one owner and a queue of
 * processes waiting for it. When the owner releases the lock, it goes straight to one waiter: the
 * one with the highest priority, or the one that came first if several have the same priority.
 * That waiter then owns the lock and can go on.
 */
final class Locks {

    static final int FIRST = 1;
    static final int LAST = 10;

    /** What an AcquireLock did. */
    enum Acquire { ACQUIRED, ALREADY_OWNED, BLOCKED, INVALID }

    private static final class Lock {
        private Pcb owner;
        private final List<Pcb> waiters = new ArrayList<>(); // in order of arrival
    }

    private final Lock[] locks = new Lock[LAST + 1]; // index 0 is not used

    Locks() {
        for (int number = FIRST; number <= LAST; number++) {
            locks[number] = new Lock();
        }
    }

    static boolean isValid(int number) {
        return number >= FIRST && number <= LAST;
    }

    /**
     * Takes the lock if it is free. If another process owns it, the process is blocked and joins
     * the queue of the lock. A lock number outside 1..10 does nothing, and so does a lock the
     * process owns already (a process must not deadlock against itself).
     */
    Acquire acquire(int number, Pcb process) {
        if (!isValid(number)) {
            return Acquire.INVALID;
        }
        Lock lock = locks[number];
        if (lock.owner == null) {
            lock.owner = process;
            return Acquire.ACQUIRED;
        }
        if (lock.owner == process) {
            return Acquire.ALREADY_OWNED;
        }
        process.setState(ProcessState.BLOCKED);
        lock.waiters.add(process);
        return Acquire.BLOCKED;
    }

    /**
     * Gives the lock back. Nothing happens if the number is invalid or the process does not own
     * the lock.
     *
     * @return the waiter that owns the lock now and must be made ready, or {@code null}
     */
    Pcb release(int number, Pcb process) {
        if (!isValid(number) || locks[number].owner != process) {
            return null;
        }
        return handOver(locks[number]);
    }

    /**
     * Gives back every lock the process owns, in lock-number order. Used when a process ends.
     *
     * @return the waiters that own a lock now and must be made ready
     */
    List<Pcb> releaseAll(Pcb process) {
        List<Pcb> newOwners = new ArrayList<>();
        for (int number = FIRST; number <= LAST; number++) {
            if (locks[number].owner == process) {
                Pcb next = handOver(locks[number]);
                if (next != null) {
                    newOwners.add(next);
                }
            }
        }
        return newOwners;
    }

    /** The number of the lock the process waits for, if it waits for one. */
    OptionalInt waitingFor(Pcb process) {
        for (int number = FIRST; number <= LAST; number++) {
            if (locks[number].waiters.contains(process)) {
                return OptionalInt.of(number);
            }
        }
        return OptionalInt.empty();
    }

    /** Takes the process out of every wait queue (it was terminated). */
    boolean removeWaiter(Pcb process) {
        boolean removed = false;
        for (int number = FIRST; number <= LAST; number++) {
            removed |= locks[number].waiters.remove(process);
        }
        return removed;
    }

    /**
     * Priority inheritance: works out the priority each process must run with. A lock owner runs
     * at least at the priority of every process waiting for one of its locks. This is repeated
     * until nothing changes, so it also goes along chains (H waits for M, M waits for L: L gets
     * the priority of H). A circular wait cannot loop forever: priorities only go up, and they
     * stop at 31.
     *
     * @return the effective priority of every process in the list
     */
    Map<Pcb, Integer> effectivePriorities(List<Pcb> processes) {
        Map<Pcb, Integer> effective = new HashMap<>();
        for (Pcb process : processes) {
            effective.put(process, process.basePriority());
        }
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int number = FIRST; number <= LAST; number++) {
                Pcb owner = locks[number].owner;
                if (owner == null) {
                    continue;
                }
                for (Pcb waiter : locks[number].waiters) {
                    int waiterPriority = effective.getOrDefault(waiter, waiter.basePriority());
                    if (waiterPriority > effective.getOrDefault(owner, owner.basePriority())) {
                        effective.put(owner, waiterPriority);
                        changed = true;
                    }
                }
            }
        }
        return effective;
    }

    /** The owner of the lock, or {@code null} if the lock is free or the number is invalid. */
    Pcb ownerOf(int number) {
        return isValid(number) ? locks[number].owner : null;
    }

    /** The lock goes straight to the most important waiter. With no waiters it becomes free. */
    private static Pcb handOver(Lock lock) {
        if (lock.waiters.isEmpty()) {
            lock.owner = null;
            return null;
        }
        Pcb next = lock.waiters.getFirst();
        for (Pcb waiter : lock.waiters) {
            if (waiter.priority() > next.priority()) {
                next = waiter;
            }
        }
        lock.waiters.remove(next);
        lock.owner = next;
        return next;
    }
}
