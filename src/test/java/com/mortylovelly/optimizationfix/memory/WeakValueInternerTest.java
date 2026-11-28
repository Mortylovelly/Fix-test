package com.mortylovelly.optimizationfix.memory;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeakValueInternerTest {
    @Test
    void reusesEqualLiveStrings() {
        WeakValueInterner<String> interner = new WeakValueInterner<>(128, 64, value -> value);
        String first = new String("minecraft:stone");
        String second = new String("minecraft:stone");

        assertSame(first, interner.canonicalize(first));
        assertSame(first, interner.canonicalize(second));
        assertEquals(1L, interner.getReuseCount());
    }

    @Test
    void canFindCanonicalValueBeforeCreatingWrapper() {
        WeakValueInterner<String> interner =
                new WeakValueInterner<>(128, 64, value -> value, value -> 1L);
        String first = new String("minecraft:stone");
        String second = new String("minecraft:stone");

        assertEquals(null, interner.find(first));
        assertSame(first, interner.indexOrGet(first));
        assertSame(first, interner.find(second));
        assertEquals(1L, interner.getLookupHitCount());
        assertEquals(1L, interner.getEstimatedAvoidedBytes());
    }

    @Test
    void resolvesConcurrentStyleInsertionBetweenLookupAndIndex() {
        WeakValueInterner<String> interner = new WeakValueInterner<>(128, 64, value -> value);
        String first = new String("minecraft:dirt");
        String second = new String("minecraft:dirt");

        assertEquals(null, interner.find(first));
        assertSame(first, interner.indexOrGet(first));
        assertSame(first, interner.indexOrGet(second));
        assertEquals(1L, interner.getLateRaceReuseCount());
    }

    @Test
    void doesNotMergeDifferentStringsWithTheSameHash() {
        WeakValueInterner<String> interner = new WeakValueInterner<>(128, 64, value -> value);
        String first = new String("FB");
        String second = new String("Ea");

        assertEquals(first.hashCode(), second.hashCode());
        assertSame(first, interner.canonicalize(first));
        assertSame(second, interner.canonicalize(second));
        assertEquals(1L, interner.getCollisionCount());
        assertEquals(1L, interner.getSkippedCount());
    }

    @Test
    void skipsValuesAboveConfiguredLength() {
        WeakValueInterner<String> interner = new WeakValueInterner<>(128, 8, value -> value);
        String first = new String("this-string-is-long");
        String second = new String("this-string-is-long");

        assertSame(first, interner.canonicalize(first));
        assertSame(second, interner.canonicalize(second));
        assertNotSame(first, second);
        assertEquals(2L, interner.getSkippedCount());
    }

    @Test
    void estimatesObjectFootprintsAsPositiveValues() {
        assertTrue(MemoryFootprintEstimator.estimateStringGraphBytes("minecraft:stone") > 0L);
        assertTrue(MemoryFootprintEstimator.estimateNbtStringGraphBytes("minecraft:stone")
                > MemoryFootprintEstimator.estimateStringGraphBytes("minecraft:stone"));
    }
}
