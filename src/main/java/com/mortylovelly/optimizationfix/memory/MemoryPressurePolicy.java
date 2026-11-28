package com.mortylovelly.optimizationfix.memory;

/** Pure heap-pressure classification logic, kept separate for unit testing. */
public final class MemoryPressurePolicy {
    public enum Level {
        NORMAL,
        WARNING,
        CRITICAL,
        UNKNOWN
    }

    private MemoryPressurePolicy() {
    }

    public static double usageFraction(long usedBytes, long maxBytes) {
        if (maxBytes <= 0L || usedBytes < 0L) {
            return -1.0D;
        }
        return Math.max(0.0D, Math.min(1.0D, (double) usedBytes / (double) maxBytes));
    }

    public static Level classify(double usageFraction, double warningThreshold, double criticalThreshold) {
        if (usageFraction < 0.0D || Double.isNaN(usageFraction) || Double.isInfinite(usageFraction)) {
            return Level.UNKNOWN;
        }
        if (usageFraction >= criticalThreshold) {
            return Level.CRITICAL;
        }
        if (usageFraction >= warningThreshold) {
            return Level.WARNING;
        }
        return Level.NORMAL;
    }
}
