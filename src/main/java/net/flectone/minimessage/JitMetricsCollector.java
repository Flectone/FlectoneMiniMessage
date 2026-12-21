package net.flectone.minimessage;

import net.flectone.minimessage.CompiledTemplate.CloseTagOp;
import net.flectone.minimessage.CompiledTemplate.HoverTag;
import net.flectone.minimessage.CompiledTemplate.OpenTagOp;
import net.flectone.minimessage.CompiledTemplate.TemplateOp;
import net.flectone.minimessage.JitMetricsSnapshot.CacheStats;
import net.flectone.minimessage.JitMetricsSnapshot.CompileStats;
import net.flectone.minimessage.JitMetricsSnapshot.DeoptStats;
import net.flectone.minimessage.JitMetricsSnapshot.FeatureStats;
import net.flectone.minimessage.JitMetricsSnapshot.RenderStats;
import net.flectone.minimessage.TemplateProfile.TagSiteProfile;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.IntSupplier;

/**
 * Lock-free, strictly anonymized {@link LongAdder}-backed telemetry collector attached
 * to each {@link FlectoneMiniMessage} instance.
 */
final class JitMetricsCollector {

    private static final String OTHER_BUCKET = "(other)";

    private static final String[] COMPILE_TIME_LABELS = {"<1", "1-5", "5-20", "20-100", ">100"};
    private static final String[] BYTECODE_SIZE_LABELS = {"<2K", "2-6K", "6-12K", "12-24K", ">24K"};
    private static final String[] OPS_COUNT_LABELS = {"1-8", "9-20", "21-50", "51-128", "129-256", ">256"};
    private static final Map<String, Long> EMPTY_COMPILE_TIME_BUCKETS = emptyLabeledMap(COMPILE_TIME_LABELS);
    private static final Map<String, Long> EMPTY_BYTECODE_SIZE_BUCKETS = emptyLabeledMap(BYTECODE_SIZE_LABELS);
    private static final Map<String, Long> EMPTY_OPS_COUNT_BUCKETS = emptyLabeledMap(OPS_COUNT_LABELS);
    private static final RenderStats EMPTY_RENDER_STATS = new RenderStats(0, 0, 0, 0, 0, 0, 0, 0, 0);
    private static final CacheStats EMPTY_CACHE_STATS = new CacheStats(0, 0);
    private static final DeoptStats EMPTY_DEOPT_STATS = new DeoptStats(Map.of(), Map.of(), 0, 0, 0);
    private static final FeatureStats EMPTY_FEATURE_STATS = new FeatureStats(0, 0, 0, 0, 0, 0, 0);
    private static final String[] SITE_KIND_NAMES = {
            "NONE",
            "STANDARD",
            "INSERTING_LEAF",
            "INSERTING_CONTAINER",
            "PREPROCESS_PLAIN",
            "PREPROCESS_CONST_STYLE",
            "PREPROCESS_CONST_GRADIENT",
            "PREPROCESS_VAR_FRAME",
            "UNRESOLVED",
            "FLEX_LEAF",
            "FLEX_CONTAINER",
            "POLY"
    };

    private static final TrapReason[] TRAP_REASONS = TrapReason.values();
    private static final JitRejectReason[] REJECT_REASONS = JitRejectReason.values();
    private static final FallbackCause[] FALLBACK_CAUSES = FallbackCause.values();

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
    private final LongAdder[] compileTimeBuckets = newAdderArray(COMPILE_TIME_LABELS.length);
    private final LongAdder[] bytecodeSizeBuckets = newAdderArray(BYTECODE_SIZE_LABELS.length);
    private final LongAdder[] opsCountBuckets = newAdderArray(OPS_COUNT_LABELS.length);

    // ---- Trap, deopt, fallback, site & feature counters ----
    private final LongAdder[] traps = newAdderArray(TRAP_REASONS.length);
    private final LongAdder[] poisons = newAdderArray(TRAP_REASONS.length);
    private final LongAdder deoptTier2ToTier1 = new LongAdder();
    private final LongAdder deoptToPermanent = new LongAdder();
    private final LongAdder tier1Bailouts = new LongAdder();
    private final LongAdder[] fallbacks = newAdderArray(FALLBACK_CAUSES.length);
    private final LongAdder[] siteKinds = newAdderArray(SITE_KIND_NAMES.length);
    private final LongAdder unquotedNestedArgsTemplates = new LongAdder();
    private final LongAdder strayCustomCloseTemplates = new LongAdder();
    private final LongAdder bedrockGradientTemplates = new LongAdder();

