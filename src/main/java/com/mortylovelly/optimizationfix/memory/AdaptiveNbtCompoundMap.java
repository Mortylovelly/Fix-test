package com.mortylovelly.optimizationfix.memory;

import it.unimi.dsi.fastutil.objects.Object2ObjectArrayMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.minecraft.nbt.NbtElement;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Compact map for the common case of tiny NBT compounds.
 *
 * Uses a low-overhead array map for up to eight distinct keys, then promotes
 * once to a hash map. Large compounds therefore avoid linear-time lookups.
 * This class is not thread-safe, matching vanilla's NbtCompound backing map.
 */
public final class AdaptiveNbtCompoundMap extends AbstractMap<String, NbtElement> {
    private static final int PROMOTION_THRESHOLD = 8;

    private Map<String, NbtElement> backing = new Object2ObjectArrayMap<>(2);
    private boolean promoted;

    private final Set<Entry<String, NbtElement>> entriesView = new AbstractSet<>() {
        @Override
        public Iterator<Entry<String, NbtElement>> iterator() {
            return backing.entrySet().iterator();
        }

        @Override
        public int size() {
            return backing.size();
        }

        @Override
        public void clear() {
            backing.clear();
        }

        @Override
        public boolean contains(Object object) {
            return backing.entrySet().contains(object);
        }

        @Override
        public boolean remove(Object object) {
            return backing.entrySet().remove(object);
        }
    };

    public AdaptiveNbtCompoundMap() {
        NbtMemoryOptimizer.recordCompactCompoundMap();
    }

    @Override
    public NbtElement put(String key, NbtElement value) {
        if (!promoted && backing.size() >= PROMOTION_THRESHOLD && !backing.containsKey(key)) {
            promoteToHashMap();
        }
        return backing.put(key, value);
    }

    private void promoteToHashMap() {
        Map<String, NbtElement> larger = new Object2ObjectOpenHashMap<>(
                Math.max(16, backing.size() * 2)
        );
        larger.putAll(backing);
        backing = larger;
        promoted = true;
        NbtMemoryOptimizer.recordCompactCompoundMapPromotion();
    }

    @Override
    public NbtElement get(Object key) {
        return backing.get(key);
    }

    @Override
    public boolean containsKey(Object key) {
        return backing.containsKey(key);
    }

    @Override
    public boolean containsValue(Object value) {
        return backing.containsValue(value);
    }

    @Override
    public NbtElement remove(Object key) {
        return backing.remove(key);
    }

    @Override
    public void clear() {
        backing.clear();
    }

    @Override
    public int size() {
        return backing.size();
    }

    @Override
    public Set<Entry<String, NbtElement>> entrySet() {
        return entriesView;
    }

    public boolean isPromoted() {
        return promoted;
    }
}
