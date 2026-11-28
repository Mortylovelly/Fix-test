package com.mortylovelly.optimizationfix.memory;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClassCensusSnapshotTest {
    @Test
    void keepsSeparateWholeHeapSnapshotsAndReportsDelta() {
        ClassCensusSnapshot snapshot = new ClassCensusSnapshot();
        snapshot.add(4, "example.First", 10L, 1000L);
        snapshot.add(4, "example.Second", 2L, 400L);
        snapshot.add(5, "example.First", 13L, 1300L);
        snapshot.add(5, "example.Second", 3L, 600L);

        assertEquals(5, snapshot.latestGcId());
        assertEquals(4, snapshot.firstGcId());
        assertEquals(2, snapshot.snapshotCount());
        assertEquals(16L, snapshot.totalInstances());
        assertEquals(1900L, snapshot.totalBytes());
        assertEquals(3L, snapshot.instanceDelta());
        assertEquals(500L, snapshot.byteDelta());
        assertEquals("example.First", snapshot.topClassesByBytes(1).get(0).getKey());
    }

    @Test
    void retainsOnlyNewestFourSnapshots() {
        ClassCensusSnapshot snapshot = new ClassCensusSnapshot();
        for (int gcId = 1; gcId <= 6; gcId++) {
            snapshot.add(gcId, "example.Value", gcId, gcId * 100L);
        }

        assertEquals(ClassCensusSnapshot.MAX_SNAPSHOTS, snapshot.snapshotCount());
        assertEquals(3, snapshot.firstGcId());
        assertEquals(6, snapshot.latestGcId());
        assertEquals(6L, snapshot.totalInstances());
        assertEquals(300L, snapshot.firstTotalBytes());
        assertEquals(600L, snapshot.totalBytes());
        assertEquals(300L, snapshot.byteDelta());
    }

    @Test
    void ignoresSnapshotsOlderThanRetainedWindow() {
        ClassCensusSnapshot snapshot = new ClassCensusSnapshot();
        for (int gcId = 1; gcId <= 5; gcId++) {
            snapshot.add(gcId, "example.Value", gcId, gcId * 100L);
        }
        snapshot.add(1, "example.Stale", 999L, 99900L);

        assertEquals(5, snapshot.latestGcId());
        assertEquals(2, snapshot.firstGcId());
        assertEquals(5L, snapshot.totalInstances());
        assertEquals(500L, snapshot.totalBytes());
    }

    @Test
    void saturatesTotalsInsteadOfOverflowing() {
        ClassCensusSnapshot snapshot = new ClassCensusSnapshot();
        snapshot.add(1, "example.Huge", Long.MAX_VALUE, Long.MAX_VALUE);
        snapshot.add(1, "example.Huge", 10L, 10L);

        assertEquals(Long.MAX_VALUE, snapshot.totalInstances());
        assertEquals(Long.MAX_VALUE, snapshot.totalBytes());
    }
}
