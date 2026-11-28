package com.mortylovelly.optimizationfix.memory;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BoundedWeightCounterTest {
    @Test
    void aggregatesWeightsAndSortsDescending() {
        BoundedWeightCounter counter = new BoundedWeightCounter(10);
        counter.add("alpha", 4L);
        counter.add("beta", 12L);
        counter.add("alpha", 5L);

        List<Map.Entry<String, Long>> top = counter.top(2);
        assertEquals("beta", top.get(0).getKey());
        assertEquals(12L, top.get(0).getValue());
        assertEquals("alpha", top.get(1).getKey());
        assertEquals(9L, top.get(1).getValue());
    }

    @Test
    void boundsNumberOfDistinctKeys() {
        BoundedWeightCounter counter = new BoundedWeightCounter(2);
        counter.add("alpha", 1L);
        counter.add("beta", 2L);
        counter.add("gamma", 3L);

        assertEquals(3, counter.size()); // alpha, beta, and the shared overflow bucket
        assertEquals("<other>", counter.top(1).get(0).getKey());
        assertEquals(3L, counter.top(1).get(0).getValue());
    }

    @Test
    void saturatesInsteadOfOverflowing() {
        BoundedWeightCounter counter = new BoundedWeightCounter(2);
        counter.add("huge", Long.MAX_VALUE);
        counter.add("huge", 10L);

        assertEquals(Long.MAX_VALUE, counter.top(1).get(0).getValue());
    }
}
