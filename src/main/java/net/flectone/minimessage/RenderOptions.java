package net.flectone.minimessage;

import lombok.Builder;
import lombok.Getter;
import lombok.experimental.Accessors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.tag.Tag;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Immutable per-render options controlling legacy preprocessing, click overrides,
 * missing-tag handling, stray closing tags, and virtual color-tag preservation.
 */
@Getter
@Accessors(fluent = true)
@Builder(toBuilder = true)
public final class RenderOptions {

    private static final Tag EMPTY_TAG = Tag.selfClosingInserting(Component.empty());

    /** Default render options with legacy conversion disabled and standard Adventure semantics. */
    public static final RenderOptions DEFAULT = builder().build();

    /** Whether legacy and hex color codes should be converted to MiniMessage before parsing. */
    private final boolean legacyColors;
    /** Optional override replacing {@code <click:run_command:...>} events with custom {@link ClickEvent}s. */
    private final @Nullable Function<String, ClickEvent<?>> runCommandClickHandler;
    /** Optional predicate matching unresolved tag names that should be replaced by {@link #missingTagReplacement()}. */
    private final @Nullable Predicate<String> missingTagPredicate;
    /** Replacement tag used when {@link #missingTagPredicate()} matches an unresolved tag. */
    @Builder.Default
    private final @NonNull Tag missingTagReplacement = EMPTY_TAG;
    /** Whether stray closing tags for self-closing tags (such as {@code </br>}) should be silently dropped. */
    private final boolean ignoreStraySelfClosingTags;
    /** Whether unclosed colorizer tags should emit virtual components so they survive round-trip serialization. */
    private final boolean preserveOpenColorTags;

    boolean hasRenderHooks() {
        return runCommandClickHandler != null
                || missingTagPredicate != null
                || ignoreStraySelfClosingTags
                || preserveOpenColorTags;
    }

    int hooksMask() {
        int mask = 0;
        if (preserveOpenColorTags) mask |= 1;
        if (runCommandClickHandler != null) mask |= 2;
        if (missingTagPredicate != null) mask |= 4;
        if (ignoreStraySelfClosingTags) mask |= 8;
        return mask;
    }

    /**
     * Builder for {@link RenderOptions}.
     */
    public static class RenderOptionsBuilder {

        /**
         * Configures a custom replacement tag for unresolved tags matching {@code predicate}.
         *
         * @param predicate predicate matching unresolved lowercase tag names, or {@code null} to disable
         * @param replacement replacement tag to emit when matched
         * @return this builder
         */
        public @NonNull RenderOptionsBuilder missingTagHandler(@Nullable Predicate<String> predicate, @NonNull Tag replacement) {
            return missingTagPredicate(predicate).missingTagReplacement(replacement);
        }

        /**
         * Strips unresolved tags matching {@code predicate} by replacing them with an empty self-closing tag.
         *
         * @param predicate predicate matching unresolved lowercase tag names, or {@code null} to disable
         * @return this builder
         */
        public @NonNull RenderOptionsBuilder removeMissingTags(@Nullable Predicate<String> predicate) {
            return missingTagHandler(predicate, EMPTY_TAG);
        }

    }

}
