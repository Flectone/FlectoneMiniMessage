package net.flectone.minimessage;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Single-source-of-truth sealed ADT representing a {@link TemplateProfile}'s JIT execution tier,
 * compile epoch, poison mask, and active {@link JitRunner}.
 *
 * <p>Illegal combinations (such as {@link PermanentDeopt} with an active runner or in-flight compile,
 * or {@link Tier2}/{@link Tier1}/{@link FallbackDirect} without a runner) are unrepresentable by construction.
 * Storing {@link #runner} directly as a {@code final} field on the sealed base class gives hot-path
 * renders a single direct field load with zero virtual/interface dispatch.</p>
 */
sealed abstract class ExecutionState permits
        ExecutionState.Profiling,
        ExecutionState.FallbackDirect,
        ExecutionState.Tier1,
        ExecutionState.Tier2,
        ExecutionState.PermanentDeopt {

    final int epoch;
    final int poisonMask;
    final int recompileCount;
    final long fastBaseline;
    final @Nullable JitRunner runner;

    private ExecutionState(int epoch,
                           int poisonMask,
                           int recompileCount,
                           long fastBaseline,
                           @Nullable JitRunner runner) {
        this.epoch = epoch;
        this.poisonMask = poisonMask;
        this.recompileCount = recompileCount;
        this.fastBaseline = fastBaseline;
        this.runner = runner;
    }

    abstract @NonNull JitTier tier();

    boolean compileInFlight() {
        return false;
    }

    @Nullable JitRunner conservativeBackup() {
        return null;
    }

    boolean isPoisoned(int bit) {
        return (poisonMask & bit) != 0;
    }

    /**
     * Tier 0 interpreter state (initial profiling or awaiting recompile after deoptimization).
     */
    static final class Profiling extends ExecutionState {

        static final Profiling INITIAL = new Profiling(0, 0, 0, false, null);

        final boolean compileInFlight;
        final @Nullable JitRunner conservativeBackup;

        Profiling(int epoch,
                  int poisonMask,
                  int recompileCount,
                  boolean compileInFlight,
                  @Nullable JitRunner conservativeBackup) {
            super(epoch, poisonMask, recompileCount, 0L, null);
            this.compileInFlight = compileInFlight;
            this.conservativeBackup = conservativeBackup;
        }

        @Override
        @NonNull JitTier tier() {
            return JitTier.INTERPRETER;
        }

        @Override
        boolean compileInFlight() {
            return compileInFlight;
        }

        @Override
        @Nullable JitRunner conservativeBackup() {
            return conservativeBackup;
        }

    }

    /**
     * Direct guarded Adventure fallback for templates known to trigger unsupported features.
     */
    static final class FallbackDirect extends ExecutionState {

        FallbackDirect(int epoch, int poisonMask, int recompileCount, @NonNull JitRunner runner) {
            super(epoch, poisonMask, recompileCount, 0L, runner);
        }

        @Override
        @NonNull JitTier tier() {
            return JitTier.FALLBACK_DIRECT;
        }

    }

    /**
     * Conservative Tier 1 compiled runner (minimal speculation).
     */
    static final class Tier1 extends ExecutionState {

        Tier1(int epoch,
              int poisonMask,
              int recompileCount,
              long fastBaseline,
              @NonNull JitRunner runner) {
            super(epoch, poisonMask, recompileCount, fastBaseline, runner);
        }

        @Override
        @NonNull JitTier tier() {
            return JitTier.TIER1_CONSERVATIVE;
        }

        @Override
        @Nullable JitRunner conservativeBackup() {
            return runner;
        }

    }

    /**
     * Speculative Tier 2 compiled runner, optionally carrying a previously compiled Tier 1 backup.
     */
    static final class Tier2 extends ExecutionState {

        final @Nullable JitRunner conservativeBackup;

        Tier2(int epoch,
              int poisonMask,
              int recompileCount,
              long fastBaseline,
              @NonNull JitRunner runner,
              @Nullable JitRunner conservativeBackup) {
            super(epoch, poisonMask, recompileCount, fastBaseline, runner);
            this.conservativeBackup = conservativeBackup;
        }

        @Override
        @NonNull JitTier tier() {
            return JitTier.TIER2_SPECULATIVE;
        }

        @Override
        @Nullable JitRunner conservativeBackup() {
            return conservativeBackup;
        }

    }

    /**
     * Terminal deoptimization state: stays permanently on Tier 0 interpreter.
     */
    static final class PermanentDeopt extends ExecutionState {

        PermanentDeopt(int epoch, int poisonMask, int recompileCount) {
            super(epoch, poisonMask, recompileCount, 0L, null);
        }

        @Override
        @NonNull JitTier tier() {
            return JitTier.DEOPT_PERMANENT;
        }

    }

}
