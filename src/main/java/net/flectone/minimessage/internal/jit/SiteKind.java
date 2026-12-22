package net.flectone.minimessage.internal.jit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import org.jspecify.annotations.NonNull;

/**
 * Lattice node kind observed at an open-tag site during Tier 0 profiling.
 * Carries its anonymized shape token code directly so telemetry and shape formatting
 * share a single source of truth.
 */
@Accessors(fluent = true)
@Getter
@RequiredArgsConstructor
enum SiteKind {
    NONE("UNK"),
    STANDARD("STD"),
    INSERTING_LEAF("LEAF"),
    INSERTING_CONTAINER("CONT"),
    PREPROCESS_PLAIN("PP_TXT"),
    PREPROCESS_CONST_STYLE("PP_STY"),
    PREPROCESS_CONST_GRADIENT("PP_GRD"),
    PREPROCESS_VAR_FRAME("PP_VAR"),
    UNRESOLVED("UNRES"),
    FLEX_LEAF("FLEX_L"),
    FLEX_CONTAINER("FLEX_C"),
    POLY("POLY");

    private final @NonNull String shapeCode;

}
