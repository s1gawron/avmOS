package avmos.kernel;

import avmos.cpu.CpuContext;
import avmos.memory.BaseLimitAddressSpace;
import avmos.memory.MemoryBlock;
import avmos.memory.PhysicalMemory;
import avmos.process.Pcb;
import avmos.process.ProcessState;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchedulerTest {

    private final PhysicalMemory memory = new PhysicalMemory(64);
    private final Scheduler scheduler = new Scheduler();

    private Pcb pcb(int pid) {
        CpuContext context = new CpuContext(pid, new BaseLimitAddressSpace(memory, 0, 64));
        return new Pcb("program" + pid, context, new MemoryBlock(0, 64));
    }

    @Test
    void anEmptyQueueHasNobodyToRun() {
        assertFalse(scheduler.hasReady());
        assertNull(scheduler.next());
    }

    @Test
    void firstInFirstOut() {
        Pcb first = pcb(1);
        Pcb second = pcb(2);
        scheduler.add(first);
        scheduler.add(second);

        assertTrue(scheduler.hasReady());
        assertSame(first, scheduler.next());
        assertSame(second, scheduler.next());
        assertNull(scheduler.next());
    }

    @Test
    void aProcessPutBackGoesBehindTheOthers() {
        Pcb first = pcb(1);
        Pcb second = pcb(2);
        scheduler.add(first);
        scheduler.add(second);

        scheduler.add(scheduler.next()); // first used its quantum

        assertSame(second, scheduler.next());
        assertSame(first, scheduler.next());
    }

    @Test
    void aProcessInTheQueueIsReady() {
        Pcb process = pcb(1);
        process.setState(ProcessState.RUNNING);

        scheduler.add(process);

        assertEquals(ProcessState.READY, process.state());
    }
}
