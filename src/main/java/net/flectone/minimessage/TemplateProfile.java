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
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Function;

/**
 * Lock-free runtime profiling slot and epoch-guarded deoptimization state machine
 * (analogous to HotSpot's {@code MethodData}) owned by {@link EngineResources} for each hot template.
 *
 * <p>All tier/poison/runner/compile transitions execute via pure CAS over the sealed
 * {@link ExecutionState} ADT and return outcome descriptors so external side effects
 * (metrics, compile queue submission) run strictly outside CAS loops.</p>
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

    private record TrapWindow(int total, int burst, long lastFastMark) {
    }

    record CompileRequest(int epoch, @NonNull ProfileSnapshot snapshot, boolean speculative) {
    }

    record TrapOutcome(
            boolean poisonedNow,
            boolean deoptTier2ToTier1,
            boolean deoptToPermanent,
            boolean tier1Bailout,
            boolean needsConservativeRecompile
    ) {
        static final TrapOutcome NONE = new TrapOutcome(false, false, false, false, false);
    }

    private final int requiredStandardMask;
    private final String @NonNull [] requiredStandardNames;
    private final StandardTag @NonNull [] requiredStandardTags;
    private final boolean staticallyStandardOnly;
    private final boolean hasRunCommandClick;
    private final boolean hasColorizerTag;
    private final boolean hasStrayCloseSensitiveTags;
    private final int totalOpCount;
    private final TagSiteProfile @NonNull [] sites;

    // Monotonic warmup & execution counters (fastExecutions is strictly monotonic, never reset)
    private final AtomicInteger invocations = new AtomicInteger();
    private final AtomicInteger fallbackHits = new AtomicInteger();
    private final LongAdder fastExecutions = new LongAdder();
    private final AtomicBoolean sawPreserveOpenColorTags = new AtomicBoolean(false);
    private final AtomicReference<@Nullable Object> runClickHandler = new AtomicReference<>();
    private final AtomicBoolean featuresRecorded = new AtomicBoolean(false);

    // Single-source-of-truth sealed JIT lifecycle & per-reason trap windows
    private final AtomicReference<ExecutionState> state = new AtomicReference<>(ExecutionState.Profiling.INITIAL);
    private final AtomicInteger trapCount = new AtomicInteger();
    private final AtomicReferenceArray<@Nullable TrapWindow> trapWindows =
            new AtomicReferenceArray<>(TrapReason.values().length);

    // Diagnostic fields written solely by the single background compiler thread
    private volatile @Nullable Throwable lastCompileError;
    private volatile @Nullable String lastRejectReason;

    TemplateProfile(@NonNull CompiledTemplate template) {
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

    int totalOpCount() { return totalOpCount; }
    TagSiteProfile @NonNull [] sites() { return sites; }
    @Nullable JitRunner runner() { return state.get().runner; }
    @NonNull JitTier tier() { return state.get().tier(); }
    int trapCount() { return trapCount.get(); }
    int recompileCount() { return state.get().recompileCount; }
    int poisonMask() { return state.get().poisonMask; }
    boolean isCompileInFlight() { return state.get().compileInFlight(); }
    boolean isPoisoned(int bit) { return state.get().isPoisoned(bit); }
    @Nullable Throwable lastCompileError() { return lastCompileError; }
    @Nullable String lastRejectReason() { return lastRejectReason; }

    void setLastCompileError(@Nullable Throwable error) { lastCompileError = error; }
    void setLastRejectReason(@Nullable String reason) { lastRejectReason = reason; }

    boolean shouldSpeculate(boolean defaultSpeculative) {
        ExecutionState s = state.get();
        return defaultSpeculative && s.poisonMask == 0 && s.recompileCount == 0;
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

    @SuppressWarnings("unchecked")
    private @Nullable Function<String, ClickEvent<?>> monomorphicRunClickHandler() {
        Object h = runClickHandler.get();
        return h == null || h == MULTIPLE_RUN_CLICK_HANDLERS ? null : (Function<String, ClickEvent<?>>) h;
    }

    private @NonNull ProfileSnapshot captureSnapshot(@NonNull ExecutionState cur) {
        ProfileSnapshot.SiteSnapshot[] siteSnapshots = new ProfileSnapshot.SiteSnapshot[sites.length];
        for (int i = 0; i < sites.length; i++) {
            TagSiteProfile site = sites[i];
            siteSnapshots[i] = new ProfileSnapshot.SiteSnapshot(
                    site.snapshot(),
                    site.clickArgHadPreProcess(),
                    site.standardTagWasShadowed()
            );
        }
        return new ProfileSnapshot(
                requiredStandardMask,
                requiredStandardNames,
                requiredStandardTags,
                staticallyStandardOnly,
                hasRunCommandClick,
                hasColorizerTag,
                hasStrayCloseSensitiveTags,
                totalOpCount,
                cur.poisonMask,
                cur.recompileCount,
                sawPreserveOpenColorTags.get(),
                monomorphicRunClickHandler(),
                siteSnapshots
        );
    }

    /**
     * Atomically claims an in-flight compilation slot from {@link ExecutionState.Profiling}
     * and captures a consistent {@link ProfileSnapshot} bound to the current epoch.
     */
    @Nullable CompileRequest tryClaimCompile(int maxRecompiles, boolean speculative) {
        while (true) {
            ExecutionState cur = state.get();
            if (!(cur instanceof ExecutionState.Profiling p) || p.compileInFlight) {
                return null;
            }
            if (p.recompileCount >= maxRecompiles) {
                ExecutionState next = new ExecutionState.PermanentDeopt(
                        p.epoch + 1, p.poisonMask, p.recompileCount);
                if (state.compareAndSet(cur, next)) {
                    return null;
                }
                continue;
            }
            ExecutionState next = new ExecutionState.Profiling(
                    p.epoch, p.poisonMask, p.recompileCount, true, p.conservativeBackup);
            if (state.compareAndSet(cur, next)) {
                return new CompileRequest(p.epoch, captureSnapshot(p), speculative);
            }
        }
    }

    /**
     * Releases an in-flight claim when a compile job was rejected (queue full, active class cap, or close),
     * only if the epoch still matches.
     */
    void onCompileRejected(int expectedEpoch) {
        while (true) {
            ExecutionState cur = state.get();
            if (!(cur instanceof ExecutionState.Profiling p)
                    || p.epoch != expectedEpoch
                    || !p.compileInFlight) {
                return;
            }
            ExecutionState next = new ExecutionState.Profiling(
                    p.epoch, p.poisonMask, p.recompileCount, false, p.conservativeBackup);
            if (state.compareAndSet(cur, next)) {
                return;
            }
        }
    }

    /**
     * Marks the slot permanently deoptimized when the template exceeds {@code jitMaxOps}.
     */
    boolean markTooManyOpsPermanent() {
        while (true) {
            ExecutionState cur = state.get();
            if (!(cur instanceof ExecutionState.Profiling p)) {
                return false;
            }
            ExecutionState next = new ExecutionState.PermanentDeopt(
                    p.epoch + 1, p.poisonMask, p.recompileCount);
            if (state.compareAndSet(cur, next)) {
                return true;
            }
        }
    }

    /**
     * Marks a claimed compile as permanently deoptimized (reject, bytecode too large, or Janino error),
     * only if the epoch still matches so concurrent {@code FallbackDirect} installs are never clobbered.
     */
    boolean markPermanentDeopt(int expectedEpoch) {
        while (true) {
            ExecutionState cur = state.get();
            if (!(cur instanceof ExecutionState.Profiling p) || p.epoch != expectedEpoch) {
                return false;
            }
            ExecutionState next = new ExecutionState.PermanentDeopt(
                    p.epoch + 1, p.poisonMask, p.recompileCount);
            if (state.compareAndSet(cur, next)) {
                return true;
            }
        }
    }

    /**
     * Installs a newly compiled runner iff the slot is still in the matching compile epoch.
     */
    boolean tryInstall(int expectedEpoch, @NonNull JitRunner runner, @NonNull JitTier targetTier) {
        long baseline = fastExecutions.sum();
        while (true) {
            ExecutionState cur = state.get();
            if (!(cur instanceof ExecutionState.Profiling p) || p.epoch != expectedEpoch) {
                return false;
            }
            ExecutionState next = targetTier == JitTier.TIER1_CONSERVATIVE
                    ? new ExecutionState.Tier1(p.epoch + 1, p.poisonMask, p.recompileCount + 1, baseline, runner)
                    : new ExecutionState.Tier2(p.epoch + 1, p.poisonMask, p.recompileCount + 1, baseline, runner, p.conservativeBackup);
            if (state.compareAndSet(cur, next)) {
                return true;
            }
        }
    }

    /**
     * Installs a direct Adventure fallback runner and advances the epoch so any stale in-flight
     * compile cannot overwrite it.
     */
    boolean installFallbackDirect(@NonNull JitRunner runner) {
        while (true) {
            ExecutionState cur = state.get();
            if (cur.runner != null
                    || cur.isPoisoned(POISON_FALLBACK_DIRECT)
                    || cur instanceof ExecutionState.PermanentDeopt) {
                return false;
            }
            ExecutionState next = new ExecutionState.FallbackDirect(
                    cur.epoch + 1, cur.poisonMask, cur.recompileCount, runner);
            if (state.compareAndSet(cur, next)) {
                return true;
            }
        }
    }

    /**
     * Records a trap event and atomically performs any triggered poison + deoptimization transition
     * in a single CAS, returning an immutable {@link TrapOutcome} for external side effects.
     */
    @NonNull TrapOutcome recordTrap(@NonNull TrapReason reason, int maxRecompiles) {
        trapCount.incrementAndGet();
        long nowFast = fastExecutions.sum();
        int ord = reason.ordinal();
        TrapWindow updated = trapWindows.updateAndGet(ord, prev -> {
            long sinceLast = prev == null ? Long.MAX_VALUE : Math.max(0L, nowFast - prev.lastFastMark());
            int nextTotal = (prev == null ? 0 : prev.total()) + 1;
            int nextBurst = (prev != null && sinceLast < 5L) ? prev.burst() + 1 : 1;
            return new TrapWindow(nextTotal, nextBurst, nowFast);
        });

        ExecutionState cur = state.get();
        long totalFast = Math.max(0L, nowFast - cur.fastBaseline);

        if (cur.isPoisoned(reason.poisonBit)) {
            if (cur instanceof ExecutionState.Tier1
                    && updated.total() >= 8
                    && (long) updated.total() * 10L >= totalFast
                    && tryDeoptTier1ToPermanent()) {
                return new TrapOutcome(false, false, true, true, false);
            }
            return TrapOutcome.NONE;
        }

        boolean crossed;
        if (!reason.ratioGated) {
            crossed = updated.total() >= reason.poisonThreshold;
        } else {
            boolean isBurst = updated.burst() >= reason.poisonThreshold;
            boolean isHighRate = updated.total() >= reason.poisonThreshold
                    && (long) updated.total() * 20L >= totalFast;
            crossed = isBurst || isHighRate;
        }

        if (!crossed) {
            return TrapOutcome.NONE;
        }

        while (true) {
            ExecutionState s = state.get();
            if (s.isPoisoned(reason.poisonBit)) {
                return TrapOutcome.NONE;
            }
            int newPoison = s.poisonMask | reason.poisonBit;
            if (s instanceof ExecutionState.PermanentDeopt) {
                ExecutionState next = new ExecutionState.PermanentDeopt(s.epoch + 1, newPoison, s.recompileCount);
                if (state.compareAndSet(s, next)) {
                    return new TrapOutcome(true, false, false, false, false);
                }
                continue;
            }
            if (s instanceof ExecutionState.Tier2 t2 && t2.conservativeBackup != null) {
                ExecutionState next = new ExecutionState.Tier1(
                        s.epoch + 1, newPoison, s.recompileCount, nowFast, t2.conservativeBackup);
                if (state.compareAndSet(s, next)) {
                    return new TrapOutcome(true, true, false, false, false);
                }
                continue;
            }
            if (s.recompileCount >= maxRecompiles) {
                ExecutionState next = new ExecutionState.PermanentDeopt(s.epoch + 1, newPoison, s.recompileCount);
                if (state.compareAndSet(s, next)) {
                    return new TrapOutcome(true, false, true, false, false);
                }
                continue;
            }
            ExecutionState next = new ExecutionState.Profiling(
                    s.epoch + 1, newPoison, s.recompileCount, false, s.conservativeBackup());
            if (state.compareAndSet(s, next)) {
                return new TrapOutcome(true, false, false, false, true);
            }
        }
    }

    private boolean tryDeoptTier1ToPermanent() {
        while (true) {
            ExecutionState cur = state.get();
            if (!(cur instanceof ExecutionState.Tier1)) {
                return false;
            }
            ExecutionState next = new ExecutionState.PermanentDeopt(
                    cur.epoch + 1, cur.poisonMask, cur.recompileCount);
            if (state.compareAndSet(cur, next)) {
                return true;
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
