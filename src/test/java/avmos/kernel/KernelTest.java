package avmos.kernel;

import avmos.BootConfig;
import avmos.asm.Assembler;
import avmos.asm.Program;
import avmos.io.FakeConsole;
import avmos.memory.PageReplacement;
import avmos.memory.PhysicalMemory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class KernelTest {

    /** Room for several small programs: each one needs its code plus 8192 bytes. */
    private static final int MEMORY = 65536;

    private final FakeConsole console = new FakeConsole();

    private static Program program(String name, String... lines) {
        return Assembler.assemble(name, List.of(lines));
    }

    private static BootConfig config(int memoryBytes, int maxCycles, boolean memoryMap) {
        return new BootConfig(memoryBytes, List.of(Path.of("unused.txt")), false, maxCycles, memoryMap, true, 4, PageReplacement.CLOCK, false);
    }

    private Kernel run(int memoryBytes, int maxCycles, boolean memoryMap, Program... programs) {
        Kernel kernel = new Kernel(config(memoryBytes, maxCycles, memoryMap), console);
        kernel.run(List.of(programs));
        return kernel;
    }

    private Kernel runWithPages(int memoryBytes, int pageSize, Program... programs) {
        BootConfig config = new BootConfig(memoryBytes, List.of(Path.of("unused.txt")), false, 0, true, true, pageSize, PageReplacement.CLOCK, false);
        Kernel kernel = new Kernel(config, console);
        kernel.run(List.of(programs));
        return kernel;
    }

    /** Runs with --trace and returns only the trace lines of the OS that contain {@code word}. */
    private List<String> osTrace(int memoryBytes, int pageSize, String word, Program... programs) {
        BootConfig config = new BootConfig(memoryBytes, List.of(Path.of("unused.txt")), false, 0, false, true, pageSize,
                PageReplacement.CLOCK, true);
        new Kernel(config, console).run(List.of(programs));
        return console.lines().stream().filter(line -> line.contains(" os: ") && line.contains(word)).toList();
    }

    private Kernel run(Program... programs) {
        return run(MEMORY, 0, false, programs);
    }

    @Test
    void runsProgramsOneAfterAnotherWithTheirOwnIds() {
        run(program("a", "6 r1, $1", "11 r1", "27"),
                program("b", "6 r1, $2", "11 r1", "27"));

        assertEquals(List.of(
                "[p1] r1 = 1",
                "[p1] exited after 3 clock cycles, 0 context switches, 0 page faults",
                "[p2] r1 = 2",
                "[p2] exited after 3 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void aNewProcessStartsWithTheRegistersOfTheSpec() {
        // 3 printr + exit = 16 bytes of code: data starts at 16, the stack ends at 16 + 4096 + 4096.
        // These are addresses of the process, not of the machine: the second process sees the same numbers.
        run(program("a", "11 r8", "11 r9", "11 r10", "27"),
                program("b", "11 r8", "11 r9", "11 r10", "27"));

        assertEquals(List.of(
                "[p1] r8 = 1",
                "[p1] r9 = 16",
                "[p1] r10 = 8208",
                "[p1] exited after 4 clock cycles, 0 context switches, 0 page faults",
                "[p2] r8 = 2",
                "[p2] r9 = 16",
                "[p2] r10 = 8208",
                "[p2] exited after 4 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void theGlobalDataStartsZeroedAndEachProgramHasItsOwnMemory() {
        run(program("a", "6 r1, $9", "9 r9, r1", "27"),
                program("b", "12 r9", "27"));

        assertEquals("[p2] [6] = 0", console.lines().get(1)); // p2 has 6 bytes of code, so data starts at 6
    }

    @Test
    void eachProgramStartsWithFreshRegisters() {
        run(program("a", "6 r1, $9", "27"),
                program("b", "11 r1", "27"));

        assertEquals("[p2] r1 = 0", console.lines().get(1));
    }

    @Test
    void aFaultPrintsTheRegistersAndTerminatesTheProgram() {
        run(program("runs off the end", "6 r1, $1"),
                program("next", "27"));

        assertEquals(List.of(
                "[p1] fault at eip=0x0009: unknown opcode 0",
                "[p1] r1=1 r2=0 r3=0 r4=0 r5=0 r6=0 r7=0 r8=1 r9=9 r10=8201 eip=0x0009 sf=0 zf=0",
                "[p1] terminated after 1 clock cycles, 0 context switches, 0 page faults",
                "[p2] exited after 1 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void aSegmentationFaultDoesNotStopTheNextProgram() {
        run(program("bad", "6 r1, $-1", "8 r2, r1"),
                program("good", "6 r1, $5", "11 r1", "27"));

        assertEquals(List.of(
                "[p1] fault at eip=0x0009: invalid memory access at address -1",
                "[p1] r1=-1 r2=0 r3=0 r4=0 r5=0 r6=0 r7=0 r8=1 r9=18 r10=8210 eip=0x0009 sf=0 zf=0",
                "[p1] terminated after 1 clock cycles, 0 context switches, 0 page faults",
                "[p2] r1 = 5",
                "[p2] exited after 3 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void aProcessCannotReadItsNeighbour() {
        // p1 has 18 bytes of code, so it owns 8210 bytes: virtual addresses 0..8209. No virtual
        // address of p1 maps to a frame of p2, so p1 can never reach p2's memory.
        run(program("nosy", "6 r1, $8210", "8 r2, r1"),
                program("victim", "11 r8", "27"));

        assertEquals(List.of(
                "[p1] fault at eip=0x0009: invalid memory access at address 8210",
                "[p1] r1=8210 r2=0 r3=0 r4=0 r5=0 r6=0 r7=0 r8=1 r9=18 r10=8210 eip=0x0009 sf=0 zf=0",
                "[p1] terminated after 1 clock cycles, 0 context switches, 0 page faults",
                "[p2] r8 = 2",
                "[p2] exited after 2 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void aProgramBiggerThanTheMemoryRunsWithPageFaults() {
        // 2 frames of 4096 bytes, but the process has 3 pages. The push touches page 2, which has
        // no frame: page 1 (never used) is thrown out to the swap file.
        runWithPages(8192, 4096, program("big", "5 $3", "35 r1", "11 r1", "27"));

        assertEquals(List.of(
                "[p0] idle loaded in OS memory (42 code + 4096 data + 4096 stack)",
                "[p1] loaded: 8208 bytes (16 code + 4096 data + 4096 stack) in 3 pages of 4096 bytes, frames 0..2, "
                        + "1 pages not in memory",
                "memory: no free frames",
                "[p1] r1 = 3",
                "[p1] exited after 4 clock cycles, 0 context switches, 1 page faults",
                "[p1] swap: 1 pages written, 0 pages read",
                "[p1] memory freed: frames 0..2",
                "memory: free frames 0..2 (2 of 2)"), console.lines());
    }
    @Test
    void programsThatTogetherNeedMoreThanTheMemoryAllRun() {
        // p2 gets no frame at all: its code page goes to the swap file and comes back when it runs
        Kernel kernel = runWithPages(8192, 4096, program("first", "27"), program("second", "27"));

        assertEquals(List.of(
                "[p0] idle loaded in OS memory (42 code + 4096 data + 4096 stack)",
                "[p1] loaded: 8193 bytes (1 code + 4096 data + 4096 stack) in 3 pages of 4096 bytes, frames 0..2, "
                        + "1 pages not in memory",
                "[p2] loaded: 8193 bytes (1 code + 4096 data + 4096 stack) in 3 pages of 4096 bytes, frames none, "
                        + "3 pages not in memory",
                "memory: no free frames",
                "[p1] exited after 1 clock cycles, 0 context switches, 0 page faults",
                "[p1] memory freed: frames 0..2",
                "memory: free frames 0..2 (2 of 2)",
                "[p2] exited after 1 clock cycles, 0 context switches, 1 page faults",
                "[p2] swap: 0 pages written, 1 pages read",
                "[p2] memory freed: frames 0..1",
                "memory: free frames 0..2 (2 of 2)"), console.lines());
        assertEquals(8192, kernel.freeMemoryBytes());
    }
    @Test
    void theMemoryMapShowsWhereProcessesAreLoadedAndHowTheFreeMemoryChanges() {
        run(MEMORY, 0, true, program("a", "27"), program("b", "27"));

        assertEquals(List.of(
                "[p0] idle loaded in OS memory (42 code + 4096 data + 4096 stack)",
                "[p1] loaded: 8193 bytes (1 code + 4096 data + 4096 stack) in 2049 pages of 4 bytes, frames 0..2049",
                "[p2] loaded: 8193 bytes (1 code + 4096 data + 4096 stack) in 2049 pages of 4 bytes, frames 2049..4098",
                "memory: free frames 4098..16384 (12286 of 16384)",
                "[p1] exited after 1 clock cycles, 0 context switches, 0 page faults",
                "[p1] memory freed: frames 0..2049",
                "memory: free frames 0..2049, 4098..16384 (14335 of 16384)",
                "[p2] exited after 1 clock cycles, 0 context switches, 0 page faults",
                "[p2] memory freed: frames 2049..4098",
                "memory: free frames 0..16384 (16384 of 16384)"), console.lines());
    }

    @Test
    void theMemoryMapSaysWhenNothingIsFree() {
        run(8196, 0, true, program("a", "27")); // 2049 frames of 4 bytes, and the program needs all of them

        assertEquals(List.of(
                "[p0] idle loaded in OS memory (42 code + 4096 data + 4096 stack)",
                "[p1] loaded: 8193 bytes (1 code + 4096 data + 4096 stack) in 2049 pages of 4 bytes, frames 0..2049",
                "memory: no free frames",
                "[p1] exited after 1 clock cycles, 0 context switches, 0 page faults",
                "[p1] memory freed: frames 0..2049",
                "memory: free frames 0..2049 (2049 of 2049)"), console.lines());
    }

    @Test
    void theMemoryAndThePcbAreReleasedWhenAProcessExits() {
        Kernel kernel = run(program("a", "27"), program("b", "27"));

        assertEquals(0, kernel.processCount());
        assertEquals(MEMORY, kernel.freeMemoryBytes());
    }

    @Test
    void theMemoryAndThePcbAreReleasedWhenAProcessFaults() {
        Kernel kernel = run(program("runs off the end", "6 r1, $1"));

        assertEquals(0, kernel.processCount());
        assertEquals(MEMORY, kernel.freeMemoryBytes());
    }

    @Test
    void aNewProcessStartsWithClearedMemoryEvenIfTheMemoryWasFullOfGarbage() {
        PhysicalMemory dirty = new PhysicalMemory(MEMORY);
        byte[] garbage = new byte[MEMORY];
        Arrays.fill(garbage, (byte) 0xff);
        dirty.write(0, garbage);
        Kernel kernel = new Kernel(config(MEMORY, 0, false), console, dirty);

        // prints the last word of the stack and the first word of the global data (code: 29 bytes)
        kernel.run(List.of(program("reader", "7 r2, r10", "2 r2, $-4", "12 r2", "12 r9", "27")));

        assertEquals(List.of(
                "[p1] [8217] = 0",
                "[p1] [29] = 0",
                "[p1] exited after 5 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void stopsTheWholeRunWhenTheCycleLimitIsReached() {
        run(MEMORY, 3, false,
                program("a", "1 r1", "1 r1", "1 r1", "1 r1", "27"),
                program("b", "27"));

        assertEquals(List.of("avmOS: stopped after 3 clock cycles (--max-cycles)"), console.lines());
    }

    @Test
    void theCycleLimitCountsAllProgramsOnTheSameClock() {
        run(MEMORY, 3, false,
                program("a", "1 r1", "27"),
                program("b", "1 r1", "27"));

        assertEquals(List.of(
                "[p1] exited after 2 clock cycles, 0 context switches, 0 page faults",
                "avmOS: stopped after 3 clock cycles (--max-cycles)"), console.lines());
    }

    @Test
    void aStoppedRunLeavesTheProcessesAsTheyAre() {
        // 3 x incr + exit = 16 bytes of code, so the process owns 8208 bytes
        Kernel kernel = run(MEMORY, 2, false, program("a", "1 r1", "1 r1", "1 r1", "27"));

        assertEquals(1, kernel.processCount());
        assertEquals(MEMORY - 8208, kernel.freeMemoryBytes());
    }

    // --- paging ---

    @Test
    void biggerPagesWasteTheUnusedEndOfTheLastPage() {
        // 8193 bytes need 33 pages of 256 bytes = 8448 bytes: 255 bytes of the last page are unused
        Kernel kernel = runWithPages(MEMORY, 256, program("a", "27"));

        assertEquals(List.of(
                "[p0] idle loaded in OS memory (42 code + 4096 data + 4096 stack)",
                "[p1] loaded: 8193 bytes (1 code + 4096 data + 4096 stack) in 33 pages of 256 bytes, frames 0..33",
                "memory: free frames 33..256 (223 of 256)",
                "[p1] exited after 1 clock cycles, 0 context switches, 0 page faults",
                "[p1] memory freed: frames 0..33",
                "memory: free frames 0..256 (256 of 256)"), console.lines());
        assertEquals(MEMORY, kernel.freeMemoryBytes());
    }

    @Test
    void memoryThatIsNotAWholeFrameCannotBeUsed() {
        // 10000 bytes are only 2 frames of 4096: the last 1808 bytes are no frame at all
        runWithPages(10000, 4096, program("a", "27"));

        assertEquals("[p1] loaded: 8193 bytes (1 code + 4096 data + 4096 stack) in 3 pages of 4096 bytes, frames 0..2, "
                + "1 pages not in memory", console.lines().get(1));
        assertEquals("memory: no free frames", console.lines().get(2));
    }
    // --- the heap ---

    @Test
    void aBlockThatIsNeverFreedIsGivenBackWhenTheProcessEnds() {
        Kernel kernel = run(program("leaky", "6 r1, $40", "22 r1, r2", "27"));

        assertEquals(List.of("[p1] exited after 3 clock cycles, 0 context switches, 0 page faults"), console.lines());
        assertEquals(MEMORY, kernel.freeMemoryBytes());
        assertEquals(0, kernel.processCount());
    }

    @Test
    void allocOfZeroOrLessBytesFailsWithZero() {
        run(program("a", "6 r2, $5", "6 r1, $0", "22 r1, r2", "11 r2", "6 r2, $5", "6 r1, $-8", "22 r1, r2", "11 r2",
                "27"));

        assertEquals(List.of(
                "[p1] r2 = 0",
                "[p1] r2 = 0",
                "[p1] exited after 9 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void anAllocBiggerThanTheFreeMemoryWorksAndItsPagesComeWhenTheyAreUsed() {
        // 4 frames of 4096: the process uses 3, so 1 is free. 20000 bytes need 4 new pages: none
        // gets a frame now. The write touches one of them, which gets the free frame.
        runWithPages(16384, 4096, program("a",
                "6 r1, $20000", "22 r1, r2", "6 r3, $16000", "3 r3, r2", "6 r4, $5", "9 r3, r4", "12 r3", "27"));

        assertEquals(List.of(
                "[p0] idle loaded in OS memory (42 code + 4096 data + 4096 stack)",
                "[p1] loaded: 8252 bytes (60 code + 4096 data + 4096 stack) in 3 pages of 4096 bytes, frames 0..3",
                "memory: free frames 3..4 (1 of 4)",
                "[p1] alloc 20000 bytes: 8252..28252 (20000 bytes), new frames none, 4 pages not in memory yet",
                "[p1] [24252] = 5",
                "[p1] exited after 8 clock cycles, 0 context switches, 1 page faults",
                "[p1] memory freed: frames 0..4",
                "memory: free frames 0..4 (4 of 4)"), console.lines());
    }

    @Test
    void anAllocThatCannotFitInTheAddressSpaceFailsAndTakesNothing() {
        // 47 bytes of code: the heap starts at 8240
        run(program("a", "6 r1, $2147483647", "22 r1, r2", "11 r2", "6 r1, $8", "22 r1, r3", "11 r3", "27"));

        assertEquals(List.of(
                "[p1] r2 = 0",
                "[p1] r3 = 8240",
                "[p1] exited after 7 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }
    @Test
    void freeingSomethingThatIsNotABlockIsIgnored() {
        // 52 bytes of code: 8244 bytes in 2061 pages; the heap starts at 8244
        runWithPages(MEMORY, 4, program("a",
                "6 r1, $8", "22 r1, r2", "7 r3, r2", "2 r3, $4", "28 r3", "28 r2", "28 r2", "27"));

        assertEquals(List.of(
                "[p0] idle loaded in OS memory (42 code + 4096 data + 4096 stack)",
                "[p1] loaded: 8244 bytes (52 code + 4096 data + 4096 stack) in 2061 pages of 4 bytes, frames 0..2061",
                "memory: free frames 2061..16384 (14323 of 16384)",
                "[p1] alloc 8 bytes: 8244..8252 (8 bytes), new frames 2061..2063",
                "[p1] free 8248: not an allocated block, ignored",
                "[p1] free 8244..8252, frames given back 2061..2063",
                "[p1] free 8244: not an allocated block, ignored",
                "[p1] exited after 8 clock cycles, 0 context switches, 0 page faults",
                "[p1] memory freed: frames 0..2061",
                "memory: free frames 0..16384 (16384 of 16384)"), console.lines());
    }

    @Test
    void everyProcessHasItsOwnHeapAtTheSameVirtualAddress() {
        // 24 bytes of code: both heaps start at 8216, in different frames
        run(program("a", "6 r1, $8", "22 r1, r2", "11 r2", "27"),
                program("b", "6 r1, $8", "22 r1, r2", "11 r2", "27"));

        assertEquals(List.of(
                "[p1] r2 = 8216",
                "[p1] exited after 4 clock cycles, 0 context switches, 0 page faults",
                "[p2] r2 = 8216",
                "[p2] exited after 4 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void blocksAreRoundedUpToWords() {
        // 38 bytes of code: the stack ends at 8230, the heap starts at 8232
        run(program("a", "6 r1, $1", "22 r1, r2", "22 r1, r3", "11 r2", "11 r3", "27"));

        assertEquals(List.of(
                "[p1] r2 = 8232",
                "[p1] r3 = 8236",
                "[p1] exited after 6 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    // --- shared memory ---

    @Test
    void sharedMemoryKeepsItsContentAfterTheWriterHasEnded() {
        run(program("writer", "6 r1, $1", "29 r1, r2", "6 r3, $42", "9 r2, r3", "27"),
                program("reader", "6 r1, $1", "29 r1, r2", "12 r2", "27"));

        assertEquals(List.of(
                "[p1] exited after 5 clock cycles, 0 context switches, 0 page faults",
                "[p2] [1073741824] = 42",
                "[p2] exited after 4 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void aRegionNumberOutside1To10GivesZero() {
        run(program("a", "6 r2, $5", "6 r3, $5", "6 r1, $0", "29 r1, r2", "6 r1, $11", "29 r1, r3", "11 r2", "11 r3",
                "27"));

        assertEquals(List.of(
                "[p1] r2 = 0",
                "[p1] r3 = 0",
                "[p1] exited after 9 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void mappingARegionTwiceGivesTheSameAddressAndEveryRegionHasItsOwn() {
        run(program("a", "6 r1, $2", "29 r1, r2", "29 r1, r3", "6 r1, $10", "29 r1, r4", "11 r2", "11 r3", "11 r4",
                "27"));

        assertEquals(List.of(
                "[p1] r2 = 1090519040",
                "[p1] r3 = 1090519040",
                "[p1] r4 = 1224736768",
                "[p1] exited after 9 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void aRegionIsExactly10000Bytes() {
        // 47 bytes of code. [region + 9996] is the last word, [region + 9997] runs past the end
        run(program("a", "6 r1, $1", "29 r1, r2", "2 r2, $9996", "12 r2", "2 r2, $1", "12 r2", "27"));

        assertEquals(List.of(
                "[p1] [1073751820] = 0",
                "[p1] fault at eip=0x0029: invalid memory access at address 1073751821",
                "[p1] r1=1 r2=1073751821 r3=0 r4=0 r5=0 r6=0 r7=0 r8=1 r9=47 r10=8239 eip=0x0029 sf=0 zf=0",
                "[p1] terminated after 5 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void aRegionThatIsNotMappedCannotBeUsed() {
        run(program("a", "6 r1, $1073741824", "12 r1", "27"));

        assertEquals(List.of(
                "[p1] fault at eip=0x0009: invalid memory access at address 1073741824",
                "[p1] r1=1073741824 r2=0 r3=0 r4=0 r5=0 r6=0 r7=0 r8=1 r9=15 r10=8207 eip=0x0009 sf=0 zf=0",
                "[p1] terminated after 1 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void theMemoryMapShowsTheMappingAndTheSharedFramesAreNotThoseOfTheProcess() {
        runWithPages(MEMORY, 4096, program("a", "6 r1, $3", "29 r1, r2", "27"));

        assertEquals(List.of(
                "[p0] idle loaded in OS memory (42 code + 4096 data + 4096 stack)",
                "[p1] loaded: 8211 bytes (19 code + 4096 data + 4096 stack) in 3 pages of 4096 bytes, frames 0..3",
                "memory: free frames 3..16 (13 of 16)",
                "[p1] shared region 3 mapped at 1107296256..1107306256",
                "[p1] exited after 3 clock cycles, 0 context switches, 0 page faults",
                "[p1] memory freed: frames 0..3",
                "memory: free frames 0..16 (16 of 16)"), console.lines());
    }

    // --- trace ---

    @Test
    void theTraceShowsEveryPageFaultAndWhatItThrewOut() {
        // the program of swap.txt: 2 frames of 4096 bytes for 3 pages
        List<String> faults = osTrace(8192, 4096, "page fault", program("swap",
                "6 r1, $5000", "6 r2, $7", "9 r1, r2", "5 $9", "12 r1", "35 r3", "11 r3", "27"));

        assertEquals(List.of(
                "t=4 os: p1 page fault on page 2 -> frame 1, page 1 of p1 out (written to swap), zero-filled",
                "t=5 os: p1 page fault on page 1 -> frame 1, page 2 of p1 out (written to swap), read from swap",
                "t=6 os: p1 page fault on page 2 -> frame 1, page 1 of p1 out (clean, not written), read from swap"),
                faults);
    }

    @Test
    void theTraceShowsWhoWaitsForALockAndWhoGetsIt() {
        List<String> lockLines = osTrace(MEMORY, 4, "lock", locker("a", 1, 12), locker("b", 1, 1));

        assertEquals(List.of(
                "t=12 os: p2 waits for lock 1 (held by p1)",
                "t=17 os: p2 gets lock 1"), lockLines);
    }

    @Test
    void theTraceShowsPriorityInheritanceStartAndEnd() throws IOException {
        Path programs = Path.of("src/test/resources/programs");
        List<String> priorityLines = osTrace(MEMORY, 4, "priority",
                program("low", Files.readAllLines(programs.resolve("inversion-low.txt")).toArray(String[]::new)),
                program("medium", Files.readAllLines(programs.resolve("inversion-medium.txt")).toArray(String[]::new)),
                program("high", Files.readAllLines(programs.resolve("inversion-high.txt")).toArray(String[]::new)));

        assertEquals(List.of(
                "t=4 os: p1 priority 2",
                "t=6 os: p2 priority 10",
                "t=10 os: p3 priority 20",
                "t=12 os: p1 inherits priority 20", // p3 blocks on the lock p1 holds
                "t=18 os: p1 priority back to 2"),  // p1 released the lock
                priorityLines);
    }

    // --- scheduling ---

    /** A program that prints r8 (its pid) {@code prints} times and then exits. */
    private static Program printer(String name, int prints) {
        List<String> lines = new ArrayList<>(Collections.nCopies(prints, "11 r8"));
        lines.add("27");
        return Assembler.assemble(name, lines);
    }

    private static List<String> prints(int pid, int count) {
        return Collections.nCopies(count, "[p" + pid + "] r8 = " + pid);
    }

    @Test
    void processesTakeTurnsOfTenCycles() {
        run(printer("a", 15), printer("b", 15));

        List<String> expected = new ArrayList<>();
        expected.addAll(prints(1, 10)); // quantum used and p2 is waiting: switch
        expected.addAll(prints(2, 10)); // quantum used and p1 is waiting: switch
        expected.addAll(prints(1, 5));
        expected.add("[p1] exited after 16 clock cycles, 1 context switches, 0 page faults");
        expected.addAll(prints(2, 5));
        expected.add("[p2] exited after 16 clock cycles, 1 context switches, 0 page faults");
        assertEquals(expected, console.lines());
    }

    @Test
    void aProcessThatIsAloneIsNeverSwitchedOut() {
        // 36 clock cycles are almost 4 quanta, but nobody else wants the CPU
        run(printer("a", 35));

        assertEquals(36, console.lines().size());
        assertEquals("[p1] exited after 36 clock cycles, 0 context switches, 0 page faults", console.lines().get(35));
    }

    @Test
    void processesRotateInLoadOrderAndAShortOneLeavesTheRotation() {
        run(printer("a", 25), printer("b", 3), printer("c", 25));

        List<String> expected = new ArrayList<>();
        expected.addAll(prints(1, 10)); // queue after: p2 p3 p1
        expected.addAll(prints(2, 3));
        expected.add("[p2] exited after 4 clock cycles, 0 context switches, 0 page faults");
        expected.addAll(prints(3, 10)); // queue after: p1 p3
        expected.addAll(prints(1, 10)); // queue after: p3 p1
        expected.addAll(prints(3, 10)); // queue after: p1 p3
        expected.addAll(prints(1, 5));
        expected.add("[p1] exited after 26 clock cycles, 2 context switches, 0 page faults");
        expected.addAll(prints(3, 5));
        expected.add("[p3] exited after 26 clock cycles, 2 context switches, 0 page faults");
        assertEquals(expected, console.lines());
    }

    @Test
    void aProcessThatFaultsLeavesTheRotationAndTheOthersGoOn() {
        // 12 printr and no exit: 60 bytes of code, the 13th fetch finds a zero
        Program crasher = program("crasher", Collections.nCopies(12, "11 r8").toArray(String[]::new));

        run(crasher, printer("b", 12));

        List<String> expected = new ArrayList<>();
        expected.addAll(prints(1, 10));
        expected.addAll(prints(2, 10));
        expected.addAll(prints(1, 2));
        expected.add("[p1] fault at eip=0x003c: unknown opcode 0");
        expected.add("[p1] r1=0 r2=0 r3=0 r4=0 r5=0 r6=0 r7=0 r8=1 r9=60 r10=8252 eip=0x003c sf=0 zf=0");
        expected.add("[p1] terminated after 12 clock cycles, 1 context switches, 0 page faults");
        expected.addAll(prints(2, 2));
        expected.add("[p2] exited after 13 clock cycles, 1 context switches, 0 page faults");
        assertEquals(expected, console.lines());
    }

    @Test
    void theCycleLimitCountsTheCyclesOfAllProcesses() {
        run(MEMORY, 15, false, printer("a", 20), printer("b", 20));

        List<String> expected = new ArrayList<>();
        expected.addAll(prints(1, 10));
        expected.addAll(prints(2, 5));
        expected.add("avmOS: stopped after 15 clock cycles (--max-cycles)");
        assertEquals(expected, console.lines());
    }

    @Test
    void aMemoryTooSmallForOneInstructionEndsTheProcess() {
        // 1 frame: movrm needs its code page and the page of address 5000 at the same time
        runWithPages(4096, 4096, program("a", "6 r1, $5000", "9 r1, r1"));

        assertEquals(List.of(
                "[p0] idle loaded in OS memory (42 code + 4096 data + 4096 stack)",
                "[p1] loaded: 8210 bytes (18 code + 4096 data + 4096 stack) in 3 pages of 4096 bytes, frames 0..1, "
                        + "2 pages not in memory",
                "memory: no free frames",
                "[p1] fault at eip=0x0009: not enough memory to run this instruction (1 frames)",
                "[p1] r1=5000 r2=0 r3=0 r4=0 r5=0 r6=0 r7=0 r8=1 r9=18 r10=8210 eip=0x0009 sf=0 zf=0",
                "[p1] terminated after 1 clock cycles, 0 context switches, 1 page faults",
                "[p1] memory freed: frames 0..1",
                "memory: free frames 0..1 (1 of 1)"), console.lines());
    }
    @Test
    void theIdleProcessIsP0AndLivesInOsMemory() {
        run(MEMORY, 0, true, program("a", "27"));

        assertEquals("[p0] idle loaded in OS memory (42 code + 4096 data + 4096 stack)", console.lines().get(0));
        // it takes nothing from the memory given on the command line
        assertEquals("[p1] loaded: 8193 bytes (1 code + 4096 data + 4096 stack) in 2049 pages of 4 bytes, frames 0..2049",
                console.lines().get(1));
        assertEquals("memory: free frames 2049..16384 (14335 of 16384)", console.lines().get(2));
    }

    @Test
    void theIdleProgramComesWithTheOs() {
        Program idle = Kernel.idleProgram();

        assertEquals(42, idle.code().length);
        assertEquals("idle.txt", idle.name());
    }

    // --- priorities ---

    /** setpriority to {@code priority}, then {@code prints} printr of r8, then exit. */
    private static Program withPriority(String name, int priority, int prints) {
        List<String> lines = new ArrayList<>(List.of("6 r1, $" + priority, "26 r1"));
        lines.addAll(Collections.nCopies(prints, "11 r8"));
        lines.add("27");
        return Assembler.assemble(name, lines);
    }

    @Test
    void aProcessThatRaisesItsPriorityKeepsTheCpuUntilItEnds() {
        run(printer("a", 15), withPriority("b", 20, 25));

        List<String> expected = new ArrayList<>();
        expected.addAll(prints(1, 10)); // equal priorities so far: p2 gets its turn
        expected.addAll(prints(2, 25)); // now 20: p1 (8) must wait, even across quanta
        expected.add("[p2] exited after 28 clock cycles, 0 context switches, 0 page faults");
        expected.addAll(prints(1, 5));
        expected.add("[p1] exited after 16 clock cycles, 1 context switches, 0 page faults");
        assertEquals(expected, console.lines());
    }

    @Test
    void aProcessThatLowersItsPriorityStepsAsideAtOnce() {
        run(withPriority("a", 0, 5), printer("b", 15));

        List<String> expected = new ArrayList<>();
        expected.addAll(prints(2, 15)); // p1 gave up the CPU right after setpriority
        expected.add("[p2] exited after 16 clock cycles, 0 context switches, 0 page faults");
        expected.addAll(prints(1, 5));
        expected.add("[p1] exited after 8 clock cycles, 1 context switches, 0 page faults");
        assertEquals(expected, console.lines());
    }

    @Test
    void loweringThePriorityWithNobodyWaitingChangesNothing() {
        run(withPriority("a", 0, 1));

        assertEquals(List.of(
                "[p1] r8 = 1",
                "[p1] exited after 4 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @ParameterizedTest
    @ValueSource(ints = {32, -1, 1000})
    void aPriorityOutside0To31IsIgnored(int priority) {
        // if the priority were used (or cut to 0 or 31), p1 would not take turns with p2
        run(withPriority("a", priority, 13), printer("b", 15));

        List<String> expected = new ArrayList<>();
        expected.addAll(prints(1, 8));
        expected.addAll(prints(2, 10));
        expected.addAll(prints(1, 5));
        expected.add("[p1] exited after 16 clock cycles, 1 context switches, 0 page faults");
        expected.addAll(prints(2, 5));
        expected.add("[p2] exited after 16 clock cycles, 1 context switches, 0 page faults");
        assertEquals(expected, console.lines());
    }

    @Test
    void aHighPriorityProcessThatNeverStopsStarvesTheOthers() {
        // priority 20, then jmp to itself forever (the jmp at 23..28 jumps back 5 bytes)
        Program hog = program("hog", "6 r1, $20", "26 r1", "6 r2, $-5", "13 r2");

        run(MEMORY, 100, false, hog, printer("b", 3));

        // p2 is ready the whole time, but it never gets the CPU
        assertEquals(List.of("avmOS: stopped after 100 clock cycles (--max-cycles)"), console.lines());
    }

    // --- sleep ---

    @Test
    void aHigherPrioritySleeperTakesTheCpuAsSoonAsItWakes() {
        // p1: priority 20, sleeps 5 at clock 4, so it wakes after clock 9
        Program sleeper = program("sleeper", "6 r1, $20", "26 r1", "6 r2, $5", "25 r2", "11 r8", "27");

        run(sleeper, printer("b", 20));

        List<String> expected = new ArrayList<>();
        expected.addAll(prints(2, 5)); // clocks 5..9, then p1 wakes and p2 must step aside
        expected.add("[p1] r8 = 1");
        expected.add("[p1] exited after 6 clock cycles, 1 context switches, 0 page faults");
        expected.addAll(prints(2, 15));
        expected.add("[p2] exited after 21 clock cycles, 1 context switches, 0 page faults");
        assertEquals(expected, console.lines());
    }

    @Test
    void sleepersWakeInTheOrderOfTheirWakeUpTimeAndIdleFillsTheGaps() {
        // p1 sleeps at clock 2 for 20 cycles (wakes at 22), p2 sleeps at clock 4 for 5 (wakes at 9)
        run(program("long", "6 r1, $20", "25 r1", "11 r8", "27"),
                program("short", "6 r1, $5", "25 r1", "11 r8", "27"));

        List<String> expected = new ArrayList<>();
        expected.add("[p0] r1 = 20"); // idle, clocks 5..9: movi, setpriority, movi, printr, movi
        expected.add("[p2] r8 = 2");
        expected.add("[p2] exited after 4 clock cycles, 1 context switches, 0 page faults");
        expected.addAll(Collections.nCopies(4, "[p0] r1 = 20")); // idle again, clocks 12..22
        expected.add("[p1] r8 = 1");
        expected.add("[p1] exited after 4 clock cycles, 1 context switches, 0 page faults");
        assertEquals(expected, console.lines());
    }

    @Test
    void aProcessThatSleepsForeverIsReportedWhenNothingElseCanRun() {
        Kernel kernel = run(program("dreamer", "6 r1, $0", "25 r1", "27"), printer("b", 3));

        List<String> expected = new ArrayList<>(prints(2, 3));
        expected.add("[p2] exited after 4 clock cycles, 0 context switches, 0 page faults");
        expected.add("avmOS: halted, every process waits forever: [p1] sleeps forever");
        assertEquals(expected, console.lines());
        assertEquals(1, kernel.processCount()); // it never ended
    }

    @Test
    void everyProcessThatSleepsForeverIsListed() {
        run(program("a", "6 r1, $0", "25 r1", "27"), program("b", "6 r1, $0", "25 r1", "27"));

        assertEquals(List.of("avmOS: halted, every process waits forever: [p1] sleeps forever, [p2] sleeps forever"),
                console.lines());
    }

    @Test
    void aNegativeSleepIsIgnored() {
        run(program("a", "6 r1, $-5", "25 r1", "11 r8", "27"));

        assertEquals(List.of(
                "[p1] r8 = 1",
                "[p1] exited after 4 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void theCycleLimitAlsoStopsTheIdleProcess() {
        // p1 sleeps at clock 2 for 1000 cycles: idle runs from clock 3 and prints at 6 and 9
        run(MEMORY, 10, false, program("a", "6 r1, $1000", "25 r1", "27"));

        assertEquals(List.of(
                "[p0] r1 = 20",
                "[p0] r1 = 20",
                "avmOS: stopped after 10 clock cycles (--max-cycles)"), console.lines());
    }

    // --- locks ---

    /** acquire the lock, print r8 {@code prints} times, release the lock, exit. */
    private static Program locker(String name, int lock, int prints) {
        List<String> lines = new ArrayList<>(List.of("6 r1, $" + lock, "23 r1"));
        lines.addAll(Collections.nCopies(prints, "11 r8"));
        lines.add("24 r1");
        lines.add("27");
        return Assembler.assemble(name, lines);
    }

    @Test
    void aProcessWaitsForTheLockAndGetsItWhenItIsReleased() {
        // p1 owns lock 1 when its quantum ends after 8 prints. p2 blocks on lock 1 at once.
        run(locker("a", 1, 12), locker("b", 1, 1));

        List<String> expected = new ArrayList<>(prints(1, 12));
        expected.add("[p1] exited after 16 clock cycles, 1 context switches, 0 page faults");
        expected.add("[p2] r8 = 2"); // p2 goes on after its acquirelock: it owns the lock now
        expected.add("[p2] exited after 5 clock cycles, 1 context switches, 0 page faults");
        assertEquals(expected, console.lines());
    }

    @Test
    void aReleaseWakesOnlyTheMostImportantWaiterAndCanCostTheReleaserTheCpu() {
        // p2 (priority 8) blocks first, p3 (priority 20) blocks second. p1 releases at clock 21.
        Program important = program("c", "6 r2, $20", "26 r2", "6 r1, $1", "23 r1", "11 r8", "24 r1", "27");

        run(locker("a", 1, 12), locker("b", 1, 1), important);

        List<String> expected = new ArrayList<>(prints(1, 12));
        expected.add("[p3] r8 = 3"); // p3 got the lock and took the CPU from p1 at once
        expected.add("[p3] exited after 7 clock cycles, 1 context switches, 0 page faults");
        expected.add("[p1] exited after 16 clock cycles, 2 context switches, 0 page faults");
        expected.add("[p2] r8 = 2"); // p2 got the lock from p3, and waits for its turn after p1
        expected.add("[p2] exited after 5 clock cycles, 1 context switches, 0 page faults");
        assertEquals(expected, console.lines());
    }

    @Test
    void acquiringALockYouOwnAlreadyDoesNothing() {
        run(program("a", "6 r1, $3", "23 r1", "23 r1", "11 r8", "24 r1", "27"));

        assertEquals(List.of(
                "[p1] r8 = 1",
                "[p1] exited after 6 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void lockNumbersOutside1To10DoNothing() {
        run(program("a",
                "6 r1, $0", "23 r1", "24 r1",
                "6 r1, $11", "23 r1", "24 r1",
                "6 r1, $-1", "23 r1", "24 r1",
                "11 r8", "27"));

        assertEquals(List.of(
                "[p1] r8 = 1",
                "[p1] exited after 11 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void releasingALockYouDoNotOwnDoesNothing() {
        // p1 takes lock 1 and sleeps 20 cycles (it wakes at clock 24). p2 tries to release lock 1
        // and then blocks on it: the release did not take the lock away from p1.
        Program owner = program("a", "6 r1, $1", "23 r1", "6 r2, $20", "25 r2", "11 r8", "24 r1", "27");
        Program thief = program("b", "6 r1, $1", "24 r1", "23 r1", "11 r8", "24 r1", "27");

        run(owner, thief);

        List<String> expected = new ArrayList<>(Collections.nCopies(5, "[p0] r1 = 20")); // clocks 11..23
        expected.add("[p1] r8 = 1");
        expected.add("[p1] exited after 7 clock cycles, 1 context switches, 0 page faults");
        expected.add("[p2] r8 = 2");
        expected.add("[p2] exited after 6 clock cycles, 1 context switches, 0 page faults");
        assertEquals(expected, console.lines());
    }

    @Test
    void aProcessThatExitsHoldingALockHandsItToTheWaiter() {
        List<String> lines = new ArrayList<>(List.of("6 r1, $1", "23 r1"));
        lines.addAll(Collections.nCopies(10, "11 r8"));
        lines.add("27"); // no release
        run(Assembler.assemble("forgetful", lines), locker("b", 1, 1));

        List<String> expected = new ArrayList<>(prints(1, 10));
        expected.add("[p1] exited after 13 clock cycles, 1 context switches, 0 page faults");
        expected.add("[p2] r8 = 2");
        expected.add("[p2] exited after 5 clock cycles, 1 context switches, 0 page faults");
        assertEquals(expected, console.lines());
    }

    @Test
    void aProcessThatFaultsHoldingALockHandsItToTheWaiter() {
        // 72 bytes of code; the movmr at 63 reads address -1
        List<String> lines = new ArrayList<>(List.of("6 r1, $1", "23 r1"));
        lines.addAll(Collections.nCopies(8, "11 r8"));
        lines.add("6 r3, $-1");
        lines.add("8 r4, r3");
        run(Assembler.assemble("crasher", lines), locker("b", 1, 1));

        List<String> expected = new ArrayList<>(prints(1, 8));
        expected.add("[p1] fault at eip=0x003f: invalid memory access at address -1");
        expected.add("[p1] r1=1 r2=0 r3=-1 r4=0 r5=0 r6=0 r7=0 r8=1 r9=72 r10=8264 eip=0x003f sf=0 zf=0");
        expected.add("[p1] terminated after 11 clock cycles, 1 context switches, 0 page faults");
        expected.add("[p2] r8 = 2");
        expected.add("[p2] exited after 5 clock cycles, 1 context switches, 0 page faults");
        assertEquals(expected, console.lines());
    }

    @Test
    void aCircularWaitIsADeadlockAndTheOsSaysSo() {
        // p1 takes lock 1 and sleeps 5. p2 takes lock 2, then wants lock 1. p1 wakes, wants lock 2.
        Program first = program("a", "6 r1, $1", "23 r1", "6 r2, $2", "6 r3, $5", "25 r3", "23 r2", "27");
        Program second = program("b", "6 r1, $1", "6 r2, $2", "23 r2", "23 r1", "27");

        Kernel kernel = run(first, second);

        assertEquals(List.of("avmOS: halted, every process waits forever: "
                + "[p1] waits for lock 2 (held by [p2]), [p2] waits for lock 1 (held by [p1])"), console.lines());
        assertEquals(2, kernel.processCount());
    }

    // --- TerminateProcess ---

    @Test
    void aReadyProcessCanBeTerminated() {
        Kernel kernel = run(program("killer", "6 r1, $2", "34 r1", "11 r8", "27"), printer("victim", 3));

        assertEquals(List.of(
                "[p2] terminated by [p1] after 0 clock cycles, 0 context switches, 0 page faults",
                "[p1] r8 = 1",
                "[p1] exited after 4 clock cycles, 0 context switches, 0 page faults"), console.lines());
        assertEquals(0, kernel.processCount());
        assertEquals(MEMORY, kernel.freeMemoryBytes());
    }

    @Test
    void aSleepingProcessCanBeTerminatedAndLeavesTheSleepQueue() {
        // if p1 stayed in the sleep queue, idle would run until clock 102
        run(program("sleeper", "6 r1, $100", "25 r1", "27"),
                program("killer", "6 r1, $1", "34 r1", "11 r8", "27"));

        assertEquals(List.of(
                "[p1] terminated by [p2] after 2 clock cycles, 1 context switches, 0 page faults",
                "[p2] r8 = 2",
                "[p2] exited after 4 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void aBlockedProcessCanBeTerminatedAndLeavesTheWaitQueue() {
        // p1 holds lock 1 when its quantum ends after 8 prints; p2 blocks on it; p1 kills p2
        List<String> lines = new ArrayList<>(List.of("6 r1, $1", "23 r1"));
        lines.addAll(Collections.nCopies(8, "11 r8"));
        lines.addAll(List.of("6 r2, $2", "34 r2", "24 r1", "27"));

        run(Assembler.assemble("owner", lines), locker("waiter", 1, 1));

        List<String> expected = new ArrayList<>(prints(1, 8));
        expected.add("[p2] terminated by [p1] after 2 clock cycles, 1 context switches, 0 page faults");
        expected.add("[p1] exited after 14 clock cycles, 1 context switches, 0 page faults");
        assertEquals(expected, console.lines());
    }

    @Test
    void terminatingALockOwnerHandsTheLockToItsWaiter() {
        // p1 takes lock 1 and sleeps forever, p2 blocks on lock 1, p3 terminates p1
        run(program("owner", "6 r1, $1", "23 r1", "6 r2, $0", "25 r2", "27"),
                locker("waiter", 1, 1),
                program("killer", "6 r1, $1", "34 r1", "11 r8", "27"));

        assertEquals(List.of(
                "[p1] terminated by [p3] after 4 clock cycles, 1 context switches, 0 page faults",
                "[p3] r8 = 3",
                "[p3] exited after 4 clock cycles, 0 context switches, 0 page faults",
                "[p2] r8 = 2",
                "[p2] exited after 5 clock cycles, 1 context switches, 0 page faults"), console.lines());
    }

    @Test
    void aProcessCanTerminateItself() {
        run(program("quitter", "34 r8", "11 r8", "27")); // r8 holds its own pid

        assertEquals(List.of("[p1] terminated by [p1] after 1 clock cycles, 0 context switches, 0 page faults"),
                console.lines());
    }

    @Test
    void terminatingAPidThatDoesNotExistOrTheIdleProcessDoesNothing() {
        run(program("a", "6 r1, $0", "34 r1", "6 r1, $99", "34 r1", "6 r1, $-1", "34 r1", "11 r8", "27"));

        assertEquals(List.of(
                "[p1] r8 = 1",
                "[p1] exited after 8 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    // --- events ---

    @Test
    void aWaiterBlocksUntilAnotherProcessSignalsTheEvent() {
        run(program("waiter", "6 r1, $1", "31 r1", "11 r8", "27"),
                program("signaler", "11 r8", "6 r1, $1", "30 r1", "11 r8", "27"));

        assertEquals(List.of(
                "[p2] r8 = 2",
                "[p2] r8 = 2", // same priority: the signaler goes on, the waiter is ready now
                "[p2] exited after 5 clock cycles, 0 context switches, 0 page faults",
                "[p1] r8 = 1",
                "[p1] exited after 4 clock cycles, 1 context switches, 0 page faults"), console.lines());
    }

    @Test
    void aSignalWithNobodyWaitingIsKeptAndTheNextWaitPasses() {
        run(program("signaler", "6 r1, $1", "30 r1", "27"),
                program("waiter", "6 r1, $1", "31 r1", "11 r8", "27"));

        assertEquals(List.of(
                "[p1] exited after 3 clock cycles, 0 context switches, 0 page faults",
                "[p2] r8 = 2",
                "[p2] exited after 4 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void aSignalWakesEveryWaiter() {
        run(program("a", "6 r1, $1", "31 r1", "11 r8", "27"),
                program("b", "6 r1, $1", "31 r1", "11 r8", "27"),
                program("signaler", "6 r1, $1", "30 r1", "27"));

        assertEquals(List.of(
                "[p3] exited after 3 clock cycles, 0 context switches, 0 page faults",
                "[p1] r8 = 1",
                "[p1] exited after 4 clock cycles, 1 context switches, 0 page faults",
                "[p2] r8 = 2",
                "[p2] exited after 4 clock cycles, 1 context switches, 0 page faults"), console.lines());
    }

    @Test
    void theWaitersUseUpTheSignalSoALaterWaitBlocks() {
        // p4 waits after p3's signal woke p1 and p2: the event is not signaled any more
        run(program("a", "6 r1, $1", "31 r1", "11 r8", "27"),
                program("b", "6 r1, $1", "31 r1", "11 r8", "27"),
                program("signaler", "6 r1, $1", "30 r1", "27"),
                program("late", "6 r1, $1", "31 r1", "11 r8", "27"));

        assertEquals(List.of(
                "[p3] exited after 3 clock cycles, 0 context switches, 0 page faults",
                "[p1] r8 = 1",
                "[p1] exited after 4 clock cycles, 1 context switches, 0 page faults",
                "[p2] r8 = 2",
                "[p2] exited after 4 clock cycles, 1 context switches, 0 page faults",
                "avmOS: halted, every process waits forever: [p4] waits for event 1"), console.lines());
    }

    @Test
    void anEventIsAFlagNotACounterTwoSignalsLetOneWaitThrough() {
        run(program("signaler", "6 r1, $1", "30 r1", "30 r1", "27"),
                program("waiter", "6 r1, $1", "31 r1", "11 r8", "31 r1", "11 r8", "27"));

        assertEquals(List.of(
                "[p1] exited after 4 clock cycles, 0 context switches, 0 page faults",
                "[p2] r8 = 2",
                "avmOS: halted, every process waits forever: [p2] waits for event 1"), console.lines());
    }

    @Test
    void eventNumbersOutside1To10DoNothing() {
        run(program("a", "6 r1, $0", "30 r1", "31 r1", "6 r1, $11", "30 r1", "31 r1", "11 r8", "27"));

        assertEquals(List.of(
                "[p1] r8 = 1",
                "[p1] exited after 8 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }

    @Test
    void aWokenWaiterWithAHigherPriorityTakesTheCpuFromTheSignaler() {
        run(program("important", "6 r2, $20", "26 r2", "6 r1, $1", "31 r1", "11 r8", "27"),
                program("signaler", "6 r1, $1", "30 r1", "11 r8", "11 r8", "11 r8", "27"));

        List<String> expected = new ArrayList<>();
        expected.add("[p1] r8 = 1");
        expected.add("[p1] exited after 6 clock cycles, 1 context switches, 0 page faults");
        expected.addAll(prints(2, 3));
        expected.add("[p2] exited after 6 clock cycles, 1 context switches, 0 page faults");
        assertEquals(expected, console.lines());
    }

    @Test
    void aProcessThatWaitsForAnEventCanBeTerminated() {
        Kernel kernel = run(program("waiter", "6 r1, $1", "31 r1", "27"),
                program("killer", "6 r1, $1", "34 r1", "27"));

        assertEquals(List.of(
                "[p1] terminated by [p2] after 2 clock cycles, 1 context switches, 0 page faults",
                "[p2] exited after 3 clock cycles, 0 context switches, 0 page faults"), console.lines());
        assertEquals(0, kernel.processCount());
    }

    @Test
    void inputIsReadFromTheConsole() {
        console.withInput(21);

        run(program("echo", "32 r1", "11 r1", "27"));

        assertEquals(List.of(
                "[p1] input r1: 21",
                "[p1] r1 = 21",
                "[p1] exited after 3 clock cycles, 0 context switches, 0 page faults"), console.lines());
    }
}
