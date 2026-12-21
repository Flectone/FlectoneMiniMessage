package net.flectone.minimessage;

import net.flectone.minimessage.TemplateProfile.TagSiteProfile;
import net.flectone.minimessage.tag.StandardTag;
import net.kyori.adventure.text.event.ClickEvent;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.function.Function;

/**
 * Immutable point-in-time snapshot of a {@link TemplateProfile} captured prior to JIT lowering
 * so background IR construction and code emission never observe mid-compile mutations.
 */
final class ProfileSnapshot {

    record SiteSnapshot(
            TagSiteProfile.@NonNull SiteState state,
            boolean clickArgHadPreProcess,
            boolean standardTagWasShadowed
    ) {
    }

    final int requiredStandardMask;
    final String @NonNull [] requiredStandardNames;
    final StandardTag @NonNull [] requiredStandardTags;
    final boolean staticallyStandardOnly;
    final boolean hasRunCommandClick;
    final boolean hasColorizerTag;
    final boolean hasStrayCloseSensitiveTags;
    final int totalOpCount;
    final int poisonMask;
    final int recompileCount;
    final boolean sawPreserveOpenColorTags;
    final @Nullable Function<String, ClickEvent<?>> monomorphicRunClickHandler;
    final SiteSnapshot @NonNull [] sites;

    ProfileSnapshot(int requiredStandardMask,
                    String @NonNull [] requiredStandardNames,
                    StandardTag @NonNull [] requiredStandardTags,
                    boolean staticallyStandardOnly,
                    boolean hasRunCommandClick,
                    boolean hasColorizerTag,
                    boolean hasStrayCloseSensitiveTags,
                    int totalOpCount,
                    int poisonMask,
                    int recompileCount,
                    boolean sawPreserveOpenColorTags,
                    @Nullable Function<String, ClickEvent<?>> monomorphicRunClickHandler,
                    SiteSnapshot @NonNull [] sites) {
        this.requiredStandardMask = requiredStandardMask;
        this.requiredStandardNames = requiredStandardNames;
        this.requiredStandardTags = requiredStandardTags;
        this.staticallyStandardOnly = staticallyStandardOnly;
        this.hasRunCommandClick = hasRunCommandClick;
        this.hasColorizerTag = hasColorizerTag;
        this.hasStrayCloseSensitiveTags = hasStrayCloseSensitiveTags;
        this.totalOpCount = totalOpCount;
        this.poisonMask = poisonMask;
        this.recompileCount = recompileCount;
        this.sawPreserveOpenColorTags = sawPreserveOpenColorTags;
        this.monomorphicRunClickHandler = monomorphicRunClickHandler;
        this.sites = sites;
    }

    boolean isPoisoned(int bit) {
        return (poisonMask & bit) != 0;
    }

    @Nullable SiteSnapshot site(int siteIndex) {
        return siteIndex >= 0 && siteIndex < sites.length ? sites[siteIndex] : null;
    }

}
