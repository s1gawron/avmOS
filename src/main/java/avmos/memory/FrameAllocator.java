package avmos.memory;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Keeps track of which frames of physical memory are free. Every frame has the same size, so any
 * free frame fits any page: there is no external fragmentation, only unused bytes in the last
 * page of a process (internal fragmentation).
 */
public final class FrameAllocator {

    private final int frameCount;
    private final BitSet used;

    public FrameAllocator(int frameCount) {
        if (frameCount < 0) {
            throw new IllegalArgumentException("frame count must not be negative, got " + frameCount);
        }
        this.frameCount = frameCount;
        this.used = new BitSet(frameCount);
    }

    public int frameCount() {
        return frameCount;
    }

    public int freeFrames() {
        return frameCount - used.cardinality();
    }

    /**
     * Takes {@code count} free frames, the lowest numbers first. They do not have to be next to
     * each other.
     *
     * @return the frames, or empty if fewer than {@code count} are free (then nothing is taken)
     */
    public Optional<List<Integer>> allocate(int count) {
        if (count < 0) {
            throw new IllegalArgumentException("count must not be negative, got " + count);
        }
        if (count > freeFrames()) {
            return Optional.empty();
        }
        List<Integer> frames = new ArrayList<>(count);
        int frame = used.nextClearBit(0);
        while (frames.size() < count) {
            used.set(frame);
            frames.add(frame);
            frame = used.nextClearBit(frame + 1);
        }
        return Optional.of(frames);
    }

    /** Gives frames back. Freeing a frame that is not in use is an error, and then nothing is freed. */
    public void free(List<Integer> frames) {
        for (int frame : frames) {
            if (frame < 0 || frame >= frameCount || !used.get(frame)) {
                throw new IllegalArgumentException("frame " + frame + " is not in use");
            }
        }
        for (int frame : frames) {
            used.clear(frame);
        }
    }

    /** The free frames as ranges, for example {@code 0..2071, 4137..16384}. */
    public String describeFree() {
        List<Integer> free = new ArrayList<>();
        for (int frame = used.nextClearBit(0); frame < frameCount; frame = used.nextClearBit(frame + 1)) {
            free.add(frame);
        }
        return describe(free);
    }

    /**
     * Frame numbers as half-open ranges of neighbors: {@code [0, 1, 2, 7]} is {@code 0..3, 7..8}.
     * The order does not matter.
     */
    public static String describe(List<Integer> frames) {
        List<MemoryBlock> runs = new ArrayList<>();
        int start = -1;
        int previous = -1;
        for (int frame : new TreeSet<>(frames)) {
            if (frame != previous + 1 || start < 0) {
                if (start >= 0) {
                    runs.add(new MemoryBlock(start, previous + 1 - start));
                }
                start = frame;
            }
            previous = frame;
        }
        if (start >= 0) {
            runs.add(new MemoryBlock(start, previous + 1 - start));
        }
        return runs.stream().map(MemoryBlock::toString).collect(Collectors.joining(", "));
    }
}
