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
    void aPageOutsideTheTableIsNotPresentAndCannotBeMapped() {
        PageTable table = new PageTable(2);

        assertEquals(PageTable.NOT_PRESENT, table.frameOf(2));
        assertEquals(PageTable.NOT_PRESENT, table.frameOf(-1));
        assertThrows(IllegalArgumentException.class, () -> table.map(2, 0));
        assertThrows(IllegalArgumentException.class, () -> table.map(-1, 0));
        assertThrows(IllegalArgumentException.class, () -> table.map(0, -1));
        assertThrows(IllegalArgumentException.class, () -> new PageTable(-1));
    }
}
