package avmos.memory;

import avmos.Fault;

/**
 * The process touched a page it owns, but the page is not in memory. This is not an error: the
 * OS brings the page in and runs the instruction again. The instruction had no effect yet.
 */
public final class PageFault extends Fault {

    private final int page;

    public PageFault(int address, int page) {
        super("page fault at address " + address + " (page " + page + ")");
        this.page = page;
    }

    public int page() {
        return page;
    }
}
