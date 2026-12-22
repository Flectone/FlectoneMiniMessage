package net.flectone.minimessage.internal.jit;

/**
 * Anonymized reasons why a hot template was not compiled by the JIT compiler.
 */
enum JitRejectReason {
    TOO_MANY_OPS,
    BYTECODE_TOO_LARGE,
    ACTIVE_CLASS_CAP,
    QUEUE_FULL,
    CUSTOM_MATCHING_CLOSE,
    POLY_SITE,
    UNSUPPORTED_STANDARD_TAG,
    UNCLOSED_ANGLE_BEFORE_TAG,
    UNSUPPORTED_SITE_KIND,
    JANINO_ERROR
}
