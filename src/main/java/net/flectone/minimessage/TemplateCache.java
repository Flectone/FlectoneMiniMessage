package net.flectone.minimessage;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Pluggable cache for compiled templates.
 *
 * <p>A lightweight, zero-dependency bounded cache is provided by default via {@link #bounded(int)},
 * or callers can bridge an external cache such as Caffeine.</p>
 */
public interface TemplateCache {

    /**
     * Returns the cached {@link CompiledTemplate} for the given key, or {@code null} if absent.
     *
     * @param key the raw MiniMessage source string
     * @return the cached template, or {@code null}
     */
    @Nullable CompiledTemplate getIfPresent(@NonNull String key);

    /**
     * Stores a compiled template in this cache.
     *
     * @param key the raw MiniMessage source string
     * @param value the compiled template
     */
    void put(@NonNull String key, @NonNull CompiledTemplate value);

    /**
     * Discards all entries from this cache.
     */
    void invalidateAll();

    /**
     * Returns a no-op cache that never retains compiled templates.
     *
     * @return a disabled cache instance
     */
    static @NonNull TemplateCache none() {
        return TemplateCaches.none();
    }

    /**
     * Creates a lightweight thread-safe cache backed by a bounded {@link java.util.concurrent.ConcurrentHashMap}.
     *
     * @param maxSize maximum number of entries before clearing; non-positive values return {@link #none()}
     * @return a bounded template cache
     */
    static @NonNull TemplateCache bounded(int maxSize) {
        return TemplateCaches.bounded(maxSize);
    }

}
