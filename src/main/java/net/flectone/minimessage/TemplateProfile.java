package net.flectone.minimessage;

import net.flectone.minimessage.CompiledTemplate.ClickTag;
import net.flectone.minimessage.CompiledTemplate.CloseTagOp;
import net.flectone.minimessage.CompiledTemplate.GradientTag;
import net.flectone.minimessage.CompiledTemplate.HoverTag;
import net.flectone.minimessage.CompiledTemplate.InvalidTag;
import net.flectone.minimessage.CompiledTemplate.OpenTagOp;
import net.flectone.minimessage.CompiledTemplate.RainbowTag;
import net.flectone.minimessage.CompiledTemplate.TemplateOp;
import net.flectone.minimessage.tag.StandardTag;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.Style;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Function;

/**
 * Runtime profiling data and deoptimization state (analogous to HotSpot's {@code MethodData})
 * attached lazily to hot {@link CompiledTemplate} instances.
 */
final class TemplateProfile {

    static final int POISON_STATIC_CONST = 1;
    static final int POISON_OPTIONS_DEFAULT = 1 << 1;
    static final int POISON_STANDARD_OWNERSHIP = 1 << 2;
    static final int POISON_TAG_SPECULATION = 1 << 3;
    static final int POISON_PREPROCESS_CONST = 1 << 4;
    static final int POISON_PREPROCESS_STYLE = 1 << 5;
    static final int POISON_STATIC_CLICK_ARG = 1 << 6;
    static final int POISON_FALLBACK_DIRECT = 1 << 7;

    private static final String[] EMPTY_STRINGS = new String[0];
    private static final StandardTag[] EMPTY_STD_TAGS = new StandardTag[0];
    private static final Object MULTIPLE_RUN_CLICK_HANDLERS = new Object();

    private record ProfileState(
            @NonNull JitTier tier,
            boolean compileInFlight,
            int recompileCount,
            int poisonMask,
            @Nullable JitRunner activeRunner,
            @Nullable JitRunner conservativeRunner
    ) {
        static final ProfileState INITIAL =
                new ProfileState(JitTier.INTERPRETER, false, 0, 0, null, null);
    }

    private final @NonNull CompiledTemplate template;
    private final int requiredStandardMask;
    private final String @NonNull [] requiredStandardNames;
    private final StandardTag @NonNull [] requiredStandardTags;
    private final boolean staticallyStandardOnly;
    private final boolean hasRunCommandClick;
    private final boolean hasColorizerTag;
    private final boolean hasStrayCloseSensitiveTags;
    private final int totalOpCount;
    private final TagSiteProfile @NonNull [] sites;

    // Lock-free profiling, lifecycle, trap, and diagnostic state
    private final AtomicInteger invocations = new AtomicInteger();
    private final AtomicInteger fallbackHits = new AtomicInteger();
    private final AtomicReference<ProfileState> state = new AtomicReference<>(ProfileState.INITIAL);
    private final AtomicBoolean sawPreserveOpenColorTags = new AtomicBoolean(false);
    private final AtomicReference<@Nullable Object> runClickHandler = new AtomicReference<>();
    private final AtomicBoolean featuresRecorded = new AtomicBoolean(false);
    private final LongAdder fastExecutions = new LongAdder();
    private final LongAdder fastSinceLastTrap = new LongAdder();
    private final AtomicInteger trapCount = new AtomicInteger();
    private final AtomicIntegerArray reasonTraps = new AtomicIntegerArray(TrapReason.values().length);
    private final AtomicIntegerArray burstTraps = new AtomicIntegerArray(TrapReason.values().length);
    private volatile @Nullable Throwable lastCompileError;
    private volatile @Nullable String lastRejectReason;

    TemplateProfile(@NonNull CompiledTemplate template) {
        this.template = template;
        int[] counters = new int[3]; // [0]=siteCount, [1]=opCount, [2]=mask
        boolean[] flags = new boolean[]{true, false, false, false}; // [0]=staticOnly, [1]=hasRunCmd, [2]=hasColorizer, [3]=hasStrayClose
        Map<String, StandardTag> stdEntries = new LinkedHashMap<>(4);
        indexOps(template.ops(), counters, flags, stdEntries);

        int siteCount = counters[0];
        this.totalOpCount = counters[1];
        this.requiredStandardMask = counters[2];
        this.staticallyStandardOnly = flags[0];
        this.hasRunCommandClick = flags[1];
        this.hasColorizerTag = flags[2];
        this.hasStrayCloseSensitiveTags = flags[3];

        if (stdEntries.isEmpty()) {
            this.requiredStandardNames = EMPTY_STRINGS;
            this.requiredStandardTags = EMPTY_STD_TAGS;
        } else {
            this.requiredStandardNames = new String[stdEntries.size()];
            this.requiredStandardTags = new StandardTag[stdEntries.size()];
            int i = 0;
            for (Map.Entry<String, StandardTag> e : stdEntries.entrySet()) {
                this.requiredStandardNames[i] = e.getKey();
                this.requiredStandardTags[i] = e.getValue();
                i++;
            }
        }

        this.sites = new TagSiteProfile[siteCount];
        for (int i = 0; i < siteCount; i++) {
            this.sites[i] = new TagSiteProfile();
        }
    }

