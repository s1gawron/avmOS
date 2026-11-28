package avmos.memory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;

/**
 * The heap of one process: the part of its virtual address space that it gets with Alloc and
 * gives back with FreeMemory. It starts right after the stack. The free virtual space is a
 * {@link FreeList} (first-fit, freed blocks join their free neighbors). This class only manages
 * virtual addresses: the kernel puts frames under the pages that a block uses.
 */
public final class Heap {

    /** Blocks are rounded up to whole 4-byte words, so every block starts on a word. */
    public static final int ALIGNMENT = 4;

    private final int start;
    private final FreeList free;
    private final TreeMap<Integer, Integer> blocks = new TreeMap<>(); // start -> size

    /** @param after the first address after the stack: the heap starts there, rounded up to a word */
    public Heap(int after) {
        this(after, Integer.MAX_VALUE);
    }

    /** @param end the first address the heap may not use (the shared regions start there) */
    public Heap(int after, int end) {
        this.start = (int) align(after);
        this.free = new FreeList(start, end - start);
    }

    public int start() {
        return start;
    }

    /**
     * Takes a block of at least {@code size} bytes (rounded up to a word).
     *
     * @return the block, or empty if the size is 0 or less or there is no room
     */
    public Optional<MemoryBlock> allocate(int size) {
        if (size <= 0) {
            return Optional.empty();
        }
        long rounded = align(size);
        if (rounded > Integer.MAX_VALUE) {
            return Optional.empty();
        }
        OptionalInt address = free.allocate((int) rounded);
        if (address.isEmpty()) {
            return Optional.empty();
        }
        blocks.put(address.getAsInt(), (int) rounded);
        return Optional.of(new MemoryBlock(address.getAsInt(), (int) rounded));
    }

    /**
     * Gives a block back.
     *
     * @return the freed block, or empty if {@code address} is not the start of a block
     */
    public Optional<MemoryBlock> free(int address) {
        Integer size = blocks.remove(address);
        if (size == null) {
            return Optional.empty();
        }
        free.free(address, size);
        return Optional.of(new MemoryBlock(address, size));
    }

    /** Is the whole range {@code [address, address + length)} inside one allocated block? */
    public boolean contains(int address, int length) {
        Map.Entry<Integer, Integer> block = blocks.floorEntry(address);
        return block != null && (long) address + length <= (long) block.getKey() + block.getValue();
    }

    /** Does any allocated block have a byte in {@code [from, to)}? */
    public boolean overlaps(long from, long to) {
        if (to <= from) {
            return false;
        }
        // blocks do not overlap each other, so the last block that starts before `to` reaches furthest
        Map.Entry<Integer, Integer> block = blocks.floorEntry((int) Math.min(to - 1, Integer.MAX_VALUE));
        return block != null && (long) block.getKey() + block.getValue() > from;
    }

    /** The allocated blocks, lowest address first. */
    public List<MemoryBlock> blocks() {
        List<MemoryBlock> list = new ArrayList<>();
        blocks.forEach((address, size) -> list.add(new MemoryBlock(address, size)));
        return list;
    }

    private static long align(long value) {
        return (value + ALIGNMENT - 1) / ALIGNMENT * ALIGNMENT;
    }
}
