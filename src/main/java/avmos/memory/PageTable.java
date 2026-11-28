package avmos.memory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Maps the pages of one process to frames of physical memory. Page {@code p} covers the virtual
 * addresses {@code p * pageSize} to {@code (p + 1) * pageSize - 1}. A page can be not present:
 * it has no frame (yet). The table grows when a page after its end is mapped (the heap).
 */
public final class PageTable {

    public static final int NOT_PRESENT = -1;

    private int[] frames;

    public PageTable(int pageCount) {
        if (pageCount < 0) {
            throw new IllegalArgumentException("page count must not be negative, got " + pageCount);
        }
        this.frames = new int[pageCount];
        Arrays.fill(frames, NOT_PRESENT);
    }

    public int pageCount() {
        return frames.length;
    }

    /** The frame that holds the page, or {@link #NOT_PRESENT} (also for a page outside the table). */
    public int frameOf(int page) {
        return page >= 0 && page < frames.length ? frames[page] : NOT_PRESENT;
    }

    public void map(int page, int frame) {
        if (page < 0) {
            throw new IllegalArgumentException("page must not be negative, got " + page);
        }
        if (frame < 0) {
            throw new IllegalArgumentException("frame must not be negative, got " + frame);
        }
        if (page >= frames.length) {
            int oldLength = frames.length;
            frames = Arrays.copyOf(frames, page + 1);
            Arrays.fill(frames, oldLength, frames.length, NOT_PRESENT);
        }
        frames[page] = frame;
    }

    /**
     * Takes the page out of the table.
     *
     * @return the frame the page had, or {@link #NOT_PRESENT} if it had none
     */
    public int unmap(int page) {
        int frame = frameOf(page);
        if (frame != NOT_PRESENT) {
            frames[page] = NOT_PRESENT;
        }
        return frame;
    }

    /** The frames that hold pages, in page order. */
    public List<Integer> frames() {
        List<Integer> present = new ArrayList<>();
        for (int frame : frames) {
            if (frame != NOT_PRESENT) {
                present.add(frame);
            }
        }
        return present;
    }
}
