package com.mortylovelly.optimizationfix.memory;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MemoryPressurePolicyTest {
    @Test
    void usageFractionHandlesInvalidMaximum() {
        assertEquals(-1.0D, MemoryPressurePolicy.usageFraction(100L, 0L));
        assertEquals(-1.0D, MemoryPressurePolicy.usageFraction(-1L, 100L));
    }

    @Test
    void usageFractionIsClamped() {
        assertEquals(0.5D, MemoryPressurePolicy.usageFraction(50L, 100L));
        assertEquals(1.0D, MemoryPressurePolicy.usageFraction(150L, 100L));
    }

    @Test
    void classifiesNormalWarningCriticalAndUnknown() {
        assertEquals(MemoryPressurePolicy.Level.NORMAL,
                MemoryPressurePolicy.classify(0.70D, 0.85D, 0.92D));
        assertEquals(MemoryPressurePolicy.Level.WARNING,
                MemoryPressurePolicy.classify(0.88D, 0.85D, 0.92D));
        assertEquals(MemoryPressurePolicy.Level.CRITICAL,
                MemoryPressurePolicy.classify(0.95D, 0.85D, 0.92D));
        assertEquals(MemoryPressurePolicy.Level.UNKNOWN,
                MemoryPressurePolicy.classify(-1.0D, 0.85D, 0.92D));
    }
}
