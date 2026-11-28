package com.mortylovelly.optimizationfix.memory;

import jdk.jfr.Recording;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Exports a stopped JFR recording and refuses to leave an empty profile behind. */
final class JfrRecordingExporter {
    private JfrRecordingExporter() {
    }

    static long dumpVerified(Recording recording, Path target) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.deleteIfExists(target);

        IOException dumpFailure = null;
        try {
            recording.dump(target);
        } catch (IOException exception) {
            dumpFailure = exception;
        } catch (RuntimeException exception) {
            dumpFailure = new IOException("Recording.dump failed: " + exception, exception);
        }

        long dumpedBytes = fileSize(target);
        if (dumpedBytes > 0L) {
            return dumpedBytes;
        }

        // Some JFR repository/disk configurations can leave an empty dump.
        // Retry through the supported Recording stream API before giving up.
        Files.deleteIfExists(target);
        IOException streamFailure = null;
        try (InputStream stream = recording.getStream(null, null)) {
            if (stream != null) {
                Files.copy(stream, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException exception) {
            streamFailure = exception;
        } catch (RuntimeException exception) {
            streamFailure = new IOException("Recording.getStream failed: " + exception, exception);
        }

        long streamedBytes = fileSize(target);
        if (streamedBytes > 0L) {
            return streamedBytes;
        }

        Files.deleteIfExists(target);
        String message = "JFR export produced an empty file. state=" + recording.getState()
                + ", repositorySize=" + recording.getSize()
                + ", dumpBytes=" + dumpedBytes
                + ", streamBytes=" + streamedBytes
                + ", dumpFailure=" + describe(dumpFailure)
                + ", streamFailure=" + describe(streamFailure);
        IOException failure = new IOException(message);
        if (dumpFailure != null) {
            failure.addSuppressed(dumpFailure);
        }
        if (streamFailure != null) {
            failure.addSuppressed(streamFailure);
        }
        throw failure;
    }

    private static long fileSize(Path path) throws IOException {
        return Files.isRegularFile(path) ? Files.size(path) : 0L;
    }

    private static String describe(Throwable throwable) {
        return throwable == null ? "none" : throwable.getClass().getSimpleName() + ": " + throwable.getMessage();
    }
}
