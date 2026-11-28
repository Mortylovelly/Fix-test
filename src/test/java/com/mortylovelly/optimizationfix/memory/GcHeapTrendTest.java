package com.mortylovelly.optimizationfix.memory;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GcHeapTrendTest {
    @Test
    void pairsBeforeAndAfterRowsByGcIdAndComputesThePostGcChange() {
        GcHeapTrend trend = new GcHeapTrend();

        // Deliberately interleave phases and GC ids. Pairing must use gcId,
        // not the order in which the rows happen to be read.
        trend.add(11, "Before GC", 1_000L);
        trend.add(10, "After GC", 300L);
        trend.add(11, "After GC", 700L);
        trend.add(10, "Before GC", 450L);

        assertEquals(2, trend.trackedGcIds());
        assertEquals(2, trend.beforeGcSnapshots());
        assertEquals(2, trend.afterGcSnapshots());
        assertEquals(2, trend.pairedGcSnapshots());
        assertEquals(10, trend.firstAfterGcId());
        assertEquals(11, trend.latestAfterGcId());
        assertEquals(300L, trend.firstAfterGcUsage());
        assertEquals(700L, trend.latestAfterGcUsage());
        assertEquals(1_000L, trend.latestBeforeGcUsage());
        assertEquals(400L, trend.firstToLatestDelta());
        assertEquals(300L, trend.minimumAfterGcUsage());
        assertEquals(700L, trend.maximumAfterGcUsage());
    }

    @Test
    void allowsIncompleteGcPairsWithoutCombiningDifferentCollections() {
        GcHeapTrend trend = new GcHeapTrend();
        trend.add(4, "Before GC", 900L);
        trend.add(5, "After GC", 500L);

        assertEquals(2, trend.trackedGcIds());
        assertEquals(0, trend.pairedGcSnapshots());
        assertEquals(1, trend.beforeGcSnapshots());
        assertEquals(1, trend.afterGcSnapshots());
        assertEquals(900L, trend.latestBeforeGcUsage());
        assertEquals(500L, trend.latestAfterGcUsage());
    }

    @Test
    void retainsOnlyTheNewestGcIds() {
        GcHeapTrend trend = new GcHeapTrend();
        int lastGcId = GcHeapTrend.MAX_TRACKED_GCS + 9;
        for (int gcId = 0; gcId <= lastGcId; gcId++) {
            trend.add(gcId, "Before GC", gcId * 100L);
            trend.add(gcId, "After GC", gcId * 90L);
        }

        assertEquals(GcHeapTrend.MAX_TRACKED_GCS, trend.trackedGcIds());
        assertEquals(10, trend.firstAfterGcId());
        assertEquals(lastGcId, trend.latestAfterGcId());
        assertEquals(GcHeapTrend.MAX_TRACKED_GCS, trend.afterGcSnapshots());
    }

    @Test
    void ignoresInvalidIdsValuesAndUnknownPhases() {
        GcHeapTrend trend = new GcHeapTrend();
        trend.add(-1, "After GC", 100L);
        trend.add(1, "After GC", -1L);
        trend.add(2, "Unrecognized phase", 200L);
        trend.add(3, null, 300L);

        assertEquals(0, trend.trackedGcIds());
        assertEquals(0L, trend.beforeEvents());
        assertEquals(0L, trend.afterEvents());
        assertEquals(-1L, trend.latestAfterGcUsage());
    }
}
