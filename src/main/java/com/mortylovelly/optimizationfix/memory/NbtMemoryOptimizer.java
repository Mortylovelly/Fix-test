package com.mortylovelly.optimizationfix.memory;

import com.mortylovelly.optimizationfix.config.OptimizationFixConfig;
import net.minecraft.nbt.NbtString;
import net.fabricmc.loader.api.FabricLoader;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryUsage;
import java.util.Locale;
import java.util.concurrent.atomic.LongAdder;

public final class NbtMemoryOptimizer {
    private static volatile WeakValueInterner<NbtString> nbtStringInterner = createStringInterner(4096, 128);
    private static volatile WeakValueInterner<String> nbtKeyInterner = createKeyInterner(4096, 128);
    private static final LongAdder compactCompoundMapCount = new LongAdder();
    private static final LongAdder promotedCompoundMapCount = new LongAdder();
    private static final LongAdder ownCacheTrimCount = new LongAdder();
    private static final LongAdder ownCacheEntriesDropped = new LongAdder();

    private NbtMemoryOptimizer() {
    }

    public static void configure(int maxEntries, int maxStringLength) {
        nbtStringInterner = createStringInterner(maxEntries, maxStringLength);
        nbtKeyInterner = createKeyInterner(maxEntries, maxStringLength);
    }

    private static WeakValueInterner<NbtString> createStringInterner(int maxEntries, int maxStringLength) {
        return new WeakValueInterner<>(
                maxEntries,
                maxStringLength,
                NbtString::asString,
                MemoryFootprintEstimator::estimateNbtStringGraphBytes
        );
    }

    private static WeakValueInterner<String> createKeyInterner(int maxEntries, int maxStringLength) {
        return new WeakValueInterner<>(
                maxEntries,
                maxStringLength,
                value -> value,
                MemoryFootprintEstimator::estimateStringGraphBytes
        );
    }

    /** Called at the HEAD of NbtString.of, before vanilla allocates the NbtString wrapper. */
    public static NbtString findNbtString(String value) {
        return value == null ? null : nbtStringInterner.find(value);
    }

    /** Called at RETURN of NbtString.of to register the newly constructed value or resolve a race. */
    public static NbtString indexNbtString(NbtString value) {
        return nbtStringInterner.indexOrGet(value);
    }

    public static String deduplicateNbtKey(String key) {
        String existing = nbtKeyInterner.find(key);
        return existing != null ? existing : nbtKeyInterner.indexOrGet(key);
    }

    /**
     * Safely drops only weak lookup-index entries owned by Optimization Fix.
     * It does not delete NBT values, world data, or references held by Minecraft.
     */
    public static long trimOwnCaches() {
        WeakValueInterner<NbtString> strings = nbtStringInterner;
        WeakValueInterner<String> keys = nbtKeyInterner;
        long dropped = strings.clearEntries() + keys.clearEntries();
        ownCacheTrimCount.increment();
        ownCacheEntriesDropped.add(dropped);
        return dropped;
    }

    public static void recordCompactCompoundMap() {
        compactCompoundMapCount.increment();
    }

    public static void recordCompactCompoundMapPromotion() {
        promotedCompoundMapCount.increment();
    }