    private static void indexOps(@NonNull List<TemplateOp> ops,
                                 int[] counters,
                                 boolean[] flags,
                                 @NonNull Map<String, StandardTag> stdEntries) {
        counters[1] += ops.size();
        for (TemplateOp op : ops) {
            if (op instanceof OpenTagOp open) {
                counters[0]++;
                if (open.standardTag != null) {
                    counters[2] |= StandardTagIndex.bit(open.standardTag);
                    stdEntries.putIfAbsent(open.name, open.standardTag);
                }
                if (open.compiled == null || open.compiled instanceof InvalidTag) {
                    flags[0] = false;
                } else if (open.compiled instanceof ClickTag click) {
                    if ("run_command".equals(click.action())) {
                        flags[1] = true;
                    }
                    if (click.dynamicValue()) {
                        flags[0] = false;
                    }
                } else if (open.compiled instanceof GradientTag || open.compiled instanceof RainbowTag) {
                    flags[2] = true;
                } else if (open.compiled instanceof HoverTag hover) {
                    if (hover.staticStyle() == null) {
                        indexOps(hover.template().ops(), counters, flags, stdEntries);
                    }
                }
            } else if (op instanceof CloseTagOp close) {
                if (close.standardTag() != null) {
                    counters[2] |= StandardTagIndex.bit(close.standardTag());
                    stdEntries.putIfAbsent(close.name(), close.standardTag());
                    if (close.standardTag() == StandardTag.NEWLINE) {
                        flags[3] = true;
                    }
                } else {
                    flags[0] = false;
                    flags[3] = true;
                }
            }
        }
    }

    int requiredStandardMask() { return requiredStandardMask; }
    String @NonNull [] requiredStandardNames() { return requiredStandardNames; }
    StandardTag @NonNull [] requiredStandardTags() { return requiredStandardTags; }
    boolean staticallyStandardOnly() { return staticallyStandardOnly; }
    boolean hasRunCommandClick() { return hasRunCommandClick; }
    boolean hasColorizerTag() { return hasColorizerTag; }
    boolean hasStrayCloseSensitiveTags() { return hasStrayCloseSensitiveTags; }
    int totalOpCount() { return totalOpCount; }
    TagSiteProfile @NonNull [] sites() { return sites; }
    @NonNull JitTier tier() { return state.get().tier(); }
    int trapCount() { return trapCount.get(); }
    int recompileCount() { return state.get().recompileCount(); }
    int poisonMask() { return state.get().poisonMask(); }
    boolean isCompileInFlight() { return state.get().compileInFlight(); }
    boolean sawPreserveOpenColorTags() { return sawPreserveOpenColorTags.get(); }

    @SuppressWarnings("unchecked")
    @Nullable Function<String, ClickEvent<?>> observedRunClickHandler() {
        Object h = runClickHandler.get();
        return h == null || h == MULTIPLE_RUN_CLICK_HANDLERS ? null : (Function<String, ClickEvent<?>>) h;
    }

    boolean multipleRunClickHandlers() { return runClickHandler.get() == MULTIPLE_RUN_CLICK_HANDLERS; }
    @Nullable Throwable lastCompileError() { return lastCompileError; }
    @Nullable String lastRejectReason() { return lastRejectReason; }

    void setLastCompileError(@Nullable Throwable error) { lastCompileError = error; }
    void setLastRejectReason(@Nullable String reason) { lastRejectReason = reason; }

    void setCompileInFlight(boolean value) {
        while (true) {
            ProfileState cur = state.get();
            if (cur.compileInFlight() == value) {
                return;
            }
            ProfileState next = new ProfileState(
                    cur.tier(), value, cur.recompileCount(), cur.poisonMask(),
                    cur.activeRunner(), cur.conservativeRunner());
            if (state.compareAndSet(cur, next)) {
                return;
            }
        }
    }

