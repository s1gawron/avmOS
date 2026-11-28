package avmos.kernel;

import avmos.BootConfig;
import avmos.asm.Assembler;
import avmos.asm.Program;
import avmos.io.FakeConsole;
import avmos.memory.PageReplacement;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Runs programs and compares everything the OS prints with a file in
 * {@code src/test/resources/expected}. These files were written by hand (by tracing the
 * program) before the code existed. When the OS changes inside (memory, scheduler), the output
 * of the old programs must stay the same.
 */
class GoldenOutputTest {

    private static final Path SAMPLES = Path.of("src/main/resources/sample_programs");
    private static final Path TEST_PROGRAMS = Path.of("src/test/resources/programs");
    private static final Path EXPECTED = Path.of("src/test/resources/expected");
    private static final int MEMORY = 16384;

    private static void assertGolden(Path programDirectory, String name, int maxCycles) throws IOException {
        assertGolden(programDirectory, name, maxCycles, BootConfig.DEFAULT_PAGE_SIZE);
    }

    private static void assertGolden(Path programDirectory, String name, int maxCycles, int pageSize)
            throws IOException {
        Path source = programDirectory.resolve(name + ".txt");
        Program program = Assembler.assemble(name, Files.readAllLines(source));
        FakeConsole console = new FakeConsole();
        BootConfig config = new BootConfig(MEMORY, List.of(source), false, maxCycles, false, true, pageSize, PageReplacement.CLOCK, false);

        new Kernel(config, console).run(List.of(program));

        assertEquals(Files.readString(EXPECTED.resolve(name + ".out")), console.output());
    }

    @ParameterizedTest
    @ValueSource(strings = {"scott01", "scott02", "scott03", "scott04", "scott05", "scott06", "scott07", "idle-n", "prog03", "scott13", "scott11", "scott12"})
    void sampleProgramsMatchTheExpectedFile(String name) throws IOException {
        assertGolden(SAMPLES, name, 0);
    }

    /** Paging changes where the bytes are in memory, never what a program prints. */
    static Stream<Arguments> everyProgramWithSeveralPageSizes() {
        List<Arguments> cases = new ArrayList<>();
        for (int pageSize : new int[]{4, 64, 4096}) {
            for (String sample : List.of("scott01", "scott02", "scott03", "scott04", "scott05", "scott06", "scott07",
                    "idle-n", "prog03", "scott13", "scott11", "scott12")) {
                cases.add(Arguments.of(SAMPLES, sample, pageSize));
            }
            for (String program : List.of("layout", "memory", "segfault", "recursion", "overflow", "underflow",
                    "sleep-forever", "heap", "use-after-free")) {
                cases.add(Arguments.of(TEST_PROGRAMS, program, pageSize));
            }
        }
        return cases.stream();
    }

    @ParameterizedTest(name = "{1} with pages of {2} bytes")
    @MethodSource("everyProgramWithSeveralPageSizes")
    void theOutputDoesNotDependOnThePageSize(Path directory, String name, int pageSize) throws IOException {
        assertGolden(directory, name, 0, pageSize);
    }

    @Test
    void theIdleLoopRunsUntilTheCycleLimit() throws IOException {
        assertGolden(SAMPLES, "idle", 12);
    }

    /** Runs several sample programs together in 64 KB of memory. */
    private static void assertGoldenRun(String expected, boolean memoryMap, String... samples) throws IOException {
        List<Path> sources = new ArrayList<>();
        for (String sample : samples) {
            sources.add(SAMPLES.resolve(sample + ".txt"));
        }
        assertGoldenRun(expected, memoryMap, true, sources);
    }

    /** Runs several programs together in 64 KB of memory. */
    private static void assertGoldenRun(String expected, boolean memoryMap, boolean priorityInheritance,
                                        List<Path> sources) throws IOException {
        List<Program> programs = new ArrayList<>();
        for (Path source : sources) {
            programs.add(Assembler.assemble(source.getFileName().toString(), Files.readAllLines(source)));
        }
        FakeConsole console = new FakeConsole();
        BootConfig config = new BootConfig(65536, sources, false, 0, memoryMap, priorityInheritance, 4,
                PageReplacement.CLOCK, false);

        new Kernel(config, console).run(programs);

        assertEquals(Files.readString(EXPECTED.resolve(expected + ".out")), console.output());
    }

