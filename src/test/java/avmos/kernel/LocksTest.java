package avmos.kernel;

import avmos.cpu.CpuContext;
import avmos.memory.BaseLimitAddressSpace;
import avmos.memory.MemoryBlock;
import avmos.memory.PhysicalMemory;
import avmos.process.Pcb;
import avmos.process.ProcessState;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocksTest {

    private final PhysicalMemory memory = new PhysicalMemory(64);
    private final Locks locks = new Locks();

    private Pcb pcb(int pid) {
        CpuContext context = new CpuContext(pid, new BaseLimitAddressSpace(memory, 0, 64));
        return new Pcb("program" + pid, context, new MemoryBlock(0, 64));
    }

    private Pcb pcb(int pid, int priority) {
        Pcb process = pcb(pid);
        process.setPriority(priority);
        return process;
    }

    @Test
    void aFreeLockGoesToTheFirstProcessThatAsks() {
        Pcb process = pcb(1);

        assertEquals(Locks.Acquire.ACQUIRED, locks.acquire(5, process));
        assertSame(process, locks.ownerOf(5));
    }

    @Test
    void acquiringALockYouOwnDoesNothing() {
        Pcb process = pcb(1);
        locks.acquire(5, process);

        assertEquals(Locks.Acquire.ALREADY_OWNED, locks.acquire(5, process));
        assertEquals(OptionalInt.empty(), locks.waitingFor(process));
    }

    @Test
    void aLockOwnedBySomebodyElseBlocks() {
        Pcb owner = pcb(1);
        Pcb other = pcb(2);
        locks.acquire(5, owner);

        assertEquals(Locks.Acquire.BLOCKED, locks.acquire(5, other));
        assertEquals(ProcessState.BLOCKED, other.state());
        assertEquals(OptionalInt.of(5), locks.waitingFor(other));
        assertSame(owner, locks.ownerOf(5));
    }

    @Test
    void numbersOutside1To10AreInvalid() {
        Pcb process = pcb(1);

        for (int number : new int[]{0, 11, -1, Integer.MAX_VALUE}) {
            assertEquals(Locks.Acquire.INVALID, locks.acquire(number, process));
            assertNull(locks.release(number, process));
            assertNull(locks.ownerOf(number));
        }
    }

    @Test
    void locks1And10AreValid() {
        assertEquals(Locks.Acquire.ACQUIRED, locks.acquire(1, pcb(1)));
        assertEquals(Locks.Acquire.ACQUIRED, locks.acquire(10, pcb(2)));
    }

    @Test
    void aReleaseByAProcessThatDoesNotOwnTheLockDoesNothing() {
        Pcb owner = pcb(1);
        locks.acquire(5, owner);

        assertNull(locks.release(5, pcb(2)));
        assertSame(owner, locks.ownerOf(5));
    }

    @Test
    void aReleaseWithNoWaitersFreesTheLock() {
        Pcb owner = pcb(1);
        locks.acquire(5, owner);

        assertNull(locks.release(5, owner));
        assertNull(locks.ownerOf(5));
        assertEquals(Locks.Acquire.ACQUIRED, locks.acquire(5, pcb(2)));
    }

    @Test
    void aReleaseHandsTheLockToTheWaiterWithTheHighestPriority() {
        Pcb owner = pcb(1);
        Pcb early = pcb(2, 8);
        Pcb important = pcb(3, 20);
        locks.acquire(5, owner);
        locks.acquire(5, early);
        locks.acquire(5, important);

        assertSame(important, locks.release(5, owner));
        assertSame(important, locks.ownerOf(5)); // it owns the lock already, it does not ask again
        assertEquals(OptionalInt.of(5), locks.waitingFor(early)); // only one waiter wakes
    }

    @Test
    void waitersWithTheSamePriorityAreServedInOrderOfArrival() {
        Pcb owner = pcb(1);
        Pcb first = pcb(2);
        Pcb second = pcb(3);
        locks.acquire(5, owner);
        locks.acquire(5, first);
        locks.acquire(5, second);

        assertSame(first, locks.release(5, owner));
        assertSame(second, locks.release(5, first));
        assertNull(locks.release(5, second));
    }

    @Test
    void releaseAllHandsOnEveryLockTheProcessOwns() {
        Pcb owner = pcb(1);
        Pcb waiterOf3 = pcb(2);
        Pcb waiterOf7 = pcb(3);
        Pcb ownerOf9 = pcb(4);
        locks.acquire(7, owner);
        locks.acquire(3, owner);
        locks.acquire(4, owner);
        locks.acquire(9, ownerOf9);
        locks.acquire(7, waiterOf7);
        locks.acquire(3, waiterOf3);

        assertEquals(List.of(waiterOf3, waiterOf7), locks.releaseAll(owner)); // in lock-number order

        assertSame(waiterOf3, locks.ownerOf(3));
        assertNull(locks.ownerOf(4));
        assertSame(waiterOf7, locks.ownerOf(7));
        assertSame(ownerOf9, locks.ownerOf(9)); // not this process's lock
    }

    @Test
    void removeWaiterTakesAProcessOutOfTheWaitQueue() {
        Pcb owner = pcb(1);
        Pcb waiter = pcb(2);
        locks.acquire(5, owner);
        locks.acquire(5, waiter);

        assertTrue(locks.removeWaiter(waiter));
        assertFalse(locks.removeWaiter(waiter));

        assertEquals(OptionalInt.empty(), locks.waitingFor(waiter));
        assertNull(locks.release(5, owner)); // nobody is waiting any more
    }

    @Test
    void withoutLocksEveryProcessKeepsItsOwnPriority() {
        Pcb low = pcb(1, 2);
        Pcb high = pcb(2, 20);

        assertEquals(Map.of(low, 2, high, 20), locks.effectivePriorities(List.of(low, high)));
    }

    @Test
    void anOwnerInheritsThePriorityOfAMoreImportantWaiter() {
        Pcb low = pcb(1, 2);
        Pcb high = pcb(2, 20);
        locks.acquire(5, low);
        locks.acquire(5, high);

        assertEquals(20, locks.effectivePriorities(List.of(low, high)).get(low));
    }

    @Test
    void aLessImportantWaiterChangesNothing() {
        Pcb high = pcb(1, 20);
        Pcb low = pcb(2, 2);
        locks.acquire(5, high);
        locks.acquire(5, low);

        Map<Pcb, Integer> effective = locks.effectivePriorities(List.of(high, low));

        assertEquals(20, effective.get(high));
        assertEquals(2, effective.get(low));
    }

    @Test
    void anOwnerGetsTheHighestPriorityOfAllItsWaitersOnAllItsLocks() {
        Pcb owner = pcb(1, 2);
        Pcb medium = pcb(2, 10);
        Pcb high = pcb(3, 25);
        locks.acquire(3, owner);
        locks.acquire(7, owner);
        locks.acquire(3, medium);
        locks.acquire(7, high);

        assertEquals(25, locks.effectivePriorities(List.of(owner, medium, high)).get(owner));
    }

    @Test
    void inheritanceGoesAlongAChain() {
        // high waits for lock 2 (owned by medium), medium waits for lock 1 (owned by low)
        Pcb low = pcb(1, 2);
        Pcb medium = pcb(2, 10);
        Pcb high = pcb(3, 25);
        locks.acquire(1, low);
        locks.acquire(2, medium);
        locks.acquire(1, medium);
        locks.acquire(2, high);

        Map<Pcb, Integer> effective = locks.effectivePriorities(List.of(low, medium, high));

        assertEquals(25, effective.get(medium));
        assertEquals(25, effective.get(low));
    }

    @Test
    void aCircularWaitDoesNotLoopForever() {
        Pcb first = pcb(1, 4);
        Pcb second = pcb(2, 9);
        locks.acquire(1, first);
        locks.acquire(2, second);
        locks.acquire(2, first);
        locks.acquire(1, second);

        Map<Pcb, Integer> effective = locks.effectivePriorities(List.of(first, second));

        assertEquals(9, effective.get(first));
        assertEquals(9, effective.get(second));
    }
}
