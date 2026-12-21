package net.flectone.minimessage.internal.jit;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Single-source-of-truth sealed ADT representing a {@link TemplateProfile}'s JIT execution tier,
 * compile epoch, poison mask, and active {@link JitRunner}.
 *
 * <p>Illegal combinations (such as {@link PermanentDeopt} with an active runner or in-flight compile,
 * or {@link Tier2}/{@link Tier1}/{@link FallbackDirect} without a runner) are unrepresentable by construction.
 * All fields are strictly encapsulated behind final fluent accessors so HotSpot C2 inlines them with zero
 * virtual dispatch overhead while enforcing encapsulation.</p>
 */
@Accessors(fluent = true)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
sealed abstract class ExecutionState permits
        ExecutionState.Profiling,
        ExecutionState.FallbackDirect,
        ExecutionState.Tier1,
        ExecutionState.Tier2,
        ExecutionState.PermanentDeopt {

    @Getter(AccessLevel.PACKAGE)
    private final int epoch;
    @Getter(AccessLevel.PACKAGE)
    private final int poisonMask;
    @Getter(AccessLevel.PACKAGE)
    private final int recompileCount;
    @Getter(AccessLevel.PACKAGE)
    private final long fastBaseline;
    @Getter(AccessLevel.PACKAGE)
    private final @Nullable JitRunner runner;

    abstract @NonNull JitTier tier();

    boolean compileInFlight() {
        return false;
    }

    @Nullable JitRunner conservativeBackup() {
        return null;
    }

    final boolean isPoisoned(int bit) {
        return (poisonMask & bit) != 0;
    }

    static final class Profiling extends ExecutionState {

        static final Profiling INITIAL = new Profiling(0, 0, 0, false, null);

        private final boolean compileInFlight;
        private final @Nullable JitRunner conservativeBackup;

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

    static final class FallbackDirect extends ExecutionState {

        FallbackDirect(int epoch, int poisonMask, int recompileCount, @NonNull JitRunner runner) {
            super(epoch, poisonMask, recompileCount, 0L, runner);
        }

        @Override
        @NonNull JitTier tier() {
            return JitTier.FALLBACK_DIRECT;
        }

    }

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
            return runner();
        }

    }

    static final class Tier2 extends ExecutionState {

        private final @Nullable JitRunner conservativeBackup;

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
