package avmos.memory;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FrameAllocatorTest {

    private final FrameAllocator frames = new FrameAllocator(10);

    @Test
    void allFramesStartFree() {
        assertEquals(10, frames.frameCount());
        assertEquals(10, frames.freeFrames());
        assertEquals("0..10", frames.describeFree());
    }

    @Test
    void theLowestFreeFramesAreTakenFirst() {
        assertEquals(Optional.of(List.of(0, 1, 2)), frames.allocate(3));
        assertEquals(Optional.of(List.of(3, 4)), frames.allocate(2));
        assertEquals(5, frames.freeFrames());
    }

    @Test
    void allOrNothingIfTooFewFramesAreFree() {
        frames.allocate(8);

        assertEquals(Optional.empty(), frames.allocate(3));
        assertEquals(2, frames.freeFrames());
    }

    @Test
    void framesDoNotHaveToBeNeighborsSoThereIsNoExternalFragmentation() {
        frames.allocate(3); // 0..3
        frames.allocate(3); // 3..6
        frames.allocate(3); // 6..9
        frames.free(List.of(3, 4, 5));

        // 4 frames are free, in two places. Base/limit would need 4 in a row and fail. Paging does not care.
        assertEquals(Optional.of(List.of(3, 4, 5, 9)), frames.allocate(4));
        assertEquals(0, frames.freeFrames());
    }

    @Test
    void freedFramesCanBeUsedAgain() {
        List<Integer> taken = frames.allocate(10).orElseThrow();

        frames.free(taken);

        assertEquals(10, frames.freeFrames());
        assertEquals(Optional.of(List.of(0)), frames.allocate(1));
    }

    @Test
    void freeingAFrameThatIsNotInUseIsAnErrorAndFreesNothing() {
        frames.allocate(2); // 0 and 1

        assertThrows(IllegalArgumentException.class, () -> frames.free(List.of(1, 5)));
        assertEquals(8, frames.freeFrames()); // frame 1 is still in use
        assertThrows(IllegalArgumentException.class, () -> frames.free(List.of(10)));
        assertThrows(IllegalArgumentException.class, () -> frames.free(List.of(-1)));
    }

    @Test
    void countsMustNotBeNegative() {
        assertThrows(IllegalArgumentException.class, () -> frames.allocate(-1));
        assertThrows(IllegalArgumentException.class, () -> new FrameAllocator(-1));
        assertEquals(Optional.of(List.of()), frames.allocate(0));
    }

    @Test
    void describeShowsNeighborsAsHalfOpenRanges() {
        assertEquals("0..3, 7..8", FrameAllocator.describe(List.of(0, 1, 2, 7)));
        assertEquals("0..3, 7..8", FrameAllocator.describe(List.of(7, 2, 0, 1)));
        assertEquals("5..6", FrameAllocator.describe(List.of(5)));
        assertEquals("", FrameAllocator.describe(List.of()));
    }

    @Test
    void describeFreeShowsTheHoles() {
        frames.allocate(10);
        frames.free(List.of(2, 3, 8));

        assertEquals("2..4, 8..9", frames.describeFree());
    }
}
