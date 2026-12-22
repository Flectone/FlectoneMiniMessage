package net.flectone.minimessage.internal.jit;

import net.kyori.adventure.text.event.ClickEvent;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.function.Function;

/**
 * Immutable point-in-time snapshot of a {@link TemplateProfile} captured prior to JIT lowering
 * so background IR construction and code emission never observe mid-compile mutations.
 */
record ProfileSnapshot(
        @NonNull TemplateMetadata metadata,
        int poisonMask,
        int recompileCount,
        boolean sawPreserveOpenColorTags,
        @Nullable Function<String, ClickEvent<?>> monomorphicRunClickHandler,
        SiteSnapshot @NonNull [] sites
) {

    record SiteSnapshot(
            @NonNull SiteState state,
            boolean clickArgHadPreProcess,
            boolean standardTagWasShadowed
    ) {
    }

    boolean isPoisoned(int bit) {
        return (poisonMask & bit) != 0;
    }

    @Nullable SiteSnapshot site(int siteIndex) {
        return siteIndex >= 0 && siteIndex < sites.length ? sites[siteIndex] : null;
    }

}
