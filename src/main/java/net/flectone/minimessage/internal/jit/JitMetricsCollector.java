package net.flectone.minimessage.internal.jit;

import lombok.RequiredArgsConstructor;
import net.flectone.minimessage.FlectoneMiniMessageProperties;
import net.flectone.minimessage.JitMetricsSnapshot;
import net.flectone.minimessage.JitMetricsSnapshot.CacheStats;
import net.flectone.minimessage.JitMetricsSnapshot.CompileStats;
import net.flectone.minimessage.JitMetricsSnapshot.DeoptStats;
import net.flectone.minimessage.JitMetricsSnapshot.FeatureStats;
import net.flectone.minimessage.JitMetricsSnapshot.RenderStats;
import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.internal.template.FallbackCause;
import net.flectone.minimessage.internal.template.RenderOptionSupport;
import net.flectone.minimessage.internal.template.TemplateAst;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.IntSupplier;

/**
 * Lock-free, strictly anonymized {@link LongAdder}-backed telemetry collector attached
 * to each {@code FlectoneMiniMessage} instance.
 *
 * <p>Internal API — not part of the public contract.</p>
 */
@RequiredArgsConstructor
public final class JitMetricsCollector {

    private static final TrapReason[] TRAP_REASONS = TrapReason.values();
    private static final JitRejectReason[] REJECT_REASONS = JitRejectReason.values();
    private static final FallbackCause[] FALLBACK_CAUSES = FallbackCause.values();
    private static final SiteKind[] SITE_KINDS = SiteKind.values();

    private final boolean emptyDefaultTagsEngine;
    private final @NonNull FlectoneMiniMessageProperties properties;
    private final @NonNull IntSupplier activeClassesSupplier;
    private final AtomicLong lastDrainAtMs = new AtomicLong(System.currentTimeMillis());

    // ---- Hot-path render counters ----
    private final LongAdder plainRenders = new LongAdder();
    private final LongAdder tier2StaticRenders = new LongAdder();
    private final LongAdder tier2DynamicRenders = new LongAdder();
    private final LongAdder tier1Renders = new LongAdder();
    private final LongAdder fallbackDirectRenders = new LongAdder();
    private final LongAdder interpreterRenders = new LongAdder();
    private final LongAdder adventureFallbackRenders = new LongAdder();
    private final LongAdder legacyRenders = new LongAdder();
    private final LongAdder defaultModifyingFastBailRenders = new LongAdder();
    private final LongAdder[] optionHookCombos = newAdderArray(16);

    // ---- Cache & compile counters ----
    private final LongAdder astCompiles = new LongAdder();
    private final LongAdder legacyCacheClears = new LongAdder();
    private final LongAdder tier2StaticCompiled = new LongAdder();
    private final LongAdder tier2DynamicCompiled = new LongAdder();
    private final LongAdder tier1Compiled = new LongAdder();
    private final LongAdder fallbackDirectPromoted = new LongAdder();
    private final LongAdder[] rejects = newAdderArray(REJECT_REASONS.length);
    private final LongAdder totalCompileTimeMs = new LongAdder();
    private final AtomicLong maxCompileTimeMs = new AtomicLong();
    private final AtomicInteger peakClasses = new AtomicInteger();
    private final HistogramBuckets compileTimeBuckets = new HistogramBuckets(
            JitMetricsSnapshotBuilder.COMPILE_TIME_LABELS, JitMetricsSnapshotBuilder::compileTimeBucket);
    private final HistogramBuckets bytecodeSizeBuckets = new HistogramBuckets(
            JitMetricsSnapshotBuilder.BYTECODE_SIZE_LABELS, JitMetricsSnapshotBuilder::bytecodeSizeBucket);
    private final HistogramBuckets opsCountBuckets = new HistogramBuckets(
            JitMetricsSnapshotBuilder.OPS_COUNT_LABELS, JitMetricsSnapshotBuilder::opsCountBucket);

    // ---- Trap, deopt, fallback, site & feature counters ----
    private final LongAdder[] traps = newAdderArray(TRAP_REASONS.length);
    private final LongAdder[] poisons = newAdderArray(TRAP_REASONS.length);
    private final LongAdder deoptTier2ToTier1 = new LongAdder();
    private final LongAdder deoptToPermanent = new LongAdder();
    private final LongAdder tier1Bailouts = new LongAdder();
    private final LongAdder[] fallbacks = newAdderArray(FALLBACK_CAUSES.length);
    private final LongAdder[] siteKinds = newAdderArray(SITE_KINDS.length);
    private final LongAdder unquotedNestedArgsTemplates = new LongAdder();
    private final LongAdder strayCustomCloseTemplates = new LongAdder();
    private final LongAdder bedrockGradientTemplates = new LongAdder();

    // ---- Bounded Top-K anonymized maps ----
    private final BoundedTopKCounter janinoErrors = new BoundedTopKCounter(4);
    private final BoundedTopKCounter deoptShapes = new BoundedTopKCounter(16);
    private final BoundedTopKCounter fallbackShapes = new BoundedTopKCounter(16);

