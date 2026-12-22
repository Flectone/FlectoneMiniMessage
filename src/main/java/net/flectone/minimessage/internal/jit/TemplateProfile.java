package net.flectone.minimessage.internal.jit;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;
import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.internal.jit.ExecutionTransitions.ClaimOutcome;
import net.flectone.minimessage.internal.jit.ExecutionTransitions.TransitionResult;
import net.flectone.minimessage.internal.template.TemplateAst;
import net.kyori.adventure.text.event.ClickEvent;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Function;

/**
 * Lock-free runtime profiling slot and epoch-guarded deoptimization state shell
 * (analogous to HotSpot's {@code MethodData}) owned by {@code EngineResources} for each hot template.
 *
 * <p>Pure analysis, lattice joins, trap policy, and state transitions live in
 * {@link TemplateAnalyzer}, {@link SiteStateLattice}, {@link TrapPolicy}, and
 * {@link ExecutionTransitions}; this class owns only the lock-free concurrent state.</p>
 *
 * <p>Internal API — not part of the public contract.</p>
 */
@Accessors(fluent = true)
public final class TemplateProfile {

    private static final Object MULTIPLE_RUN_CLICK_HANDLERS = new Object();

    record CompileRequest(int epoch, @NonNull ProfileSnapshot snapshot, boolean speculative) {
    }

    // 1. Immutable static metadata
    @Getter(AccessLevel.PACKAGE)
    private final @NonNull TemplateMetadata metadata;

    // 2. Per-site & render-option observations (Tier 0 writers -> snapshot reader)
    @Getter(AccessLevel.PACKAGE)
    private final TagSiteProfile @NonNull [] sites;
    private final AtomicBoolean sawPreserveOpenColorTags = new AtomicBoolean(false);
    private final AtomicReference<@Nullable Object> runClickHandler = new AtomicReference<>();

    // 3. Monotonic warmup & execution counters
    private final AtomicInteger invocations = new AtomicInteger();
    private final AtomicInteger fallbackHits = new AtomicInteger();
    private final LongAdder fastExecutions = new LongAdder();
    private final AtomicBoolean featuresRecorded = new AtomicBoolean(false);

    // 4. Execution lifecycle state machine & trap tracker
    private final AtomicReference<ExecutionState> state = new AtomicReference<>(ExecutionState.Profiling.INITIAL);
    private final TrapTracker trapTracker = new TrapTracker();

    // 5. Diagnostic fields written solely by the single background compiler thread
    @Getter
    @Setter(AccessLevel.PACKAGE)
    private volatile @Nullable Throwable lastCompileError;
    @Getter
    @Setter(AccessLevel.PACKAGE)
    private volatile @Nullable String lastRejectReason;

    public TemplateProfile(@NonNull TemplateAst ast) {
        this.metadata = TemplateAnalyzer.analyze(ast);
        int siteCount = this.metadata.siteCount();
        this.sites = new TagSiteProfile[siteCount];

        for (int i = 0; i < siteCount; i++) {
            this.sites[i] = new TagSiteProfile();
        }
    }

    public int totalOpCount() {
        return metadata.totalOpCount();
    }

    public @Nullable JitRunner runner() {
        return state.get().runner();
    }

    public @NonNull JitTier tier() {
        return state.get().tier();
    }

    public int trapCount() {
        return trapTracker.totalTraps();
    }

    public int recompileCount() {
        return state.get().recompileCount();
    }

    public int poisonMask() {
        return state.get().poisonMask();
    }

    public boolean isCompileInFlight() {
        return state.get().compileInFlight();
    }

    public boolean isPoisoned(@NonNull TrapReason reason) {
        return state.get().isPoisoned(reason.poisonBit());
    }

    boolean isPoisoned(int bit) {
        return state.get().isPoisoned(bit);
    }

    boolean shouldSpeculate(boolean defaultSpeculative) {
        ExecutionState s = state.get();
        return defaultSpeculative && s.poisonMask() == 0 && s.recompileCount() == 0;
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

    public void recordFastExecution() {
        fastExecutions.increment();
    }

    public @Nullable TagSiteProfile site(int siteIndex) {
        return siteIndex >= 0 && siteIndex < sites.length ? sites[siteIndex] : null;
    }

    void recordOptions(@NonNull RenderOptions options) {
        if (options.preserveOpenColorTags()) {
            sawPreserveOpenColorTags.set(true);
        }

        if (metadata.hasRunCommandClick()) {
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
                metadata,
                cur.poisonMask(),
                cur.recompileCount(),
                sawPreserveOpenColorTags.get(),
                monomorphicRunClickHandler(),
                siteSnapshots
        );
    }

    @Nullable CompileRequest tryClaimCompile(int maxRecompiles, boolean speculative) {
        while (true) {
            ExecutionState cur = state.get();
            TransitionResult<ClaimOutcome> tr = ExecutionTransitions.claimCompile(cur, maxRecompiles);
            if (tr.nextState() == null) {
                return null;
            }

            if (state.compareAndSet(cur, tr.nextState())) {
                return tr.outcome() == ClaimOutcome.CLAIMED ? new CompileRequest(cur.epoch(), captureSnapshot(cur), speculative) : null;
            }
        }
    }

    void onCompileRejected(int expectedEpoch) {
        while (true) {
            ExecutionState cur = state.get();
            ExecutionState next = ExecutionTransitions.releaseCompileClaim(cur, expectedEpoch);
            if (next == null || state.compareAndSet(cur, next)) {
                return;
            }
        }
    }

    boolean markTooManyOpsPermanent() {
        while (true) {
            ExecutionState cur = state.get();
            ExecutionState next = ExecutionTransitions.markTooManyOpsPermanent(cur);
            if (next == null) {
                return false;
            }

            if (state.compareAndSet(cur, next)) {
                return true;
            }
        }
    }

    boolean markPermanentDeopt(int expectedEpoch) {
        while (true) {
            ExecutionState cur = state.get();
            ExecutionState next = ExecutionTransitions.markPermanentDeopt(cur, expectedEpoch);
            if (next == null) {
                return false;
            }

            if (state.compareAndSet(cur, next)) {
                return true;
            }
        }
    }

    boolean tryInstall(int expectedEpoch, @NonNull JitRunner runner, @NonNull JitTier targetTier) {
        long baseline = fastExecutions.sum();

        while (true) {
            ExecutionState cur = state.get();
            ExecutionState next = ExecutionTransitions.installCompiled(cur, expectedEpoch, runner, targetTier, baseline);
            if (next == null) {
                return false;
            }

            if (state.compareAndSet(cur, next)) {
                return true;
            }
        }
    }

    boolean installFallbackDirect(@NonNull JitRunner runner) {
        while (true) {
            ExecutionState cur = state.get();
            ExecutionState next = ExecutionTransitions.installFallbackDirect(cur, runner);
            if (next == null) {
                return false;
            }

            if (state.compareAndSet(cur, next)) {
                return true;
            }
        }
    }

    @NonNull TrapOutcome recordTrap(@NonNull TrapReason reason, int maxRecompiles) {
        long nowFast = fastExecutions.sum();
        TrapWindow updated = trapTracker.record(reason, nowFast);

        while (true) {
            ExecutionState cur = state.get();
            TransitionResult<TrapOutcome> tr = ExecutionTransitions.onTrap(cur, reason, updated, nowFast, maxRecompiles);
            if (tr.nextState() == null) {
                return tr.outcome();
            }

            if (state.compareAndSet(cur, tr.nextState())) {
                return tr.outcome();
            }
        }
    }

}
