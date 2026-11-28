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
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Short, manually-triggered JFR profiler.
 *
 * Allocation mode samples allocation pressure.
 * Retained mode additionally asks JFR for class counts/sizes after real GCs.
 * Neither mode requests a GC or takes a heap dump.
 */
public final class JfrMemoryProfiler {
    public static final int DEFAULT_DURATION_SECONDS = 60;
    public static final int MIN_DURATION_SECONDS = 15;
    public static final int MAX_DURATION_SECONDS = 180;
    public static final int MAX_RETAINED_DURATION_SECONDS = 90;

    private static final long MAX_RECORDING_BYTES = 128L * 1024L * 1024L;
    private static final int MAX_PROFILE_FILES = 5;
    private static final DateTimeFormatter FILE_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS", Locale.ROOT);
    private static final Path PROFILE_DIRECTORY = FabricLoader.getInstance().getGameDir()
            .resolve("logs").resolve("optimizationfix").resolve("profiles");

    private enum ProfileMode {
        ALLOCATIONS("allocations"),
        RETAINED("retained");

        private final String fileSuffix;

        ProfileMode(String fileSuffix) {
            this.fileSuffix = fileSuffix;
        }
    }

    private static Recording activeRecording;
    private static long stopAtNanos;
    private static Instant startedAt;
    private static int activeDurationSeconds;
    private static ProfileMode activeMode;
    private static boolean activeRetainedEventEnabled;
    private static boolean finalizing;

