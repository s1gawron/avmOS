package avmos.kernel;

import avmos.cpu.CpuContext;
import avmos.memory.BaseLimitAddressSpace;
import avmos.memory.MemoryBlock;
import avmos.memory.PhysicalMemory;
import avmos.process.Pcb;
import avmos.process.ProcessState;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventsTest {

    private final PhysicalMemory memory = new PhysicalMemory(64);
    private final Events events = new Events();

    private Pcb pcb(int pid) {
        CpuContext context = new CpuContext(pid, new BaseLimitAddressSpace(memory, 0, 64));
        return new Pcb("program" + pid, context, new MemoryBlock(0, 64));
    }

    @Test
    void eventsStartNotSignaled() {
        for (int number = Events.FIRST; number <= Events.LAST; number++) {
            assertFalse(events.isSignaled(number));
        }
    }

    @Test
    void waitingOnAnEventThatIsNotSignaledBlocks() {
        Pcb process = pcb(1);

        assertEquals(Events.Wait.BLOCKED, events.waitFor(3, process));
        assertEquals(ProcessState.BLOCKED, process.state());
        assertEquals(OptionalInt.of(3), events.waitingFor(process));
    }

    @Test
    void aSignalWithNobodyWaitingIsKept() {
        assertEquals(List.of(), events.signal(3));

        assertTrue(events.isSignaled(3));
    }

    @Test
    void aWaitOnASignaledEventPassesAndResetsIt() {
        events.signal(3);

        assertEquals(Events.Wait.PASSED, events.waitFor(3, pcb(1)));
        assertFalse(events.isSignaled(3));
        assertEquals(Events.Wait.BLOCKED, events.waitFor(3, pcb(2)));
    }

    @Test
    void aSignalWakesEveryWaiterInOrderAndIsUsedUp() {
        Pcb first = pcb(1);
        Pcb second = pcb(2);
        events.waitFor(3, first);
        events.waitFor(3, second);

        assertEquals(List.of(first, second), events.signal(3));

        assertFalse(events.isSignaled(3));
        assertEquals(OptionalInt.empty(), events.waitingFor(first));
    }

    @Test
    void aSignalOnlyWakesTheWaitersOfItsOwnEvent() {
        Pcb onThree = pcb(1);
        Pcb onFive = pcb(2);
        events.waitFor(3, onThree);
        events.waitFor(5, onFive);

        assertEquals(List.of(onThree), events.signal(3));
        assertEquals(OptionalInt.of(5), events.waitingFor(onFive));
    }

    @Test
    void twoSignalsLetOnlyOneWaitThrough() {
        events.signal(3);
        events.signal(3);

        assertEquals(Events.Wait.PASSED, events.waitFor(3, pcb(1)));
        assertEquals(Events.Wait.BLOCKED, events.waitFor(3, pcb(2)));
    }

    @Test
    void numbersOutside1To10AreInvalid() {
        for (int number : new int[]{0, 11, -1}) {
            assertEquals(Events.Wait.INVALID, events.waitFor(number, pcb(1)));
            assertEquals(List.of(), events.signal(number));
            assertFalse(events.isSignaled(number));
        }
    }

    @Test
    void removeWaiterTakesAProcessOutOfTheWaitQueue() {
        Pcb process = pcb(1);
        events.waitFor(3, process);

        assertTrue(events.removeWaiter(process));
        assertFalse(events.removeWaiter(process));

        assertEquals(List.of(), events.signal(3));
        assertTrue(events.isSignaled(3)); // nobody was waiting any more
    }
}
