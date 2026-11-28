package com.mortylovelly.optimizationfix.memory;

import java.util.List;
import java.util.Map;

/**
 * Bounded view of the most recent ObjectCountAfterGC snapshot.
 *
 * JFR emits a row per class for a GC id. We retain only the newest GC id so
 * reports never accidentally sum the same live heap across multiple collections.
 */
final class ClassCensusSnapshot {
    private static final int MAX_CLASSES = 4096;

    private int latestGcId = -1;
    private long eventRows;
    private long totalInstances;
    private long totalBytes;
    private BoundedWeightCounter bytesByClass = new BoundedWeightCounter(MAX_CLASSES);
    private BoundedWeightCounter instancesByClass = new BoundedWeightCounter(MAX_CLASSES);

    void add(int gcId, String className, long instances, long bytes) {
        if (gcId < 0 || instances < 0L || bytes < 0L) {
            return;
        }

        if (latestGcId < 0 || gcId > latestGcId) {
            latestGcId = gcId;
            eventRows = 0L;
            totalInstances = 0L;
            totalBytes = 0L;
            bytesByClass = new BoundedWeightCounter(MAX_CLASSES);
            instancesByClass = new BoundedWeightCounter(MAX_CLASSES);
        } else if (gcId < latestGcId) {
            return;
        }

        String safeClassName = className == null || className.isBlank() ? "<unknown>" : className;
        eventRows = saturatedAdd(eventRows, 1L);
        totalInstances = saturatedAdd(totalInstances, instances);
        totalBytes = saturatedAdd(totalBytes, bytes);
        bytesByClass.add(safeClassName, bytes);
        instancesByClass.add(safeClassName, instances);
    }

    int latestGcId() {
        return latestGcId;
    }

    long eventRows() {
        return eventRows;
    }

    long totalInstances() {
        return totalInstances;
    }

    long totalBytes() {
        return totalBytes;
    }

    int classGroups() {
        return bytesByClass.size();
    }

    List<Map.Entry<String, Long>> topClassesByBytes(int limit) {
        return bytesByClass.top(limit);
    }

    List<Map.Entry<String, Long>> topClassesByInstances(int limit) {
        return instancesByClass.top(limit);
    }

    private static long saturatedAdd(long first, long second) {
        if (second > Long.MAX_VALUE - first) {
            return Long.MAX_VALUE;
        }
        return first + second;
    }
}
