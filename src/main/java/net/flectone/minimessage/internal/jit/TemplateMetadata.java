package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.tag.StandardTag;
import org.jspecify.annotations.NonNull;

/**
 * Immutable static analysis summary of a {@code TemplateAst}, computed once when creating a profile
 * and shared by profiling, JIT lowering, guard generation, and anonymized telemetry.
 */
record TemplateMetadata(
        int requiredStandardMask,
        String @NonNull [] requiredStandardNames,
        StandardTag @NonNull [] requiredStandardTags,
        boolean staticallyStandardOnly,
        boolean hasRunCommandClick,
        boolean hasColorizerTag,
        boolean hasStrayCloseSensitiveTags,
        boolean hasUnquotedNestedArgs,
        boolean hasStrayCustomClose,
        int siteCount,
        int totalOpCount
) {
}