    boolean tryClaimFeaturesRecorded() {
        return featuresRecorded.compareAndSet(false, true);
    }

    int incrementInvocations() {
        return invocations.incrementAndGet();
    }

    int incrementFallbackHits() {
        return fallbackHits.incrementAndGet();
    }

    void recordFastExecution() {
        fastExecutions.increment();
        fastSinceLastTrap.increment();
    }

    @Nullable TagSiteProfile site(int siteIndex) {
        return siteIndex >= 0 && siteIndex < sites.length ? sites[siteIndex] : null;
    }

    void recordOptions(@NonNull RenderOptions options) {
        if (options.preserveOpenColorTags()) {
            sawPreserveOpenColorTags.set(true);
        }
        if (hasRunCommandClick) {
            Function<String, ClickEvent<?>> handler = options.runCommandClickHandler();
            if (handler != null) {
                recordRunClickHandler(handler);
            }
        }
    }

    private void recordRunClickHandler(@NonNull Function<String, ClickEvent<?>> handler) {
        Object cur = runClickHandler.get();
        if (cur == handler || cur == MULTIPLE_RUN_CLICK_HANDLERS) {
            return;
        }
        if (cur == null && runClickHandler.compareAndSet(null, handler)) {
            return;
        }
        cur = runClickHandler.get();
        if (cur != handler && cur != MULTIPLE_RUN_CLICK_HANDLERS) {
            runClickHandler.set(MULTIPLE_RUN_CLICK_HANDLERS);
        }
    }

    boolean isPoisoned(int bit) {
        return (state.get().poisonMask() & bit) != 0;
    }

    private void syncJitRunner() {
        while (true) {
            ProfileState latest = state.get();
            template.setJitRunner(latest.activeRunner());
            if (state.get() == latest) {
                return;
            }
        }
    }

    private boolean trySetPoisonBit(int bit) {
        while (true) {
            ProfileState cur = state.get();
            if ((cur.poisonMask() & bit) != 0) {
                return false;
            }
            ProfileState next = new ProfileState(
                    cur.tier(), cur.compileInFlight(), cur.recompileCount(), cur.poisonMask() | bit,
                    cur.activeRunner(), cur.conservativeRunner());
            if (state.compareAndSet(cur, next)) {
                return true;
            }
        }
    }

    private boolean tryDeoptTier1ToPermanent() {
        while (true) {
            ProfileState cur = state.get();
            if (cur.tier() != JitTier.TIER1_CONSERVATIVE) {
                return false;
            }
            ProfileState next = new ProfileState(
                    JitTier.DEOPT_PERMANENT, cur.compileInFlight(), cur.recompileCount(), cur.poisonMask(),
                    null, cur.conservativeRunner());
            if (state.compareAndSet(cur, next)) {
                syncJitRunner();
                return true;
            }
        }
    }

    /**
     * Records a trap event and returns {@code true} if the assumption crossed its poison threshold
     * (either via burst or sustained trap rate >= 5% for ratio-gated guards) and the template
     * should be deoptimized / recompiled to a more conservative tier.
     */
    boolean recordTrap(@NonNull TrapReason reason, @NonNull FlectoneMiniMessage engine) {
        trapCount.incrementAndGet();
        int ord = reason.ordinal();
        int count = reasonTraps.incrementAndGet(ord);
        long sinceLast = fastSinceLastTrap.sumThenReset();
        long totalFast = fastExecutions.sum();
        boolean collectMetrics = engine.metricsEnabled();

        if (isPoisoned(reason.poisonBit)) {
            if (collectMetrics) {
                engine.metrics().recordTrap(reason, false);
            }
            if (count >= 8
                    && (long) count * 10L >= totalFast
                    && tryDeoptTier1ToPermanent()) {
                if (collectMetrics) {
                    engine.metrics().recordDeoptToPermanent(template, this, true);
                }
            }
            return false;
        }

        if (!reason.ratioGated) {
            if (count >= reason.poisonThreshold && trySetPoisonBit(reason.poisonBit)) {
                if (collectMetrics) {
                    engine.metrics().recordTrap(reason, true);
                }
                return true;
            }
            if (collectMetrics) {
                engine.metrics().recordTrap(reason, false);
            }
            return false;
        }

        int burst;
        if (sinceLast < 5L) {
            burst = burstTraps.incrementAndGet(ord);
        } else {
            burstTraps.set(ord, 1);
            burst = 1;
        }

        boolean isBurst = burst >= reason.poisonThreshold;
        boolean isHighRate = count >= reason.poisonThreshold && (long) count * 20L >= totalFast;
        if ((isBurst || isHighRate) && trySetPoisonBit(reason.poisonBit)) {
            if (collectMetrics) {
                engine.metrics().recordTrap(reason, true);
            }
            return true;
        }
        if (collectMetrics) {
            engine.metrics().recordTrap(reason, false);
        }
        return false;
    }

