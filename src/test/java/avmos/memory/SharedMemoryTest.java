package avmos.memory;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SharedMemoryTest {

    @Test
    void regionsAreNumbered1To10() {
        assertTrue(SharedMemory.isValid(1));
        assertTrue(SharedMemory.isValid(10));
        assertFalse(SharedMemory.isValid(0));
        assertFalse(SharedMemory.isValid(11));
    }

    @Test
    void everyRegionHasAFixedAddress16MiBApart() {
        assertEquals(1073741824, SharedMemory.address(1));
        assertEquals(1073741824 + 16777216, SharedMemory.address(2));
        assertEquals(new MemoryBlock(1073741824, 10000), SharedMemory.range(1));
    }

    @Test
    void inRegionChecksTheWholeRange() {
        int region = SharedMemory.address(3);

        assertTrue(SharedMemory.inRegion(region, 4));
        assertTrue(SharedMemory.inRegion(region + 9996, 4));
        assertFalse(SharedMemory.inRegion(region + 9997, 4));
        assertFalse(SharedMemory.inRegion(region - 1, 1));
        assertFalse(SharedMemory.inRegion(SharedMemory.address(10) + SharedMemory.STRIDE, 1)); // no region 11
    }

    @Test
    void aRegionNeedsAsManyPagesAsItsBytesFillAndTheyFollowEachOther() {
        assertEquals(2500, new SharedMemory(4).pagesPerRegion());
        SharedMemory big = new SharedMemory(4096);

        assertEquals(3, big.pagesPerRegion());
        assertEquals(0, big.frame(1, 0));
        assertEquals(5, big.frame(2, 2));
        assertEquals(10 * 3 * 4096, big.memory().size());
    }
}
