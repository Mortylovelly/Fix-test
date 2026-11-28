package com.mortylovelly.optimizationfix.memory;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;

import java.lang.ref.WeakReference;
import java.util.Objects;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Function;

/**
 * Bounded, weak-value canonicalizer. Each hash stores at most one weak value:
 * hash collisions reduce deduplication but can never merge different strings.
 */
public final class WeakValueInterner<T> {
    private final Cache<Integer, WeakReference<T>> entries;
    private final Function<? super T, String> textExtractor;
    private final int maxStringLength;

    private final LongAdder reuseCount = new LongAdder();
    private final LongAdder indexedCount = new LongAdder();
    private final LongAdder skippedCount = new LongAdder();
    private final LongAdder collisionCount = new LongAdder();
    private final LongAdder clearedReferenceCount = new LongAdder();

    public WeakValueInterner(
        int maxEntries,
        int maxStringLength,
        Function<? super T, String> textExtractor
    ) {
        this.maxStringLength = Math.max(1, maxStringLength);
        this.textExtractor = Objects.requireNonNull(textExtractor, "textExtractor");
        this.entries = CacheBuilder.newBuilder()
            .maximumSize(Math.max(1, maxEntries))
            .build();
    }

    public T canonicalize(T candidate) {
        Objects.requireNonNull(candidate, "candidate");
        String text = textExtractor.apply(candidate);
        if (text == null || text.isEmpty() || text.length() > maxStringLength) {
            skippedCount.increment();
            return candidate;
        }

        int hash = text.hashCode();
        for (int attempt = 0; attempt < 4; attempt++) {
            WeakReference<T> reference = entries.getIfPresent(hash);

            if (reference == null) {
                WeakReference<T> candidateReference = new WeakReference<>(candidate);
                WeakReference<T> previous = entries.asMap().putIfAbsent(hash, candidateReference);
                if (previous == null) {
                    indexedCount.increment();
                    return candidate;
                }
                reference = previous;
            }

            T existing = reference.get();
            if (existing != null) {
                if (text.equals(textExtractor.apply(existing))) {
                    reuseCount.increment();
                    return existing;
                }

                // Different strings can share hashCode. Never treat a hash match as equality.
                collisionCount.increment();
                skippedCount.increment();
                return candidate;
            }

            WeakReference<T> replacement = new WeakReference<>(candidate);
            if (entries.asMap().replace(hash, reference, replacement)) {
                clearedReferenceCount.increment();
                indexedCount.increment();
                return candidate;
            }
        }

        // Under heavy concurrent eviction, stop rather than spin.
        skippedCount.increment();
        return candidate;
    }

    public long getReuseCount() { return reuseCount.sum(); }
    public long getIndexedCount() { return indexedCount.sum(); }
    public long getSkippedCount() { return skippedCount.sum(); }
    public long getCollisionCount() { return collisionCount.sum(); }
    public long getClearedReferenceCount() { return clearedReferenceCount.sum(); }
    public long getEntryCount() { return entries.size(); }
}