    boolean tryClaimRecompile(int maxRecompiles) {
        while (true) {
            ProfileState cur = state.get();
            if (cur.compileInFlight() || cur.tier() == JitTier.DEOPT_PERMANENT) {
                return false;
            }
            if (cur.recompileCount() >= maxRecompiles) {
                ProfileState next = new ProfileState(
                        JitTier.DEOPT_PERMANENT, false, cur.recompileCount(), cur.poisonMask(),
                        null, cur.conservativeRunner());
                if (state.compareAndSet(cur, next)) {
                    syncJitRunner();
                    return false;
                }
                continue;
            }
            ProfileState next = new ProfileState(
                    cur.tier(), true, cur.recompileCount(), cur.poisonMask(),
                    cur.activeRunner(), cur.conservativeRunner());
            if (state.compareAndSet(cur, next)) {
                return true;
            }
        }
    }

    void finishCompile(@Nullable JitRunner runner, @NonNull JitTier newTier) {
        while (true) {
            ProfileState cur = state.get();
            ProfileState next;
            if (runner == null) {
                next = new ProfileState(
                        JitTier.DEOPT_PERMANENT, false, cur.recompileCount(), cur.poisonMask(),
                        null, cur.conservativeRunner());
            } else {
                JitRunner conservative = newTier == JitTier.TIER1_CONSERVATIVE ? runner : cur.conservativeRunner();
                next = new ProfileState(
                        newTier, false, cur.recompileCount() + 1, cur.poisonMask(),
                        runner, conservative);
            }
            if (state.compareAndSet(cur, next)) {
                if (runner != null) {
                    fastExecutions.reset();
                    fastSinceLastTrap.reset();
                }
                syncJitRunner();
                return;
            }
        }
    }

    boolean installFallbackDirect(@NonNull JitRunner runner) {
        while (true) {
            ProfileState cur = state.get();
            if (cur.activeRunner() != null || (cur.poisonMask() & POISON_FALLBACK_DIRECT) != 0) {
                return false;
            }
            ProfileState next = new ProfileState(
                    JitTier.FALLBACK_DIRECT, cur.compileInFlight(), cur.recompileCount(), cur.poisonMask(),
                    runner, cur.conservativeRunner());
            if (state.compareAndSet(cur, next)) {
                syncJitRunner();
                return true;
            }
        }
    }

    void deoptimizeToConservative(@NonNull FlectoneMiniMessage engine) {
        int maxRecompiles = engine.properties().jitMaxRecompiles();
        while (true) {
            ProfileState cur = state.get();
            if (cur.tier() == JitTier.DEOPT_PERMANENT) {
                return;
            }
            JitRunner conservative = cur.conservativeRunner();
            if (conservative != null && cur.tier() == JitTier.TIER2_SPECULATIVE) {
                ProfileState next = new ProfileState(
                        JitTier.TIER1_CONSERVATIVE, cur.compileInFlight(), cur.recompileCount(), cur.poisonMask(),
                        conservative, conservative);
                if (state.compareAndSet(cur, next)) {
                    fastExecutions.reset();
                    fastSinceLastTrap.reset();
                    syncJitRunner();
                    if (engine.metricsEnabled()) {
                        engine.metrics().recordDeoptTier2ToTier1();
                    }
                    return;
                }
                continue;
            }
            if (cur.recompileCount() >= maxRecompiles) {
                ProfileState next = new ProfileState(
                        JitTier.DEOPT_PERMANENT, cur.compileInFlight(), cur.recompileCount(), cur.poisonMask(),
                        null, cur.conservativeRunner());
                if (state.compareAndSet(cur, next)) {
                    syncJitRunner();
                    if (engine.metricsEnabled()) {
                        engine.metrics().recordDeoptToPermanent(template, this, false);
                    }
                    return;
                }
                continue;
            }
            ProfileState next = new ProfileState(
                    JitTier.INTERPRETER, cur.compileInFlight(), cur.recompileCount(), cur.poisonMask(),
                    null, cur.conservativeRunner());
            if (state.compareAndSet(cur, next)) {
                syncJitRunner();
                engine.enqueueJitCompile(template, this, false);
                return;
            }
        }
    }

