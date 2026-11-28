package avmos.memory;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The disk copy of the pages of one process that are not in memory (spec: "normal data files may
 * be used to store the unused state of a process"). Page {@code p} is stored at byte
 * {@code p * pageSize} of the file. The file is created when the first page is written and
 * deleted when the process ends.
 */
public final class SwapFile {

    private final Path directory;
    private final String prefix;
    private final int pageSize;
    private Path path;
    private RandomAccessFile file;

    public SwapFile(Path directory, String prefix, int pageSize) {
        this.directory = directory;
        this.prefix = prefix;
        this.pageSize = pageSize;
    }

    public void write(int page, byte[] data) {
        try {
            open();
            file.seek((long) page * pageSize);
            file.write(data, 0, pageSize);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The stored page. A page that was never written reads as zeros. */
    public byte[] read(int page) {
        byte[] data = new byte[pageSize];
        if (file == null) {
            return data;
        }
        try {
            long offset = (long) page * pageSize;
            if (offset < file.length()) {
                file.seek(offset);
                file.read(data, 0, pageSize); // a short read at the end of the file leaves zeros
            }
            return data;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The file on disk, or {@code null} if no page was written yet. */
    public Path path() {
        return path;
    }

    public void delete() {
        try {
            if (file != null) {
                file.close();
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            file = null;
        }
    }

    private void open() throws IOException {
        if (file == null) {
            path = Files.createTempFile(directory, prefix, ".swap");
            path.toFile().deleteOnExit();
            file = new RandomAccessFile(path.toFile(), "rw");
        }
    }
}
