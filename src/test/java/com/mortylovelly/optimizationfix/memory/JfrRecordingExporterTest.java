package com.mortylovelly.optimizationfix.memory;

import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertTrue;

class JfrRecordingExporterTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void exportsNonEmptyRecordingThatCanBeReadBack() throws Exception {
        Path output = temporaryDirectory.resolve("integration-test.jfr");
        long exportedBytes;

        try (Recording recording = new Recording()) {
            recording.setToDisk(false);
            recording.setMaxSize(16L * 1024L * 1024L);
            recording.enable("jdk.ThreadAllocationStatistics")
                    .withPeriod(Duration.ofMillis(100));
            recording.start();
            // Give the periodic JFR event time to be emitted; no GC is requested.
            Thread.sleep(450L);
            recording.stop();

            exportedBytes = JfrRecordingExporter.dumpVerified(recording, output);
        }

        assertTrue(exportedBytes > 0L, "JFR export must not be empty");
        assertTrue(Files.size(output) > 0L, "JFR file must exist and contain bytes");

        long eventCount = 0L;
        try (RecordingFile file = new RecordingFile(output)) {
            while (file.hasMoreEvents()) {
                file.readEvent();
                eventCount++;
            }
        }
        assertTrue(eventCount > 0L, "Exported JFR file must contain readable events");
    }
}