    private static final List<Path> INVERSION = List.of(
            TEST_PROGRAMS.resolve("inversion-low.txt"),
            TEST_PROGRAMS.resolve("inversion-medium.txt"),
            TEST_PROGRAMS.resolve("inversion-high.txt"));

    @Test
    void theMemoryMapShowsTheHeapGrowAndShrink() throws IOException {
        assertGoldenRun("scott13-memory-map", true, "scott13");
    }

    @Test
    void aProgramBiggerThanTheMemoryRunsWithPageFaultsAndASwapFile() throws IOException {
        Path source = TEST_PROGRAMS.resolve("swap.txt");
        Program program = Assembler.assemble("swap.txt", Files.readAllLines(source));
        FakeConsole console = new FakeConsole();
        BootConfig config = new BootConfig(8192, List.of(source), false, 0, true, true, 4096, PageReplacement.CLOCK,
                false);

        new Kernel(config, console).run(List.of(program));

        assertEquals(Files.readString(EXPECTED.resolve("swap.out")), console.output());
    }

    @Test
    void oneProgramWritesSharedMemoryTheOtherReadsItAfterTheEvent() throws IOException {
        assertGoldenRun("scott11-scott12", false, "scott11", "scott12");
    }

    @Test
    void theReaderWaitsForTheEventAlsoWhenItIsLoadedFirst() throws IOException {
        assertGoldenRun("scott12-scott11", false, "scott12", "scott11");
    }

    @Test
    void theTraceShowsEveryInstructionAndEveryDecisionOfTheOs() throws IOException {
        Path source = TEST_PROGRAMS.resolve("trace-demo.txt");
        Program program = Assembler.assemble("trace-demo.txt", Files.readAllLines(source));
        FakeConsole console = new FakeConsole();
        BootConfig config = new BootConfig(16384, List.of(source), false, 0, false, true, 4, PageReplacement.CLOCK, true);

        new Kernel(config, console).run(List.of(program));

        assertEquals(Files.readString(EXPECTED.resolve("trace-demo.out")), console.output());
    }

    @Test
    void aWaiterBlocksUntilTheEventIsSignaled() throws IOException {
        assertGoldenRun("events-wait-first", false, "scott10", "scott09");
    }

    @Test
    void aSignalWithNobodyWaitingIsKeptForTheNextWait() throws IOException {
        assertGoldenRun("events-signal-first", false, "scott09", "scott10");
    }

    @Test
    void priorityInheritanceLetsTheHighPriorityProcessFinishFirst() throws IOException {
        assertGoldenRun("inversion", false, true, INVERSION);
    }

    @Test
    void withoutPriorityInheritanceTheMediumProcessDelaysTheHighOne() throws IOException {
        assertGoldenRun("inversion-no-inheritance", false, false, INVERSION);
    }

    @Test
    void twoProgramsShareTheMemoryAndTheMemoryMapShowsIt() throws IOException {
        assertGoldenRun("memory-map", true, "scott01", "scott02");
    }

    @Test
    void twoProgramsTakeTurnsOfTenCycles() throws IOException {
        assertGoldenRun("round-robin", false, "scott01", "scott06");
    }

    @Test
    void aProgramThatLowersItsPriorityStepsAside() throws IOException {
        assertGoldenRun("priority", false, "idle-n", "scott05");
    }

    @Test
    void aSleepingProgramLetsAnotherOneRun() throws IOException {
        assertGoldenRun("sleep", false, "scott07", "scott01");
    }

    @Test
    void theSecondCopyWaitsForTheLockOfTheFirst() throws IOException {
        assertGoldenRun("scott08x2", false, "scott08", "scott08");
    }

    @Test
    void aProcessThatSleepsForeverHoldingALockBlocksTheOtherForever() throws IOException {
        assertGoldenRun("prog01-prog02", false, "prog01", "prog02");
    }

    @ParameterizedTest
    @ValueSource(strings = {"layout", "memory", "segfault", "recursion", "overflow", "underflow", "sleep-forever", "heap", "use-after-free"})
    void testProgramsMatchTheExpectedFile(String name) throws IOException {
        assertGolden(TEST_PROGRAMS, name, 0);
    }
}
