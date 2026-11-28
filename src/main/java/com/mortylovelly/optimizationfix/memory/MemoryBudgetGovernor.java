package com.mortylovelly.optimizationfix.memory;

import com.mortylovelly.optimizationfix.OptimizationFix;
import com.mortylovelly.optimizationfix.config.OptimizationFixConfig;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.chunk.ChunkManager;

import com.sun.management.HotSpotDiagnosticMXBean;
import com.sun.management.OperatingSystemMXBean;
import com.sun.management.ThreadMXBean;

import java.lang.management.BufferPoolMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryUsage;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.atomic.LongAdder;

/**
 * Low-frequency, read-only memory telemetry plus a narrowly scoped cache safety valve.
 *
 * It never requests GC, unloads chunks, changes view distance, touches other mods'
 * caches, or changes the world. The only automatic action is clearing this mod's
 * own bounded weak-value interner index once per high-pressure episode.
 */
public final class MemoryBudgetGovernor {
    private static final long WARNING_COOLDOWN_NANOS = Duration.ofSeconds(60).toNanos();
    private static final long REARM_HEAP_PERCENT = 80L;

    private static int ticksSinceSample;
    private static long lastWarningNanos;
    private static boolean cacheTrimmedForCurrentPressure;
    private static volatile String latestReport = "No server telemetry has been collected yet.";
    private static volatile double latestHeapFraction = -1.0D;

    private static final LongAdder automaticTrimCount = new LongAdder();
    private static final LongAdder manualTrimCount = new LongAdder();
    private static final LongAdder internerEntriesDropped = new LongAdder();

    private static long lastAllocatedBytes = -1L;
    private static long lastAllocationSampleNanos = -1L;
    private static String lastAllocationRate = "warming up";

    private static final ThreadMXBean THREAD_MX_BEAN = findThreadMxBean();
    private static volatile boolean allocationTrackingReady;
    private static volatile String allocationTrackingStatus = "not initialized";

