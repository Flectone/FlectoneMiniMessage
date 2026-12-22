package net.flectone.minimessage.internal.template;

/**
 * Classifies which tag pattern triggered a fallback to Adventure so direct fallback runners
 * can guard re-entry cleanly without magic constants.
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public enum FallbackTriggerKind {
    NONE,
    MODIFYING,
    PREPROCESS_UNCLOSED
}
