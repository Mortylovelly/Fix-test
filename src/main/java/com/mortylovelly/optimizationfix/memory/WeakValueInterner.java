package com.mortylovelly.optimizationfix.memory;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.Objects;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Function;

/**
 * Bounded, weak-value canonicalizer. Integer hash keys ensure the cache itself
 * never holds a strong reference to the original string or NBT object.
 */
public final class WeakValueInterner<T> {
    private final Cache<Integer, Bucket<T>> buckets;
    private final Function<? super T, String> textExtractor;
    private final int maxCollisionBucketSize;
    private final int maxStringLength;
    private final LongAdder reuseCount = new LongAdder();
    private final LongAdder indexedCount = new LongAdder();
    private final LongAdder skippedCount = new LongAdder();
    private final LongAdder clearedReferenceCount = new LongAdder();

    public WeakValueInterner(
        int maxHashBuckets,
        int maxCollisionBucketSize,
        int maxStringLength,
        Function<? super T, String> textExtractor
    ) {
        this.maxCollisionBucketSize = Math.max(1, maxCollisionBucketSize);
        this.maxStringLength = Math.max(1, maxStringLength);
        this.textExtractor = Objects.requireNonNull(textExtractor, "textExtractor");
        this.buckets = CacheBuilder.newBuilder()
            .maximumSize(Math.max(1, maxHashBuckets))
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
        Bucket<T> bucket = buckets.getIfPresent(hash);
        if (bucket == null) {
            Bucket<T> created = new Bucket<>();
            Bucket<T> existing = buckets.asMap().putIfAbsent(hash, created);
            bucket = existing == null ? created : existing;
        }

        synchronized (bucket) {
            Iterator<WeakReference<T>> iterator = bucket.values.iterator();
            while (iterator.hasNext()) {
                T existing = iterator.next().get();
                if (existing == null) {
                    iterator.remove();
                    clearedReferenceCount.increment();
                } else if (text.equals(textExtractor.apply(existing))) {
                    reuseCount.increment();
                    return existing;
                }
            }

            if (bucket.values.size() >= maxCollisionBucketSize) {
                skippedCount.increment();
                return candidate;
            }

            bucket.values.add(new WeakReference<>(candidate));
            indexedCount.increment();
            return candidate;
        }
    }

    public long getReuseCount() { return reuseCount.sum(); }
    public long getIndexedCount() { return indexedCount.sum(); }
    public long getSkippedCount() { return skippedCount.sum(); }
    public long getClearedReferenceCount() { return clearedReferenceCount.sum(); }
    public long getBucketCount() { return buckets.size(); }

    private static final class Bucket<T> {
        private final ArrayList<WeakReference<T>> values = new ArrayList<>();
    }
}
