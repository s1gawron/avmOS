package avmos.kernel;

import avmos.Fault;
import avmos.memory.FrameAllocator;
import avmos.memory.MemoryBlock;
import avmos.memory.PageReplacement;
import avmos.memory.PageTable;
import avmos.memory.PhysicalMemory;
import avmos.memory.SwapFile;
import avmos.process.Pcb;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Virtual memory: decides which pages of which processes are in the frames of physical memory,
 * and keeps the others in a swap file per process.
 *
 * <p>When a process touches a page that is not in memory (a page fault), the pager finds a frame:
 * a free one, or the frame of a victim page of any process (global replacement), chosen first-in
 * first-out or by the clock algorithm. A victim page is written to its swap file only if it is
 * dirty or the swap file has no copy yet. The missing page is then read from the swap file, or
 * filled with zeros if it was never stored.
 *
 * <p>The pages the current instruction has touched are pinned: they cannot be thrown out while
 * the instruction is retried, or an instruction that needs several pages could throw out its own
 * pages forever.
 */
final class Pager {

    /**
     * What a page fault did (for --trace).
     *
     * @param victim     the process whose page left memory, or {@code null} if a free frame was used
     * @param written    the victim page was written to the swap file
     * @param fromSwap   the page was read from the swap file (otherwise it was filled with zeros)
     */
    record PageIn(int page, int frame, Pcb victim, int victimPage, boolean written, boolean fromSwap) {
    }

    private record Eviction(Pcb owner, int page, boolean written) {
    }

    private final PhysicalMemory memory;
    private final int pageSize;
    private final PageReplacement replacement;
    private final Path swapDirectory;
    private final FrameAllocator frames;
    private final Pcb[] owner;      // the process whose page is in each frame
    private final int[] ownerPage;  // and which of its pages
    private final Deque<Integer> loadOrder = new ArrayDeque<>(); // FIFO: oldest frame first
    private final Set<Integer> pinned = new HashSet<>();
    private final Map<Pcb, SwapFile> swapFiles = new HashMap<>();
    private int hand; // clock: the next frame to look at

    Pager(PhysicalMemory memory, int pageSize, PageReplacement replacement, Path swapDirectory) {
        this.memory = memory;
        this.pageSize = pageSize;
        this.replacement = replacement;
        this.swapDirectory = swapDirectory;
        int frameCount = memory.size() / pageSize; // a partial last frame is not used
        this.frames = new FrameAllocator(frameCount);
        this.owner = new Pcb[frameCount];
        this.ownerPage = new int[frameCount];
    }

    int frameCount() {
        return frames.frameCount();
    }

    int freeFrames() {
        return frames.freeFrames();
    }

    String describeFree() {
        return frames.describeFree();
    }

    /**
     * The loader: gives the first pages of the process frames while free frames last and copies
     * the code into them. Code pages that get no frame go straight to the swap file. Data and
     * stack pages without a frame need nothing: they are zeros until they are first touched.
     *
     * @return the number of pages that are not in memory
     */
    int load(Pcb process, int pages, byte[] code) {
        PageTable table = process.pageTable();
        int missing = 0;
        for (int page = 0; page < pages; page++) {
            byte[] content = pageOf(code, page);
            Optional<List<Integer>> frame = frames.allocate(1);
            if (frame.isPresent()) {
                place(process, page, frame.get().getFirst());
                writeFrame(frame.get().getFirst(), content);
            } else {
                missing++;
                if (content != null) {
                    swap(process).write(page, content);
                    table.setInSwap(page, true);
                }
            }
        }
        return missing;
    }

    /**
     * Gives free frames to all of the pages, or to none of them (Alloc: new heap pages go into
     * memory at once if there is room, otherwise they come on demand).
     *
     * @return the new frames, or an empty list if there were not enough
     */
    List<Integer> mapIfFree(Pcb process, List<Integer> pages) {
        Optional<List<Integer>> taken = frames.allocate(pages.size());
        if (taken.isEmpty()) {
            return List.of();
        }
        for (int i = 0; i < pages.size(); i++) {
            place(process, pages.get(i), taken.get().get(i));
            memory.clear(taken.get().get(i) * pageSize, pageSize);
        }
        return taken.get();
    }

    /**
     * Services a page fault: the pages the instruction already touched are pinned, the page gets
     * a frame (free, or taken from a victim) and its content (from the swap file, or zeros).
     *
     * @return what was done
     * @throws Fault if every frame is pinned: the memory is too small for this instruction
     */
    PageIn pageFault(Pcb process, int page) {
        PageTable table = process.pageTable();
        for (int touched : table.touchedPages()) {
            int frame = table.frameOf(touched);
            if (frame != PageTable.NOT_PRESENT) {
                pinned.add(frame);
            }
        }
        return bringIn(process, page);
    }

    /** For the kernel's own work on a process page (clearing a heap block): the page is in memory afterwards. */
    void ensureResident(Pcb process, int page) {
        if (process.pageTable().frameOf(page) == PageTable.NOT_PRESENT) {
            process.countPageFault();
            bringIn(process, page);
        }
    }

    /** The instruction is done: its pages may be thrown out again. */
    void unpinAll() {
        pinned.clear();
    }

