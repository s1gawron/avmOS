package avmos.kernel;

import avmos.BootConfig;
import avmos.asm.Assembler;
import avmos.asm.Program;
import avmos.io.FakeConsole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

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
        Path source = programDirectory.resolve(name + ".txt");
        Program program = Assembler.assemble(name, Files.readAllLines(source));
        FakeConsole console = new FakeConsole();
        BootConfig config = new BootConfig(MEMORY, List.of(source), false, maxCycles, false);

        new Kernel(config, console).run(List.of(program));

        assertEquals(Files.readString(EXPECTED.resolve(name + ".out")), console.output());
    }

    @ParameterizedTest
    @ValueSource(strings = {"scott01", "scott02", "scott03", "scott04", "scott05", "scott06", "scott07", "idle-n", "prog03"})
    void sampleProgramsMatchTheExpectedFile(String name) throws IOException {
        assertGolden(SAMPLES, name, 0);
    }

    @Test
    void theIdleLoopRunsUntilTheCycleLimit() throws IOException {
        assertGolden(SAMPLES, "idle", 12);
    }

    /** Runs several sample programs together in 64 KB of memory. */
    private static void assertGoldenRun(String expected, boolean memoryMap, String... samples) throws IOException {
        List<Path> sources = new ArrayList<>();
        List<Program> programs = new ArrayList<>();
        for (String sample : samples) {
            Path source = SAMPLES.resolve(sample + ".txt");
            sources.add(source);
            programs.add(Assembler.assemble(source.getFileName().toString(), Files.readAllLines(source)));
        }
        FakeConsole console = new FakeConsole();

        new Kernel(new BootConfig(65536, sources, false, 0, memoryMap), console).run(programs);

        assertEquals(Files.readString(EXPECTED.resolve(expected + ".out")), console.output());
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
    @ValueSource(strings = {"layout", "memory", "segfault", "recursion", "overflow", "underflow", "sleep-forever"})
    void testProgramsMatchTheExpectedFile(String name) throws IOException {
        assertGolden(TEST_PROGRAMS, name, 0);
    }
}
