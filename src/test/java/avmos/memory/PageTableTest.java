package avmos.memory;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PageTableTest {

    @Test
    void aNewTableHasNoPagePresent() {
        PageTable table = new PageTable(3);

        assertEquals(3, table.pageCount());
        for (int page = 0; page < 3; page++) {
            assertEquals(PageTable.NOT_PRESENT, table.frameOf(page));
        }
        assertEquals(List.of(), table.frames());
    }

    @Test
    void mapPutsAPageIntoAFrame() {
        PageTable table = new PageTable(3);

        table.map(1, 42);

        assertEquals(42, table.frameOf(1));
        assertEquals(PageTable.NOT_PRESENT, table.frameOf(0));
    }

    @Test
    void framesAreListedInPageOrder() {
        PageTable table = new PageTable(4);
        table.map(0, 9);
        table.map(1, 2);
        table.map(3, 5);

        assertEquals(List.of(9, 2, 5), table.frames());
    }

    @Test
    void aPageOutsideTheTableIsNotPresent() {
        PageTable table = new PageTable(2);

        assertEquals(PageTable.NOT_PRESENT, table.frameOf(2));
        assertEquals(PageTable.NOT_PRESENT, table.frameOf(-1));
    }

    @Test
    void theTableGrowsWhenAPageAfterItsEndIsMapped() {
        PageTable table = new PageTable(2);

        table.map(5, 7);

        assertEquals(6, table.pageCount());
        assertEquals(7, table.frameOf(5));
        assertEquals(PageTable.NOT_PRESENT, table.frameOf(3)); // the pages in between are not present
    }

    @Test
    void unmapTakesAPageOutAndReturnsItsFrame() {
        PageTable table = new PageTable(3);
        table.map(1, 9);

        assertEquals(9, table.unmap(1));
        assertEquals(PageTable.NOT_PRESENT, table.frameOf(1));
        assertEquals(PageTable.NOT_PRESENT, table.unmap(1));
        assertEquals(PageTable.NOT_PRESENT, table.unmap(50));
    }

    @Test
    void everyPageHasAReferencedADirtyAndASwapBit() {
        PageTable table = new PageTable(2);
        table.map(0, 3);

        table.markReferenced(0);
        table.markDirty(0);
        table.setInSwap(1, true);

        assertTrue(table.isReferenced(0));
        assertTrue(table.isDirty(0));
        assertTrue(table.isInSwap(1));
        table.clearReferenced(0);
        assertFalse(table.isReferenced(0));
    }

    @Test
    void unmapClearsTheReferencedAndDirtyBitsButKeepsTheSwapCopy() {
        PageTable table = new PageTable(1);
        table.map(0, 3);
        table.markReferenced(0);
        table.markDirty(0);
        table.setInSwap(0, true);

        table.unmap(0);

        assertFalse(table.isReferenced(0));
        assertFalse(table.isDirty(0));
        assertTrue(table.isInSwap(0));
    }

    @Test
    void theBitsGrowWithTheTable() {
        PageTable table = new PageTable(0);

        table.setInSwap(10, true);

        assertTrue(table.isInSwap(10));
        assertFalse(table.isDirty(9));
        assertFalse(table.isReferenced(50));
    }

    @Test
    void onlyTheUsedPartsOfTheAddressSpaceGetASecondLevelTable() {
        PageTable table = new PageTable(3);
        assertEquals(0, table.secondLevelTables());

        table.map(0, 1);
        table.map(1023, 2);   // the same second-level table
        table.map(1 << 28, 3); // a page near 1 GiB with pages of 4 bytes: one more table, not millions of entries

        assertEquals(2, table.secondLevelTables());
        assertEquals(3, table.frameOf(1 << 28));
        assertEquals((1 << 28) + 1, table.pageCount());
    }

    @Test
    void sharedPagesAreMarkedAndNotListedWithTheFramesOfTheProcess() {
        PageTable table = new PageTable(2);
        table.map(0, 4);
        table.mapShared(1, 0); // frame 0 of the shared memory, not of the process memory

        assertTrue(table.isShared(1));
        assertFalse(table.isShared(0));
        assertEquals(List.of(4), table.frames());

        table.unmap(1);
        assertFalse(table.isShared(1));
    }

    @Test
    void negativePagesFramesAndSizesAreErrors() {
        PageTable table = new PageTable(2);

        assertThrows(IllegalArgumentException.class, () -> table.map(-1, 0));
        assertThrows(IllegalArgumentException.class, () -> table.map(0, -1));
        assertThrows(IllegalArgumentException.class, () -> new PageTable(-1));
    }
}