    public static String getStatistics() {
        WeakValueInterner<NbtString> strings = nbtStringInterner;
        WeakValueInterner<String> keys = nbtKeyInterner;
        StringBuilder report = new StringBuilder(2600);

        String modVersion = FabricLoader.getInstance().getModContainer("optimizationfix")\n                .map(container -> container.getMetadata().getVersion().getFriendlyString())\n                .orElse("unknown");\n        append(report, "OPTIMIZATIONFIX MEMORY REPORT (modVersion=" + modVersion + ")");
        append(report, "Effective switches: nbtStringValues=" + OptimizationFixConfig.deduplicateNbtStrings
                + ", nbtCompoundKeys=" + OptimizationFixConfig.deduplicateNbtKeys
                + " (configured=" + OptimizationFixConfig.deduplicateNbtKeysConfigured + ")"
                + ", compactAdaptiveMaps=" + OptimizationFixConfig.compactNbtCompoundMaps
                + " (configured=" + OptimizationFixConfig.compactNbtCompoundMapsConfigured + ")");
        append(report, "NBT strings: lookups=" + strings.getLookupCount()
                + ", preFactoryHits=" + strings.getLookupHitCount()
                + ", misses=" + strings.getLookupMissCount()
                + ", wrapperAllocationsAvoided=" + strings.getLookupHitCount()
                + ", lateRaceReuses=" + strings.getLateRaceReuseCount()
                + ", indexed=" + strings.getIndexedCount()
                + ", collisions=" + strings.getCollisionCount()
                + ", skipped=" + strings.getSkippedCount()
                + ", liveCacheEntries=" + strings.getLiveEntryCount()
                + ", clearedWeakRefs=" + strings.getClearedReferenceCount());
        append(report, "NBT compound keys: lookups=" + keys.getLookupCount()
                + ", hits=" + keys.getLookupHitCount()
                + ", misses=" + keys.getLookupMissCount()
                + ", lateRaceReuses=" + keys.getLateRaceReuseCount()
                + ", indexed=" + keys.getIndexedCount()
                + ", collisions=" + keys.getCollisionCount()
                + ", skipped=" + keys.getSkippedCount()
                + ", liveCacheEntries=" + keys.getLiveEntryCount()
                + ", clearedWeakRefs=" + keys.getClearedReferenceCount());
        append(report, "Estimated duplicate object graph not retained cumulatively: NBT strings="
                + MemoryFootprintEstimator.formatBytes(strings.getEstimatedAvoidedBytes())
                + ", compound keys=" + MemoryFootprintEstimator.formatBytes(keys.getEstimatedAvoidedBytes())
                + ", combined=" + MemoryFootprintEstimator.formatBytes(
                        strings.getEstimatedAvoidedBytes() + keys.getEstimatedAvoidedBytes()));
        append(report, "Adaptive NBT maps: compact maps created=" + compactCompoundMapCount.sum()
                + ", promoted to hash maps=" + promotedCompoundMapCount.sum()
                + ", promotion threshold=8 distinct keys");
        append(report, "Own weak-index trims: count=" + ownCacheTrimCount.sum()
                + ", index entries dropped=" + ownCacheEntriesDropped.sum()
                + " (weak values/data remain owned by normal game references)");
        append(report, "ModernFix: detected=" + OptimizationFixConfig.modernFixDetected
                + ", nbt_memory_usage=" + OptimizationFixConfig.modernFixNbtMemoryUsage
                + ", source=" + OptimizationFixConfig.modernFixCompatibilitySource
                + ", duplicate key/map mixins suppressed=" + OptimizationFixConfig.modernFixNbtMemoryUsage);
        append(report, "JVM string deduplication (UseStringDeduplication)="
                + MemoryFootprintEstimator.stringDeduplicationStatus());
        append(report, MemoryFootprintEstimator.layoutSummary());
        append(report, getJvmMemorySummary());
        append(report, "Interpretation: wrapperAllocationsAvoided is an exact count of NbtString wrappers skipped by the pre-factory cache hit.");
        append(report, "Estimated duplicate bytes are a cumulative approximate retained-object-graph estimate, NOT measured freed RAM or current heap reduction.");
        append(report, "No forced garbage collection was requested; world data, gameplay, entity ticks and rendering are not modified.");
        return report.toString();
    }

    private static String getJvmMemorySummary() {
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        long gcCount = 0L;
        long gcMillis = 0L;
        StringBuilder collectors = new StringBuilder();
        for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            long count = Math.max(0L, collector.getCollectionCount());
            long time = Math.max(0L, collector.getCollectionTime());
            gcCount += count;
            gcMillis += time;
            if (!collectors.isEmpty()) collectors.append(" | ");
            collectors.append(collector.getName()).append('=').append(count).append('/').append(time).append("ms");
        }

        String oldGen = "n/a";
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            String name = pool.getName() == null ? "" : pool.getName().toLowerCase(Locale.ROOT);
            if (name.contains("old") || name.contains("tenured")) {
                MemoryUsage usage = pool.getUsage();
                if (usage != null) oldGen = MemoryFootprintEstimator.formatBytes(usage.getUsed())
                        + "/" + MemoryFootprintEstimator.formatBytes(usage.getCommitted());
                break;
            }
        }

        return "JVM heap: used=" + MemoryFootprintEstimator.formatBytes(heap.getUsed())
                + ", committed=" + MemoryFootprintEstimator.formatBytes(heap.getCommitted())
                + ", max=" + MemoryFootprintEstimator.formatBytes(heap.getMax())
                + ", oldGen=" + oldGen
                + ", GC total=" + gcCount + " collections/" + gcMillis + "ms"
                + ", collectors={" + collectors + "}";
    }

    private static void append(StringBuilder builder, String line) {
        if (!builder.isEmpty()) builder.append('\n');
        builder.append(line);
    }
}
