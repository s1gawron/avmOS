package avmos;

import avmos.memory.PageReplacement;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * What the OS needs to know at boot: how many bytes of memory the programs may use
 * (code, data, heap and stack together, not counting the OS's own structures such as PCBs),
 * which program files to load and which debug options are on.
 *
 * @param dump      print a hex listing of each assembled program and stop
 * @param maxCycles stop the whole run after this many clock cycles (0 = no limit)
 * @param memoryMap print where each process is loaded and how the free memory looks
 * @param priorityInheritance a lock owner inherits the priority of its waiters. Off only to see
 *                            the priority inversion problem it solves.
 * @param pageSize  bytes per page and per frame: a power of two from 4 to 65536
 * @param pageReplacement how a victim page is chosen when no frame is free
 * @param trace     print every instruction and every decision of the OS
 */
public record BootConfig(int memoryBytes, List<Path> programs, boolean dump, int maxCycles, boolean memoryMap,
                         boolean priorityInheritance, int pageSize, PageReplacement pageReplacement, boolean trace) {

    /** The spec: "Page size for the page tables can be set to 4 bytes or taken as an input". */
    public static final int DEFAULT_PAGE_SIZE = 4;
    /** Bigger pages would make the OS memory of the shared regions big (10 regions of at least one page). */
    public static final int MAX_PAGE_SIZE = 65536;

    public BootConfig {
        if (memoryBytes <= 0) {
            throw new IllegalArgumentException("memory size must be positive, got " + memoryBytes);
        }
        if (programs.isEmpty()) {
            throw new IllegalArgumentException("at least one program file is required");
        }
        if (maxCycles < 0) {
            throw new IllegalArgumentException("--max-cycles must not be negative, got " + maxCycles);
        }
        // a power of two: the page number is the high bits of an address, the offset the low bits
        if (pageSize < 4 || pageSize > MAX_PAGE_SIZE || Integer.bitCount(pageSize) != 1) {
            throw new IllegalArgumentException("--page-size must be a power of two from 4 to " + MAX_PAGE_SIZE
                    + ", got " + pageSize);
        }
        if (pageReplacement == null) {
            throw new IllegalArgumentException("a page replacement policy is required");
        }
        programs = List.copyOf(programs);
    }

    /** Parses {@code [--dump] [--max-cycles N] [--memory-map] [--no-priority-inheritance] [--page-size N] [--page-replacement fifo|clock] [--trace] <memory bytes> <program1.txt> <program2.txt> ...}. */
    public static BootConfig parse(String[] args) {
        boolean dump = false;
        int maxCycles = 0;
        boolean memoryMap = false;
        boolean priorityInheritance = true;
        int pageSize = DEFAULT_PAGE_SIZE;
        PageReplacement pageReplacement = PageReplacement.CLOCK;
        boolean trace = false;

        int first = 0;
        while (first < args.length && args[first].startsWith("--")) {
            String option = args[first++];
            switch (option) {
                case "--dump" -> dump = true;
                case "--memory-map" -> memoryMap = true;
                case "--trace" -> trace = true;
                case "--no-priority-inheritance" -> priorityInheritance = false;
                case "--max-cycles" -> {
                    if (first >= args.length) {
                        throw new IllegalArgumentException("--max-cycles needs a value");
                    }
                    maxCycles = parseNumber("--max-cycles", args[first++]);
                }
                case "--page-size" -> {
                    if (first >= args.length) {
                        throw new IllegalArgumentException("--page-size needs a value");
                    }
                    pageSize = parseNumber("--page-size", args[first++]);
                }
                case "--page-replacement" -> {
                    if (first >= args.length) {
                        throw new IllegalArgumentException("--page-replacement needs a value");
                    }
                    pageReplacement = switch (args[first++]) {
                        case "fifo" -> PageReplacement.FIFO;
                        case "clock" -> PageReplacement.CLOCK;
                        default -> throw new IllegalArgumentException(
                                "--page-replacement must be fifo or clock, got " + args[first - 1]);
                    };
                }
                default -> throw new IllegalArgumentException("unknown option: " + option);
            }
        }

        if (args.length - first < 2) {
            throw new IllegalArgumentException("expected a memory size and at least one program file");
        }

        int memoryBytes = parseNumber("memory size", args[first]);

        List<Path> programs = new ArrayList<>();
        for (int i = first + 1; i < args.length; i++) {
            Path program = Path.of(args[i]);
            if (!Files.isRegularFile(program) || !Files.isReadable(program)) {
                throw new IllegalArgumentException("cannot read program file: " + program);
            }
            programs.add(program);
        }

        return new BootConfig(memoryBytes, programs, dump, maxCycles, memoryMap, priorityInheritance, pageSize,
                pageReplacement, trace);
    }

    private static int parseNumber(String what, String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(what + " is not a number: " + text);
        }
    }
}
