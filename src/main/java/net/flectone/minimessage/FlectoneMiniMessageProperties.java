package net.flectone.minimessage;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.function.Function;

/**
 * Immutable configuration properties passed when constructing a {@link FlectoneMiniMessage} instance.
 *
 * <p>Supports JVM system properties ({@code -Dflectone.minimessage.*}) and environment variables
 * ({@code FLECTONE_MINIMESSAGE_*}), with system properties taking precedence over environment
 * variables. Property names deliberately omit {@code net.} so they are unaffected by ShadowJar
 * package relocation.</p>
 *
 * <p>To reload configuration at runtime, close the old {@link FlectoneMiniMessage} instance via
 * {@link FlectoneMiniMessage#close()} and construct a new instance with updated properties.</p>
 */
public record FlectoneMiniMessageProperties(
        boolean jitEnabled,
        boolean jitSpeculative,
        boolean jitFallbackDirect,
        boolean metricsEnabled,
        long jitWorkerIdleTimeoutSeconds,
        int jitQueueCapacity,
        int jitProfileStartThreshold,
        int jitCompileThreshold,
        int jitFallbackDirectThreshold,
        int jitMaxOps,
        int jitMaxClassfileBytes,
        int jitMaxActiveClasses,
        int jitMaxRecompiles,
        int templateCacheSize,
        int legacyCacheSize,
        int colorCacheSize,
        int maxHoverCompileDepth,
        int maxPreprocessDepth,
        int metricsMaxTrackedShapes,
        int metricsMaxErrorTypes
) {

    /** Relocation-safe JVM system property prefix. */
    public static final String PROPERTY_PREFIX = "flectone.minimessage.";
    /** Environment variable prefix. */
    public static final String ENV_PREFIX = "FLECTONE_MINIMESSAGE_";

    public static final String PROP_JIT_ENABLED = PROPERTY_PREFIX + "jit.enabled";
    public static final String PROP_JIT_SPECULATIVE = PROPERTY_PREFIX + "jit.speculative";
    public static final String PROP_JIT_FALLBACK_DIRECT = PROPERTY_PREFIX + "jit.fallback-direct";
    public static final String PROP_METRICS_ENABLED = PROPERTY_PREFIX + "metrics.enabled";
    public static final String PROP_JIT_WORKER_IDLE_TIMEOUT_SECONDS = PROPERTY_PREFIX + "jit.worker-idle-timeout-seconds";
    public static final String PROP_JIT_QUEUE_CAPACITY = PROPERTY_PREFIX + "jit.queue-capacity";
    public static final String PROP_JIT_PROFILE_START_THRESHOLD = PROPERTY_PREFIX + "jit.profile-start-threshold";
    public static final String PROP_JIT_COMPILE_THRESHOLD = PROPERTY_PREFIX + "jit.compile-threshold";
    public static final String PROP_JIT_FALLBACK_DIRECT_THRESHOLD = PROPERTY_PREFIX + "jit.fallback-direct-threshold";
    public static final String PROP_JIT_MAX_OPS = PROPERTY_PREFIX + "jit.max-ops";
    public static final String PROP_JIT_MAX_CLASSFILE_BYTES = PROPERTY_PREFIX + "jit.max-classfile-bytes";
    public static final String PROP_JIT_MAX_ACTIVE_CLASSES = PROPERTY_PREFIX + "jit.max-active-classes";
    public static final String PROP_JIT_MAX_RECOMPILES = PROPERTY_PREFIX + "jit.max-recompiles";
    public static final String PROP_CACHE_TEMPLATE_SIZE = PROPERTY_PREFIX + "cache.template-size";
    public static final String PROP_CACHE_LEGACY_SIZE = PROPERTY_PREFIX + "cache.legacy-size";
    public static final String PROP_CACHE_COLOR_SIZE = PROPERTY_PREFIX + "cache.color-size";
    public static final String PROP_PARSER_MAX_HOVER_DEPTH = PROPERTY_PREFIX + "parser.max-hover-depth";
    public static final String PROP_RENDERER_MAX_PREPROCESS_DEPTH = PROPERTY_PREFIX + "renderer.max-preprocess-depth";
    public static final String PROP_METRICS_MAX_TRACKED_SHAPES = PROPERTY_PREFIX + "metrics.max-tracked-shapes";
    public static final String PROP_METRICS_MAX_ERROR_TYPES = PROPERTY_PREFIX + "metrics.max-error-types";

    /** Built-in default property values (ignoring system properties and environment variables). */
    public static final FlectoneMiniMessageProperties DEFAULTS = new FlectoneMiniMessageProperties(
            true,
            true,
            true,
            true,
            30L,
            64,
            4,
            64,
            2,
            256,
            24_000,
            512,
            3,
            4096,
            4096,
            512,
            6,
            10,
            16,
            8
    );

    public FlectoneMiniMessageProperties {
        jitWorkerIdleTimeoutSeconds = Math.max(1L, jitWorkerIdleTimeoutSeconds);
        jitQueueCapacity = Math.max(1, jitQueueCapacity);
        jitProfileStartThreshold = Math.max(1, jitProfileStartThreshold);
        jitCompileThreshold = Math.max(1, jitCompileThreshold);
        jitFallbackDirectThreshold = Math.max(1, jitFallbackDirectThreshold);
        jitMaxOps = Math.max(1, jitMaxOps);
        jitMaxClassfileBytes = Math.max(1_024, jitMaxClassfileBytes);
        jitMaxActiveClasses = Math.max(1, jitMaxActiveClasses);
        jitMaxRecompiles = Math.max(1, jitMaxRecompiles);
        templateCacheSize = Math.max(0, templateCacheSize);
        legacyCacheSize = Math.max(0, legacyCacheSize);
        colorCacheSize = Math.max(0, colorCacheSize);
        maxHoverCompileDepth = Math.max(0, maxHoverCompileDepth);
        maxPreprocessDepth = Math.max(1, maxPreprocessDepth);
        metricsMaxTrackedShapes = Math.max(0, metricsMaxTrackedShapes);
        metricsMaxErrorTypes = Math.max(0, metricsMaxErrorTypes);
    }

    /**
     * Loads properties starting from {@link #DEFAULTS} with overrides from JVM system properties
     * ({@code -Dflectone.minimessage.*}) and environment variables ({@code FLECTONE_MINIMESSAGE_*}).
     *
     * @return resolved properties
     */
    public static @NonNull FlectoneMiniMessageProperties fromEnvironment() {
        return DEFAULTS.withEnvironmentOverrides();
    }

    /**
     * Returns a copy of these properties with any set JVM system properties or environment variables
     * applied on top. System properties take precedence over environment variables.
     *
     * @return properties with runtime environment overrides applied
     */
    public @NonNull FlectoneMiniMessageProperties withEnvironmentOverrides() {
        return withOverrides(System::getProperty, System::getenv);
    }

    @NonNull FlectoneMiniMessageProperties withOverrides(@NonNull Function<String, @Nullable String> propLookup,
                                                         @NonNull Function<String, @Nullable String> envLookup) {
        return new FlectoneMiniMessageProperties(
                parseBool(propLookup, envLookup, PROP_JIT_ENABLED, jitEnabled),
                parseBool(propLookup, envLookup, PROP_JIT_SPECULATIVE, jitSpeculative),
                parseBool(propLookup, envLookup, PROP_JIT_FALLBACK_DIRECT, jitFallbackDirect),
                parseBool(propLookup, envLookup, PROP_METRICS_ENABLED, metricsEnabled),
                parseLong(propLookup, envLookup, PROP_JIT_WORKER_IDLE_TIMEOUT_SECONDS, jitWorkerIdleTimeoutSeconds, 1L),
                parseInt(propLookup, envLookup, PROP_JIT_QUEUE_CAPACITY, jitQueueCapacity, 1),
                parseInt(propLookup, envLookup, PROP_JIT_PROFILE_START_THRESHOLD, jitProfileStartThreshold, 1),
                parseInt(propLookup, envLookup, PROP_JIT_COMPILE_THRESHOLD, jitCompileThreshold, 1),
                parseInt(propLookup, envLookup, PROP_JIT_FALLBACK_DIRECT_THRESHOLD, jitFallbackDirectThreshold, 1),
                parseInt(propLookup, envLookup, PROP_JIT_MAX_OPS, jitMaxOps, 1),
                parseInt(propLookup, envLookup, PROP_JIT_MAX_CLASSFILE_BYTES, jitMaxClassfileBytes, 1_024),
                parseInt(propLookup, envLookup, PROP_JIT_MAX_ACTIVE_CLASSES, jitMaxActiveClasses, 1),
                parseInt(propLookup, envLookup, PROP_JIT_MAX_RECOMPILES, jitMaxRecompiles, 1),
                parseInt(propLookup, envLookup, PROP_CACHE_TEMPLATE_SIZE, templateCacheSize, 0),
                parseInt(propLookup, envLookup, PROP_CACHE_LEGACY_SIZE, legacyCacheSize, 0),
                parseInt(propLookup, envLookup, PROP_CACHE_COLOR_SIZE, colorCacheSize, 0),
                parseInt(propLookup, envLookup, PROP_PARSER_MAX_HOVER_DEPTH, maxHoverCompileDepth, 0),
                parseInt(propLookup, envLookup, PROP_RENDERER_MAX_PREPROCESS_DEPTH, maxPreprocessDepth, 1),
                parseInt(propLookup, envLookup, PROP_METRICS_MAX_TRACKED_SHAPES, metricsMaxTrackedShapes, 0),
                parseInt(propLookup, envLookup, PROP_METRICS_MAX_ERROR_TYPES, metricsMaxErrorTypes, 0)
        );
    }

    /**
     * Converts a system property key (e.g. {@code flectone.minimessage.jit.enabled}) into its
     * corresponding environment variable name (e.g. {@code FLECTONE_MINIMESSAGE_JIT_ENABLED}).
     */
    public static @NonNull String toEnvKey(@NonNull String propertyKey) {
        return propertyKey.replace('.', '_').replace('-', '_').toUpperCase(Locale.ROOT);
    }

    /**
     * Creates a new builder pre-populated with {@link #DEFAULTS}.
     */
    public static @NonNull Builder builder() {
        return DEFAULTS.toBuilder();
    }

    /**
     * Creates a new builder pre-populated with all values from this instance.
     */
    public @NonNull Builder toBuilder() {
        return new Builder(this);
    }

    private static @Nullable String readRaw(@NonNull Function<String, @Nullable String> propLookup,
                                            @NonNull Function<String, @Nullable String> envLookup,
                                            @NonNull String propertyKey) {
        String value = propLookup.apply(propertyKey);
        if (value != null && !value.isBlank()) {
            return value.trim();
        }
        value = envLookup.apply(toEnvKey(propertyKey));
        return value != null && !value.isBlank() ? value.trim() : null;
    }

    private static boolean parseBool(@NonNull Function<String, @Nullable String> propLookup,
                                     @NonNull Function<String, @Nullable String> envLookup,
                                     @NonNull String key,
                                     boolean fallback) {
        String raw = readRaw(propLookup, envLookup, key);
        if (raw == null) return fallback;
        if (raw.equalsIgnoreCase("true") || raw.equals("1")) return true;
        if (raw.equalsIgnoreCase("false") || raw.equals("0")) return false;
        return fallback;
    }

    private static int parseInt(@NonNull Function<String, @Nullable String> propLookup,
                                @NonNull Function<String, @Nullable String> envLookup,
                                @NonNull String key,
                                int fallback,
                                int min) {
        String raw = readRaw(propLookup, envLookup, key);
        if (raw == null) return fallback;
        try {
            int parsed = Integer.parseInt(raw);
            return parsed >= min ? parsed : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static long parseLong(@NonNull Function<String, @Nullable String> propLookup,
                                  @NonNull Function<String, @Nullable String> envLookup,
                                  @NonNull String key,
                                  long fallback,
                                  long min) {
        String raw = readRaw(propLookup, envLookup, key);
        if (raw == null) return fallback;
        try {
            long parsed = Long.parseLong(raw);
            return parsed >= min ? parsed : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /**
     * Fluent builder for {@link FlectoneMiniMessageProperties}.
     */
    public static final class Builder {

        private boolean jitEnabled;
        private boolean jitSpeculative;
        private boolean jitFallbackDirect;
        private boolean metricsEnabled;
        private long jitWorkerIdleTimeoutSeconds;
        private int jitQueueCapacity;
        private int jitProfileStartThreshold;
        private int jitCompileThreshold;
        private int jitFallbackDirectThreshold;
        private int jitMaxOps;
        private int jitMaxClassfileBytes;
        private int jitMaxActiveClasses;
        private int jitMaxRecompiles;
        private int templateCacheSize;
        private int legacyCacheSize;
        private int colorCacheSize;
        private int maxHoverCompileDepth;
        private int maxPreprocessDepth;
        private int metricsMaxTrackedShapes;
        private int metricsMaxErrorTypes;

        private Builder(@NonNull FlectoneMiniMessageProperties source) {
            this.jitEnabled = source.jitEnabled;
            this.jitSpeculative = source.jitSpeculative;
            this.jitFallbackDirect = source.jitFallbackDirect;
            this.metricsEnabled = source.metricsEnabled;
            this.jitWorkerIdleTimeoutSeconds = source.jitWorkerIdleTimeoutSeconds;
            this.jitQueueCapacity = source.jitQueueCapacity;
            this.jitProfileStartThreshold = source.jitProfileStartThreshold;
            this.jitCompileThreshold = source.jitCompileThreshold;
            this.jitFallbackDirectThreshold = source.jitFallbackDirectThreshold;
            this.jitMaxOps = source.jitMaxOps;
            this.jitMaxClassfileBytes = source.jitMaxClassfileBytes;
            this.jitMaxActiveClasses = source.jitMaxActiveClasses;
            this.jitMaxRecompiles = source.jitMaxRecompiles;
            this.templateCacheSize = source.templateCacheSize;
            this.legacyCacheSize = source.legacyCacheSize;
            this.colorCacheSize = source.colorCacheSize;
            this.maxHoverCompileDepth = source.maxHoverCompileDepth;
            this.maxPreprocessDepth = source.maxPreprocessDepth;
            this.metricsMaxTrackedShapes = source.metricsMaxTrackedShapes;
            this.metricsMaxErrorTypes = source.metricsMaxErrorTypes;
        }

        public @NonNull Builder jitEnabled(boolean value) { this.jitEnabled = value; return this; }
        public @NonNull Builder jitSpeculative(boolean value) { this.jitSpeculative = value; return this; }
        public @NonNull Builder jitFallbackDirect(boolean value) { this.jitFallbackDirect = value; return this; }
        public @NonNull Builder metricsEnabled(boolean value) { this.metricsEnabled = value; return this; }
        public @NonNull Builder jitWorkerIdleTimeoutSeconds(long value) { this.jitWorkerIdleTimeoutSeconds = value; return this; }
        public @NonNull Builder jitQueueCapacity(int value) { this.jitQueueCapacity = value; return this; }
        public @NonNull Builder jitProfileStartThreshold(int value) { this.jitProfileStartThreshold = value; return this; }
        public @NonNull Builder jitCompileThreshold(int value) { this.jitCompileThreshold = value; return this; }
        public @NonNull Builder jitFallbackDirectThreshold(int value) { this.jitFallbackDirectThreshold = value; return this; }
        public @NonNull Builder jitMaxOps(int value) { this.jitMaxOps = value; return this; }
        public @NonNull Builder jitMaxClassfileBytes(int value) { this.jitMaxClassfileBytes = value; return this; }
        public @NonNull Builder jitMaxActiveClasses(int value) { this.jitMaxActiveClasses = value; return this; }
        public @NonNull Builder jitMaxRecompiles(int value) { this.jitMaxRecompiles = value; return this; }
        public @NonNull Builder templateCacheSize(int value) { this.templateCacheSize = value; return this; }
        public @NonNull Builder legacyCacheSize(int value) { this.legacyCacheSize = value; return this; }
        public @NonNull Builder colorCacheSize(int value) { this.colorCacheSize = value; return this; }
        public @NonNull Builder maxHoverCompileDepth(int value) { this.maxHoverCompileDepth = value; return this; }
        public @NonNull Builder maxPreprocessDepth(int value) { this.maxPreprocessDepth = value; return this; }
        public @NonNull Builder metricsMaxTrackedShapes(int value) { this.metricsMaxTrackedShapes = value; return this; }
        public @NonNull Builder metricsMaxErrorTypes(int value) { this.metricsMaxErrorTypes = value; return this; }

        public @NonNull FlectoneMiniMessageProperties build() {
            return new FlectoneMiniMessageProperties(
                    jitEnabled,
                    jitSpeculative,
                    jitFallbackDirect,
                    metricsEnabled,
                    jitWorkerIdleTimeoutSeconds,
                    jitQueueCapacity,
                    jitProfileStartThreshold,
                    jitCompileThreshold,
                    jitFallbackDirectThreshold,
                    jitMaxOps,
                    jitMaxClassfileBytes,
                    jitMaxActiveClasses,
                    jitMaxRecompiles,
                    templateCacheSize,
                    legacyCacheSize,
                    colorCacheSize,
                    maxHoverCompileDepth,
                    maxPreprocessDepth,
                    metricsMaxTrackedShapes,
                    metricsMaxErrorTypes
            );
        }

    }

}