    private static LongAdder @NonNull [] newAdderArray(int length) {
        LongAdder[] arr = new LongAdder[length];
        for (int i = 0; i < length; i++) {
            arr[i] = new LongAdder();
        }
        return arr;
    }

    public static @NonNull JitMetricsSnapshot emptySnapshot(boolean emptyDefaultTagsEngine, int activeClasses) {
        return JitMetricsSnapshotBuilder.emptySnapshot(emptyDefaultTagsEngine, activeClasses);
    }

    public void recordPlainRender() { plainRenders.increment(); }
    public void recordTier2StaticRender() { tier2StaticRenders.increment(); }
    public void recordTier2DynamicRender() { tier2DynamicRenders.increment(); }
    public void recordTier1Render() { tier1Renders.increment(); }
    public void recordFallbackDirectRender() { fallbackDirectRenders.increment(); }
    public void recordInterpreterRender() { interpreterRenders.increment(); }
    public void recordAdventureFallbackRender() { adventureFallbackRenders.increment(); }
    public void recordLegacyRender() { legacyRenders.increment(); }
    public void recordDefaultModifyingFastBail() { defaultModifyingFastBailRenders.increment(); }
    public void recordAstCompile() { astCompiles.increment(); }
    public void recordLegacyCacheClear() { legacyCacheClears.increment(); }

    public void recordOptions(@NonNull RenderOptions options) {
        int mask = RenderOptionSupport.hooksMask(options);
        if (mask != 0) {
            optionHookCombos[mask].increment();
        }
    }

    public void recordFallback(@NonNull FallbackCause cause,
                               @NonNull TemplateAst ast,
                               @Nullable TemplateProfile profile) {
        fallbacks[cause.ordinal()].increment();
        fallbackShapes.record(TemplateShape.describe(ast, profile), properties.metricsMaxTrackedShapes());
    }

    void recordActiveClasses(int active) { peakClasses.accumulateAndGet(active, Math::max); }
    void recordFallbackDirectPromoted() { fallbackDirectPromoted.increment(); }
    void recordDeoptTier2ToTier1() { deoptTier2ToTier1.increment(); }

    void recordCompiled(boolean isStatic, @NonNull JitTier tier, int bytecodeBytes, int opCount, long compileTimeNanos) {
        if (tier == JitTier.TIER2_SPECULATIVE) {
            if (isStatic) {
                tier2StaticCompiled.increment();
            } else {
                tier2DynamicCompiled.increment();
            }
        } else if (tier == JitTier.TIER1_CONSERVATIVE) {
            tier1Compiled.increment();
        }

        long ms = Math.max(0L, compileTimeNanos / 1_000_000L);
        totalCompileTimeMs.add(ms);
        maxCompileTimeMs.accumulateAndGet(ms, Math::max);

        compileTimeBuckets.record(ms);
        bytecodeSizeBuckets.record(bytecodeBytes);
        opsCountBuckets.record(opCount);
    }

    void recordReject(@NonNull JitRejectReason reason,
                      @NonNull TemplateAst ast,
                      @Nullable TemplateProfile profile,
                      int bytecodeBytes) {
        rejects[reason.ordinal()].increment();
        if (reason == JitRejectReason.BYTECODE_TOO_LARGE && bytecodeBytes > 0) {
            bytecodeSizeBuckets.record(bytecodeBytes);
        }
        if (profile != null && reason == JitRejectReason.TOO_MANY_OPS) {
            opsCountBuckets.record(profile.totalOpCount());
        }
        deoptShapes.record(TemplateShape.describe(ast, profile), properties.metricsMaxTrackedShapes());
    }

    void recordJaninoError(@NonNull Throwable error,
                           @NonNull TemplateAst ast,
                           @Nullable TemplateProfile profile) {
        rejects[JitRejectReason.JANINO_ERROR.ordinal()].increment();
        janinoErrors.record(error.getClass().getSimpleName(), properties.metricsMaxErrorTypes());
        deoptShapes.record(TemplateShape.describe(ast, profile), properties.metricsMaxTrackedShapes());
    }

    void recordProfileFeatures(@NonNull TemplateProfile profile) {
        boolean bedrockShadowed = false;
        for (TagSiteProfile site : profile.sites()) {
            SiteKind kind = site.snapshot().kind();
            if (kind != SiteKind.NONE) {
                siteKinds[kind.ordinal()].increment();
            }
            if (site.standardTagWasShadowed()) {
                bedrockShadowed = true;
            }
        }
        if (bedrockShadowed) {
            bedrockGradientTemplates.increment();
        }

        TemplateMetadata meta = profile.metadata();
        if (meta.hasUnquotedNestedArgs()) unquotedNestedArgsTemplates.increment();
        if (meta.hasStrayCustomClose()) strayCustomCloseTemplates.increment();
    }

