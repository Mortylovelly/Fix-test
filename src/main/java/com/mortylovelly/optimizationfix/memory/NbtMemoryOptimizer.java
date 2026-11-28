package com.mortylovelly.optimizationfix.memory;

import net.minecraft.nbt.NbtString;
import java.util.concurrent.atomic.LongAdder;

public final class NbtMemoryOptimizer {
    private static volatile WeakValueInterner<NbtString> nbtStringInterner =
        new WeakValueInterner<>(4096, 128, NbtString::asString);
    private static volatile WeakValueInterner<String> nbtKeyInterner =
        new WeakValueInterner<>(4096, 128, value -> value);
    private static final LongAdder compactCompoundMapCount = new LongAdder();

    private NbtMemoryOptimizer() {
    }

    public static void configure(int maxEntries, int maxStringLength) {
        nbtStringInterner = new WeakValueInterner<>(
            maxEntries, maxStringLength, NbtString::asString
        );
        nbtKeyInterner = new WeakValueInterner<>(
            maxEntries, maxStringLength, value -> value
        );
    }

    public static NbtString deduplicateNbtString(NbtString value) {
        return nbtStringInterner.canonicalize(value);
    }

    public static String deduplicateNbtKey(String key) {
        return nbtKeyInterner.canonicalize(key);
    }

    public static void recordCompactCompoundMap() {
        compactCompoundMapCount.increment();
    }

    public static String getStatistics() {
        WeakValueInterner<NbtString> strings = nbtStringInterner;
        WeakValueInterner<String> keys = nbtKeyInterner;
        return "NBT string values: reused=" + strings.getReuseCount()
            + ", indexed=" + strings.getIndexedCount()
            + ", skipped=" + strings.getSkippedCount()
            + ", collisions=" + strings.getCollisionCount()
            + ", cacheEntries=" + strings.getEntryCount()
            + ", clearedWeakRefs=" + strings.getClearedReferenceCount()
            + "\nNBT compound keys: reused=" + keys.getReuseCount()
            + ", indexed=" + keys.getIndexedCount()
            + ", skipped=" + keys.getSkippedCount()
            + ", collisions=" + keys.getCollisionCount()
            + ", cacheEntries=" + keys.getEntryCount()
            + ", clearedWeakRefs=" + keys.getClearedReferenceCount()
            + "\nExperimental compact NBT maps created=" + compactCompoundMapCount.sum();
    }
}
