package com.mortylovelly.optimizationfix.memory;

import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * Bounded post-GC heap-usage history.
 *
 * Before/after rows are paired by their JFR GC id, never by event iteration
 * adjacency. Only the newest GC ids are retained.
 */
final class GcHeapTrend {
    static final int MAX_TRACKED_GCS = 128;

    private final NavigableMap<Integer, HeapSnapshot> snapshots = new TreeMap<>();
    private long beforeEvents;
    private long afterEvents;

    void add(int gcId, String when, long heapUsed) {
        if (gcId < 0 || heapUsed < 0L || when == null) {
            return;
        }

        String phase = when.trim();
        boolean before = "Before GC".equalsIgnoreCase(phase);
        boolean after = "After GC".equalsIgnoreCase(phase);
        if (!before && !after) {
            return;
        }

        HeapSnapshot snapshot = snapshots.computeIfAbsent(gcId, ignored -> new HeapSnapshot());
        if (before) {
            snapshot.beforeGc = heapUsed;
            snapshot.hasBeforeGc = true;
            beforeEvents = saturatedAdd(beforeEvents, 1L);
        } else {
            snapshot.afterGc = heapUsed;
            snapshot.hasAfterGc = true;
            afterEvents = saturatedAdd(afterEvents, 1L);
        }

        while (snapshots.size() > MAX_TRACKED_GCS) {
            snapshots.pollFirstEntry();
        }
    }

    int trackedGcIds() {
        return snapshots.size();
    }

    long beforeEvents() {
        return beforeEvents;
    }

    long afterEvents() {
        return afterEvents;
    }

    int beforeGcSnapshots() {
        int count = 0;
        for (HeapSnapshot snapshot : snapshots.values()) {
            if (snapshot.hasBeforeGc) {
                count++;
            }
        }
        return count;
    }

    int afterGcSnapshots() {
        int count = 0;
        for (HeapSnapshot snapshot : snapshots.values()) {
            if (snapshot.hasAfterGc) {
                count++;
            }
        }
        return count;
    }

    int pairedGcSnapshots() {
        int count = 0;
        for (HeapSnapshot snapshot : snapshots.values()) {
            if (snapshot.hasBeforeGc && snapshot.hasAfterGc) {
                count++;
            }
        }
        return count;
    }

    int firstAfterGcId() {
        for (Map.Entry<Integer, HeapSnapshot> entry : snapshots.entrySet()) {
            if (entry.getValue().hasAfterGc) {
                return entry.getKey();
            }
        }
        return -1;
    }

    int latestAfterGcId() {
        for (Map.Entry<Integer, HeapSnapshot> entry : snapshots.descendingMap().entrySet()) {
            if (entry.getValue().hasAfterGc) {
                return entry.getKey();
            }
        }
        return -1;
    }

    long firstAfterGcUsage() {
        int gcId = firstAfterGcId();
        HeapSnapshot snapshot = snapshots.get(gcId);
        return snapshot == null || !snapshot.hasAfterGc ? -1L : snapshot.afterGc;
    }

    long latestAfterGcUsage() {
        int gcId = latestAfterGcId();
        HeapSnapshot snapshot = snapshots.get(gcId);
        return snapshot == null || !snapshot.hasAfterGc ? -1L : snapshot.afterGc;
    }

    long latestBeforeGcUsage() {
        for (Map.Entry<Integer, HeapSnapshot> entry : snapshots.descendingMap().entrySet()) {
            if (entry.getValue().hasBeforeGc) {
                return entry.getValue().beforeGc;
            }
        }
        return -1L;
    }

    long minimumAfterGcUsage() {
        long minimum = Long.MAX_VALUE;
        boolean found = false;
        for (HeapSnapshot snapshot : snapshots.values()) {
            if (snapshot.hasAfterGc) {
                minimum = Math.min(minimum, snapshot.afterGc);
                found = true;
            }
        }
        return found ? minimum : -1L;
    }

    long maximumAfterGcUsage() {
        long maximum = -1L;
        for (HeapSnapshot snapshot : snapshots.values()) {
            if (snapshot.hasAfterGc) {
                maximum = Math.max(maximum, snapshot.afterGc);
            }
        }
        return maximum;
    }

    long firstToLatestDelta() {
        if (afterGcSnapshots() < 2) {
            return 0L;
        }
        return latestAfterGcUsage() - firstAfterGcUsage();
    }

    private static long saturatedAdd(long first, long second) {
        if (second > Long.MAX_VALUE - first) {
            return Long.MAX_VALUE;
        }
        return first + second;
    }

    private static final class HeapSnapshot {
        private boolean hasBeforeGc;
        private boolean hasAfterGc;
        private long beforeGc;
        private long afterGc;
    }
}
