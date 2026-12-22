package net.flectone.minimessage.internal.jit;

import org.jspecify.annotations.NonNull;

/**
 * Pure outcome of {@link IrLowerer#lower}: either a lowered IR root or a typed rejection reason.
 */
sealed interface LoweringResult permits LoweringResult.Lowered, LoweringResult.Rejected {

    record Lowered(@NonNull IrNode root) implements LoweringResult {
    }

    record Rejected(@NonNull JitRejectReason reason) implements LoweringResult {
    }

}
