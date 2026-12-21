package net.flectone.minimessage.internal.jit;

/**
 * Execution tier of a compiled template's JIT lifecycle.
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public enum JitTier {
    /** Tier 0: interpreting AST ops directly while gathering site profiles. */
    INTERPRETER,
    /** Tier 2: speculative hidden class with inline guards and constant-folded subtrees. */
    TIER2_SPECULATIVE,
    /** Tier 1: conservative hidden class handling dynamic/polymorphic slots without trapping. */
    TIER1_CONSERVATIVE,
    /** Guarded direct-to-Adventure fallback runner for templates with unsupported features. */
    FALLBACK_DIRECT,
    /** Permanently deoptimized back to Tier 0 interpreter. */
    DEOPT_PERMANENT
}
