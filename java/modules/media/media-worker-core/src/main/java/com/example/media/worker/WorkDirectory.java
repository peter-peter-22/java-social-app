package com.example.media.worker;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

/**
 * The local scratch space of one transform run: the worker downloads the source into a fresh
 * directory, lets the native adapter write the encoded results next to it, and deletes the whole
 * directory when the run ends, whether it succeeded or not.
 */
public final class WorkDirectory {

    // The JDK logger keeps this module free of a logging facade.
    private static final System.Logger LOG = System.getLogger(WorkDirectory.class.getName());

    private WorkDirectory() {
    }

    /** Creates a fresh directory in the default temp directory. */
    public static Path create(String prefix) {
        try {
            return Files.createTempDirectory(prefix);
        } catch (IOException e) {
            throw new UncheckedIOException("could not create the work directory", e);
        }
    }

    public static void createDirectory(Path directory) {
        try {
            Files.createDirectories(directory);
        } catch (IOException e) {
            throw new UncheckedIOException("could not create the output directory: " + directory, e);
        }
    }

    /** The produced files of one output directory, in a stable order. */
    public static List<Path> files(Path directory) {
        try (var paths = Files.walk(directory)) {
            return paths.filter(Files::isRegularFile).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException("could not list the produced files of: " + directory, e);
        }
    }

    public static long totalBytes(List<Path> files) {
        try {
            var total = 0L;
            for (var file : files)
                total += Files.size(file);
            return total;
        } catch (IOException e) {
            throw new UncheckedIOException("could not measure the produced files", e);
        }
    }

    /**
     * Deletes the directory and everything under it. A failure is only logged: it must not turn a
     * successful transform into a failed one, and the temp directory is cleaned by the OS anyway.
     */
    public static void delete(Path directory) {
        try (var paths = Files.walk(directory)) {
            for (var path : paths.sorted(Comparator.reverseOrder()).toList())
                Files.deleteIfExists(path);
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Could not delete the work directory: " + directory, e);
        }
    }
}
