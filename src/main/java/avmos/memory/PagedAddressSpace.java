package avmos.memory;

/**
 * An address space made of pages. A virtual address is split into a page number and an offset:
 * {@code page = address / pageSize}, {@code offset = address % pageSize}. The page table gives the
 * frame of the page, and the byte is at {@code frame * pageSize + offset} in physical memory. The
 * pages of a process can be anywhere in memory and in any order. The process does not notice.
 *
 * <p>Every access is checked against the size of the address space (as base/limit did) or an
 * allocated block of the heap, and against the page table. Neighbors in a virtual address can be
 * far apart in physical memory, so a 4-byte integer can be split over two frames.
 */
public final class PagedAddressSpace implements AddressSpace {

    private final PhysicalMemory memory;
    private final PageTable table;
    private final int pageSize;
    private final int size;
    private final Heap heap;

    /** An address space without a heap. */
    public PagedAddressSpace(PhysicalMemory memory, PageTable table, int pageSize, int size) {
        this(memory, table, pageSize, size, null);
    }

    /**
     * @param size the bytes the process owns: addresses 0 to size - 1. The last page may have
     *             bytes after that, which the process may not use.
     * @param heap  the heap after the stack, or {@code null}. An allocated block may also be used.
     */
    public PagedAddressSpace(PhysicalMemory memory, PageTable table, int pageSize, int size, Heap heap) {
        if (pageSize <= 0) {
            throw new IllegalArgumentException("page size must be positive, got " + pageSize);
        }
        if (size < 0 || size > (long) table.pageCount() * pageSize) {
            throw new IllegalArgumentException("size " + size + " does not fit in " + table.pageCount()
                    + " pages of " + pageSize + " bytes");
        }
        this.memory = memory;
        this.table = table;
        this.pageSize = pageSize;
        this.size = size;
        this.heap = heap;
    }

    @Override
    public int size() {
        return size;
    }

    @Override
    public int readByte(int address) {
        return memory.readByte(translate(address, 1, false)[0]);
    }

    @Override
    public void writeByte(int address, int value) {
        memory.writeByte(translate(address, 1, true)[0], value);
    }

    @Override
    public int readInt(int address) {
        int[] physical = translate(address, Integer.BYTES, false);
        int value = 0;
        for (int i = 0; i < Integer.BYTES; i++) {
            value |= memory.readByte(physical[i]) << (8 * i); // little-endian, byte by byte
        }
        return value;
    }

    @Override
    public void writeInt(int address, int value) {
        // all four bytes are translated before the first one is written: a fault changes nothing
        int[] physical = translate(address, Integer.BYTES, true);
        for (int i = 0; i < Integer.BYTES; i++) {
            memory.writeByte(physical[i], value >> (8 * i));
        }
    }

    /**
     * The physical address of each byte, or a fault that names the virtual address. A page the
     * process owns but that is not in memory is a {@link PageFault}: the OS brings it in and the
     * instruction runs again. The referenced bit is set for every page, the dirty bit for writes.
     */
    private int[] translate(int address, int length, boolean write) {
        // long arithmetic: address + length must not wrap around for addresses near 2^31
        boolean owned = address >= 0 && (long) address + length <= size
                || heap != null && heap.contains(address, length);
        if (!owned) {
            // also a block that was freed: the page may still be mapped, but the process does not own it
            throw new MemoryFault("invalid memory access at address " + address);
        }
        int[] physical = new int[length];
        for (int i = 0; i < length; i++) {
            int virtual = address + i;
            int page = virtual / pageSize;
            int frame = table.frameOf(page);
            if (frame == PageTable.NOT_PRESENT) {
                throw new PageFault(address, page);
            }
            table.recordTouched(page);
            physical[i] = frame * pageSize + virtual % pageSize;
        }
        for (int i = 0; i < length; i++) {
            int page = (address + i) / pageSize;
            table.markReferenced(page);
            if (write) {
                table.markDirty(page);
            }
        }
        return physical;
    }
}
