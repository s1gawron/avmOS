package avmos.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SwapFileTest {

    @TempDir
    Path directory;

    @Test
    void aPageComesBackAsItWasWritten() {
        SwapFile swap = new SwapFile(directory, "test-", 4);

        swap.write(3, new byte[]{1, 2, 3, 4});
        swap.write(0, new byte[]{9, 9, 9, 9});

        assertArrayEquals(new byte[]{1, 2, 3, 4}, swap.read(3));
        assertArrayEquals(new byte[]{9, 9, 9, 9}, swap.read(0));
    }

    @Test
    void aPageThatWasNeverWrittenReadsAsZeros() {
        SwapFile swap = new SwapFile(directory, "test-", 4);

        assertArrayEquals(new byte[4], swap.read(2)); // no file yet
        swap.write(0, new byte[]{1, 1, 1, 1});
        assertArrayEquals(new byte[4], swap.read(7)); // after the end of the file
    }

    @Test
    void theFileIsCreatedWithTheFirstWriteAndDeletedAtTheEnd() {
        SwapFile swap = new SwapFile(directory, "test-", 4);
        assertNull(swap.path());

        swap.write(0, new byte[]{1, 2, 3, 4});
        Path path = swap.path();
        assertTrue(Files.exists(path));

        swap.delete();
        assertFalse(Files.exists(path));
    }
}
