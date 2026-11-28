package avmos.memory;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HeapTest {

    private final Heap heap = new Heap(8200);

    @Test
    void theHeapStartsAfterTheStackOnAWord() {
        assertEquals(8200, heap.start());
        assertEquals(8344, new Heap(8343).start());
    }

    @Test
    void blocksAreTakenFirstFitAndRoundedUpToWords() {
        assertEquals(Optional.of(new MemoryBlock(8200, 4)), heap.allocate(4));
        assertEquals(Optional.of(new MemoryBlock(8204, 36)), heap.allocate(33));
        assertEquals(Optional.of(new MemoryBlock(8240, 4)), heap.allocate(1));
    }

    @Test
    void aFreedBlockIsUsedAgainIfTheNextRequestFitsInIt() {
        heap.allocate(8);  // 8200..8208
        heap.allocate(8);  // 8208..8216
        heap.free(8200);

        assertEquals(Optional.of(new MemoryBlock(8216, 12)), heap.allocate(12)); // the hole of 8 is too small
        assertEquals(Optional.of(new MemoryBlock(8200, 8)), heap.allocate(8));   // this one fits
    }

    @Test
    void freedNeighborsJoinSoABiggerBlockFitsAgain() {
        heap.allocate(8);  // 8200..8208
        heap.allocate(8);  // 8208..8216
        heap.allocate(8);  // 8216..8224
        heap.free(8200);
        heap.free(8208);

        assertEquals(Optional.of(new MemoryBlock(8200, 16)), heap.allocate(16));
    }

    @Test
    void sizesOfZeroOrLessAndHugeSizesFail() {
        assertEquals(Optional.empty(), heap.allocate(0));
        assertEquals(Optional.empty(), heap.allocate(-4));
        assertEquals(Optional.empty(), heap.allocate(Integer.MAX_VALUE));
        assertEquals(List.of(), heap.blocks());
    }

    @Test
    void theHeapStopsAtItsEnd() {
        Heap small = new Heap(100, 120); // room for 20 bytes

        assertEquals(Optional.of(new MemoryBlock(100, 16)), small.allocate(16));
        assertEquals(Optional.empty(), small.allocate(8));
        assertEquals(Optional.of(new MemoryBlock(116, 4)), small.allocate(4));
    }

    @Test
    void onlyTheStartOfABlockCanBeFreedAndOnlyOnce() {
        heap.allocate(8);

        assertEquals(Optional.empty(), heap.free(8204)); // inside the block, not its start
        assertEquals(Optional.of(new MemoryBlock(8200, 8)), heap.free(8200));
        assertEquals(Optional.empty(), heap.free(8200)); // freed twice
        assertEquals(Optional.empty(), heap.free(0));
    }

    @Test
    void containsIsTrueOnlyInsideOneAllocatedBlock() {
        heap.allocate(8); // 8200..8208

        assertTrue(heap.contains(8200, 4));
        assertTrue(heap.contains(8204, 4));
        assertFalse(heap.contains(8206, 4)); // runs past the end of the block
        assertFalse(heap.contains(8196, 1)); // before the heap
        assertFalse(heap.contains(8208, 1));
    }

    @Test
    void overlapsFindsAnyBlockWithAByteInTheRange() {
        heap.allocate(8); // 8200..8208
        heap.allocate(8); // 8208..8216
        heap.free(8200);  // only 8208..8216 is left

        assertFalse(heap.overlaps(8200, 8208));
        assertTrue(heap.overlaps(8204, 8212));
        assertTrue(heap.overlaps(8215, 8300));
        assertFalse(heap.overlaps(8216, 8300));
        assertFalse(heap.overlaps(8210, 8210)); // an empty range
    }
}
