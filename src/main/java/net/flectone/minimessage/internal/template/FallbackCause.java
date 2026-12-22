package net.flectone.minimessage.internal.template;

/**
 * Anonymized reasons why rendering fell back to Adventure's {@code MiniMessage}.
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public enum FallbackCause {
    CUSTOM_MODIFYING_TAG,
    PREPROCESS_AFTER_UNCLOSED_ANGLE,
    UNQUOTED_NESTED_NON_PREPROCESS,
    UNQUOTED_NESTED_UNSAFE_VALUE,
    UNQUOTED_NESTED_UNRESOLVED,
    ARGUMENT_QUEUE_CLASS_CAST,
    RENDER_EXCEPTION,
    OTHER
}
