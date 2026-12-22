package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.tag.StandardTag;
import org.jspecify.annotations.NonNull;

/**
 * Pure entry-guard specification derived by {@link GuardAnalyzer} for a compiled dynamic runner.
 */
record GuardPlan(
        int requiredStandardMask,
        String @NonNull [] requiredStandardNames,
        StandardTag @NonNull [] requiredStandardTags,
        boolean checkPreserveOpenColorTags
) {
}
