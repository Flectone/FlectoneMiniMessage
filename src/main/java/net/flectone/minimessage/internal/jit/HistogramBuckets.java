package net.flectone.minimessage.internal.jit;

import org.jspecify.annotations.NonNull;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.LongToIntFunction;

/**
 * Lock-free fixed-bucket histogram backed by {@link LongAdder}s with non-destructive peek and
 * delta drain support.
 */
final class HistogramBuckets {

    private final String[] labels;
    private final LongToIntFunction bucketizer;
    private final LongAdder[] buckets;

    HistogramBuckets(String @NonNull [] labels, @NonNull LongToIntFunction bucketizer) {
        this.labels = labels;
        this.bucketizer = bucketizer;
        this.buckets = new LongAdder[labels.length];

        for (int i = 0; i < labels.length; i++) {
            this.buckets[i] = new LongAdder();
        }
    }

    void record(long value) {
        buckets[bucketizer.applyAsInt(value)].increment();
    }

    @NonNull Map<String, Long> read(boolean drain) {
        Map<String, Long> map = new LinkedHashMap<>(labels.length + 2);

        for (int i = 0; i < labels.length; i++) {
            map.put(labels[i], drain ? buckets[i].sumThenReset() : buckets[i].sum());
        }

        return Collections.unmodifiableMap(map);
    }

    static @NonNull Map<String, Long> emptyMap(String @NonNull [] labels) {
        Map<String, Long> map = new LinkedHashMap<>(labels.length + 2);

        for (String label : labels) {
            map.put(label, 0L);
        }

        return Collections.unmodifiableMap(map);
    }

}
