package net.flectone.minimessage.internal.jit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * Deoptimization trap reasons recorded when a speculative guard in compiled bytecode fails.
 *
 * <p>Internal API — not part of the public contract.</p>
 */
@Accessors(fluent = true)
@Getter
@RequiredArgsConstructor
public enum TrapReason {

    STATIC_GUARD_FAILED(PoisonFlags.STATIC_CONST, 3, true),
    OPTIONS_HOOKS_PRESENT(PoisonFlags.OPTIONS_DEFAULT, 3, true),
    STANDARD_TAG_SHADOWED(PoisonFlags.STANDARD_OWNERSHIP, 3, true),
    TAG_KIND_MISMATCH(PoisonFlags.TAG_SPECULATION, 2, false),
    PREPROCESS_VALUE_CHANGED(PoisonFlags.PREPROCESS_CONST, 2, false),
    PREPROCESS_STRUCTURE_CHANGED(PoisonFlags.PREPROCESS_STYLE, 2, false),
    CLICK_ARG_PREPROCESS(PoisonFlags.STATIC_CLICK_ARG, 2, false),
    FALLBACK_GUARD_FAILED(PoisonFlags.FALLBACK_DIRECT, 2, true);

    private final int poisonBit;
    private final int poisonThreshold;
    private final boolean ratioGated;

}
