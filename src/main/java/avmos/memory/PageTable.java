package avmos.memory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Maps the pages of one process to frames of physical memory. Page {@code p} covers the virtual
 * addresses {@code p * pageSize} to {@code (p + 1) * pageSize - 1}. A page can be not present:
 * it has no frame (yet), or it is in the swap file.
 *
 * <p>The table has two levels, like on a 32-bit x86: a directory of second-level tables of
 * {@value #ENTRIES_PER_TABLE} pages each. A second-level table exists only for a part of the
 * address space that is used. A process uses a few pages at the bottom (code, data, stack, heap)
 * and maybe a shared region at 1 GiB; one big table for everything in between would be huge.
 *
 * <p>Like a real page table entry, every page also has a <b>referenced</b> bit (set on every
 * access, for the clock algorithm), a <b>dirty</b> bit (set on every write: a dirty page must be
 * written to the swap file before its frame is used for something else), the OS's note that the
 * swap file has a copy of the page, and a <b>shared</b> mark: its frame is in the shared memory,
 * not in the process memory.
 */
public final class PageTable {

    public static final int NOT_PRESENT = -1;
    public static final int ENTRIES_PER_TABLE = 1024;

    private static final class SecondLevel {
        private final int[] frames = new int[ENTRIES_PER_TABLE];
        private final boolean[] referenced = new boolean[ENTRIES_PER_TABLE];
        private final boolean[] dirty = new boolean[ENTRIES_PER_TABLE];
        private final boolean[] inSwap = new boolean[ENTRIES_PER_TABLE];
        private final boolean[] shared = new boolean[ENTRIES_PER_TABLE];

        private SecondLevel() {
            Arrays.fill(frames, NOT_PRESENT);
        }
    }

    private final Map<Integer, SecondLevel> directory = new TreeMap<>();
    private int pageCount;
    /** The pages the current instruction touched so far: they must stay in memory until it is done. */
    private final List<Integer> touched = new ArrayList<>();

    /** @param pageCount the pages the process has at the start; the table grows when more are mapped */
    public PageTable(int pageCount) {
        if (pageCount < 0) {
            throw new IllegalArgumentException("page count must not be negative, got " + pageCount);
        }
        this.pageCount = pageCount;
    }

    /** One more than the highest page the table knows. */
    public int pageCount() {
        return pageCount;
    }

    /** How many second-level tables exist: only the used parts of the address space have one. */
    public int secondLevelTables() {
        return directory.size();
    }

    /** The frame that holds the page, or {@link #NOT_PRESENT}. */
    public int frameOf(int page) {
        SecondLevel table = find(page);
        return table == null ? NOT_PRESENT : table.frames[page % ENTRIES_PER_TABLE];
    }

    public void map(int page, int frame) {
        set(page, frame, false);
    }

    /** Maps a page of a shared region: the frame is in the shared memory. */
    public void mapShared(int page, int frame) {
        set(page, frame, true);
    }

    public boolean isShared(int page) {
        SecondLevel table = find(page);
        return table != null && table.shared[page % ENTRIES_PER_TABLE];
    }

    /**
     * Takes the page out of the table.
     *
     * @return the frame the page had, or {@link #NOT_PRESENT} if it had none
     */
    public int unmap(int page) {
        SecondLevel table = find(page);
        if (table == null || table.frames[page % ENTRIES_PER_TABLE] == NOT_PRESENT) {
            return NOT_PRESENT;
        }
        int entry = page % ENTRIES_PER_TABLE;
        int frame = table.frames[entry];
        table.frames[entry] = NOT_PRESENT;
        table.referenced[entry] = false;
        table.dirty[entry] = false;
        table.shared[entry] = false;
        return frame;
    }

    public boolean isReferenced(int page) {
        SecondLevel table = find(page);
        return table != null && table.referenced[page % ENTRIES_PER_TABLE];
    }

    public void markReferenced(int page) {
        create(page).referenced[page % ENTRIES_PER_TABLE] = true;
    }

    public void clearReferenced(int page) {
        SecondLevel table = find(page);
        if (table != null) {
            table.referenced[page % ENTRIES_PER_TABLE] = false;
        }
    }

    public boolean isDirty(int page) {
        SecondLevel table = find(page);
        return table != null && table.dirty[page % ENTRIES_PER_TABLE];
    }

    public void markDirty(int page) {
        create(page).dirty[page % ENTRIES_PER_TABLE] = true;
    }

    /** Does the swap file hold a copy of the page? */
    public boolean isInSwap(int page) {
        SecondLevel table = find(page);
        return table != null && table.inSwap[page % ENTRIES_PER_TABLE];
    }

    public void setInSwap(int page, boolean value) {
        create(page).inSwap[page % ENTRIES_PER_TABLE] = value;
    }

    /** The frames of the process memory that hold pages, in page order. Shared frames are not included. */
    public List<Integer> frames() {
        List<Integer> present = new ArrayList<>();
        for (SecondLevel table : directory.values()) {
            for (int entry = 0; entry < ENTRIES_PER_TABLE; entry++) {
                if (table.frames[entry] != NOT_PRESENT && !table.shared[entry]) {
                    present.add(table.frames[entry]);
                }
            }
        }
        return present;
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

    private void set(int page, int frame, boolean shared) {
        if (page < 0) {
            throw new IllegalArgumentException("page must not be negative, got " + page);
        }
        if (frame < 0) {
            throw new IllegalArgumentException("frame must not be negative, got " + frame);
        }
        SecondLevel table = create(page);
        int entry = page % ENTRIES_PER_TABLE;
        table.frames[entry] = frame;
        table.referenced[entry] = false;
        table.dirty[entry] = false;
        table.shared[entry] = shared;
    }

    private SecondLevel find(int page) {
        return page < 0 ? null : directory.get(page / ENTRIES_PER_TABLE);
    }

    private SecondLevel create(int page) {
        if (page < 0) {
            throw new IllegalArgumentException("page must not be negative, got " + page);
        }
        pageCount = Math.max(pageCount, page + 1);
        return directory.computeIfAbsent(page / ENTRIES_PER_TABLE, index -> new SecondLevel());
    }
}