    /**
     * Sets the bytes of the block to zero, page by page. Pages that hold nothing yet (not in
     * memory, not in the swap file) are zeros already.
     */
    void clear(Pcb process, MemoryBlock block) {
        PageTable table = process.pageTable();
        for (int page = block.start() / pageSize; page <= (block.end() - 1) / pageSize; page++) {
            if (table.frameOf(page) == PageTable.NOT_PRESENT && !table.isInSwap(page)) {
                continue;
            }
            ensureResident(process, page);
            int from = Math.max(block.start(), page * pageSize);
            int to = Math.min(block.end(), (page + 1) * pageSize);
            memory.clear(table.frameOf(page) * pageSize + from % pageSize, to - from);
            table.markDirty(page);
            pinned.remove(table.frameOf(page)); // one page at a time: a big block needs only one frame
        }
    }

    /**
     * The page is not used any more (a freed heap block): its frame becomes free and its swap
     * copy is forgotten.
     *
     * @return the frame it had, or {@link PageTable#NOT_PRESENT}
     */
    int releasePage(Pcb process, int page) {
        PageTable table = process.pageTable();
        table.setInSwap(page, false);
        int frame = table.unmap(page);
        if (frame != PageTable.NOT_PRESENT) {
            forgetFrame(frame);
            frames.free(List.of(frame));
        }
        return frame;
    }

    /**
     * The process ended: all its frames become free and its swap file is deleted.
     *
     * @return the frames it had
     */
    List<Integer> release(Pcb process) {
        List<Integer> released = process.pageTable().frames();
        for (int frame : released) {
            forgetFrame(frame);
        }
        frames.free(released);
        SwapFile swap = swapFiles.remove(process);
        if (swap != null) {
            swap.delete();
        }
        return released;
    }

    private PageIn bringIn(Pcb process, int page) {
        // a free frame, or the frame of a victim page that is thrown out of memory
        Eviction eviction = null;
        int frame;
        Optional<List<Integer>> free = frames.allocate(1);
        if (free.isPresent()) {
            frame = free.get().getFirst();
        } else {
            frame = replacement == PageReplacement.FIFO ? oldestFrame() : clockFrame();
            if (frame < 0) {
                throw new Fault("not enough memory to run this instruction (" + frames.frameCount() + " frames)");
            }
            eviction = evict(frame);
        }

        PageTable table = process.pageTable();
        place(process, page, frame);
        boolean fromSwap = table.isInSwap(page);
        if (fromSwap) {
            writeFrame(frame, swap(process).read(page));
            process.countPageIn();
        } else {
            memory.clear(frame * pageSize, pageSize);
        }
        table.markReferenced(page); // it is brought in because it is being used
        pinned.add(frame);
        return eviction == null
                ? new PageIn(page, frame, null, -1, false, fromSwap)
                : new PageIn(page, frame, eviction.owner(), eviction.page(), eviction.written(), fromSwap);
    }

    /** FIFO: the frame whose page came into memory first, and is not pinned. */
    private int oldestFrame() {
        for (int frame : loadOrder) {
            if (!pinned.contains(frame)) {
                return frame;
            }
        }
        return -1;
    }

    /**
     * Clock: look at the frames in a circle. A page that was used since the last look gets a
     * second chance (its referenced bit is cleared). The first page that was not used is the
     * victim. Two rounds are always enough: after the first, no page is referenced any more.
     */
    private int clockFrame() {
        if (owner.length == 0) {
            return -1;
        }
        for (int step = 0; step < 2 * owner.length + 1; step++) {
            int frame = hand;
            hand = (hand + 1) % owner.length;
            if (owner[frame] == null || pinned.contains(frame)) {
                continue;
            }
            PageTable table = owner[frame].pageTable();
            if (table.isReferenced(ownerPage[frame])) {
                table.clearReferenced(ownerPage[frame]);
                continue;
            }
            return frame;
        }
        return -1;
    }

    /** The victim page leaves memory. Only a dirty page, or one without a swap copy, is written. */
    private Eviction evict(int frame) {
        Pcb victim = owner[frame];
        int page = ownerPage[frame];
        PageTable table = victim.pageTable();
        boolean written = table.isDirty(page) || !table.isInSwap(page);
        if (written) {
            byte[] content = new byte[pageSize];
            for (int i = 0; i < pageSize; i++) {
                content[i] = (byte) memory.readByte(frame * pageSize + i);
            }
            swap(victim).write(page, content);
            table.setInSwap(page, true);
            victim.countPageOut();
        }
        table.unmap(page);
        forgetFrame(frame);
        return new Eviction(victim, page, written);
    }

    private void place(Pcb process, int page, int frame) {
        process.pageTable().map(page, frame);
        owner[frame] = process;
        ownerPage[frame] = page;
        loadOrder.addLast(frame);
    }

    private void forgetFrame(int frame) {
        owner[frame] = null;
        loadOrder.remove(frame);
        pinned.remove(frame);
    }

    private void writeFrame(int frame, byte[] content) {
        memory.clear(frame * pageSize, pageSize);
        if (content != null) {
            memory.write(frame * pageSize, content);
        }
    }

    /** The part of the code in this page, or {@code null} if the page holds no code. */
    private byte[] pageOf(byte[] code, int page) {
        int from = page * pageSize;
        if (from >= code.length) {
            return null;
        }
        byte[] content = new byte[pageSize];
        System.arraycopy(code, from, content, 0, Math.min(pageSize, code.length - from));
        return content;
    }

    private SwapFile swap(Pcb process) {
        return swapFiles.computeIfAbsent(process,
                p -> new SwapFile(swapDirectory, "avmos-p" + p.pid() + "-", pageSize));
    }
}