    // ---- Bounded Top-K anonymized maps ----
    private final ConcurrentHashMap<String, LongAdder> janinoErrors = new ConcurrentHashMap<>(4);
    private final ConcurrentHashMap<String, LongAdder> deoptShapes = new ConcurrentHashMap<>(16);
    private final ConcurrentHashMap<String, LongAdder> fallbackShapes = new ConcurrentHashMap<>(16);

    JitMetricsCollector(boolean emptyDefaultTagsEngine,
                        @NonNull FlectoneMiniMessageProperties properties,
                        @NonNull IntSupplier activeClassesSupplier) {
        this.emptyDefaultTagsEngine = emptyDefaultTagsEngine;
        this.properties = properties;
        this.activeClassesSupplier = activeClassesSupplier;
    }

    private static LongAdder @NonNull [] newAdderArray(int length) {
        LongAdder[] arr = new LongAdder[length];
        for (int i = 0; i < length; i++) {
            arr[i] = new LongAdder();
        }
        return arr;
    }

    // ---- Recording methods ----

    void recordPlainRender() {
        plainRenders.increment();
    }

    void recordTier2StaticRender() {
        tier2StaticRenders.increment();
    }

    void recordTier2DynamicRender() {
        tier2DynamicRenders.increment();
    }

    void recordTier1Render() {
        tier1Renders.increment();
    }

    void recordFallbackDirectRender() {
        fallbackDirectRenders.increment();
    }

    void recordInterpreterRender() {
        interpreterRenders.increment();
    }

    void recordAdventureFallbackRender() {
        adventureFallbackRenders.increment();
    }

    void recordLegacyRender() {
        legacyRenders.increment();
    }

    void recordDefaultModifyingFastBail() {
        defaultModifyingFastBailRenders.increment();
    }

    void recordOptions(@NonNull RenderOptions options) {
        int mask = options.hooksMask();
        if (mask != 0) {
            optionHookCombos[mask].increment();
        }
    }

    void recordAstCompile() {
        astCompiles.increment();
    }

    void recordLegacyCacheClear() {
        legacyCacheClears.increment();
    }

    void recordActiveClasses(int active) {
        peakClasses.accumulateAndGet(active, Math::max);
    }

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

