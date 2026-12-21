package net.flectone.minimessage;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Package-private built-in {@link TemplateCache} implementations kept off the public interface.
 */
final class TemplateCaches {

    private static final TemplateCache NONE = new NoopCache();

    private TemplateCaches() {
    }

    static @NonNull TemplateCache none() {
        return NONE;
    }

    static @NonNull TemplateCache bounded(int maxSize) {
        if (maxSize <= 0) return NONE;
        return new BoundedMapCache(maxSize);
    }

    private static final class NoopCache implements TemplateCache {

        @Override
        public @Nullable CompiledTemplate getIfPresent(@NonNull String key) {
            return null;
        }

        @Override
        public void put(@NonNull String key, @NonNull CompiledTemplate value) {
        }

        @Override
        public void invalidateAll() {
        }

    }

    private static final class BoundedMapCache implements TemplateCache {

        private final BoundedCache<String, CompiledTemplate> cache;

        private BoundedMapCache(int maxSize) {
            this.cache = new BoundedCache<>(maxSize, 256);
        }

        @Override
        public @Nullable CompiledTemplate getIfPresent(@NonNull String key) {
            return cache.get(key);
        }

        @Override
        public void put(@NonNull String key, @NonNull CompiledTemplate value) {
            cache.put(key, value);
        }

        @Override
        public void invalidateAll() {
            cache.clear();
        }

    }

}
