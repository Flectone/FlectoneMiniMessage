package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.internal.template.CompiledTag.GradientTag;
import net.kyori.adventure.text.format.Style;
import org.jspecify.annotations.NonNull;

/**
 * Pure monotonic lattice join operations for tag-site type profiling.
 *
 * <p>Every operation is associative, monotonic towards {@link SiteState#POLY}, and free of
 * side effects or concurrency primitives so site profiling rules can be unit-tested directly.</p>
 */
final class SiteStateLattice {

    private SiteStateLattice() {
    }

    static @NonNull SiteState joinStandard(@NonNull SiteState current) {
        return switch (current.kind()) {
            case NONE, STANDARD -> SiteState.STANDARD;
            default -> SiteState.POLY;
        };
    }

    static @NonNull SiteState joinInsertingLeaf(@NonNull SiteState current) {
        return switch (current.kind()) {
            case NONE, INSERTING_LEAF -> SiteState.INSERTING_LEAF;
            case PREPROCESS_PLAIN, UNRESOLVED, FLEX_LEAF -> SiteState.FLEX_LEAF;
            case INSERTING_CONTAINER, FLEX_CONTAINER -> SiteState.FLEX_CONTAINER;
            default -> SiteState.POLY;
        };
    }

    static @NonNull SiteState joinInsertingContainer(@NonNull SiteState current) {
        return switch (current.kind()) {
            case NONE, INSERTING_CONTAINER -> SiteState.INSERTING_CONTAINER;
            case INSERTING_LEAF, UNRESOLVED, FLEX_LEAF, FLEX_CONTAINER -> SiteState.FLEX_CONTAINER;
            default -> SiteState.POLY;
        };
    }

    static @NonNull SiteState joinPreProcessPlain(@NonNull SiteState current) {
        return switch (current.kind()) {
            case NONE, PREPROCESS_PLAIN -> SiteState.PREPROCESS_PLAIN;
            case INSERTING_LEAF, UNRESOLVED, FLEX_LEAF -> SiteState.FLEX_LEAF;
            default -> SiteState.POLY;
        };
    }

    static @NonNull SiteState joinPreProcessStyle(@NonNull SiteState current,
                                                  @NonNull String value,
                                                  @NonNull Style style) {
        return switch (current.kind()) {
            case NONE -> SiteState.preProcessConstStyle(value, style);
            case PREPROCESS_CONST_STYLE -> value.equals(current.expectedPreProcessValue())
                    ? current
                    : SiteState.PREPROCESS_VAR_FRAME;
            case PREPROCESS_CONST_GRADIENT, PREPROCESS_VAR_FRAME -> SiteState.PREPROCESS_VAR_FRAME;
            default -> SiteState.POLY;
        };
    }

    static @NonNull SiteState joinPreProcessGradient(@NonNull SiteState current,
                                                     @NonNull String value,
                                                     @NonNull GradientTag gradient) {
        return switch (current.kind()) {
            case NONE -> SiteState.preProcessConstGradient(value, gradient);
            case PREPROCESS_CONST_GRADIENT -> value.equals(current.expectedPreProcessValue())
                    ? current
                    : SiteState.PREPROCESS_VAR_FRAME;
            case PREPROCESS_CONST_STYLE, PREPROCESS_VAR_FRAME -> SiteState.PREPROCESS_VAR_FRAME;
            default -> SiteState.POLY;
        };
    }

    static @NonNull SiteState joinPreProcessVarFrame(@NonNull SiteState current) {
        return switch (current.kind()) {
            case NONE, PREPROCESS_CONST_STYLE, PREPROCESS_CONST_GRADIENT, PREPROCESS_VAR_FRAME ->
                    SiteState.PREPROCESS_VAR_FRAME;
            default -> SiteState.POLY;
        };
    }

    static @NonNull SiteState joinUnresolved(@NonNull SiteState current) {
        return switch (current.kind()) {
            case NONE, UNRESOLVED -> SiteState.UNRESOLVED;
            case INSERTING_LEAF, PREPROCESS_PLAIN, FLEX_LEAF -> SiteState.FLEX_LEAF;
            case INSERTING_CONTAINER, FLEX_CONTAINER -> SiteState.FLEX_CONTAINER;
            default -> SiteState.POLY;
        };
    }

}
