package com.mortylovelly.optimizationfix.log;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Appends Optimization Fix reports to the same custom RAM archive used by
 * Minecraft AI Agent, so the existing WARN filter and copy button can find them.
 */
public final class CustomMemoryLogWriter {
    private static final Object LOCK = new Object();
    private static final long MAX_FILE_BYTES = 4L * 1024L * 1024L;
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    private static final Path LOG_DIRECTORY = FabricLoader.getInstance().getGameDir()
            .resolve("logs").resolve("minecraft-ai-agent").resolve("custom");
    private static final Path CURRENT_LOG = LOG_DIRECTORY.resolve("latest.log");
    private static final Path PREVIOUS_LOG = LOG_DIRECTORY.resolve("latest.log.1");
    private static final Path OLDEST_LOG = LOG_DIRECTORY.resolve("latest.log.2");

    private CustomMemoryLogWriter() {
    }

    public static String appendWarningReport(String report) throws IOException {
        String timestamp = TIME_FORMAT.format(Instant.now().atZone(ZoneId.systemDefault()));
        List<String> lines = report == null ? List.of("No report content") : report.lines().toList();
        StringBuilder batch = new StringBuilder(2048);
        for (String line : lines) {
            String safe = line.replace('\r', ' ').replace('\n', ' ');
            batch.append('[').append(timestamp).append("] [WARN] [OPTIMIZATIONFIX-STATS] [CUSTOM] ")
                    .append(safe).append(System.lineSeparator());
        }

        byte[] bytes = batch.toString().getBytes(StandardCharsets.UTF_8);
        synchronized (LOCK) {
            Files.createDirectories(LOG_DIRECTORY);
            rotateIfNeeded(bytes.length);
            Files.write(CURRENT_LOG, bytes, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        return CURRENT_LOG.toAbsolutePath().toString();
    }

    private static void rotateIfNeeded(long incomingBytes) throws IOException {
        if (!Files.exists(CURRENT_LOG) || Files.size(CURRENT_LOG) + incomingBytes <= MAX_FILE_BYTES) return;
        Files.deleteIfExists(OLDEST_LOG);
        if (Files.exists(PREVIOUS_LOG)) {
            Files.move(PREVIOUS_LOG, OLDEST_LOG, StandardCopyOption.REPLACE_EXISTING);
        }
        Files.move(CURRENT_LOG, PREVIOUS_LOG, StandardCopyOption.REPLACE_EXISTING);
    }
}
