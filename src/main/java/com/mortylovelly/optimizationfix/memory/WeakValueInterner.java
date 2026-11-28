package com.mortylovelly.optimizationfix.memory;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/**
 * Bounded weak-value canonicalizer. Hash collisions never merge unequal values.
 * A lookup can be performed before creating the wrapped NBT object.
 */
public final class WeakValueInterner<T> {
    private final Cache<Integer, WeakReference<T>> entries;
    private final Function<? super T, String> textExtractor;
    private final ToLongFunction<String> avoidedBytesEstimator;
    private final int maxStringLength;

    private final LongAdder lookupCount = new LongAdder();
    private final LongAdder lookupHitCount = new LongAdder();
    private final LongAdder lookupMissCount = new LongAdder();
    private final LongAdder reuseCount = new LongAdder();
    private final LongAdder lateRaceReuseCount = new LongAdder();
    private final LongAdder indexedCount = new LongAdder();
    private final LongAdder skippedCount = new LongAdder();
    private final LongAdder collisionCount = new LongAdder();
    private final LongAdder clearedReferenceCount = new LongAdder();
    private final LongAdder estimatedAvoidedBytes = new LongAdder();

    public WeakValueInterner(int maxEntries, int maxStringLength, Function<? super T, String> textExtractor) {
        this(maxEntries, maxStringLength, textExtractor, ignored -> 0L);
    }

    public WeakValueInterner(
            int maxEntries,
            int maxStringLength,
            Function<? super T, String> textExtractor,
            ToLongFunction<String> avoidedBytesEstimator
    ) {
        this.maxStringLength = Math.max(1, maxStringLength);
        this.textExtractor = Objects.requireNonNull(textExtractor, "textExtractor");
        this.avoidedBytesEstimator = Objects.requireNonNull(avoidedBytesEstimator, "avoidedBytesEstimator");
        this.entries = CacheBuilder.newBuilder()
                .maximumSize(Math.max(1, maxEntries))
                .build();
    }

    /**
     * Finds an existing canonical value without creating a replacement object.
     * A non-null result is a cache hit; a null result must be followed by indexOrGet.
     */
    public T find(String text) {
        lookupCount.increment();
        if (!isEligible(text)) {
            skippedCount.increment();
            lookupMissCount.increment();
            return null;
        }

        int hash = text.hashCode();
        WeakReference<T> reference = entries.getIfPresent(hash);
        if (reference == null) {
            lookupMissCount.increment();
            return null;
        }

        T existing = reference.get();
        if (existing == null) {
            entries.asMap().remove(hash, reference);
            clearedReferenceCount.increment();
            lookupMissCount.increment();
            return null;
        }

        if (text.equals(textExtractor.apply(existing))) {
            lookupHitCount.increment();
            reuseCount.increment();
            recordAvoidedBytes(text);
            return existing;
        }

        // A hash collision is counted once, when the new candidate is considered for indexing.
        lookupMissCount.increment();
        return null;
    }

    /**
     * Registers a candidate after a cache miss. If another thread inserted the same
     * value in the meantime, returns that canonical instance instead.
     */
    public T indexOrGet(T candidate) {
        Objects.requireNonNull(candidate, "candidate");
        String text = textExtractor.apply(candidate);
        if (!isEligible(text)) return candidate;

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
                    lateRaceReuseCount.increment();
                    reuseCount.increment();
                    recordAvoidedBytes(text);
                    return existing;
                }

                // Different strings may have the same hash. Keep the candidate distinct.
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

        skippedCount.increment();
        return candidate;
    }

    public T canonicalize(T candidate) {
        Objects.requireNonNull(candidate, "candidate");
        T existing = find(textExtractor.apply(candidate));
        return existing != null ? existing : indexOrGet(candidate);
    }

    private boolean isEligible(String text) {
        return text != null && !text.isEmpty() && text.length() <= maxStringLength;
    }

    private void recordAvoidedBytes(String text) {
        long estimate;
        try {
            estimate = Math.max(0L, avoidedBytesEstimator.applyAsLong(text));
        } catch (RuntimeException ignored) {
            estimate = 0L;
        }
        estimatedAvoidedBytes.add(estimate);
    }

    public long getLookupCount() { return lookupCount.sum(); }
    public long getLookupHitCount() { return lookupHitCount.sum(); }
    public long getLookupMissCount() { return lookupMissCount.sum(); }
    public long getReuseCount() { return reuseCount.sum(); }
    public long getLateRaceReuseCount() { return lateRaceReuseCount.sum(); }
    public long getIndexedCount() { return indexedCount.sum(); }
    public long getSkippedCount() { return skippedCount.sum(); }
    public long getCollisionCount() { return collisionCount.sum(); }
    public long getClearedReferenceCount() { return clearedReferenceCount.sum(); }
    public long getEstimatedAvoidedBytes() { return estimatedAvoidedBytes.sum(); }
    public long getEntryCount() { entries.cleanUp(); return entries.size(); }

    /**
     * Drops only this interner's lookup index. Referenced NBT/String values are weak
     * values and are not deleted or modified by this operation.
     */
    public long clearEntries() {
        long previousEntries = getEntryCount();
        entries.invalidateAll();
        entries.cleanUp();
        return previousEntries;
    }

    public long getLiveEntryCount() {
        entries.cleanUp();
        long count = 0L;
        for (Map.Entry<Integer, WeakReference<T>> entry : entries.asMap().entrySet()) {
            if (entry.getValue().get() != null) count++;
        }
        return count;
    }

    public long getClearedEntryCount() {
        long count = 0L;
        for (Map.Entry<Integer, WeakReference<T>> entry : entries.asMap().entrySet()) {
            if (entry.getValue().get() == null) count++;
        }
        return count;
    }
}
