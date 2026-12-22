package net.flectone.minimessage;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Lock-free bounded {@link ConcurrentHashMap} wrapper with single-winner capacity clearing.
 */
final class BoundedCache<K, V> {

    private final ConcurrentHashMap<K, V> map;
    private final int maxSize;
    private final AtomicBoolean clearing = new AtomicBoolean(false);

    BoundedCache(int maxSize, int initialCapacity) {
        this.maxSize = maxSize;
        this.map = new ConcurrentHashMap<>(Math.min(maxSize, initialCapacity));
    }

    @Nullable V get(@NonNull K key) {
        return map.get(key);
    }

    @NonNull V computeIfAbsent(@NonNull K key, @NonNull Function<? super K, ? extends V> factory) {
        V existing = map.get(key);
        if (existing != null) {
            return existing;
        }

        clearIfFull();
        return map.computeIfAbsent(key, factory);
    }

    /**
     * Inserts {@code (key, value)}, clearing the map first if capacity was reached.
     *
     * @return {@code true} if this call performed a capacity clear
     */
    boolean put(@NonNull K key, @NonNull V value) {
        boolean cleared = clearIfFull();
        map.put(key, value);
        return cleared;
    }

    private boolean clearIfFull() {
        if (map.size() >= maxSize && clearing.compareAndSet(false, true)) {
            try {
                if (map.size() >= maxSize) {
                    map.clear();
                    return true;
                }
            } finally {
                clearing.set(false);
            }
        }

        return false;
    }

    void clear() {
        map.clear();
    }

}
