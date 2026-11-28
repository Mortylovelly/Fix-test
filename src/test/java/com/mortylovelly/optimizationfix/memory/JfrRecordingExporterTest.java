package com.mortylovelly.optimizationfix.memory;

import jdk.jfr.Event;
import jdk.jfr.Name;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

class JfrRecordingExporterTest {
    @Name("optimizationfix.TestEvent")
    static class TestEvent extends Event {
    }

    @TempDir
    Path temporaryDirectory;

    @Test
    void exportsNonEmptyRecordingThatCanBeReadBack() throws Exception {
        Path output = temporaryDirectory.resolve("integration-test.jfr");
        long exportedBytes;

        try (Recording recording = new Recording()) {
            recording.setToDisk(false);
            recording.setMaxSize(16L * 1024L * 1024L);
            recording.enable(TestEvent.class);
            recording.start();

            // Commit known events so the test does not depend on periodic events or GC.
            for (int i = 0; i < 10; i++) {
                new TestEvent().commit();
            }
            recording.stop();

            try {
                exportedBytes = JfrRecordingExporter.dumpVerified(recording, output);
            } catch (Exception exception) {
                System.err.println("[JFR-EXPORT-TEST] " + exception);
                throw exception;
            }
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