    static final class TagSiteProfile {

        static final byte KIND_NONE = 0;
        static final byte KIND_STANDARD = 1;
        static final byte KIND_INSERTING_LEAF = 2;
        static final byte KIND_INSERTING_CONTAINER = 3;
        static final byte KIND_PREPROCESS_PLAIN = 4;
        static final byte KIND_PREPROCESS_CONST_STYLE = 5;
        static final byte KIND_PREPROCESS_CONST_GRADIENT = 6;
        static final byte KIND_PREPROCESS_VAR_FRAME = 7;
        static final byte KIND_UNRESOLVED = 8;
        static final byte KIND_FLEX_LEAF = 9;
        static final byte KIND_FLEX_CONTAINER = 10;
        static final byte KIND_POLY = 11;

        record SiteState(byte kind,
                         @Nullable String expectedPreProcessValue,
                         @Nullable Style expectedPreProcessStyle,
                         @Nullable GradientTag expectedPreProcessGradient) {
            static final SiteState NONE = new SiteState(KIND_NONE, null, null, null);
            static final SiteState STANDARD = new SiteState(KIND_STANDARD, null, null, null);
            static final SiteState INSERTING_LEAF = new SiteState(KIND_INSERTING_LEAF, null, null, null);
            static final SiteState INSERTING_CONTAINER = new SiteState(KIND_INSERTING_CONTAINER, null, null, null);
            static final SiteState PREPROCESS_PLAIN = new SiteState(KIND_PREPROCESS_PLAIN, null, null, null);
            static final SiteState PREPROCESS_VAR_FRAME = new SiteState(KIND_PREPROCESS_VAR_FRAME, null, null, null);
            static final SiteState UNRESOLVED = new SiteState(KIND_UNRESOLVED, null, null, null);
            static final SiteState FLEX_LEAF = new SiteState(KIND_FLEX_LEAF, null, null, null);
            static final SiteState FLEX_CONTAINER = new SiteState(KIND_FLEX_CONTAINER, null, null, null);
            static final SiteState POLY = new SiteState(KIND_POLY, null, null, null);
        }

        private final AtomicReference<SiteState> state = new AtomicReference<>(SiteState.NONE);
        private final AtomicBoolean clickArgHadPreProcess = new AtomicBoolean(false);
        private final AtomicBoolean standardTagWasShadowed = new AtomicBoolean(false);

        @NonNull SiteState snapshot() {
            return state.get();
        }

        boolean clickArgHadPreProcess() {
            return clickArgHadPreProcess.get();
        }

        boolean standardTagWasShadowed() {
            return standardTagWasShadowed.get();
        }

        void recordStandard() {
            SiteState cur = state.get();
            if (cur.kind == KIND_STANDARD || cur.kind == KIND_POLY) return;
            state.updateAndGet(s -> s.kind == KIND_NONE ? SiteState.STANDARD : (s.kind == KIND_STANDARD ? s : SiteState.POLY));
        }

        void recordStandardShadowed() {
            standardTagWasShadowed.set(true);
        }

        void recordInsertingLeaf() {
            SiteState cur = state.get();
            if (cur.kind == KIND_INSERTING_LEAF || cur.kind == KIND_FLEX_LEAF || cur.kind == KIND_FLEX_CONTAINER || cur.kind == KIND_POLY) {
                return;
            }
            state.updateAndGet(s -> switch (s.kind) {
                case KIND_NONE, KIND_INSERTING_LEAF -> SiteState.INSERTING_LEAF;
                case KIND_PREPROCESS_PLAIN, KIND_UNRESOLVED, KIND_FLEX_LEAF -> SiteState.FLEX_LEAF;
                case KIND_INSERTING_CONTAINER, KIND_FLEX_CONTAINER -> SiteState.FLEX_CONTAINER;
                default -> SiteState.POLY;
            });
        }

        void recordInsertingContainer() {
            SiteState cur = state.get();
            if (cur.kind == KIND_INSERTING_CONTAINER || cur.kind == KIND_FLEX_CONTAINER || cur.kind == KIND_POLY) {
                return;
            }
            state.updateAndGet(s -> switch (s.kind) {
                case KIND_NONE, KIND_INSERTING_CONTAINER -> SiteState.INSERTING_CONTAINER;
                case KIND_INSERTING_LEAF, KIND_UNRESOLVED, KIND_FLEX_LEAF, KIND_FLEX_CONTAINER -> SiteState.FLEX_CONTAINER;
                default -> SiteState.POLY;
            });
        }

