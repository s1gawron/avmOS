package avmos.memory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Maps the pages of one process to frames of physical memory. Page {@code p} covers the virtual
 * addresses {@code p * pageSize} to {@code (p + 1) * pageSize - 1}. A page can be not present:
 * it has no frame (yet), or it is in the swap file. The table grows when a page after its end is
 * mapped (the heap).
 *
 * <p>Like a real page table entry, every page also has a <b>referenced</b> bit (set on every
 * access, for the clock algorithm), a <b>dirty</b> bit (set on every write: a dirty page must be
 * written to the swap file before its frame is used for something else) and the OS's note that
 * the swap file has a copy of the page.
 */
public final class PageTable {

    public static final int NOT_PRESENT = -1;

    private int[] frames;
    private boolean[] referenced;
    private boolean[] dirty;
    private boolean[] inSwap;
    /** The pages the current instruction touched so far: they must stay in memory until it is done. */
    private final List<Integer> touched = new ArrayList<>();

    public PageTable(int pageCount) {
        if (pageCount < 0) {
            throw new IllegalArgumentException("page count must not be negative, got " + pageCount);
        }
        this.frames = new int[pageCount];
        Arrays.fill(frames, NOT_PRESENT);
        this.referenced = new boolean[pageCount];
        this.dirty = new boolean[pageCount];
        this.inSwap = new boolean[pageCount];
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
        grow(page);
        frames[page] = frame;
        referenced[page] = false;
        dirty[page] = false;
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
            referenced[page] = false;
            dirty[page] = false;
        }
        return frame;
    }

    public boolean isReferenced(int page) {
        return page >= 0 && page < frames.length && referenced[page];
    }

    public void markReferenced(int page) {
        grow(page);
        referenced[page] = true;
    }

    public void clearReferenced(int page) {
        if (page >= 0 && page < frames.length) {
            referenced[page] = false;
        }
    }

    public boolean isDirty(int page) {
        return page >= 0 && page < frames.length && dirty[page];
    }

    public void markDirty(int page) {
        grow(page);
        dirty[page] = true;
    }

    /** Does the swap file hold a copy of the page? */
    public boolean isInSwap(int page) {
        return page >= 0 && page < frames.length && inSwap[page];
    }

    public void setInSwap(int page, boolean value) {
        grow(page);
        inSwap[page] = value;
    }

    /** Remembers that the current instruction touched the page. */
    public void recordTouched(int page) {
        if (touched.isEmpty() || touched.getLast() != page) {
            touched.add(page);
        }
    }

    public List<Integer> touchedPages() {
        return List.copyOf(touched);
    }

    /** The instruction is done (or undone): its pages may leave memory again. */
    public void clearTouched() {
        touched.clear();
    }

    private void grow(int page) {
        if (page >= frames.length) {
            int oldLength = frames.length;
            frames = Arrays.copyOf(frames, page + 1);
            Arrays.fill(frames, oldLength, frames.length, NOT_PRESENT);
            referenced = Arrays.copyOf(referenced, page + 1);
            dirty = Arrays.copyOf(dirty, page + 1);
            inSwap = Arrays.copyOf(inSwap, page + 1);
        }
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
