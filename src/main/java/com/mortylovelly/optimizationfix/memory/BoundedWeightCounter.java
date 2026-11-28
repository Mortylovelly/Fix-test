package com.mortylovelly.optimizationfix.memory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Bounded aggregation for potentially high-cardinality profiler keys. */
final class BoundedWeightCounter {
    private static final String OTHER = "<other>";
    private final int maximumKeys;
    private final Map<String, Long> weights = new HashMap<>();

    BoundedWeightCounter(int maximumKeys) {
        this.maximumKeys = Math.max(1, maximumKeys);
    }

    void add(String key, long weight) {
        if (weight <= 0L) {
            return;
        }
        String safeKey = key == null || key.isBlank() ? "<unknown>" : key;
        if (!weights.containsKey(safeKey) && weights.size() >= maximumKeys) {
            safeKey = OTHER;
        }
        weights.merge(safeKey, weight, BoundedWeightCounter::saturatedAdd);
    }

    List<Map.Entry<String, Long>> top(int count) {
        List<Map.Entry<String, Long>> result = new ArrayList<>(weights.entrySet());
        result.sort(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder())
                .thenComparing(Map.Entry.comparingByKey()));
        if (result.size() > count) {
            return List.copyOf(result.subList(0, Math.max(0, count)));
        }
        return List.copyOf(result);
    }

    int size() {
        return weights.size();
    }

    private static long saturatedAdd(long first, long second) {
        if (second > Long.MAX_VALUE - first) {
            return Long.MAX_VALUE;
        }
        return first + second;
    }
}