    private MemoryBudgetGovernor() {
    }

    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(MemoryBudgetGovernor::onEndServerTick);
        OptimizationFix.LOGGER.info("Memory Budget Governor registered (read-only telemetry; no forced GC or chunk unloading).");
    }

    private static void onEndServerTick(MinecraftServer server) {
        if (!OptimizationFixConfig.memoryGovernorEnabled) {
            return;
        }

        int interval = OptimizationFixConfig.telemetryIntervalTicks;
        if (++ticksSinceSample < interval) {
            return;
        }
        ticksSinceSample = 0;

        String report = captureNow(server);
        double fraction = latestHeapFraction;
        MemoryPressurePolicy.Level level = MemoryPressurePolicy.classify(
                fraction,
                OptimizationFixConfig.heapWarningThreshold,
                OptimizationFixConfig.heapCriticalThreshold
        );

        if (fraction >= 0.0D && fraction <= OptimizationFixConfig.heapRearmThreshold) {
            cacheTrimmedForCurrentPressure = false;
        }

        if (level == MemoryPressurePolicy.Level.CRITICAL
                && OptimizationFixConfig.trimOwnCachesOnCritical
                && !cacheTrimmedForCurrentPressure) {
            long dropped = NbtMemoryOptimizer.trimOwnCaches();
            internerEntriesDropped.add(dropped);
            automaticTrimCount.increment();
            cacheTrimmedForCurrentPressure = true;
            OptimizationFix.LOGGER.warn(
                    "[OPTIMIZATIONFIX-GOVERNOR] Critical heap pressure: cleared {} entries from this mod's own bounded weak-value indexes. This does not clear NBT/game data or force GC.",
                    dropped
            );
        }

        long now = System.nanoTime();
        if (level != MemoryPressurePolicy.Level.NORMAL
                && level != MemoryPressurePolicy.Level.UNKNOWN
                && (lastWarningNanos == 0L || now - lastWarningNanos >= WARNING_COOLDOWN_NANOS)) {
            lastWarningNanos = now;
            logReport(level, report);
        }
    }

    /**
     * Captures a fresh snapshot. Called by /optimizationfix stats and the periodic sampler.
     */
    public static synchronized String captureNow(MinecraftServer server) {
        StringBuilder report = new StringBuilder(4096);
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        long used = heap == null ? -1L : heap.getUsed();
        long max = heap == null ? -1L : heap.getMax();
        double fraction = MemoryPressurePolicy.usageFraction(used, max);
        latestHeapFraction = fraction;

        String modVersion = FabricLoader.getInstance().getModContainer("optimizationfix")\n                .map(container -> container.getMetadata().getVersion().getFriendlyString())\n                .orElse("unknown");\n        append(report, "MEMORY BUDGET GOVERNOR (modVersion=" + modVersion + ")");
        append(report, "Heap: used=" + formatBytes(used)
                + ", committed=" + formatBytes(heap == null ? -1L : heap.getCommitted())
                + ", max=" + formatBytes(max)
                + ", usedPercent=" + formatPercent(fraction)
                + ", pressure=" + MemoryPressurePolicy.classify(
                        fraction,
                        OptimizationFixConfig.heapWarningThreshold,
                        OptimizationFixConfig.heapCriticalThreshold
                ));
        appendMemoryPools(report);
        appendBufferPools(report);
        appendSystemMemory(report);
        appendJvmRuntime(report);
        appendGc(report);
        appendAllocationRate(report);
        appendWorlds(report, server);
        appendModIntegrations(report);
        append(report, "Governor: enabled=" + OptimizationFixConfig.memoryGovernorEnabled
                + ", sampleIntervalTicks=" + OptimizationFixConfig.telemetryIntervalTicks
                + ", warningAt=" + Math.round(OptimizationFixConfig.heapWarningThreshold * 100.0D) + "%"
                + ", criticalAt=" + Math.round(OptimizationFixConfig.heapCriticalThreshold * 100.0D) + "%"
                + ", autoTrimOwnWeakIndexes=" + OptimizationFixConfig.trimOwnCachesOnCritical
                + ", autoTrimEpisodes=" + automaticTrimCount.sum()
                + ", manualTrims=" + manualTrimCount.sum()
                + ", internerIndexEntriesDropped=" + internerEntriesDropped.sum()
                + ", trimmedForCurrentPressure=" + cacheTrimmedForCurrentPressure);
        append(report, "Safety: no System.gc(), no chunk/entity unloading, no view-distance changes, no edits to other mods' caches or queues.");
        append(report, "Metric limits: loadedChunkSectionSlots is loadedChunks x dimensionVerticalSections, not a count of non-empty/allocated sections. ServerChunkManager pendingTasks is not the private C2ME executor queue.");
        append(report, "Process memory note: committed virtual memory is not Windows Working Set/RSS and must not be subtracted from heap used.");

        latestReport = report.toString();
        return latestReport;
    }

    public static String getLatestReport() {
        return latestReport;
    }

    public static synchronized long trimOwnCachesManually() {
        long dropped = NbtMemoryOptimizer.trimOwnCaches();
        internerEntriesDropped.add(dropped);
        manualTrimCount.increment();
        return dropped;
    }

    private static void appendMemoryPools(StringBuilder report) {
        append(report, "JVM memory pools:");
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            try {
                MemoryUsage usage = pool.getUsage();
                if (usage == null) {
                    continue;
                }
                append(report, "  " + pool.getName()
                        + ": used=" + formatBytes(usage.getUsed())
                        + ", committed=" + formatBytes(usage.getCommitted())
                        + ", max=" + formatBytes(usage.getMax()));
            } catch (RuntimeException exception) {
                append(report, "  " + pool.getName() + ": unavailable (" + exception.getClass().getSimpleName() + ")");
            }
        }
    }

    private static void appendBufferPools(StringBuilder report) {
        append(report, "Native buffer pools:");
        for (BufferPoolMXBean pool : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
            append(report, "  " + pool.getName()
                    + ": count=" + pool.getCount()
                    + ", memoryUsed=" + formatBytes(pool.getMemoryUsed())
                    + ", totalCapacity=" + formatBytes(pool.getTotalCapacity()));
        }
    }

    private static void appendSystemMemory(StringBuilder report) {
        java.lang.management.OperatingSystemMXBean base = ManagementFactory.getOperatingSystemMXBean();
        if (base instanceof OperatingSystemMXBean os) {
            try {
                long total = os.getTotalMemorySize();
                long free = os.getFreeMemorySize();
                append(report, "System physical RAM: total=" + formatBytes(total)
                        + ", free=" + formatBytes(free)
                        + ", used=" + formatPercent(MemoryPressurePolicy.usageFraction(total - free, total)));
            } catch (RuntimeException exception) {
                append(report, "System physical RAM: unavailable (" + exception.getClass().getSimpleName() + ")");
            }

            try {
                append(report, "JVM process committed virtual memory="
                        + formatBytes(os.getCommittedVirtualMemorySize())
                        + ", processCpuLoad=" + formatCpuLoad(os.getProcessCpuLoad()));
            } catch (RuntimeException exception) {
                append(report, "JVM process OS metrics: unavailable (" + exception.getClass().getSimpleName() + ")");
            }
        } else {
            append(report, "System physical RAM/process OS metrics: unsupported by this JVM.");
        }
    }

    private static void appendJvmRuntime(StringBuilder report) {
        Runtime runtime = Runtime.getRuntime();
        int threadCount = ManagementFactory.getThreadMXBean().getThreadCount();
        String nmt = readVmOption("NativeMemoryTracking");
        String dedup = readVmOption("UseStringDeduplication");
        append(report, "JVM runtime: processors=" + runtime.availableProcessors()
                + ", liveThreads=" + threadCount
                + ", NativeMemoryTracking=" + nmt
                + ", UseStringDeduplication=" + dedup);
    }

    private static void appendGc(StringBuilder report) {
        long count = 0L;
        long millis = 0L;
        StringBuilder collectors = new StringBuilder();
        for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            long c = Math.max(0L, collector.getCollectionCount());
            long t = Math.max(0L, collector.getCollectionTime());
            count += c;
            millis += t;
            if (!collectors.isEmpty()) {
                collectors.append(" | ");
            }
            collectors.append(collector.getName()).append('=').append(c).append('/').append(t).append("ms");
        }
        append(report, "GC totals since JVM start: " + count + " collections, " + millis + "ms; {" + collectors + "}");
    }

    private static void appendAllocationRate(StringBuilder report) {
        if (!OptimizationFixConfig.trackThreadAllocations) {
            append(report, "Allocation rate: disabled in config.");
            return;
        }

        long now = System.nanoTime();
        long allocated = readLiveThreadAllocatedBytes();
        if (allocated < 0L) {
            append(report, "Allocation rate: unavailable (" + allocationTrackingStatus + ").");
            return;
        }

        if (lastAllocatedBytes >= 0L && lastAllocationSampleNanos > 0L && now > lastAllocationSampleNanos) {
            long delta = allocated - lastAllocatedBytes;
            long elapsed = now - lastAllocationSampleNanos;
            if (delta >= 0L) {
                double bytesPerSecond = delta * 1_000_000_000.0D / elapsed;
                lastAllocationRate = formatBytesPerSecond(bytesPerSecond)
                        + " (approx. live-thread counters; lower bound if threads exited)";
            } else {
                lastAllocationRate = "warming up after thread-counter reset";
            }
        } else {
            lastAllocationRate = "warming up";
        }

        lastAllocatedBytes = allocated;
        lastAllocationSampleNanos = now;
        append(report, "Java allocation rate: " + lastAllocationRate
                + ", cumulativeLiveThreadAllocated=" + formatBytes(allocated)
                + ", tracking=" + allocationTrackingStatus);
    }

    private static long readLiveThreadAllocatedBytes() {
        if (THREAD_MX_BEAN == null || !THREAD_MX_BEAN.isThreadAllocatedMemorySupported()) {
            allocationTrackingStatus = "ThreadMXBean allocation counters unsupported";
            return -1L;
        }

        if (!allocationTrackingReady) {
            synchronized (MemoryBudgetGovernor.class) {
                if (!allocationTrackingReady) {
                    try {
                        if (!THREAD_MX_BEAN.isThreadAllocatedMemoryEnabled()) {
                            THREAD_MX_BEAN.setThreadAllocatedMemoryEnabled(true);
                        }
                        allocationTrackingStatus = "enabled";
                    } catch (SecurityException | UnsupportedOperationException exception) {
                        allocationTrackingStatus = "could not enable: " + exception.getClass().getSimpleName();
                        return -1L;
                    }
                    allocationTrackingReady = true;
                }
            }
        }

        try {
            long[] ids = THREAD_MX_BEAN.getAllThreadIds();
            long[] values = THREAD_MX_BEAN.getThreadAllocatedBytes(ids);
            long total = 0L;
            for (long value : values) {
                if (value > 0L) {
                    total = total > Long.MAX_VALUE - value ? Long.MAX_VALUE : total + value;
                }
            }
            return total;
        } catch (RuntimeException exception) {
            allocationTrackingStatus = "read failed: " + exception.getClass().getSimpleName();
            return -1L;
        }
    }

    private static ThreadMXBean findThreadMxBean() {
        java.lang.management.ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        return bean instanceof ThreadMXBean threadBean ? threadBean : null;
    }

    private static void appendWorlds(StringBuilder report, MinecraftServer server) {
        if (server == null) {
            append(report, "World/chunk telemetry: unavailable (no server context).");
            return;
        }

        append(report, "World/chunk telemetry:");
        long totalLoadedChunks = 0L;
        long totalPendingTasks = 0L;
        int dimensionCount = 0;
        for (ServerWorld world : server.getWorlds()) {
            dimensionCount++;
            try {
                ChunkManager chunks = world.getChunkManager();
                int loaded = chunks.getLoadedChunkCount();
                int pending = world.getChunkManager().getPendingTasks();
                int verticalSections = world.countVerticalSections();
                long sectionSlots = (long) loaded * (long) verticalSections;
                totalLoadedChunks += loaded;
                totalPendingTasks += pending;

                append(report, "  " + world.getRegistryKey().getValue()
                        + ": loadedChunks=" + loaded
                        + ", pendingChunkManagerTasks=" + pending
                        + ", minY=" + world.getBottomY()
                        + ", maxYExclusive=" + world.getTopY()
                        + ", verticalSectionsPerChunk=" + verticalSections
                        + ", loadedChunkSectionSlots=" + sectionSlots);
            } catch (RuntimeException exception) {
                append(report, "  " + world.getRegistryKey().getValue()
                        + ": unavailable (" + exception.getClass().getSimpleName() + ")");
            }
        }
        append(report, "World totals: dimensions=" + dimensionCount
                + ", loadedChunks=" + totalLoadedChunks
                + ", pendingChunkManagerTasks=" + totalPendingTasks);
    }

    private static void appendModIntegrations(StringBuilder report) {
        append(report, "Detected mod versions (diagnostics only):"
                + " ModernFix=" + modVersion("modernfix")
                + ", FerriteCore=" + modVersion("ferritecore")
                + ", C2ME=" + modVersion("c2me")
                + ", DistantHorizons=" + modVersion("distanthorizons")
                + ", BigGlobe=" + modVersion("bigglobe"));
        append(report, "Integration boundary: DH LOD cache size and C2ME executor queue are not modified or claimed as measured; only public vanilla server chunk-manager counters are sampled.");
    }

    private static String modVersion(String modId) {
        return FabricLoader.getInstance().getModContainer(modId)
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElse("not installed");
    }

    private static String readVmOption(String name) {
        try {
            HotSpotDiagnosticMXBean bean =
                    ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
            return bean == null ? "unavailable" : bean.getVMOption(name).getValue();
        } catch (RuntimeException exception) {
            return "unavailable";
        }
    }

    private static void logReport(MemoryPressurePolicy.Level level, String report) {
        OptimizationFix.LOGGER.warn("[OPTIMIZATIONFIX-GOVERNOR] Heap pressure level={}", level);
        for (String line : report.split("\\R")) {
            OptimizationFix.LOGGER.warn("[OPTIMIZATIONFIX-GOVERNOR] {}", line);
        }
    }

    private static void append(StringBuilder builder, String line) {
        if (!builder.isEmpty()) {
            builder.append('\n');
        }
        builder.append(line);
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

    private static String formatBytesPerSecond(double bytesPerSecond) {
        if (!Double.isFinite(bytesPerSecond) || bytesPerSecond < 0.0D) {
            return "n/a";
        }
        return formatBytes((long) Math.min(Long.MAX_VALUE, bytesPerSecond)) + "/s";
    }

    private static String formatPercent(double fraction) {
        return fraction < 0.0D
                ? "n/a"
                : String.format(Locale.ROOT, "%.1f%%", Math.max(0.0D, Math.min(100.0D, fraction * 100.0D)));
    }

    private static String formatCpuLoad(double load) {
        return load < 0.0D ? "n/a"
                : String.format(Locale.ROOT, "%.1f%%", Math.max(0.0D, Math.min(100.0D, load * 100.0D)));
    }
}
