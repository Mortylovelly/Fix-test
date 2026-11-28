package com.mortylovelly.optimizationfix.memory;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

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
}
