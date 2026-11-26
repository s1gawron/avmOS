package avmos.kernel;

import avmos.cpu.CpuContext;
import avmos.memory.BaseLimitAddressSpace;
import avmos.memory.MemoryBlock;
import avmos.memory.PhysicalMemory;
import avmos.process.Pcb;
import avmos.process.ProcessState;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SleepQueueTest {

    private final PhysicalMemory memory = new PhysicalMemory(64);
    private final SleepQueue sleepers = new SleepQueue();

    private Pcb pcb(int pid) {
        CpuContext context = new CpuContext(pid, new BaseLimitAddressSpace(memory, 0, 64));
        return new Pcb("program" + pid, context, new MemoryBlock(0, 64));
    }

    @Test
    void aSleepingProcessIsInTheSleepingState() {
        Pcb process = pcb(1);

        sleepers.add(process, 10);

        assertEquals(ProcessState.SLEEPING, process.state());
    }

    @Test
    void nobodyWakesUpBeforeTheirTime() {
        sleepers.add(pcb(1), 10);

        assertEquals(List.of(), sleepers.wakeUp(9));
        assertEquals(1, sleepers.size());
    }

    @Test
    void wakeUpReturnsEveryoneWhoseTimeHasComeEarliestFirst() {
        Pcb late = pcb(1);
        Pcb early = pcb(2);
        Pcb notYet = pcb(3);
        sleepers.add(late, 8);
        sleepers.add(notYet, 50);
        sleepers.add(early, 5);

        assertEquals(List.of(early, late), sleepers.wakeUp(10));
        assertEquals(1, sleepers.size());
    }

    @Test
    void processesWithTheSameWakeUpTimeWakeInTheOrderTheyFellAsleep() {
        Pcb first = pcb(1);
        Pcb second = pcb(2);
        sleepers.add(first, 7);
        sleepers.add(second, 7);

        assertEquals(List.of(first, second), sleepers.wakeUp(7));
    }

    @Test
    void aProcessThatSleepsForeverNeverWakesUp() {
        Pcb dreamer = pcb(1);
        sleepers.addForever(dreamer);

        assertEquals(List.of(), sleepers.wakeUp(Long.MAX_VALUE - 1));
        assertTrue(sleepers.sleepsForever(dreamer));
        assertFalse(sleepers.hasTimedSleepers());
    }

    @Test
    void removeTakesAProcessOutOfTheQueue() {
        Pcb timed = pcb(1);
        Pcb forever = pcb(2);
        sleepers.add(timed, 10);
        sleepers.addForever(forever);

        assertTrue(sleepers.remove(timed));
        assertTrue(sleepers.remove(forever));
        assertFalse(sleepers.remove(timed));

        assertEquals(0, sleepers.size());
        assertFalse(sleepers.hasTimedSleepers());
    }

    @Test
    void hasTimedSleepersIsTrueIfSomebodyWillWakeUp() {
        assertFalse(sleepers.hasTimedSleepers());

        sleepers.addForever(pcb(1));
        sleepers.add(pcb(2), 100);

        assertTrue(sleepers.hasTimedSleepers());
        assertFalse(sleepers.sleepsForever(pcb(3)));
    }
}