        void recordPreProcessPlain() {
            SiteState cur = state.get();
            if (cur.kind == KIND_PREPROCESS_PLAIN || cur.kind == KIND_FLEX_LEAF || cur.kind == KIND_POLY) {
                return;
            }
            state.updateAndGet(s -> switch (s.kind) {
                case KIND_NONE, KIND_PREPROCESS_PLAIN -> SiteState.PREPROCESS_PLAIN;
                case KIND_INSERTING_LEAF, KIND_UNRESOLVED, KIND_FLEX_LEAF -> SiteState.FLEX_LEAF;
                default -> SiteState.POLY;
            });
        }

        void recordPreProcessStyle(@NonNull String value, @NonNull Style style) {
            SiteState cur = state.get();
            if (cur.kind == KIND_PREPROCESS_VAR_FRAME || cur.kind == KIND_POLY) return;
            if (cur.kind == KIND_PREPROCESS_CONST_STYLE && value.equals(cur.expectedPreProcessValue)) return;
            state.updateAndGet(s -> {
                if (s.kind == KIND_NONE) {
                    return new SiteState(KIND_PREPROCESS_CONST_STYLE, value, style, null);
                }
                if (s.kind == KIND_PREPROCESS_CONST_STYLE) {
                    return value.equals(s.expectedPreProcessValue) ? s : SiteState.PREPROCESS_VAR_FRAME;
                }
                if (s.kind == KIND_PREPROCESS_CONST_GRADIENT || s.kind == KIND_PREPROCESS_VAR_FRAME) {
                    return SiteState.PREPROCESS_VAR_FRAME;
                }
                return SiteState.POLY;
            });
        }

        void recordPreProcessGradient(@NonNull String value, @NonNull GradientTag gradient) {
            SiteState cur = state.get();
            if (cur.kind == KIND_PREPROCESS_VAR_FRAME || cur.kind == KIND_POLY) return;
            if (cur.kind == KIND_PREPROCESS_CONST_GRADIENT && value.equals(cur.expectedPreProcessValue)) return;
            state.updateAndGet(s -> {
                if (s.kind == KIND_NONE) {
                    return new SiteState(KIND_PREPROCESS_CONST_GRADIENT, value, null, gradient);
                }
                if (s.kind == KIND_PREPROCESS_CONST_GRADIENT) {
                    return value.equals(s.expectedPreProcessValue) ? s : SiteState.PREPROCESS_VAR_FRAME;
                }
                if (s.kind == KIND_PREPROCESS_CONST_STYLE || s.kind == KIND_PREPROCESS_VAR_FRAME) {
                    return SiteState.PREPROCESS_VAR_FRAME;
                }
                return SiteState.POLY;
            });
        }

        void recordPreProcessVarFrame() {
            SiteState cur = state.get();
            if (cur.kind == KIND_PREPROCESS_VAR_FRAME || cur.kind == KIND_POLY) return;
            state.updateAndGet(s -> (s.kind == KIND_NONE
                    || s.kind == KIND_PREPROCESS_CONST_STYLE
                    || s.kind == KIND_PREPROCESS_CONST_GRADIENT
                    || s.kind == KIND_PREPROCESS_VAR_FRAME)
                    ? SiteState.PREPROCESS_VAR_FRAME
                    : SiteState.POLY);
        }

        void recordUnresolved() {
            SiteState cur = state.get();
            if (cur.kind == KIND_UNRESOLVED || cur.kind == KIND_FLEX_LEAF || cur.kind == KIND_FLEX_CONTAINER || cur.kind == KIND_POLY) {
                return;
            }
            state.updateAndGet(s -> switch (s.kind) {
                case KIND_NONE, KIND_UNRESOLVED -> SiteState.UNRESOLVED;
                case KIND_INSERTING_LEAF, KIND_PREPROCESS_PLAIN, KIND_FLEX_LEAF -> SiteState.FLEX_LEAF;
                case KIND_INSERTING_CONTAINER, KIND_FLEX_CONTAINER -> SiteState.FLEX_CONTAINER;
                default -> SiteState.POLY;
            });
        }

        void recordPoly() {
            if (state.get().kind == KIND_POLY) return;
            state.set(SiteState.POLY);
        }

        void recordClickArgPreProcessed() {
            clickArgHadPreProcess.set(true);
        }

    }

}