        compileTimeBuckets[compileTimeBucket(ms)].increment();
        bytecodeSizeBuckets[bytecodeSizeBucket(bytecodeBytes)].increment();
        opsCountBuckets[opsCountBucket(opCount)].increment();
    }

    void recordFallbackDirectPromoted() {
        fallbackDirectPromoted.increment();
    }

    void recordReject(@NonNull JitRejectReason reason,
                      @NonNull CompiledTemplate template,
                      @Nullable TemplateProfile profile,
                      int bytecodeBytes) {
        rejects[reason.ordinal()].increment();
        if (reason == JitRejectReason.BYTECODE_TOO_LARGE && bytecodeBytes > 0) {
            bytecodeSizeBuckets[bytecodeSizeBucket(bytecodeBytes)].increment();
        }
        if (profile != null && reason == JitRejectReason.TOO_MANY_OPS) {
            opsCountBuckets[opsCountBucket(profile.totalOpCount())].increment();
        }
        recordBoundedShape(deoptShapes, TemplateShape.describe(template, profile),
                properties.metricsMaxTrackedShapes());
    }

    void recordJaninoError(@NonNull Throwable error,
                           @NonNull CompiledTemplate template,
                           @Nullable TemplateProfile profile) {
        rejects[JitRejectReason.JANINO_ERROR.ordinal()].increment();
        recordBoundedShape(janinoErrors, error.getClass().getSimpleName(), properties.metricsMaxErrorTypes());
        recordBoundedShape(deoptShapes, TemplateShape.describe(template, profile), properties.metricsMaxTrackedShapes());
    }

    void recordProfileFeatures(@NonNull CompiledTemplate template, @NonNull TemplateProfile profile) {
        boolean bedrockShadowed = false;
        for (TagSiteProfile site : profile.sites()) {
            byte kind = site.snapshot().kind();
            if (kind > 0 && kind < siteKinds.length) {
                siteKinds[kind].increment();
            }
            if (site.standardTagWasShadowed()) {
                bedrockShadowed = true;
            }
        }
        if (bedrockShadowed) {
            bedrockGradientTemplates.increment();
        }

        boolean[] flags = new boolean[2]; // [0]=unquotedNested, [1]=strayCustomClose
        scanTemplateFeatures(template.ops(), flags);
        if (flags[0]) unquotedNestedArgsTemplates.increment();
        if (flags[1]) strayCustomCloseTemplates.increment();
    }

    void recordTrap(@NonNull TrapReason reason, boolean poisoned) {
        traps[reason.ordinal()].increment();
        if (poisoned) {
            poisons[reason.ordinal()].increment();
        }
    }

    void recordDeoptTier2ToTier1() {
        deoptTier2ToTier1.increment();
    }

    void recordDeoptToPermanent(@NonNull CompiledTemplate template,
                                @Nullable TemplateProfile profile,
                                boolean tier1Bailout) {
        deoptToPermanent.increment();
        if (tier1Bailout) {
            tier1Bailouts.increment();
        }
        recordBoundedShape(deoptShapes, TemplateShape.describe(template, profile),
                properties.metricsMaxTrackedShapes());
    }

    void recordFallback(@NonNull FallbackCause cause,
                        @NonNull CompiledTemplate template,
                        @Nullable TemplateProfile profile) {
        fallbacks[cause.ordinal()].increment();
        recordBoundedShape(fallbackShapes, TemplateShape.describe(template, profile),
                properties.metricsMaxTrackedShapes());
    }

    // ---- Lock-free Snapshot & Drain ----

    static @NonNull JitMetricsSnapshot emptySnapshot(boolean emptyDefaultTagsEngine, int activeClasses) {
        CompileStats compileStats = new CompileStats(
                activeClasses,
                activeClasses,
                0, 0, 0, 0,
                Map.of(),
                Map.of(),
                0, 0,
                EMPTY_COMPILE_TIME_BUCKETS,
                EMPTY_BYTECODE_SIZE_BUCKETS,
                EMPTY_OPS_COUNT_BUCKETS
        );
        return new JitMetricsSnapshot(
                JitMetricsSnapshot.CURRENT_SCHEMA_VERSION,
                0L,
                emptyDefaultTagsEngine,
                EMPTY_RENDER_STATS,
                EMPTY_CACHE_STATS,
                compileStats,
                EMPTY_DEOPT_STATS,
                Map.of(),
                Map.of(),
                EMPTY_FEATURE_STATS,
                Map.of(),
                Map.of()
        );
    }

    private static @NonNull Map<String, Long> emptyLabeledMap(String @NonNull [] labels) {
        Map<String, Long> map = new LinkedHashMap<>(labels.length + 2);
        for (String label : labels) {
            map.put(label, 0L);
        }
        return Collections.unmodifiableMap(map);
    }

    @NonNull JitMetricsSnapshot snapshot() {
        return buildSnapshot(false);
    }

    @NonNull JitMetricsSnapshot drainSnapshot() {
        return buildSnapshot(true);
    }

    private @NonNull JitMetricsSnapshot buildSnapshot(boolean drain) {
        long now = System.currentTimeMillis();
        long prevTs = drain ? lastDrainAtMs.getAndSet(now) : lastDrainAtMs.get();
        long intervalMs = Math.max(0L, now - prevTs);

        RenderStats renderStats = new RenderStats(
                read(plainRenders, drain),
                read(tier2StaticRenders, drain),
                read(tier2DynamicRenders, drain),
                read(tier1Renders, drain),
                read(fallbackDirectRenders, drain),
                read(interpreterRenders, drain),
                read(adventureFallbackRenders, drain),
                read(legacyRenders, drain),
                read(defaultModifyingFastBailRenders, drain)
        );

        CacheStats cacheStats = new CacheStats(
                read(astCompiles, drain),
                read(legacyCacheClears, drain)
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
                read(tier2StaticCompiled, drain),
                read(tier2DynamicCompiled, drain),
                read(tier1Compiled, drain),
                read(fallbackDirectPromoted, drain),
                readEnumMap(REJECT_REASONS, rejects, drain),
                readTopKMap(janinoErrors, properties.metricsMaxErrorTypes(), drain),
                read(totalCompileTimeMs, drain),
                maxCompileMs,
                readLabeledMap(COMPILE_TIME_LABELS, compileTimeBuckets, drain),
                readLabeledMap(BYTECODE_SIZE_LABELS, bytecodeSizeBuckets, drain),
                readLabeledMap(OPS_COUNT_LABELS, opsCountBuckets, drain)
        );

        DeoptStats deoptStats = new DeoptStats(
                readEnumMap(TRAP_REASONS, traps, drain),
                readEnumMap(TRAP_REASONS, poisons, drain),
                read(deoptTier2ToTier1, drain),
                read(deoptToPermanent, drain),
                read(tier1Bailouts, drain)
        );

        Map<String, Long> fallbackMap = readEnumMap(FALLBACK_CAUSES, fallbacks, drain);

        Map<String, Long> siteMap = new LinkedHashMap<>();
        for (int i = 1; i < SITE_KIND_NAMES.length; i++) {
            long val = read(siteKinds[i], drain);
            if (val > 0) {
                siteMap.put(SITE_KIND_NAMES[i], val);
            }
        }

        long preserveOpen = 0, runCmd = 0, removeMissing = 0, ignoreStray = 0;
        for (int mask = 1; mask < 16; mask++) {
            long count = read(optionHookCombos[mask], drain);
            if (count == 0) continue;
            if ((mask & 1) != 0) preserveOpen += count;
            if ((mask & 2) != 0) runCmd += count;
            if ((mask & 4) != 0) removeMissing += count;
            if ((mask & 8) != 0) ignoreStray += count;
        }

        FeatureStats featureStats = new FeatureStats(
                read(unquotedNestedArgsTemplates, drain),
                read(strayCustomCloseTemplates, drain),
                read(bedrockGradientTemplates, drain),
                preserveOpen,
                runCmd,
                removeMissing,
                ignoreStray
        );

        return new JitMetricsSnapshot(
                JitMetricsSnapshot.CURRENT_SCHEMA_VERSION,
                intervalMs,
                emptyDefaultTagsEngine,
                renderStats,
                cacheStats,
                compileStats,
                deoptStats,
                fallbackMap,
                Collections.unmodifiableMap(siteMap),
                featureStats,
                readTopKMap(deoptShapes, properties.metricsMaxTrackedShapes(), drain),
                readTopKMap(fallbackShapes, properties.metricsMaxTrackedShapes(), drain)
        );
    }

    private static long read(@NonNull LongAdder adder, boolean drain) {
        return drain ? adder.sumThenReset() : adder.sum();
    }

    private static <E extends Enum<E>> @NonNull Map<String, Long> readEnumMap(E @NonNull [] values,
                                                                              LongAdder @NonNull [] adders,
                                                                              boolean drain) {
        Map<String, Long> map = new LinkedHashMap<>();
        for (int i = 0; i < values.length; i++) {
            long val = read(adders[i], drain);
            if (val > 0) {
                map.put(values[i].name(), val);
            }
        }
        return Collections.unmodifiableMap(map);
    }

    private static @NonNull Map<String, Long> readLabeledMap(String @NonNull [] labels,
                                                             LongAdder @NonNull [] adders,
                                                             boolean drain) {
        Map<String, Long> map = new LinkedHashMap<>(labels.length + 2);
        for (int i = 0; i < labels.length; i++) {
            map.put(labels[i], read(adders[i], drain));
        }
        return Collections.unmodifiableMap(map);
    }

    private static void recordBoundedShape(@NonNull ConcurrentHashMap<String, LongAdder> map,
                                           @NonNull String key,
                                           int maxEntries) {
        if (maxEntries <= 0) return;
        LongAdder existing = map.get(key);
        if (existing != null) {
            existing.increment();
            return;
        }
        String targetKey = map.size() >= maxEntries ? OTHER_BUCKET : key;
        map.computeIfAbsent(targetKey, ignored -> new LongAdder()).increment();
    }

    private static @NonNull Map<String, Long> readTopKMap(@NonNull ConcurrentHashMap<String, LongAdder> live,
                                                          int maxEntries,
                                                          boolean drain) {
        List<Map.Entry<String, Long>> entries = new ArrayList<>();
        for (Map.Entry<String, LongAdder> entry : live.entrySet()) {
            long val = read(entry.getValue(), drain);
            if (val > 0) {
                entries.add(Map.entry(entry.getKey(), val));
            }
        }
        if (drain && live.size() > maxEntries) {
            live.entrySet().removeIf(e -> e.getValue().sum() == 0);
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

    private static int compileTimeBucket(long ms) {
        if (ms < 1) return 0;
        if (ms < 5) return 1;
        if (ms < 20) return 2;
        if (ms < 100) return 3;
        return 4;
    }

    private static int bytecodeSizeBucket(int bytes) {
        if (bytes < 2_048) return 0;
        if (bytes < 6_144) return 1;
        if (bytes < 12_288) return 2;
        if (bytes < 24_576) return 3;
        return 4;
    }

    private static int opsCountBucket(int ops) {
        if (ops <= 8) return 0;
        if (ops <= 20) return 1;
        if (ops <= 50) return 2;
        if (ops <= 128) return 3;
        if (ops <= 256) return 4;
        return 5;
    }

    private static void scanTemplateFeatures(@NonNull List<TemplateOp> ops, boolean[] flags) {
        for (TemplateOp op : ops) {
            if (op instanceof OpenTagOp open) {
                if (open.unquotedDynamicArgMask != 0) {
                    flags[0] = true;
                }
                if (open.compiled instanceof HoverTag hover && hover.staticStyle() == null) {
                    scanTemplateFeatures(hover.template().ops(), flags);
                }
            } else if (op instanceof CloseTagOp close && close.standardTag() == null) {
                flags[1] = true;
            }
        }
    }

}
