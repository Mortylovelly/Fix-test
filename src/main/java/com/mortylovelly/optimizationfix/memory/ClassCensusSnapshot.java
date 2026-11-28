package com.mortylovelly.optimizationfix.memory;

import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * Bounded history of ObjectCountAfterGC class-census snapshots.
 *
 * Each GC id is a separate whole-heap snapshot. Values from different ids are
 * never summed together. Only the newest four snapshots are retained.
 */
final class ClassCensusSnapshot {
    static final int MAX_SNAPSHOTS = 4;
    private static final int MAX_CLASSES = 4096;

    private final NavigableMap<Integer, Snapshot> snapshots = new TreeMap<>();
    private long eventRows;

    void add(int gcId, String className, long instances, long bytes) {
        if (gcId < 0 || instances < 0L || bytes < 0L) {
            return;
        }
        if (!snapshots.isEmpty() && gcId < snapshots.firstKey()) {
            return;
        }

        Snapshot snapshot = snapshots.computeIfAbsent(gcId, ignored -> new Snapshot());
        String safeClassName = className == null || className.isBlank() ? "<unknown>" : className;
        snapshot.eventRows = saturatedAdd(snapshot.eventRows, 1L);
        snapshot.totalInstances = saturatedAdd(snapshot.totalInstances, instances);
        snapshot.totalBytes = saturatedAdd(snapshot.totalBytes, bytes);
        snapshot.bytesByClass.add(safeClassName, bytes);
        snapshot.instancesByClass.add(safeClassName, instances);
        eventRows = saturatedAdd(eventRows, 1L);

        while (snapshots.size() > MAX_SNAPSHOTS) {
            snapshots.pollFirstEntry();
        }
    }

    int latestGcId() {
        return snapshots.isEmpty() ? -1 : snapshots.lastKey();
    }

    int firstGcId() {
        return snapshots.isEmpty() ? -1 : snapshots.firstKey();
    }

    int snapshotCount() {
        return snapshots.size();
    }

    long eventRows() {
        return eventRows;
    }

    long totalInstances() {
        Snapshot snapshot = latest();
        return snapshot == null ? 0L : snapshot.totalInstances;
    }

    long totalBytes() {
        Snapshot snapshot = latest();
        return snapshot == null ? 0L : snapshot.totalBytes;
    }

    long firstTotalInstances() {
        Snapshot snapshot = first();
        return snapshot == null ? 0L : snapshot.totalInstances;
    }

    long firstTotalBytes() {
        Snapshot snapshot = first();
        return snapshot == null ? 0L : snapshot.totalBytes;
    }

    long instanceDelta() {
        return totalInstances() - firstTotalInstances();
    }

    long byteDelta() {
        return totalBytes() - firstTotalBytes();
    }

    int classGroups() {
        Snapshot snapshot = latest();
        return snapshot == null ? 0 : snapshot.bytesByClass.size();
    }

    List<Map.Entry<String, Long>> topClassesByBytes(int limit) {
        Snapshot snapshot = latest();
        return snapshot == null ? List.of() : snapshot.bytesByClass.top(limit);
    }

    List<Map.Entry<String, Long>> topClassesByInstances(int limit) {
        Snapshot snapshot = latest();
        return snapshot == null ? List.of() : snapshot.instancesByClass.top(limit);
    }

    private Snapshot latest() {
        return snapshots.isEmpty() ? null : snapshots.lastEntry().getValue();
    }

    private Snapshot first() {
        return snapshots.isEmpty() ? null : snapshots.firstEntry().getValue();
    }

    private static long saturatedAdd(long first, long second) {
        if (second > Long.MAX_VALUE - first) {
            return Long.MAX_VALUE;
        }
        return first + second;
    }

    private static final class Snapshot {
        private long eventRows;
        private long totalInstances;
        private long totalBytes;
        private final BoundedWeightCounter bytesByClass = new BoundedWeightCounter(MAX_CLASSES);
        private final BoundedWeightCounter instancesByClass = new BoundedWeightCounter(MAX_CLASSES);
    }
}
