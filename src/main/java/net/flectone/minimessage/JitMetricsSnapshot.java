package net.flectone.minimessage;

import org.jspecify.annotations.NonNull;

import java.util.Map;

/**
 * Immutable, strictly anonymized telemetry snapshot of {@link FlectoneMiniMessage} execution,
 * JIT compilation, traps, deoptimizations, and Adventure fallback causes.
 *
 * <p>No template strings, user text, custom tag names, arguments, or exception messages are ever
 * included. Pure Java records suitable for direct serialization (e.g. via Jackson).</p>
 */
public record JitMetricsSnapshot(
        int schemaVersion,
        long intervalMs,
        boolean emptyDefaultTagsEngine,
        @NonNull RenderStats renders,
        @NonNull CacheStats cache,
        @NonNull CompileStats jit,
        @NonNull DeoptStats deopt,
        @NonNull Map<String, Long> fallbacks,
        @NonNull Map<String, Long> siteKinds,
        @NonNull FeatureStats features,
        @NonNull Map<String, Long> topDeoptShapes,
        @NonNull Map<String, Long> topFallbackShapes
) {

    /** Current telemetry payload schema version. */
    public static final int CURRENT_SCHEMA_VERSION = 1;

    /**
     * Per-tier render execution counters.
     */
    public record RenderStats(
            long plain,
            long tier2Static,
            long tier2Dynamic,
            long tier1Conservative,
            long fallbackDirect,
            long interpreter,
            long adventureFallback,
            long legacy,
            long defaultModifyingFastBail
    ) {
        /** Total completed renders across all execution tiers. */
        public long total() {
            return plain + tier2Static + tier2Dynamic + tier1Conservative + fallbackDirect + interpreter + adventureFallback;
        }
    }

    /**
     * Template compilation and legacy cache eviction counters.
     */
    public record CacheStats(
            long astCompiles,
            long legacyCacheClears
    ) {
    }

    /**
     * Background JIT compiler counts, rejection reasons, and size/latency histograms.
     */
    public record CompileStats(
            int activeClasses,
            int peakClasses,
            long tier2StaticCompiled,
            long tier2DynamicCompiled,
            long tier1ConservativeCompiled,
            long fallbackDirectPromoted,
            @NonNull Map<String, Long> rejects,
            @NonNull Map<String, Long> janinoErrorTypes,
            long totalCompileTimeMs,
            long maxCompileTimeMs,
            @NonNull Map<String, Long> compileTimeMsBuckets,
            @NonNull Map<String, Long> bytecodeBytesBuckets,
            @NonNull Map<String, Long> opsCountBuckets
    ) {
    }

    /**
     * Speculative guard trap, poison, and deoptimization counters.
     */
    public record DeoptStats(
            @NonNull Map<String, Long> traps,
            @NonNull Map<String, Long> poisons,
            long tier2ToTier1,
            long toPermanent,
            long tier1Bailouts
    ) {
    }

    /**
     * Anonymized feature and {@link RenderOptions} usage counters.
     */
    public record FeatureStats(
            long unquotedNestedArgsTemplates,
            long strayCustomCloseTemplates,
            long bedrockGradientShadowedTemplates,
            long preserveOpenColorTagsRenders,
            long runCommandClickHandlerRenders,
            long removeMissingTagsRenders,
            long ignoreStraySelfClosingTagsRenders
    ) {
    }

}
