package net.flectone.minimessage.internal.jit;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Pure deoptimization and poison-threshold policy rules evaluated on trap events.
 */
final class TrapPolicy {

    static final long BURST_GAP_FAST_EXECUTIONS = 5L;
    static final int TIER1_BAILOUT_MIN_TRAPS = 8;
    static final long TIER1_BAILOUT_RATIO = 10L;
    static final long SPECULATIVE_POISON_RATIO = 20L;

    private TrapPolicy() {
    }

    static @NonNull TrapWindow advanceWindow(@Nullable TrapWindow previous, long nowFast) {
        long sinceLast = previous == null ? Long.MAX_VALUE : Math.max(0L, nowFast - previous.lastFastMark());
        int nextTotal = (previous == null ? 0 : previous.total()) + 1;
        int nextBurst = (previous != null && sinceLast < BURST_GAP_FAST_EXECUTIONS) ? previous.burst() + 1 : 1;
        return new TrapWindow(nextTotal, nextBurst, nowFast);
    }

    static boolean shouldPoison(@NonNull TrapReason reason,
                                @NonNull TrapWindow window,
                                long totalFastSinceInstall) {
        if (!reason.ratioGated()) {
            return window.total() >= reason.poisonThreshold();
        }
        boolean isBurst = window.burst() >= reason.poisonThreshold();
        boolean isHighRate = window.total() >= reason.poisonThreshold()
                && (long) window.total() * SPECULATIVE_POISON_RATIO >= totalFastSinceInstall;
        return isBurst || isHighRate;
    }

    static boolean shouldBailoutTier1(@NonNull TrapWindow window, long totalFastSinceInstall) {
        return window.total() >= TIER1_BAILOUT_MIN_TRAPS
                && (long) window.total() * TIER1_BAILOUT_RATIO >= totalFastSinceInstall;
    }

}
