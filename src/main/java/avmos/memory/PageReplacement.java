package avmos.memory;

/** How the OS chooses the page to throw out of memory when it needs a frame and none is free. */
public enum PageReplacement {
    /** The page that came into memory first goes first. Simple, but it can throw out a page that is used all the time. */
    FIFO,
    /**
     * Second chance: the frames are checked in a circle. A page that was used since the last
     * check gets a second chance (its referenced bit is cleared), the first one that was not used
     * goes out. It keeps pages that are used often.
     */
    CLOCK
}
