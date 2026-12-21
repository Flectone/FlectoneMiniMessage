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

    static final int MAX_RECOMPILES = 3;
    private static final String[] EMPTY_STRINGS = new String[0];
    private static final StandardTag[] EMPTY_STD_TAGS = new StandardTag[0];

    final @NonNull CompiledTemplate template;
    final int requiredStandardMask;
    final String @NonNull [] requiredStandardNames;
    final StandardTag @NonNull [] requiredStandardTags;
    final boolean staticallyStandardOnly;
    final boolean hasRunCommandClick;
    final boolean hasColorizerTag;
    final boolean hasStrayCloseSensitiveTags;
    final int totalOpCount;
    final TagSiteProfile @NonNull [] sites;

    int invocations;
    int fastExecutions;
    int fastSinceLastTrap;
    int fallbackHits;
    int trapCount;
    int recompileCount;
    volatile int poisonMask;
    volatile @NonNull JitTier tier = JitTier.INTERPRETER;
    volatile boolean compileInFlight;
    volatile boolean sawPreserveOpenColorTags;
    volatile @Nullable Function<String, ClickEvent<?>> observedRunClickHandler;
    volatile boolean multipleRunClickHandlers;
    volatile @Nullable JitRunner conservativeRunner;
    volatile boolean featuresRecorded;

    volatile @Nullable FlectoneMiniMessage fallbackEngine;
    volatile int fallbackFastMask;
    volatile @Nullable Throwable lastCompileError;
    volatile @Nullable String lastRejectReason;

    private final int[] reasonTraps = new int[TrapReason.values().length];
    private final int[] burstTraps = new int[TrapReason.values().length];

    TemplateProfile(@NonNull CompiledTemplate template) {
        this.template = template;
        int[] counters = new int[3]; // [0]=siteCount, [1]=opCount, [2]=mask
        boolean[] flags = new boolean[]{true, false, false, false}; // [0]=staticOnly, [1]=hasRunCmd, [2]=hasColorizer, [3]=hasStrayClose
        Map<String, StandardTag> stdEntries = new LinkedHashMap<>(4);
        indexOps(template.ops, counters, flags, stdEntries);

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
                open.siteIndex = counters[0]++;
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
                        indexOps(hover.template().ops, counters, flags, stdEntries);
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

    @Nullable TagSiteProfile site(int siteIndex) {
        return siteIndex >= 0 && siteIndex < sites.length ? sites[siteIndex] : null;
    }

    void recordOptions(@NonNull RenderOptions options) {
        if (options.preserveOpenColorTags()) {
            sawPreserveOpenColorTags = true;
        }
        Function<String, ClickEvent<?>> handler = options.runCommandClickHandler();
        if (handler != null) {
            Function<String, ClickEvent<?>> prev = observedRunClickHandler;
            if (prev == null) {
                observedRunClickHandler = handler;
            } else if (prev != handler) {
                multipleRunClickHandlers = true;
            }
        }
    }

    boolean isPoisoned(int bit) {
        return (poisonMask & bit) != 0;
    }

    /**
     * Records a trap event and returns {@code true} if the assumption crossed its poison threshold
     * (either via burst or sustained trap rate >= 5% for ratio-gated guards) and the template
     * should be deoptimized / recompiled to a more conservative tier.
     */
    synchronized boolean recordTrap(@NonNull TrapReason reason, @NonNull JitMetricsCollector metrics) {
        trapCount++;
        int ord = reason.ordinal();
        int count = ++reasonTraps[ord];
        int sinceLast = this.fastSinceLastTrap;
        this.fastSinceLastTrap = 0;

        if ((poisonMask & reason.poisonBit) != 0) {
            metrics.recordTrap(reason, false);
            if (tier == JitTier.TIER1_CONSERVATIVE
                    && count >= 8
                    && (long) count * 10L >= (long) fastExecutions) {
                tier = JitTier.DEOPT_PERMANENT;
                template.jitRunner = null;
                metrics.recordDeoptToPermanent(template, this, true);
            }
            return false;
        }

        if (!reason.ratioGated) {
            if (count >= reason.poisonThreshold) {
                poisonMask |= reason.poisonBit;
                metrics.recordTrap(reason, true);
                return true;
            }
            metrics.recordTrap(reason, false);
            return false;
        }

        if (sinceLast < 5) {
            burstTraps[ord]++;
        } else {
            burstTraps[ord] = 1;
        }

        boolean isBurst = burstTraps[ord] >= reason.poisonThreshold;
        boolean isHighRate = count >= reason.poisonThreshold && (long) count * 20L >= (long) fastExecutions;
        if (isBurst || isHighRate) {
            poisonMask |= reason.poisonBit;
            metrics.recordTrap(reason, true);
            return true;
        }
        metrics.recordTrap(reason, false);
        return false;
    }

    synchronized boolean tryClaimRecompile() {
        if (compileInFlight || tier == JitTier.DEOPT_PERMANENT) {
            return false;
        }
        if (recompileCount >= MAX_RECOMPILES) {
            tier = JitTier.DEOPT_PERMANENT;
            template.jitRunner = null;
            return false;
        }
        compileInFlight = true;
        return true;
    }

    synchronized void finishCompile(@Nullable JitRunner runner, @NonNull JitTier newTier) {
        compileInFlight = false;
        if (runner == null) {
            tier = JitTier.DEOPT_PERMANENT;
            template.jitRunner = null;
            return;
        }
        recompileCount++;
        tier = newTier;
        fastExecutions = 0;
        fastSinceLastTrap = 0;
        if (newTier == JitTier.TIER1_CONSERVATIVE) {
            conservativeRunner = runner;
        }
        template.jitRunner = runner;
    }

    synchronized boolean installFallbackDirect(@NonNull FlectoneMiniMessage engine,
                                               int fastMask,
                                               @NonNull JitRunner runner) {
        if (template.jitRunner != null || isPoisoned(POISON_FALLBACK_DIRECT)) {
            return false;
        }
        this.fallbackEngine = engine;
        this.fallbackFastMask = fastMask;
        this.tier = JitTier.FALLBACK_DIRECT;
        template.jitRunner = runner;
        return true;
    }

    synchronized void deoptimizeToConservative(@NonNull FlectoneMiniMessage engine) {
        JitRunner conservative = conservativeRunner;
        if (conservative != null && tier == JitTier.TIER2_SPECULATIVE) {
            tier = JitTier.TIER1_CONSERVATIVE;
            fastExecutions = 0;
            fastSinceLastTrap = 0;
            template.jitRunner = conservative;
            engine.metrics.recordDeoptTier2ToTier1();
            return;
        }
        template.jitRunner = null;
        if (recompileCount >= MAX_RECOMPILES) {
            tier = JitTier.DEOPT_PERMANENT;
            engine.metrics.recordDeoptToPermanent(template, this, false);
            return;
        }
        tier = JitTier.INTERPRETER;
        TemplateJitCompiler.enqueueCompile(engine, template, this, false);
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

        private volatile @NonNull SiteState state = SiteState.NONE;
        volatile boolean clickArgHadPreProcess;
        volatile boolean standardTagWasShadowed;

        @NonNull SiteState snapshot() {
            return state;
        }

        void recordStandard() {
            SiteState cur = this.state;
            if (cur.kind == KIND_STANDARD || cur.kind == KIND_POLY) return;
            synchronized (this) {
                cur = this.state;
                if (cur.kind == KIND_NONE) {
                    this.state = SiteState.STANDARD;
                } else if (cur.kind != KIND_STANDARD) {
                    this.state = SiteState.POLY;
                }
            }
        }

        void recordStandardShadowed() {
            standardTagWasShadowed = true;
        }

        void recordInsertingLeaf() {
            SiteState cur = this.state;
            if (cur.kind == KIND_INSERTING_LEAF || cur.kind == KIND_FLEX_LEAF || cur.kind == KIND_FLEX_CONTAINER || cur.kind == KIND_POLY) {
                return;
            }
            synchronized (this) {
                this.state = switch (this.state.kind) {
                    case KIND_NONE, KIND_INSERTING_LEAF -> SiteState.INSERTING_LEAF;
                    case KIND_PREPROCESS_PLAIN, KIND_UNRESOLVED, KIND_FLEX_LEAF -> SiteState.FLEX_LEAF;
                    case KIND_INSERTING_CONTAINER, KIND_FLEX_CONTAINER -> SiteState.FLEX_CONTAINER;
                    default -> SiteState.POLY;
                };
            }
        }

        void recordInsertingContainer() {
            SiteState cur = this.state;
            if (cur.kind == KIND_INSERTING_CONTAINER || cur.kind == KIND_FLEX_CONTAINER || cur.kind == KIND_POLY) {
                return;
            }
            synchronized (this) {
                this.state = switch (this.state.kind) {
                    case KIND_NONE, KIND_INSERTING_CONTAINER -> SiteState.INSERTING_CONTAINER;
                    case KIND_INSERTING_LEAF, KIND_UNRESOLVED, KIND_FLEX_LEAF, KIND_FLEX_CONTAINER -> SiteState.FLEX_CONTAINER;
                    default -> SiteState.POLY;
                };
            }
        }

        void recordPreProcessPlain() {
            SiteState cur = this.state;
            if (cur.kind == KIND_PREPROCESS_PLAIN || cur.kind == KIND_FLEX_LEAF || cur.kind == KIND_POLY) {
                return;
            }
            synchronized (this) {
                this.state = switch (this.state.kind) {
                    case KIND_NONE, KIND_PREPROCESS_PLAIN -> SiteState.PREPROCESS_PLAIN;
                    case KIND_INSERTING_LEAF, KIND_UNRESOLVED, KIND_FLEX_LEAF -> SiteState.FLEX_LEAF;
                    default -> SiteState.POLY;
                };
            }
        }

        void recordPreProcessStyle(@NonNull String value, @NonNull Style style) {
            SiteState cur = this.state;
            if (cur.kind == KIND_PREPROCESS_VAR_FRAME || cur.kind == KIND_POLY) return;
            if (cur.kind == KIND_PREPROCESS_CONST_STYLE && value.equals(cur.expectedPreProcessValue)) return;
            synchronized (this) {
                cur = this.state;
                if (cur.kind == KIND_NONE) {
                    this.state = new SiteState(KIND_PREPROCESS_CONST_STYLE, value, style, null);
                } else if (cur.kind == KIND_PREPROCESS_CONST_STYLE) {
                    if (!value.equals(cur.expectedPreProcessValue)) {
                        this.state = SiteState.PREPROCESS_VAR_FRAME;
                    }
                } else if (cur.kind == KIND_PREPROCESS_CONST_GRADIENT || cur.kind == KIND_PREPROCESS_VAR_FRAME) {
                    this.state = SiteState.PREPROCESS_VAR_FRAME;
                } else {
                    this.state = SiteState.POLY;
                }
            }
        }

        void recordPreProcessGradient(@NonNull String value, @NonNull GradientTag gradient) {
            SiteState cur = this.state;
            if (cur.kind == KIND_PREPROCESS_VAR_FRAME || cur.kind == KIND_POLY) return;
            if (cur.kind == KIND_PREPROCESS_CONST_GRADIENT && value.equals(cur.expectedPreProcessValue)) return;
            synchronized (this) {
                cur = this.state;
                if (cur.kind == KIND_NONE) {
                    this.state = new SiteState(KIND_PREPROCESS_CONST_GRADIENT, value, null, gradient);
                } else if (cur.kind == KIND_PREPROCESS_CONST_GRADIENT) {
                    if (!value.equals(cur.expectedPreProcessValue)) {
                        this.state = SiteState.PREPROCESS_VAR_FRAME;
                    }
                } else if (cur.kind == KIND_PREPROCESS_CONST_STYLE || cur.kind == KIND_PREPROCESS_VAR_FRAME) {
                    this.state = SiteState.PREPROCESS_VAR_FRAME;
                } else {
                    this.state = SiteState.POLY;
                }
            }
        }

        void recordPreProcessVarFrame() {
            SiteState cur = this.state;
            if (cur.kind == KIND_PREPROCESS_VAR_FRAME || cur.kind == KIND_POLY) return;
            synchronized (this) {
                byte k = this.state.kind;
                if (k == KIND_NONE
                        || k == KIND_PREPROCESS_CONST_STYLE
                        || k == KIND_PREPROCESS_CONST_GRADIENT
                        || k == KIND_PREPROCESS_VAR_FRAME) {
                    this.state = SiteState.PREPROCESS_VAR_FRAME;
                } else {
                    this.state = SiteState.POLY;
                }
            }
        }

        void recordUnresolved() {
            SiteState cur = this.state;
            if (cur.kind == KIND_UNRESOLVED || cur.kind == KIND_FLEX_LEAF || cur.kind == KIND_FLEX_CONTAINER || cur.kind == KIND_POLY) {
                return;
            }
            synchronized (this) {
                this.state = switch (this.state.kind) {
                    case KIND_NONE, KIND_UNRESOLVED -> SiteState.UNRESOLVED;
                    case KIND_INSERTING_LEAF, KIND_PREPROCESS_PLAIN, KIND_FLEX_LEAF -> SiteState.FLEX_LEAF;
                    case KIND_INSERTING_CONTAINER, KIND_FLEX_CONTAINER -> SiteState.FLEX_CONTAINER;
                    default -> SiteState.POLY;
                };
            }
        }

        void recordPoly() {
            if (this.state.kind == KIND_POLY) return;
            this.state = SiteState.POLY;
        }

        void recordClickArgPreProcessed() {
            clickArgHadPreProcess = true;
        }

    }

}
