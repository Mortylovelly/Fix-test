package com.mortylovelly.optimizationfix.memory;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClassCensusSnapshotTest {
    @Test
    void aggregatesClassSizesForTheNewestGcSnapshotOnly() {
        ClassCensusSnapshot snapshot = new ClassCensusSnapshot();
        snapshot.add(4, "example.First", 10L, 1000L);
        snapshot.add(4, "example.Second", 2L, 400L);

        assertEquals(12L, snapshot.totalInstances());
        assertEquals(1400L, snapshot.totalBytes());
        assertEquals("example.First", snapshot.topClassesByBytes(1).get(0).getKey());

        snapshot.add(5, "example.Second", 3L, 600L);
        assertEquals(5, snapshot.latestGcId());
        assertEquals(3L, snapshot.totalInstances());
        assertEquals(600L, snapshot.totalBytes());
        assertEquals(1, snapshot.classGroups());
        assertEquals("example.Second", snapshot.topClassesByBytes(1).get(0).getKey());
    }

    @Test
    void ignoresRowsFromOlderGcIds() {
        ClassCensusSnapshot snapshot = new ClassCensusSnapshot();
        snapshot.add(8, "example.Current", 5L, 500L);
        snapshot.add(7, "example.Old", 99L, 9900L);

        assertEquals(8, snapshot.latestGcId());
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
