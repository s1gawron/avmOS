package avmos.memory;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
    void negativePagesFramesAndSizesAreErrors() {
        PageTable table = new PageTable(2);

        assertThrows(IllegalArgumentException.class, () -> table.map(-1, 0));
        assertThrows(IllegalArgumentException.class, () -> table.map(0, -1));
        assertThrows(IllegalArgumentException.class, () -> new PageTable(-1));
    }
}
