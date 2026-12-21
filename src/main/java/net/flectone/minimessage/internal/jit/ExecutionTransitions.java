package net.flectone.minimessage.internal.jit;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Pure state-transition functions for the {@link ExecutionState} lifecycle machine.
 *
 * <p>All methods are pure functions with zero concurrency primitives or side effects:
 * {@link TemplateProfile} wraps them in minimal lock-free CAS loops.</p>
 */
final class ExecutionTransitions {

    record TransitionResult<O>(@Nullable ExecutionState nextState, @NonNull O outcome) {
    }

    enum ClaimOutcome {
        NOT_ELIGIBLE,
        CLAIMED,
        EXHAUSTED_TO_PERMANENT
    }

    private ExecutionTransitions() {
    }

    static @NonNull TransitionResult<ClaimOutcome> claimCompile(@NonNull ExecutionState current, int maxRecompiles) {
        if (!(current instanceof ExecutionState.Profiling p) || p.compileInFlight()) {
            return new TransitionResult<>(null, ClaimOutcome.NOT_ELIGIBLE);
        }
        if (p.recompileCount() >= maxRecompiles) {
            ExecutionState next = new ExecutionState.PermanentDeopt(
                    p.epoch() + 1, p.poisonMask(), p.recompileCount());
            return new TransitionResult<>(next, ClaimOutcome.EXHAUSTED_TO_PERMANENT);
        }
        ExecutionState next = new ExecutionState.Profiling(
                p.epoch(), p.poisonMask(), p.recompileCount(), true, p.conservativeBackup());
        return new TransitionResult<>(next, ClaimOutcome.CLAIMED);
    }

    static @Nullable ExecutionState releaseCompileClaim(@NonNull ExecutionState current, int expectedEpoch) {
        if (!(current instanceof ExecutionState.Profiling p)
                || p.epoch() != expectedEpoch
                || !p.compileInFlight()) {
            return null;
        }
        return new ExecutionState.Profiling(
                p.epoch(), p.poisonMask(), p.recompileCount(), false, p.conservativeBackup());
    }

    static @Nullable ExecutionState markTooManyOpsPermanent(@NonNull ExecutionState current) {
        if (!(current instanceof ExecutionState.Profiling p)) {
            return null;
        }
        return new ExecutionState.PermanentDeopt(p.epoch() + 1, p.poisonMask(), p.recompileCount());
    }

    static @Nullable ExecutionState markPermanentDeopt(@NonNull ExecutionState current, int expectedEpoch) {
        if (!(current instanceof ExecutionState.Profiling p) || p.epoch() != expectedEpoch) {
            return null;
        }
        return new ExecutionState.PermanentDeopt(p.epoch() + 1, p.poisonMask(), p.recompileCount());
    }

    static @Nullable ExecutionState installCompiled(@NonNull ExecutionState current,
                                                    int expectedEpoch,
                                                    @NonNull JitRunner runner,
                                                    @NonNull JitTier targetTier,
                                                    long fastBaseline) {
        if (!(current instanceof ExecutionState.Profiling p) || p.epoch() != expectedEpoch) {
            return null;
        }
        return targetTier == JitTier.TIER1_CONSERVATIVE
                ? new ExecutionState.Tier1(p.epoch() + 1, p.poisonMask(), p.recompileCount() + 1, fastBaseline, runner)
                : new ExecutionState.Tier2(p.epoch() + 1, p.poisonMask(), p.recompileCount() + 1, fastBaseline, runner, p.conservativeBackup());
    }

    static @Nullable ExecutionState installFallbackDirect(@NonNull ExecutionState current,
                                                          @NonNull JitRunner runner) {
        if (current.runner() != null
                || current.isPoisoned(PoisonFlags.FALLBACK_DIRECT)
                || current instanceof ExecutionState.PermanentDeopt) {
            return null;
        }
        return new ExecutionState.FallbackDirect(
                current.epoch() + 1, current.poisonMask(), current.recompileCount(), runner);
    }

    static @NonNull TransitionResult<TrapOutcome> onTrap(@NonNull ExecutionState current,
                                                         @NonNull TrapReason reason,
                                                         @NonNull TrapWindow window,
                                                         long nowFast,
                                                         int maxRecompiles) {
        long totalFast = Math.max(0L, nowFast - current.fastBaseline());

        if (current.isPoisoned(reason.poisonBit())) {
            if (current instanceof ExecutionState.Tier1 && TrapPolicy.shouldBailoutTier1(window, totalFast)) {
                ExecutionState next = new ExecutionState.PermanentDeopt(
                        current.epoch() + 1, current.poisonMask(), current.recompileCount());
                return new TransitionResult<>(next, TrapOutcome.TIER1_BAILOUT);
            }
            return new TransitionResult<>(null, TrapOutcome.NONE);
        }

        if (!TrapPolicy.shouldPoison(reason, window, totalFast)) {
            return new TransitionResult<>(null, TrapOutcome.NONE);
        }

        int newPoison = current.poisonMask() | reason.poisonBit();
        if (current instanceof ExecutionState.PermanentDeopt) {
            ExecutionState next = new ExecutionState.PermanentDeopt(
                    current.epoch() + 1, newPoison, current.recompileCount());
            return new TransitionResult<>(next, new TrapOutcome(true, false, false, false, false));
        }
        if (current instanceof ExecutionState.Tier2 t2 && t2.conservativeBackup() != null) {
            ExecutionState next = new ExecutionState.Tier1(
                    current.epoch() + 1, newPoison, current.recompileCount(), nowFast, t2.conservativeBackup());
            return new TransitionResult<>(next, new TrapOutcome(true, true, false, false, false));
        }
        if (current.recompileCount() >= maxRecompiles) {
            ExecutionState next = new ExecutionState.PermanentDeopt(
                    current.epoch() + 1, newPoison, current.recompileCount());
            return new TransitionResult<>(next, new TrapOutcome(true, false, true, false, false));
        }
        ExecutionState next = new ExecutionState.Profiling(
                current.epoch() + 1, newPoison, current.recompileCount(), false, current.conservativeBackup());
        return new TransitionResult<>(next, new TrapOutcome(true, false, false, false, true));
    }

}
