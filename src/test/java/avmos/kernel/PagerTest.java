package avmos.kernel;

import avmos.Fault;
import avmos.cpu.CpuContext;
import avmos.memory.BaseLimitAddressSpace;
import avmos.memory.MemoryBlock;
import avmos.memory.PageReplacement;
import avmos.memory.PageTable;
import avmos.memory.PhysicalMemory;
import avmos.process.Pcb;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PagerTest {

    @TempDir
    Path swapDirectory;

    /** Frames of 4 bytes. */
    private Pager pager(int frames, PageReplacement replacement) {
        return new Pager(new PhysicalMemory(4 * frames), 4, replacement, swapDirectory);
    }

    private static Pcb process(int pid) {
        CpuContext context = new CpuContext(pid, new BaseLimitAddressSpace(new PhysicalMemory(4), 0, 4));
        return new Pcb("program" + pid, context, new PageTable(0));
    }

    /** One instruction that uses the page: a page fault if it is not in memory. */
    private static void access(Pager pager, Pcb process, int page) {
        if (process.pageTable().frameOf(page) == PageTable.NOT_PRESENT) {
            process.countPageFault();
            pager.pageFault(process, page);
        } else {
            process.pageTable().markReferenced(page);
        }
        pager.unpinAll();
        process.pageTable().clearTouched();
    }

    private long faults(PageReplacement replacement, int frames, int... pages) {
        Pager pager = pager(frames, replacement);
        Pcb process = process(1);
        for (int page : pages) {
            access(pager, process, page);
        }
        return process.pageFaults();
    }

    // --- choosing the victim ---

    @Test
    void fifoCanHaveMorePageFaultsWithMoreMemoryBeladysAnomaly() {
        int[] pages = {1, 2, 3, 4, 1, 2, 5, 1, 2, 3, 4, 5};

        assertEquals(9, faults(PageReplacement.FIFO, 3, pages));
        assertEquals(10, faults(PageReplacement.FIFO, 4, pages));
    }

    @Test
    void clockKeepsAPageThatIsUsedAllTheTimeFifoThrowsItOut() {
        int[] pages = {1, 2, 3, 4, 1, 5, 1, 6, 1, 7, 1};

        assertEquals(9, faults(PageReplacement.FIFO, 3, pages));
        assertEquals(8, faults(PageReplacement.CLOCK, 3, pages));
    }

    @Test
    void freeFramesAreUsedBeforeAnyPageIsThrownOut() {
        assertEquals(3, faults(PageReplacement.CLOCK, 3, 0, 1, 2, 0, 1, 2));
    }

    @Test
    void aPageFaultSaysWhatItDid() {
        Pager pager = pager(1, PageReplacement.CLOCK);
        Pcb process = process(1);

        assertEquals(new Pager.PageIn(0, 0, null, -1, false, false), pager.pageFault(process, 0));
        pager.unpinAll();
        // page 0 has no swap copy yet, so it is written; page 1 was never stored, so it is zeros
        assertEquals(new Pager.PageIn(1, 0, process, 0, true, false), pager.pageFault(process, 1));
    }

    // --- loading ---

    @Test
    void aProgramThatFitsIsLoadedCompletely() {
        Pager pager = pager(4, PageReplacement.CLOCK);
        Pcb process = process(1);

        assertEquals(0, pager.load(process, 3, new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10}));

        assertEquals(List.of(0, 1, 2), process.pageTable().frames());
        assertEquals(1, pager.freeFrames());
    }

    @Test
    void codeThatGetsNoFrameGoesToTheSwapFileAndComesBackOnAPageFault() {
        PhysicalMemory memory = new PhysicalMemory(8); // 2 frames
        Pager pager = new Pager(memory, 4, PageReplacement.CLOCK, swapDirectory);
        Pcb process = process(1);

        assertEquals(1, pager.load(process, 3, new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10})); // page 2: bytes 8 and 9
        assertTrue(process.pageTable().isInSwap(2));

        access(pager, process, 2); // throws out page 0 (it was not used since loading)

        int frame = process.pageTable().frameOf(2);
        assertEquals(9, memory.readByte(frame * 4));
        assertEquals(10, memory.readByte(frame * 4 + 1));
        assertEquals(1, process.pageIns());
    }

    // --- throwing pages out ---

    @Test
    void aDirtyPageIsWrittenBeforeItLeavesACleanCopyIsNot() {
        PhysicalMemory memory = new PhysicalMemory(4); // 1 frame
        Pager pager = new Pager(memory, 4, PageReplacement.CLOCK, swapDirectory);
        Pcb process = process(1);
        PageTable table = process.pageTable();

        access(pager, process, 0);
        memory.writeByte(table.frameOf(0) * 4, 42);
        table.markDirty(0);

        access(pager, process, 1); // page 0 is dirty: written
        assertEquals(1, process.pageOuts());
        access(pager, process, 0); // page 1 has no swap copy: written. Page 0 comes back.
        assertEquals(2, process.pageOuts());
        assertEquals(42, memory.readByte(table.frameOf(0) * 4));
        access(pager, process, 1); // page 0 is clean and has a swap copy: not written again
        assertEquals(2, process.pageOuts());
        assertEquals(2, process.pageIns());
    }

    @Test
    void aVictimCanBelongToAnotherProcess() {
        Pager pager = pager(1, PageReplacement.CLOCK);
        Pcb first = process(1);
        Pcb second = process(2);
        access(pager, first, 0);

        access(pager, second, 0);

        assertEquals(PageTable.NOT_PRESENT, first.pageTable().frameOf(0));
        assertTrue(first.pageTable().isInSwap(0));
        assertEquals(1, first.pageOuts());
        assertNotEquals(PageTable.NOT_PRESENT, second.pageTable().frameOf(0));
    }

    @Test
    void pagesTheInstructionTouchedStayAndWithoutAnyOtherFrameItFails() {
        Pager pager = pager(1, PageReplacement.CLOCK);
        Pcb process = process(1);
        access(pager, process, 0);
        process.pageTable().recordTouched(0); // the instruction used page 0 and now needs page 1

        Fault fault = assertThrows(Fault.class, () -> pager.pageFault(process, 1));

        assertEquals("not enough memory to run this instruction (1 frames)", fault.getMessage());
        assertNotEquals(PageTable.NOT_PRESENT, process.pageTable().frameOf(0));
    }

    @Test
    void aMachineWithoutFramesCannotBringAnyPageIn() {
        Pager pager = pager(0, PageReplacement.CLOCK);

        assertThrows(Fault.class, () -> pager.pageFault(process(1), 0));
    }

    // --- giving memory back ---

    @Test
    void mapIfFreeGivesFramesToAllPagesOrToNone() {
        Pager pager = pager(3, PageReplacement.CLOCK);
        Pcb process = process(1);

        assertEquals(List.of(), pager.mapIfFree(process, List.of(5, 6, 7, 8)));
        assertEquals(List.of(0, 1, 2), pager.mapIfFree(process, List.of(5, 6, 7)));
        assertEquals(0, pager.freeFrames());
    }

    @Test
    void releasePageFreesTheFrameOrForgetsTheSwapCopy() {
        Pager pager = pager(1, PageReplacement.CLOCK);
        Pcb process = process(1);
        access(pager, process, 0);
        access(pager, process, 1); // page 0 goes to the swap file

        assertEquals(PageTable.NOT_PRESENT, pager.releasePage(process, 0));
        assertFalse(process.pageTable().isInSwap(0));
        assertEquals(0, pager.releasePage(process, 1));
        assertEquals(1, pager.freeFrames());
    }

    @Test
    void releaseFreesEveryFrameAndDeletesTheSwapFile() throws IOException {
        Pager pager = pager(1, PageReplacement.CLOCK);
        Pcb process = process(1);
        access(pager, process, 0);
        access(pager, process, 1); // the swap file exists now

        assertEquals(List.of(0), pager.release(process));

        assertEquals(1, pager.freeFrames());
        try (Stream<Path> files = Files.list(swapDirectory)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void clearZeroesABlockAlsoInAPageThatIsInTheSwapFile() {
        PhysicalMemory memory = new PhysicalMemory(4);
        Pager pager = new Pager(memory, 4, PageReplacement.CLOCK, swapDirectory);
        Pcb process = process(1);
        access(pager, process, 0);
        memory.write(0, new byte[]{7, 7, 7, 7});
        process.pageTable().markDirty(0);
        access(pager, process, 1); // page 0 with 7 7 7 7 goes to the swap file

        pager.clear(process, new MemoryBlock(1, 2)); // bytes 1 and 2 of page 0

        int frame = process.pageTable().frameOf(0);
        assertEquals(7, memory.readByte(frame * 4));
        assertEquals(0, memory.readByte(frame * 4 + 1));
        assertEquals(0, memory.readByte(frame * 4 + 2));
        assertEquals(7, memory.readByte(frame * 4 + 3));
    }
}
