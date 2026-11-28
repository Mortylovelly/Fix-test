package com.mortylovelly.optimizationfix.memory;

import com.mortylovelly.optimizationfix.OptimizationFix;
import com.mortylovelly.optimizationfix.log.CustomMemoryLogWriter;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedClass;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedMethod;
import jdk.jfr.consumer.RecordedStackTrace;
import jdk.jfr.consumer.RecordingFile;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

/**
 * Short, manually-triggered JFR allocation/GC profiler.
 *
 * The recording is bounded by duration, age, disk repository size and retained
 * profile count. It is never active by default.
 */
public final class JfrMemoryProfiler {
    public static final int DEFAULT_DURATION_SECONDS = 60;
    public static final int MIN_DURATION_SECONDS = 15;
    public static final int MAX_DURATION_SECONDS = 180;

    private static final long MAX_RECORDING_BYTES = 128L * 1024L * 1024L;
    private static final int MAX_PROFILE_FILES = 5;
    private static final DateTimeFormatter FILE_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS", Locale.ROOT);
    private static final Path PROFILE_DIRECTORY = FabricLoader.getInstance().getGameDir()
            .resolve("logs").resolve("optimizationfix").resolve("profiles");

    private static Recording activeRecording;
    private static long stopAtNanos;
    private static Instant startedAt;
    private static int activeDurationSeconds;
    private static boolean finalizing;

