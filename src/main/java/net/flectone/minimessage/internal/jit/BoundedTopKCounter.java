package net.flectone.minimessage.internal.jit;

import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Bounded Top-K string counter map with automatic overflow aggregation into {@link #OTHER_BUCKET}.
 *
 * <p>Cold-path only (errors, deopt shapes, fallback shapes). Uses per-key atomic
 * {@link ConcurrentHashMap#compute} and {@link ConcurrentHashMap#computeIfPresent} so draining and
 * evicting overflow entries never loses concurrent increments.</p>
 */
final class BoundedTopKCounter {

    static final String OTHER_BUCKET = "(other)";

    private final ConcurrentHashMap<String, LongAdder> counters;

    BoundedTopKCounter(int initialCapacity) {
        this.counters = new ConcurrentHashMap<>(initialCapacity);
    }

    void record(@NonNull String key, int maxEntries) {
        if (maxEntries <= 0) return;
        String targetKey = (!counters.containsKey(key) && counters.size() >= maxEntries) ? OTHER_BUCKET : key;
        counters.compute(targetKey, (ignored, existing) -> {
            LongAdder adder = existing != null ? existing : new LongAdder();
            adder.increment();
            return adder;
        });
    }

    @NonNull Map<String, Long> readTopK(int maxEntries, boolean drain) {
        List<Map.Entry<String, Long>> entries = new ArrayList<>();

        if (drain) {
            boolean evictZeros = counters.size() > maxEntries;

            for (String key : counters.keySet()) {
                counters.computeIfPresent(key, (k, adder) -> {
                    long val = adder.sumThenReset();
                    if (val > 0) {
                        entries.add(Map.entry(k, val));
                    }

                    return evictZeros && val == 0 ? null : adder;
                });
            }
        } else {
            for (Map.Entry<String, LongAdder> entry : counters.entrySet()) {
                long val = entry.getValue().sum();
                if (val > 0) {
                    entries.add(Map.entry(entry.getKey(), val));
                }
            }
        }

        if (entries.isEmpty()) {
            return Map.of();
        }

        entries.sort(Comparator.<Map.Entry<String, Long>>comparingLong(Map.Entry::getValue).reversed()
                .thenComparing(Map.Entry::getKey));

        Map<String, Long> sorted = new LinkedHashMap<>(entries.size() + 2);
        long other = 0L;
        int kept = 0;

        for (Map.Entry<String, Long> e : entries) {
            if (OTHER_BUCKET.equals(e.getKey())) {
                other += e.getValue();
            } else if (kept < maxEntries) {
                sorted.put(e.getKey(), e.getValue());
                kept++;
            } else {
                other += e.getValue();
            }
        }

        if (other > 0) {
            sorted.put(OTHER_BUCKET, other);
        }

        return Collections.unmodifiableMap(sorted);
    }

}
