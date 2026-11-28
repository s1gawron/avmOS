package avmos.memory;

/**
 * The 10 shared memory regions of the OS, numbered 1 to 10, of 10000 bytes each. They live in
 * OS memory of their own (not in the memory given on the command line), start as zeros and keep
 * their content for the whole run, also when the process that wrote it has ended.
 *
 * <p>A process that maps region {@code n} sees it at the same virtual address as every other
 * process: {@code BASE + (n - 1) * STRIDE}. Its page table then points at the same frames as
 * theirs, so what one process writes, the others read.
 */
public final class SharedMemory {

    public static final int REGIONS = 10;
    public static final int REGION_SIZE = 10000;
    /** 1 GiB: far above any code, data, stack or heap. The heap stops before it. */
    public static final int BASE = 1 << 30;
    /** 16 MiB between regions: every region starts on a page, whatever the page size. */
    public static final int STRIDE = 1 << 24;

    private final int pageSize;
    private final int pagesPerRegion;
    private final PhysicalMemory memory;

    public SharedMemory(int pageSize) {
        this.pageSize = pageSize;
        this.pagesPerRegion = (REGION_SIZE + pageSize - 1) / pageSize;
        this.memory = new PhysicalMemory(REGIONS * pagesPerRegion * pageSize);
    }

    public static boolean isValid(int region) {
        return region >= 1 && region <= REGIONS;
    }

    /** The virtual address of the region in every process. */
    public static int address(int region) {
        return BASE + (region - 1) * STRIDE;
    }

    /** The bytes of the region in a process's address space. */
    public static MemoryBlock range(int region) {
        return new MemoryBlock(address(region), REGION_SIZE);
    }

    /**
     * Is the whole range {@code [address, address + length)} inside one region? It says nothing
     * about whether the process has mapped that region.
     */
    public static boolean inRegion(int address, int length) {
        if (address < BASE) {
            return false;
        }
        long offset = (long) address - BASE;
        long region = offset / STRIDE + 1;
        return region <= REGIONS && offset % STRIDE + length <= REGION_SIZE;
    }

    public int pagesPerRegion() {
        return pagesPerRegion;
    }

    /** The frame, in the shared memory, that holds page {@code index} of the region. */
    public int frame(int region, int index) {
        return (region - 1) * pagesPerRegion + index;
    }

    public int pageSize() {
        return pageSize;
    }

    /** The OS memory that holds all regions. */
    public PhysicalMemory memory() {
        return memory;
    }
}