    private JfrMemoryProfiler() {
    }

    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(server -> tick());
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> stop("server stopping"));
    }

    public static synchronized String start(int requestedSeconds) {
        int seconds = Math.max(MIN_DURATION_SECONDS, Math.min(MAX_DURATION_SECONDS, requestedSeconds));
        if (activeRecording != null) {
            return "A JFR profile is already running. " + status();
        }
        if (finalizing) {
            return "The previous JFR profile is still being written and analyzed. Try again after it finishes.";
        }
        if (ModuleLayer.boot().findModule("jdk.jfr").isEmpty()) {
            return "JDK Flight Recorder is not present in this Java runtime (module jdk.jfr is unavailable).";
        }

        Recording recording = null;
        try {
            recording = new Recording();
            recording.setName("OptimizationFix-Memory-" + FILE_TIME.format(LocalDateTime.now()));
            recording.setToDisk(true);
            recording.setDumpOnExit(false);
            recording.setMaxAge(Duration.ofSeconds(seconds + 15L));
            recording.setMaxSize(MAX_RECORDING_BYTES);

            recording.enable("jdk.ObjectAllocationSample")
                    .withStackTrace()
                    .with("throttle", "150/s");
            recording.enable("jdk.GarbageCollection");
            recording.enable("jdk.GCHeapSummary");
            recording.enable("jdk.ThreadAllocationStatistics")
                    .withPeriod(Duration.ofSeconds(1));

            recording.start();
            activeRecording = recording;
            startedAt = Instant.now();
            activeDurationSeconds = seconds;
            stopAtNanos = System.nanoTime() + Duration.ofSeconds(seconds).toNanos();

            OptimizationFix.LOGGER.warn(
                    "[OPTIMIZATIONFIX-JFR] Started bounded JFR memory profile: duration={}s, maxRecordingSize={} MiB, allocationSamples=150/s",
                    seconds,
                    MAX_RECORDING_BYTES / 1048576L
            );
            return "JFR memory profile started for " + seconds + " seconds. It records allocation samples and GC events; expect some profiling overhead. Stop early with /optimizationfix profile stop.";
        } catch (RuntimeException | LinkageError exception) {
            if (recording != null) {
                try {
                    recording.close();
                } catch (RuntimeException ignored) {
                }
            }
            OptimizationFix.LOGGER.error("[OPTIMIZATIONFIX-JFR] Could not start JFR profile", exception);
            return "Could not start JFR: " + exception.getClass().getSimpleName() + ": " + safeMessage(exception);
        }
    }

    public static void tick() {
        boolean expired;
        synchronized (JfrMemoryProfiler.class) {
            expired = activeRecording != null && System.nanoTime() >= stopAtNanos;
        }
        if (expired) {
            stop("time limit reached");
        }
    }

    public static synchronized String stop(String reason) {
        Recording recording = activeRecording;
        if (recording == null) {
            return finalizing
                    ? "JFR profile is already being finalized."
                    : "No JFR profile is currently running.";
        }

        activeRecording = null;
        stopAtNanos = 0L;
        Instant profileStart = startedAt;
        int durationSeconds = activeDurationSeconds;
        startedAt = null;
        activeDurationSeconds = 0;
        finalizing = true;

        Thread worker = new Thread(
                () -> finalizeRecording(recording, profileStart, durationSeconds, reason),
                "OptimizationFix-JFR-Finalizer"
        );
        worker.setDaemon(true);
        worker.start();

        return "JFR profile stop requested (" + reason + "). The bounded recording is being saved and analyzed in the background; the result will be written to logs/minecraft-ai-agent/custom/latest.log.";
    }

    public static synchronized String status() {
        if (activeRecording != null) {
            long remainingNanos = Math.max(0L, stopAtNanos - System.nanoTime());
            long remainingSeconds = (remainingNanos + 999_999_999L) / 1_000_000_000L;
            long recordingSize = activeRecording.getSize();
            return "JFR profile RUNNING: remaining=" + remainingSeconds
                    + "s, configuredDuration=" + activeDurationSeconds
                    + "s, repositorySize=" + formatBytes(recordingSize)
                    + ", maximum=" + formatBytes(MAX_RECORDING_BYTES);
        }
        return finalizing ? "JFR profile FINALIZING: writing .jfr file and analyzing its samples."
                : "JFR profile IDLE.";
    }

    private static void finalizeRecording(
            Recording recording,
            Instant profileStart,
            int durationSeconds,
            String reason
    ) {
        Path recordingPath = null;
        try {
            Files.createDirectories(PROFILE_DIRECTORY);
            String baseName = "optimizationfix-" + FILE_TIME.format(LocalDateTime.now());
            recordingPath = PROFILE_DIRECTORY.resolve(baseName + ".jfr");
            Path reportPath = PROFILE_DIRECTORY.resolve(baseName + ".txt");

            try {
                recording.stop();
            } catch (IllegalStateException ignored) {
                // It may already have stopped if the JVM is shutting down.
            }
            recording.dump(recordingPath);
            recording.close();

            String report = analyze(recordingPath, profileStart, Instant.now(), durationSeconds, reason);
            Files.writeString(reportPath, report, StandardCharsets.UTF_8);
            try {
                CustomMemoryLogWriter.appendWarningReport(report);
            } catch (IOException | SecurityException exception) {
                OptimizationFix.LOGGER.warn(
                        "[OPTIMIZATIONFIX-JFR] Could not append profile summary to custom RAM log: {}",
                        exception.toString()
                );
            }
            for (String line : report.split("\\R")) {
                OptimizationFix.LOGGER.warn("[OPTIMIZATIONFIX-JFR] {}", line);
            }
            OptimizationFix.LOGGER.warn("[OPTIMIZATIONFIX-JFR] Raw recording: {}", recordingPath.toAbsolutePath());
            OptimizationFix.LOGGER.warn("[OPTIMIZATIONFIX-JFR] Text report: {}", reportPath.toAbsolutePath());
            pruneOldProfiles();
        } catch (IOException | RuntimeException | LinkageError exception) {
            OptimizationFix.LOGGER.error("[OPTIMIZATIONFIX-JFR] Failed to save/analyze JFR profile", exception);
            try {
                CustomMemoryLogWriter.appendWarningReport(
                        "OPTIMIZATIONFIX JFR ERROR: " + exception.getClass().getSimpleName()
                                + ": " + safeMessage(exception)
                                + (recordingPath == null ? "" : "; partial recording path=" + recordingPath)
                );
            } catch (IOException | SecurityException ignored) {
            }
            try {
                recording.close();
            } catch (RuntimeException ignored) {
            }
        } finally {
            synchronized (JfrMemoryProfiler.class) {
                finalizing = false;
            }
        }
    }

    private static String analyze(
            Path recordingPath,
            Instant profileStart,
            Instant profileEnd,
            int requestedDuration,
            String stopReason
    ) throws IOException {
        BoundedWeightCounter byClass = new BoundedWeightCounter(4096);
        BoundedWeightCounter bySite = new BoundedWeightCounter(4096);
        long allocationSamples = 0L;
        long sampledAllocationWeight = 0L;
        long gcCount = 0L;
        long gcDurationNanos = 0L;
        long longestPauseNanos = 0L;
        long lastHeapBeforeGc = -1L;
        long lastHeapAfterGc = -1L;
        long threadStatsEvents = 0L;

        try (RecordingFile file = new RecordingFile(recordingPath)) {
            while (file.hasMoreEvents()) {
                RecordedEvent event = file.readEvent();
                String eventName = event.getEventType().getName();

                if ("jdk.ObjectAllocationSample".equals(eventName)) {
                    allocationSamples = saturatedAdd(allocationSamples, 1L);
                    long weight = event.hasField("weight") ? Math.max(0L, event.getLong("weight")) : 0L;
                    sampledAllocationWeight = saturatedAdd(sampledAllocationWeight, weight);

                    String className = recordedClassName(event);
                    byClass.add(className, weight);
                    bySite.add(findAllocationSite(event), weight);
                } else if ("jdk.GarbageCollection".equals(eventName)) {
                    gcCount = saturatedAdd(gcCount, 1L);
                    Duration duration = event.getDuration();
                    if (duration != null) {
                        gcDurationNanos = saturatedAdd(gcDurationNanos, Math.max(0L, duration.toNanos()));
                    }
                    if (event.hasField("longestPause")) {
                        Duration pause = event.getDuration("longestPause");
                        if (pause != null) {
                            longestPauseNanos = Math.max(longestPauseNanos, Math.max(0L, pause.toNanos()));
                        }
                    }
                } else if ("jdk.GCHeapSummary".equals(eventName)) {
                    if (event.hasField("when") && event.hasField("heapUsed")) {
                        String when = event.getString("when");
                        long heapUsed = Math.max(0L, event.getLong("heapUsed"));
                        if ("Before GC".equalsIgnoreCase(when)) {
                            lastHeapBeforeGc = heapUsed;
                        } else if ("After GC".equalsIgnoreCase(when)) {
                            lastHeapAfterGc = heapUsed;
                        }
                    }
                } else if ("jdk.ThreadAllocationStatistics".equals(eventName)) {
                    threadStatsEvents = saturatedAdd(threadStatsEvents, 1L);
                }
            }
        }

        long fileBytes = Files.size(recordingPath);
        Duration actualDuration = profileStart == null
                ? Duration.ZERO
                : Duration.between(profileStart, profileEnd);
        StringBuilder report = new StringBuilder(4096);
        append(report, "OPTIMIZATIONFIX JFR MEMORY PROFILE");
        append(report, "Profile window: requested=" + requestedDuration + "s"
                + ", actual=" + String.format(Locale.ROOT, "%.1fs", Math.max(0.0D, actualDuration.toMillis() / 1000.0D))
                + ", stopReason=" + stopReason);
        append(report, "Recording file: " + recordingPath.toAbsolutePath()
                + ", size=" + formatBytes(fileBytes));
        append(report, "Allocation samples: events=" + allocationSamples
                + ", sampledWeight=" + formatBytes(sampledAllocationWeight)
                + ", uniqueClassGroups=" + byClass.size()
                + ", uniqueSiteGroups=" + bySite.size());
        append(report, "Top allocated object classes by JFR sample weight:");
        appendTop(report, byClass, 12);
        append(report, "Top allocation sites by first non-JDK stack frame:");
        appendTop(report, bySite, 15);
        append(report, "GC events=" + gcCount
                + ", totalGcDuration=" + formatDuration(gcDurationNanos)
                + ", longestReportedPause=" + formatDuration(longestPauseNanos)
                + ", lastHeapBeforeGC=" + formatBytes(lastHeapBeforeGc)
                + ", lastHeapAfterGC=" + formatBytes(lastHeapAfterGc));
        append(report, "ThreadAllocationStatistics events=" + threadStatsEvents);
        append(report, "Interpretation: ObjectAllocationSample.weight is a statistical sample weight, NOT an exact byte-by-byte allocation log. Compare proportions and hot stacks; do not treat it as current retained heap.");
        append(report, "Profiler overhead: allocation sampling with stack traces is enabled only during this requested short recording. It can affect timing; do not use the profile interval as an FPS/TPS benchmark.");
        append(report, "Next step: open the .jfr file with Java Mission Control or send the .jfr file and this report for analysis. No heap dump, forced GC, chunk unload or world modification was performed.");
        return report.toString();
    }

    private static String recordedClassName(RecordedEvent event) {
        try {
            if (event.hasField("objectClass")) {
                RecordedClass recordedClass = event.getClass("objectClass");
                if (recordedClass != null) {
                    return recordedClass.getName();
                }
            }
        } catch (RuntimeException ignored) {
        }
        return "<unknown>";
    }

    private static String findAllocationSite(RecordedEvent event) {
        try {
            RecordedStackTrace stackTrace = event.getStackTrace();
            if (stackTrace == null || stackTrace.getFrames().isEmpty()) {
                return "<stack trace unavailable>";
            }

            String firstFrame = null;
            List<RecordedFrame> frames = stackTrace.getFrames();
            for (RecordedFrame frame : frames) {
                RecordedMethod method = frame.getMethod();
                if (method == null || method.getType() == null) {
                    continue;
                }
                String className = method.getType().getName();
                String methodName = className + "." + method.getName();
                if (firstFrame == null) {
                    firstFrame = methodName;
                }
                if (!isJdkFrame(className)) {
                    return methodName;
                }
            }
            return firstFrame == null ? "<stack trace unavailable>" : firstFrame;
        } catch (RuntimeException ignored) {
            return "<stack trace unavailable>";
        }
    }

    private static boolean isJdkFrame(String className) {
        return className.startsWith("java.")
                || className.startsWith("javax.")
                || className.startsWith("jdk.")
                || className.startsWith("sun.")
                || className.startsWith("com.sun.")
                || className.startsWith("jdk.jfr.");
    }

    private static void appendTop(StringBuilder report, BoundedWeightCounter counter, int count) {
        List<Map.Entry<String, Long>> values = counter.top(count);
        if (values.isEmpty()) {
            append(report, "  No samples recorded.");
            return;
        }
        int index = 1;
        for (Map.Entry<String, Long> entry : values) {
            append(report, "  " + index++ + ". " + entry.getKey()
                    + " — " + formatBytes(entry.getValue()));
        }
    }

    private static void pruneOldProfiles() {
        try (var files = Files.list(PROFILE_DIRECTORY)) {
            List<Path> recordings = files
                    .filter(path -> path.getFileName().toString().endsWith(".jfr"))
                    .sorted(Comparator.comparing(JfrMemoryProfiler::lastModified))
                    .toList();
            int removeCount = Math.max(0, recordings.size() - MAX_PROFILE_FILES);
            for (int i = 0; i < removeCount; i++) {
                Path recording = recordings.get(i);
                Files.deleteIfExists(recording);
                String name = recording.getFileName().toString();
                Files.deleteIfExists(recording.resolveSibling(name.substring(0, name.length() - 4) + ".txt"));
            }
        } catch (IOException | SecurityException exception) {
            OptimizationFix.LOGGER.warn("[OPTIMIZATIONFIX-JFR] Could not prune old JFR files: {}", exception.toString());
        }
    }

    private static FileTime lastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path);
        } catch (IOException exception) {
            return FileTime.fromMillis(0L);
        }
    }

    private static long saturatedAdd(long first, long second) {
        if (second > Long.MAX_VALUE - first) {
            return Long.MAX_VALUE;
        }
        return first + second;
    }

    private static String formatBytes(long bytes) {
        if (bytes < 0L) {
            return "n/a";
        }
        if (bytes >= 1024L * 1024L * 1024L) {
            return String.format(Locale.ROOT, "%.2f GiB", bytes / 1073741824.0D);
        }
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.ROOT, "%.2f MiB", bytes / 1048576.0D);
        }
        if (bytes >= 1024L) {
            return String.format(Locale.ROOT, "%.2f KiB", bytes / 1024.0D);
        }
        return bytes + " B";
    }

    private static String formatDuration(long nanos) {
        return String.format(Locale.ROOT, "%.2f ms", Math.max(0L, nanos) / 1_000_000.0D);
    }

    private static String safeMessage(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.isBlank() ? "no detail" : message;
    }

    private static void append(StringBuilder builder, String line) {
        if (!builder.isEmpty()) {
            builder.append('\n');
        }
        builder.append(line);
    }
}
