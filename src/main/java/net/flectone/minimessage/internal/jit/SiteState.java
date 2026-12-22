package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.internal.template.CompiledTag.GradientTag;
import net.kyori.adventure.text.format.Style;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Immutable lattice value representing the observed behavior of a single open-tag site.
 */
record SiteState(
        @NonNull SiteKind kind,
        @Nullable String expectedPreProcessValue,
        @Nullable Style expectedPreProcessStyle,
        @Nullable GradientTag expectedPreProcessGradient
) {

    static final SiteState NONE = new SiteState(SiteKind.NONE, null, null, null);
    static final SiteState STANDARD = new SiteState(SiteKind.STANDARD, null, null, null);
    static final SiteState INSERTING_LEAF = new SiteState(SiteKind.INSERTING_LEAF, null, null, null);
    static final SiteState INSERTING_CONTAINER = new SiteState(SiteKind.INSERTING_CONTAINER, null, null, null);
    static final SiteState PREPROCESS_PLAIN = new SiteState(SiteKind.PREPROCESS_PLAIN, null, null, null);
    static final SiteState PREPROCESS_VAR_FRAME = new SiteState(SiteKind.PREPROCESS_VAR_FRAME, null, null, null);
    static final SiteState UNRESOLVED = new SiteState(SiteKind.UNRESOLVED, null, null, null);
    static final SiteState FLEX_LEAF = new SiteState(SiteKind.FLEX_LEAF, null, null, null);
    static final SiteState FLEX_CONTAINER = new SiteState(SiteKind.FLEX_CONTAINER, null, null, null);
    static final SiteState POLY = new SiteState(SiteKind.POLY, null, null, null);

    static @NonNull SiteState preProcessConstStyle(@NonNull String value, @NonNull Style style) {
        return new SiteState(SiteKind.PREPROCESS_CONST_STYLE, value, style, null);
    }

    static @NonNull SiteState preProcessConstGradient(@NonNull String value, @NonNull GradientTag gradient) {
        return new SiteState(SiteKind.PREPROCESS_CONST_GRADIENT, value, null, gradient);
    }

}
