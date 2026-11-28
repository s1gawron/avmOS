package avmos.memory;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PagedAddressSpaceTest {

    // 64 bytes of RAM = 16 frames of 4 bytes. The process has 3 pages, in frames 5, 2 and 9:
    // not next to each other and not in order.
    private final PhysicalMemory physical = new PhysicalMemory(64);
    private final PageTable table = table(5, 2, 9);
    private final AddressSpace space = new PagedAddressSpace(physical, table, 4, 12);

    private static PageTable table(int... frames) {
        PageTable table = new PageTable(frames.length);
        for (int page = 0; page < frames.length; page++) {
            if (frames[page] >= 0) {
                table.map(page, frames[page]);
            }
        }
        return table;
    }

    @Test
    void anAddressIsAPageNumberAndAnOffset() {
        space.writeByte(0, 0x11);  // page 0, offset 0 -> frame 5 -> 20
        space.writeByte(5, 0x22);  // page 1, offset 1 -> frame 2 -> 9
        space.writeByte(11, 0x33); // page 2, offset 3 -> frame 9 -> 39

        assertEquals(0x11, physical.readByte(20));
        assertEquals(0x22, physical.readByte(9));
        assertEquals(0x33, physical.readByte(39));
        assertEquals(0x22, space.readByte(5));
    }

    @Test
    void anIntegerCanBeSplitOverTwoFramesThatAreFarApart() {
        space.writeInt(2, 0x04030201); // virtual 2..5: page 0 (frame 5) and page 1 (frame 2)

        assertEquals(0x01, physical.readByte(22));
        assertEquals(0x02, physical.readByte(23));
        assertEquals(0x03, physical.readByte(8));
        assertEquals(0x04, physical.readByte(9));
        assertEquals(0x04030201, space.readInt(2));
    }

    @Test
    void aPageThatIsNotPresentIsAPageFaultNotAnInvalidAccess() {
        PageTable holes = table(5, 2, PageTable.NOT_PRESENT);
        AddressSpace withHole = new PagedAddressSpace(physical, holes, 4, 12);

        assertThrows(PageFault.class, () -> withHole.readByte(8));
        assertThrows(PageFault.class, () -> withHole.writeByte(11, 1));
    }

    @Test
    void aWriteThatFaultsInItsLastByteChangesNothing() {
        PageTable holes = table(5, 2, PageTable.NOT_PRESENT);
        AddressSpace withHole = new PagedAddressSpace(physical, holes, 4, 12);
        physical.writeByte(10, 0x55); // virtual 6 (page 1, frame 2)

        assertThrows(PageFault.class, () -> withHole.writeInt(6, 0)); // bytes 6, 7 ok, 8 and 9 not present

        assertEquals(0x55, physical.readByte(10));
    }

    @Test
    void theSizeIsCheckedExactlyEvenInsideTheLastPage() {
        AddressSpace tenBytes = new PagedAddressSpace(physical, table, 4, 10); // the last page has 2 unused bytes

        tenBytes.writeByte(9, 1);
        assertThrows(MemoryFault.class, () -> tenBytes.readByte(10));
        assertThrows(MemoryFault.class, () -> tenBytes.readInt(8));
        assertEquals(10, tenBytes.size());
    }

    @Test
    void negativeAndHugeAddressesFault() {
        assertThrows(MemoryFault.class, () -> space.readByte(-1));
        assertThrows(MemoryFault.class, () -> space.readInt(Integer.MAX_VALUE - 2));
        assertThrows(MemoryFault.class, () -> space.writeInt(Integer.MIN_VALUE, 1));
    }

    @Test
    void theFaultNamesTheVirtualAddress() {
        MemoryFault fault = assertThrows(MemoryFault.class, () -> space.readInt(10));

        assertEquals("invalid memory access at address 10", fault.getMessage());
    }

    @Test
    void biggerPagesWorkTheSameWay() {
        PageTable big = table(3, 1); // pages of 16 bytes in frames 3 and 1
        AddressSpace space16 = new PagedAddressSpace(physical, big, 16, 32);

        space16.writeInt(14, 0x0a0b0c0d); // virtual 14..17: offset 14 of frame 3, offset 0 of frame 1

        assertEquals(0x0d, physical.readByte(3 * 16 + 14));
        assertEquals(0x0a, physical.readByte(16 + 1));
        assertEquals(0x0a0b0c0d, space16.readInt(14));
    }

    @Test
    void clearWorksAcrossPages() {
        for (int address = 0; address < 12; address++) {
            space.writeByte(address, 0xff);
        }

        space.clear(2, 6);

        assertEquals(0xff, space.readByte(1));
        assertEquals(0, space.readByte(2));
        assertEquals(0, space.readByte(7));
        assertEquals(0xff, space.readByte(8));
    }

    @Test
    void theSizeMustFitInThePages() {
        assertThrows(IllegalArgumentException.class, () -> new PagedAddressSpace(physical, table, 4, 13));
        assertThrows(IllegalArgumentException.class, () -> new PagedAddressSpace(physical, table, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new PagedAddressSpace(physical, table, 4, -1));
    }

    // --- the heap ---

    @Test
    void anAllocatedHeapBlockCanBeUsedButTheGapsAroundItCannot() {
        // 16 frames of 4 bytes. The base region is 8 bytes (pages 0, 1); the heap starts at 8.
        PageTable pages = table(5, 2, 9, 3);
        Heap heap = new Heap(8);
        heap.allocate(4); // 8..12, page 2
        AddressSpace withHeap = new PagedAddressSpace(physical, pages, 4, 8, heap, null);

        withHeap.writeInt(8, 0x01020304);
        assertEquals(0x01020304, withHeap.readInt(8));
        assertEquals(0x04, physical.readByte(9 * 4)); // page 2 is in frame 9

        assertThrows(MemoryFault.class, () -> withHeap.readByte(12)); // page 3 is mapped, but no block is there
        assertThrows(MemoryFault.class, () -> withHeap.readInt(10)); // half in the block, half not
    }

    @Test
    void aFreedBlockCannotBeUsedEvenIfItsPageIsStillMapped() {
        PageTable pages = table(5, 2, 9);
        Heap heap = new Heap(8);
        int block = heap.allocate(4).orElseThrow().start();
        AddressSpace withHeap = new PagedAddressSpace(physical, pages, 4, 8, heap, null);

        heap.free(block);

        MemoryFault fault = assertThrows(MemoryFault.class, () -> withHeap.readInt(block));
        assertEquals("invalid memory access at address 8", fault.getMessage());
    }

    // --- the bits of the page table entry ---

    @Test
    void everyAccessSetsTheReferencedBitAndEveryWriteTheDirtyBit() {
        space.readInt(0);   // page 0
        space.writeByte(5, 1); // page 1

        assertTrue(table.isReferenced(0));
        assertFalse(table.isDirty(0));
        assertTrue(table.isReferenced(1));
        assertTrue(table.isDirty(1));
        assertFalse(table.isReferenced(2));
    }

    @Test
    void thePagesAnInstructionTouchesAreRemembered() {
        space.readInt(2);       // pages 0 and 1
        space.writeByte(9, 1);  // page 2

        assertEquals(List.of(0, 1, 2), table.touchedPages());
        table.clearTouched();
        assertEquals(List.of(), table.touchedPages());
    }

    @Test
    void aPageFaultSaysWhichPageIsMissing() {
        PageTable holes = table(5, PageTable.NOT_PRESENT, 9);
        AddressSpace withHole = new PagedAddressSpace(physical, holes, 4, 12);

        PageFault fault = assertThrows(PageFault.class, () -> withHole.readInt(2)); // bytes 2, 3 ok, 4 is in page 1

        assertEquals(1, fault.page());
        assertFalse(holes.isReferenced(0)); // the access did not happen, so nothing is marked
    }

    // --- shared regions ---

    /** A process with an 8-byte base region (pages 0 and 1) that maps shared region 1. */
    private static AddressSpace withRegion1(PhysicalMemory physical, SharedMemory shared) {
        PageTable pages = table(5, 2);
        int firstPage = SharedMemory.address(1) / 4;
        for (int index = 0; index < shared.pagesPerRegion(); index++) {
            pages.mapShared(firstPage + index, shared.frame(1, index));
        }
        return new PagedAddressSpace(physical, pages, 4, 8, null, shared);
    }

    @Test
    void twoProcessesThatMapTheSameRegionSeeTheSameBytes() {
        SharedMemory shared = new SharedMemory(4);
        AddressSpace first = withRegion1(new PhysicalMemory(64), shared);
        AddressSpace second = withRegion1(new PhysicalMemory(64), shared);
        int region = SharedMemory.address(1);

        first.writeInt(region + 100, 99);

        assertEquals(99, second.readInt(region + 100));
        assertEquals(99, shared.memory().readInt(100)); // region 1 starts at frame 0 of the shared memory
    }

    @Test
    void aRegionIsExactly10000BytesEvenIfItsLastPageIsBigger() {
        SharedMemory shared = new SharedMemory(4096); // 3 pages = 12288 bytes for 10000
        PageTable pages = new PageTable(0);
        int firstPage = SharedMemory.address(1) / 4096;
        for (int index = 0; index < 3; index++) {
            pages.mapShared(firstPage + index, shared.frame(1, index));
        }
        AddressSpace space = new PagedAddressSpace(new PhysicalMemory(4096), pages, 4096, 0, null, shared);
        int region = SharedMemory.address(1);

        space.writeInt(region + 9996, 1);
        assertThrows(MemoryFault.class, () -> space.readInt(region + 9997));
        assertThrows(MemoryFault.class, () -> space.readByte(region + 10000));
    }

    @Test
    void aRegionThatIsNotMappedCannotBeUsed() {
        SharedMemory shared = new SharedMemory(4);
        AddressSpace space = withRegion1(new PhysicalMemory(64), shared);

        assertThrows(MemoryFault.class, () -> space.readByte(SharedMemory.address(2)));
    }
}
