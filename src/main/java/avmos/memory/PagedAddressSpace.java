package avmos.memory;

/**
 * An address space made of pages. A virtual address is split into a page number and an offset:
 * {@code page = address / pageSize}, {@code offset = address % pageSize}. The page table gives the
 * frame of the page, and the byte is at {@code frame * pageSize + offset} in physical memory (or
 * in the shared memory, for a page of a shared region). The pages of a process can be anywhere in
 * memory and in any order. The process does not notice.
 *
 * <p>Every access is checked first: it must be inside the base region (code, data, stack), inside
 * an allocated block of the heap, or inside a shared region the process has mapped. Then every
 * page must be in memory: an owned page that is not is a {@link PageFault}. Neighbors in a virtual
 * address can be far apart in physical memory, so a 4-byte integer can be split over two frames.
 */
public final class PagedAddressSpace implements AddressSpace {

    /** Where one byte really is. */
    private record Location(PhysicalMemory memory, int address) {
    }

    private final PhysicalMemory memory;
    private final PageTable table;
    private final int pageSize;
    private final int size;
    private final Heap heap;
    private final SharedMemory shared;

    /** An address space without a heap and without shared regions. */
    public PagedAddressSpace(PhysicalMemory memory, PageTable table, int pageSize, int size) {
        this(memory, table, pageSize, size, null, null);
    }

    /**
     * @param size   the bytes of the base region: addresses 0 to size - 1. The last page may have
     *               bytes after that, which the process may not use.
     * @param heap   the heap after the stack, or {@code null}. An allocated block may also be used.
     * @param shared the shared regions, or {@code null}. A region whose pages are mapped may be used.
     */
    public PagedAddressSpace(PhysicalMemory memory, PageTable table, int pageSize, int size, Heap heap,
                             SharedMemory shared) {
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
        this.shared = shared;
    }

    @Override
    public int size() {
        return size;
    }

    @Override
    public int readByte(int address) {
        Location byteAt = translate(address, 1, false)[0];
        return byteAt.memory().readByte(byteAt.address());
    }

    @Override
    public void writeByte(int address, int value) {
        Location byteAt = translate(address, 1, true)[0];
        byteAt.memory().writeByte(byteAt.address(), value);
    }

    @Override
    public int readInt(int address) {
        Location[] bytes = translate(address, Integer.BYTES, false);
        int value = 0;
        for (int i = 0; i < Integer.BYTES; i++) {
            value |= bytes[i].memory().readByte(bytes[i].address()) << (8 * i); // little-endian, byte by byte
        }
        return value;
    }

    @Override
    public void writeInt(int address, int value) {
        // all four bytes are translated before the first one is written: a fault changes nothing
        Location[] bytes = translate(address, Integer.BYTES, true);
        for (int i = 0; i < Integer.BYTES; i++) {
            bytes[i].memory().writeByte(bytes[i].address(), value >> (8 * i));
        }
    }

    /**
     * Where each byte really is, or a fault that names the virtual address. A page the process
     * owns but that is not in memory is a {@link PageFault}: the OS brings it in and the
     * instruction runs again. The referenced bit is set for every page, the dirty bit for writes.
     */
    private Location[] translate(int address, int length, boolean write) {
        if (!owns(address, length)) {
            // also a heap block that was freed: the page may still be mapped, but the process does not own it
            throw new MemoryFault("invalid memory access at address " + address);
        }
        Location[] bytes = new Location[length];
        for (int i = 0; i < length; i++) {
            int virtual = address + i;
            int page = virtual / pageSize;
            int frame = table.frameOf(page);
            if (frame == PageTable.NOT_PRESENT) {
                throw new PageFault(address, page);
            }
            table.recordTouched(page);
            PhysicalMemory where = table.isShared(page) ? shared.memory() : memory;
            bytes[i] = new Location(where, frame * pageSize + virtual % pageSize);
        }
        for (int i = 0; i < length; i++) {
            int page = (address + i) / pageSize;
            table.markReferenced(page);
            if (write) {
                table.markDirty(page);
            }
        }
        return bytes;
    }

    private boolean owns(int address, int length) {
        if (address >= 0 && (long) address + length <= size) {
            return true;
        }
        if (heap != null && heap.contains(address, length)) {
            return true;
        }
        // a shared region counts only once the process has mapped it
        return shared != null && SharedMemory.inRegion(address, length) && table.isShared(address / pageSize);
    }
}
