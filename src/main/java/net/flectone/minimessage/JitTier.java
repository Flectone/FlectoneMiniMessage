package net.flectone.minimessage;

/**
 * Execution tier of a {@link CompiledTemplate}.
 */
enum JitTier {
    /** Tier 0: {@link TemplateRenderer} interpreter with lightweight profiling. */
    INTERPRETER,
    /** Tier -1: direct Adventure fallback for templates known to require {@code Modifying} tags. */
    FALLBACK_DIRECT,
    /** Tier 1: conservative Janino-compiled bytecode without aggressive value speculations. */
    TIER1_CONSERVATIVE,
    /** Tier 2: speculative Janino-compiled bytecode specialized to the observed runtime profile. */
    TIER2_SPECULATIVE,
    /** Permanently deoptimized: remains on Tier 0 after exceeding recompile limits or encountering uncompilable patterns. */
    DEOPT_PERMANENT
}
