package com.mortylovelly.optimizationfix.memory;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdaptiveNbtCompoundMapTest {
    @Test
    void staysArrayBackedForSmallMaps() {
        AdaptiveNbtCompoundMap map = new AdaptiveNbtCompoundMap();
        for (int index = 0; index < 8; index++) {
            map.put("key-" + index, null);
        }

        assertEquals(8, map.size());
        assertFalse(map.isPromoted());
        assertTrue(map.containsKey("key-0"));
    }

    @Test
    void promotesAfterTheNinthDistinctKeyAndPreservesEntries() {
        AdaptiveNbtCompoundMap map = new AdaptiveNbtCompoundMap();
        for (int index = 0; index < 9; index++) {
            map.put("key-" + index, null);
        }

        assertTrue(map.isPromoted());
        assertEquals(9, map.size());
        for (int index = 0; index < 9; index++) {
            assertTrue(map.containsKey("key-" + index));
        }
    }

    @Test
    void replacementDoesNotTriggerPromotion() {
        AdaptiveNbtCompoundMap map = new AdaptiveNbtCompoundMap();
        for (int index = 0; index < 8; index++) {
            map.put("key-" + index, null);
        }

        assertNull(map.put("key-0", null));
        assertFalse(map.isPromoted());
        assertEquals(8, map.size());
    }

    @Test
    void entrySetRemovalWorksAfterPromotion() {
        AdaptiveNbtCompoundMap map = new AdaptiveNbtCompoundMap();
        for (int index = 0; index < 9; index++) {
            map.put("key-" + index, null);
        }

        assertTrue(map.entrySet().remove(new java.util.AbstractMap.SimpleEntry<>("key-0", null)));
        assertFalse(map.containsKey("key-0"));
        assertEquals(8, map.size());
    }
}
