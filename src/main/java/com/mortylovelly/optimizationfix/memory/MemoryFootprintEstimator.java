package com.mortylovelly.optimizationfix.memory;

import com.sun.management.HotSpotDiagnosticMXBean;

import java.lang.management.ManagementFactory;
import java.util.Locale;

/**
 * Conservative Java 17 HotSpot object-layout estimate.
 * This is a retained-object-graph estimate, not a measurement of freed heap bytes.
 */
public final class MemoryFootprintEstimator {
    private static final HotSpotDiagnosticMXBean HOTSPOT =
            ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);

    private static final boolean COMPRESSED_OOPS = readBooleanOption("UseCompressedOops", true);
    private static final boolean COMPRESSED_CLASS_POINTERS = readBooleanOption("UseCompressedClassPointers", true);
    private static final boolean COMPACT_STRINGS = readBooleanOption("CompactStrings", true);
    private static final int ALIGNMENT = Math.max(8, Math.min(256, readIntOption("ObjectAlignmentInBytes", 8)));
    private static final int REFERENCE_BYTES = COMPRESSED_OOPS ? 4 : 8;
    private static final int OBJECT_HEADER_BYTES = COMPRESSED_CLASS_POINTERS ? 12 : 16;
    private static final int ARRAY_HEADER_BYTES = OBJECT_HEADER_BYTES + 4;

    private MemoryFootprintEstimator() {
    }

    /**
     * Uses a UTF-16-sized payload estimate so the hot NBT lookup path does not
     * need to scan every character just to calculate a diagnostic counter.
     * With CompactStrings and Latin-1 text this intentionally overestimates.
     */
    public static long estimateStringGraphBytes(String value) {
        if (value == null) return 0L;
        long payloadBytes = (long) value.length() * 2L;
        long stringObject = align((long) OBJECT_HEADER_BYTES + REFERENCE_BYTES + 6L);
        long backingArray = align((long) ARRAY_HEADER_BYTES + payloadBytes);
        return stringObject + backingArray;
    }

    public static long estimateNbtStringGraphBytes(String value) {
        long nbtStringWrapper = align((long) OBJECT_HEADER_BYTES + REFERENCE_BYTES);
        return nbtStringWrapper + estimateStringGraphBytes(value);
    }

    public static String stringDeduplicationStatus() {
        return readStringOption("UseStringDeduplication", "unknown");
    }

    public static String layoutSummary() {
        return "estimatedLayout=Java17-HotSpot"
                + ", compressedOops=" + COMPRESSED_OOPS
                + ", compressedClassPointers=" + COMPRESSED_CLASS_POINTERS
                + ", compactStrings=" + COMPACT_STRINGS
                + ", stringPayloadEstimate=UTF16-upper-bound"
                + ", objectAlignment=" + ALIGNMENT
                + ", referenceBytes=" + REFERENCE_BYTES;
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0L) return "n/a";
        if (bytes >= 1024L * 1024L * 1024L) {
            return String.format(Locale.ROOT, "%.2f GiB", bytes / 1073741824.0);
        }
        return String.format(Locale.ROOT, "%.2f MiB", bytes / 1048576.0);
    }

    private static long align(long size) {
        long mask = ALIGNMENT - 1L;
        return (size + mask) & ~mask;
    }

    private static boolean readBooleanOption(String name, boolean fallback) {
        String value = readStringOption(name, null);
        return value == null ? fallback : Boolean.parseBoolean(value);
    }

    private static int readIntOption(String name, int fallback) {
        String value = readStringOption(name, null);
        if (value == null) return fallback;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static String readStringOption(String name, String fallback) {
        if (HOTSPOT == null) return fallback;
        try {
            return HOTSPOT.getVMOption(name).getValue();
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }
}