    void recordTrap(@NonNull TrapReason reason, boolean poisoned) {
        traps[reason.ordinal()].increment();
        if (poisoned) {
            poisons[reason.ordinal()].increment();
        }
    }

    void recordDeoptToPermanent(@NonNull TemplateAst ast,
                                @Nullable TemplateProfile profile,
                                boolean tier1Bailout) {
        deoptToPermanent.increment();
        if (tier1Bailout) {
            tier1Bailouts.increment();
        }
        deoptShapes.record(TemplateShape.describe(ast, profile), properties.metricsMaxTrackedShapes());
    }

    public @NonNull JitMetricsSnapshot snapshot() {
        return buildSnapshot(false);
    }

    public @NonNull JitMetricsSnapshot drainSnapshot() {
        return buildSnapshot(true);
    }

    private @NonNull JitMetricsSnapshot buildSnapshot(boolean drain) {
        long now = System.currentTimeMillis();
        long prevTs = drain ? lastDrainAtMs.getAndSet(now) : lastDrainAtMs.get();
        long intervalMs = Math.max(0L, now - prevTs);

        RenderStats renderStats = new RenderStats(
                JitMetricsSnapshotBuilder.read(plainRenders, drain),
                JitMetricsSnapshotBuilder.read(tier2StaticRenders, drain),
                JitMetricsSnapshotBuilder.read(tier2DynamicRenders, drain),
                JitMetricsSnapshotBuilder.read(tier1Renders, drain),
                JitMetricsSnapshotBuilder.read(fallbackDirectRenders, drain),
                JitMetricsSnapshotBuilder.read(interpreterRenders, drain),
                JitMetricsSnapshotBuilder.read(adventureFallbackRenders, drain),
                JitMetricsSnapshotBuilder.read(legacyRenders, drain),
                JitMetricsSnapshotBuilder.read(defaultModifyingFastBailRenders, drain)
        );

        CacheStats cacheStats = new CacheStats(
                JitMetricsSnapshotBuilder.read(astCompiles, drain),
                JitMetricsSnapshotBuilder.read(legacyCacheClears, drain)
        );

        int activeClasses = activeClassesSupplier.getAsInt();
        int peak = drain
                ? Math.max(activeClasses, peakClasses.getAndSet(activeClasses))
                : Math.max(activeClasses, peakClasses.get());
        long maxCompileMs = drain
                ? maxCompileTimeMs.getAndSet(0L)
                : maxCompileTimeMs.get();

        CompileStats compileStats = new CompileStats(
                activeClasses,
                peak,
                JitMetricsSnapshotBuilder.read(tier2StaticCompiled, drain),
                JitMetricsSnapshotBuilder.read(tier2DynamicCompiled, drain),
                JitMetricsSnapshotBuilder.read(tier1Compiled, drain),
                JitMetricsSnapshotBuilder.read(fallbackDirectPromoted, drain),
                JitMetricsSnapshotBuilder.readEnumMap(REJECT_REASONS, rejects, 0, drain),
                janinoErrors.readTopK(properties.metricsMaxErrorTypes(), drain),
                JitMetricsSnapshotBuilder.read(totalCompileTimeMs, drain),
                maxCompileMs,
                compileTimeBuckets.read(drain),
                bytecodeSizeBuckets.read(drain),
                opsCountBuckets.read(drain)
        );

        DeoptStats deoptStats = new DeoptStats(
                JitMetricsSnapshotBuilder.readEnumMap(TRAP_REASONS, traps, 0, drain),
                JitMetricsSnapshotBuilder.readEnumMap(TRAP_REASONS, poisons, 0, drain),
                JitMetricsSnapshotBuilder.read(deoptTier2ToTier1, drain),
                JitMetricsSnapshotBuilder.read(deoptToPermanent, drain),
                JitMetricsSnapshotBuilder.read(tier1Bailouts, drain)
        );

        FeatureStats featureStats = JitMetricsSnapshotBuilder.buildFeatureStats(
                JitMetricsSnapshotBuilder.read(unquotedNestedArgsTemplates, drain),
                JitMetricsSnapshotBuilder.read(strayCustomCloseTemplates, drain),
                JitMetricsSnapshotBuilder.read(bedrockGradientTemplates, drain),
                optionHookCombos,
                drain
        );

        return new JitMetricsSnapshot(
                JitMetricsSnapshot.CURRENT_SCHEMA_VERSION,
                intervalMs,
                emptyDefaultTagsEngine,
                renderStats,
                cacheStats,
                compileStats,
                deoptStats,
                JitMetricsSnapshotBuilder.readEnumMap(FALLBACK_CAUSES, fallbacks, 0, drain),
                JitMetricsSnapshotBuilder.readEnumMap(SITE_KINDS, siteKinds, 1, drain),
                featureStats,
                deoptShapes.readTopK(properties.metricsMaxTrackedShapes(), drain),
                fallbackShapes.readTopK(properties.metricsMaxTrackedShapes(), drain)
        );
    }

}
