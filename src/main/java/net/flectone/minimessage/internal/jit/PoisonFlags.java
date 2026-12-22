package net.flectone.minimessage.internal.jit;

/**
 * Bitmask constants tracking which speculative JIT assumptions have been invalidated
 * ("poisoned") for a given template profile.
 */
final class PoisonFlags {

    static final int STATIC_CONST = 1;
    static final int OPTIONS_DEFAULT = 1 << 1;
    static final int STANDARD_OWNERSHIP = 1 << 2;
    static final int TAG_SPECULATION = 1 << 3;
    static final int PREPROCESS_CONST = 1 << 4;
    static final int PREPROCESS_STYLE = 1 << 5;
    static final int STATIC_CLICK_ARG = 1 << 6;
    static final int FALLBACK_DIRECT = 1 << 7;

    private PoisonFlags() {
    }

}