    private JfrMemoryProfiler() {
    }

    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(server -> tick());
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> stop("server stopping"));
    }

    public static synchronized String start(int requestedSeconds) {
        return startInternal(requestedSeconds, ProfileMode.ALLOCATIONS);
    }

    public static synchronized String startRetained(int requestedSeconds) {
        return startInternal(requestedSeconds, ProfileMode.RETAINED);
    }

    private static String startInternal(int requestedSeconds, ProfileMode mode) {
        int maximum = mode == ProfileMode.RETAINED
                ? MAX_RETAINED_DURATION_SECONDS
                : MAX_DURATION_SECONDS;
        int seconds = Math.max(MIN_DURATION_SECONDS, Math.min(maximum, requestedSeconds));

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
        boolean retainedEventEnabled = false;
        try {
            recording = new Recording();
            recording.setName("OptimizationFix-Memory-" + mode.fileSuffix + "-"
                    + FILE_TIME.format(LocalDateTime.now()));
            // Keep the bounded recording in memory while it is active. The 128 MiB cap\n            // bounds this temporary profiler overhead and avoids relying on the\n            // external JFR disk repository during a long-running game session.\n            recording.setToDisk(false);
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

            if (mode == ProfileMode.RETAINED) {
                try {
                    // This detailed event is disabled in standard JFR settings.
                    // Enabling it is intentional and limited to this short manual mode.
                    recording.enable("jdk.ObjectCountAfterGC");
                    retainedEventEnabled = true;
                } catch (IllegalArgumentException | SecurityException exception) {
                    OptimizationFix.LOGGER.warn(
                            "[OPTIMIZATIONFIX-JFR] ObjectCountAfterGC is unavailable in this JVM: {}",
                            exception.toString()
                    );
                }
            }

            recording.start();
            activeRecording = recording;
            startedAt = Instant.now();
            activeDurationSeconds = seconds;
            activeMode = mode;
            activeRetainedEventEnabled = retainedEventEnabled;
            stopAtNanos = System.nanoTime() + Duration.ofSeconds(seconds).toNanos();

            OptimizationFix.LOGGER.warn(
                    "[OPTIMIZATIONFIX-JFR] Started bounded JFR {} profile: duration={}s, maxRecordingSize={} MiB, allocationSamples=150/s, ObjectCountAfterGC={}",
                    mode.fileSuffix,
                    seconds,
                    MAX_RECORDING_BYTES / 1048576L,
                    retainedEventEnabled
            );

            if (mode == ProfileMode.RETAINED) {
                return "JFR RETAINED profile started for " + seconds + " seconds. It additionally records class counts/sizes after real GC events; this detailed event can add GC overhead. No GC is forced. Stop with /optimizationfix profile stop.";
            }
            return "JFR allocation profile started for " + seconds + " seconds. It records allocation samples and GC events; expect some profiling overhead. Stop early with /optimizationfix profile stop.";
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
        ProfileMode mode = activeMode == null ? ProfileMode.ALLOCATIONS : activeMode;
        boolean retainedEventEnabled = activeRetainedEventEnabled;
        startedAt = null;
        activeDurationSeconds = 0;
        activeMode = null;
        activeRetainedEventEnabled = false;
        finalizing = true;

        Thread worker = new Thread(
                () -> finalizeRecording(recording, profileStart, durationSeconds, mode,
                        retainedEventEnabled, reason),
                "OptimizationFix-JFR-Finalizer"
        );
        worker.setDaemon(true);
        worker.start();

        return "JFR " + mode.fileSuffix + " profile stop requested (" + reason
                + "). The bounded recording is being saved and analyzed on a worker thread; "
                + "the summary will be written to logs/minecraft-ai-agent/custom/latest.log.";
    }

    public static synchronized String status() {
        if (activeRecording != null) {
            long remainingNanos = Math.max(0L, stopAtNanos - System.nanoTime());
            long remainingSeconds = (remainingNanos + 999_999_999L) / 1_000_000_000L;
            long recordingSize = activeRecording.getSize();
            String mode = activeMode == null ? "unknown" : activeMode.fileSuffix;
            return "JFR profile RUNNING: mode=" + mode
                    + ", remaining=" + remainingSeconds
                    + "s, configuredDuration=" + activeDurationSeconds
                    + "s, ObjectCountAfterGC=" + activeRetainedEventEnabled
                    + ", repositorySize=" + formatBytes(recordingSize)
                    + ", maximum=" + formatBytes(MAX_RECORDING_BYTES);
        }
        return finalizing ? "JFR profile FINALIZING: writing .jfr file and analyzing its samples."
                : "JFR profile IDLE.";
    }

    private static void finalizeRecording(
            Recording recording,
            Instant profileStart,
            int durationSeconds,
            ProfileMode mode,
            boolean retainedEventEnabled,
            String reason
    ) {
        Path recordingPath = null;
        try {
            Files.createDirectories(PROFILE_DIRECTORY);
            String baseName = "optimizationfix-" + mode.fileSuffix + "-"
                    + FILE_TIME.format(LocalDateTime.now());
            recordingPath = PROFILE_DIRECTORY.resolve(baseName + ".jfr");
            Path reportPath = PROFILE_DIRECTORY.resolve(baseName + ".txt");

            long repositorySizeBeforeStop = recording.getSize();
            jdk.jfr.RecordingState stateBeforeStop = recording.getState();
            try {
                if (stateBeforeStop == jdk.jfr.RecordingState.RUNNING) {
                    recording.stop();
                }
            } catch (IllegalStateException exception) {
                OptimizationFix.LOGGER.warn(
                        "[OPTIMIZATIONFIX-JFR] Recording.stop reported state change during finalization: {}",
                        exception.toString()
                );
            }
            long repositorySizeAfterStop = recording.getSize();
            long exportedBytes = JfrRecordingExporter.dumpVerified(recording, recordingPath);
            OptimizationFix.LOGGER.warn(
                    "[OPTIMIZATIONFIX-JFR] Export verified: stateBeforeStop={}, repositoryBytesBeforeStop={}, repositoryBytesAfterStop={}, exportedBytes={}, mode={}",
                    stateBeforeStop, repositorySizeBeforeStop, repositorySizeAfterStop, exportedBytes, mode.fileSuffix
            );
            recording.close();

            String report = analyze(recordingPath, profileStart, Instant.now(),
                    durationSeconds, mode, retainedEventEnabled, reason);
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
            ProfileMode mode,
            boolean retainedEventEnabled,
            String stopReason
    ) throws IOException {
        long inputBytes = Files.isRegularFile(recordingPath) ? Files.size(recordingPath) : 0L;
        if (inputBytes <= 0L) {
            throw new IOException("Refusing to analyze empty or missing JFR recording: "
                    + recordingPath.toAbsolutePath() + " (bytes=" + inputBytes + ")");
        }

        BoundedWeightCounter byClass = new BoundedWeightCounter(4096);
        BoundedWeightCounter bySite = new BoundedWeightCounter(4096);
        ClassCensusSnapshot retainedCensus = new ClassCensusSnapshot();

        long allocationSamples = 0L;
        long sampledAllocationWeight = 0L;
        long gcCount = 0L;
        long gcDurationNanos = 0L;
        long longestPauseNanos = 0L;
        GcHeapTrend gcHeapTrend = new GcHeapTrend();
        long threadStatsEvents = 0L;
        long retainedCensusRows = 0L;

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
                    if (event.hasField("gcId") && event.hasField("when") && event.hasField("heapUsed")) {
                        gcHeapTrend.add(
                                event.getInt("gcId"),
                                event.getString("when"),
                                event.getLong("heapUsed")
                        );
                    }
                } else if ("jdk.ThreadAllocationStatistics".equals(eventName)) {
                    threadStatsEvents = saturatedAdd(threadStatsEvents, 1L);
                } else if ("jdk.ObjectCountAfterGC".equals(eventName)) {
                    retainedCensusRows = saturatedAdd(retainedCensusRows, 1L);
                    if (event.hasField("gcId") && event.hasField("count") && event.hasField("totalSize")) {
                        int gcId = event.getInt("gcId");
                        long count = Math.max(0L, event.getLong("count"));
                        long bytes = Math.max(0L, event.getLong("totalSize"));
                        retainedCensus.add(gcId, recordedClassName(event), count, bytes);
                    }
                }
            }
        }

        long fileBytes = Files.size(recordingPath);
        Duration actualDuration = profileStart == null
                ? Duration.ZERO
                : Duration.between(profileStart, profileEnd);
        StringBuilder report = new StringBuilder(5120);
        append(report, "OPTIMIZATIONFIX JFR MEMORY PROFILE");
        append(report, "Mode: " + mode.fileSuffix);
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
                + ", longestReportedPause=" + formatDuration(longestPauseNanos));
        appendGcHeapTrend(report, gcHeapTrend);
        append(report, "ThreadAllocationStatistics events=" + threadStatsEvents);

        if (mode == ProfileMode.RETAINED) {
            append(report, "ObjectCountAfterGC: enabled=" + retainedEventEnabled
                    + ", eventRowsRead=" + retainedCensusRows
                    + ", snapshotsRetained=" + retainedCensus.snapshotCount()
                    + ", firstGcId=" + (retainedCensus.firstGcId() < 0 ? "none" : retainedCensus.firstGcId())
                    + ", latestGcId=" + (retainedCensus.latestGcId() < 0 ? "none" : retainedCensus.latestGcId())
                    + ", classGroupsLatest=" + retainedCensus.classGroups()
                    + ", instancesLatest=" + retainedCensus.totalInstances()
                    + ", bytesLatest=" + formatBytes(retainedCensus.totalBytes())
                    + ", instancesDeltaFirstToLatest=" + formatSignedCount(retainedCensus.instanceDelta())
                    + ", bytesDeltaFirstToLatest=" + formatSignedBytes(retainedCensus.byteDelta()));
            append(report, "Top classes by bytes in the latest post-GC class census:");
            appendCensusTop(report, retainedCensus.topClassesByBytes(15), false);
            append(report, "Top classes by instance count in the latest post-GC class census:");
            appendCensusTop(report, retainedCensus.topClassesByInstances(12), true);
            if (!retainedEventEnabled) {
                append(report, "Retained census unavailable: this JVM did not expose jdk.ObjectCountAfterGC.");
            } else if (retainedCensusRows == 0L) {
                append(report, "No ObjectCountAfterGC rows were recorded. No suitable GC occurred during the window, or this collector/JVM did not emit the detailed census. The profiler did not request a GC.");
            } else {
                append(report, "Retained census keeps up to four separate GC-id snapshots. Deltas compare the oldest retained snapshot with the newest; snapshots are never summed. This short-window change is not proof of a leak and does not provide GC-root paths.");
            }
        }

        append(report, "Interpretation: ObjectAllocationSample.weight is a statistical sample weight, NOT an exact byte-by-byte allocation log. Compare proportions and hot stacks; do not treat it as current retained heap.");
        append(report, "Interpretation: ObjectCountAfterGC rows are the JVM's per-class counts and byte sizes after actual GCs. The retained mode compares up to four distinct snapshots without summing them; a positive delta is only a lead for further investigation, not proof of a leak, per-mod attribution or a GC-root/reference path.");
        append(report, "Profiler overhead: allocation sampling with stack traces is enabled only during this requested short recording. Retained mode additionally enables a detailed per-class census after real GC events and can add GC pause/CPU overhead. Do not use either profile as an FPS/TPS benchmark.");
        append(report, "No heap dump, forced garbage collection, chunk unload or world modification was performed.");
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

    private static void appendGcHeapTrend(StringBuilder report, GcHeapTrend trend) {
        append(report, "GCHeapSummary snapshots paired by gcId:");
        append(report, "  rows: beforeGC=" + trend.beforeEvents()
                + ", afterGC=" + trend.afterEvents()
                + ", pairedGcIds=" + trend.pairedGcSnapshots()
                + ", trackedGcIds=" + trend.trackedGcIds()
                + " (maximum retained=" + GcHeapTrend.MAX_TRACKED_GCS + ")");
        if (trend.afterGcSnapshots() == 0) {
            append(report, "  No post-GC heap usage snapshot was recorded in this profile.");
            return;
        }

        append(report, "  first after-GC: gcId=" + trend.firstAfterGcId()
                + ", heapUsed=" + formatBytes(trend.firstAfterGcUsage()));
        append(report, "  latest after-GC: gcId=" + trend.latestAfterGcId()
                + ", heapUsed=" + formatBytes(trend.latestAfterGcUsage()));
        append(report, "  first-to-latest change=" + formatSignedBytes(trend.firstToLatestDelta())
                + ", minimumAfterGC=" + formatBytes(trend.minimumAfterGcUsage())
                + ", maximumAfterGC=" + formatBytes(trend.maximumAfterGcUsage()));
        if (trend.afterGcSnapshots() == 1) {
            append(report, "  Only one after-GC snapshot exists; a trend cannot be calculated.");
        } else {
            append(report, "  Trend scope: " + trend.afterGcSnapshots()
                    + " post-GC snapshots in the retained GC-id window.");
        }
        append(report, "  This is total heap usage after each recorded GC, not old-generation-only live set. "
                + "Different GC types can produce different values; one profile is not proof of a memory leak.");
    }

    private static void appendCensusTop(
            StringBuilder report,
            List<Map.Entry<String, Long>> values,
            boolean instanceCount
    ) {
        if (values.isEmpty()) {
            append(report, "  No census rows available.");
            return;
        }
        int index = 1;
        for (Map.Entry<String, Long> entry : values) {
            String amount = instanceCount
                    ? Long.toString(entry.getValue()) + " instances"
                    : formatBytes(entry.getValue());
            append(report, "  " + index++ + ". " + entry.getKey() + " — " + amount);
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

    private static String formatSignedCount(long count) {
        if (count > 0L) {
            return "+" + count;
        }
        return Long.toString(count);
    }

    private static String formatSignedBytes(long bytes) {
        if (bytes > 0L) {
            return "+" + formatBytes(bytes);
        }
        if (bytes < 0L) {
            return "-" + formatBytes(-bytes);
        }
        return "0 B";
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
