package net.flectone.minimessage.internal.template;

import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.tag.LazyTagResolver;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.tag.Inserting;
import net.kyori.adventure.text.minimessage.tag.ParserDirective;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.function.Predicate;

/**
 * Pure helpers over {@link RenderOptions}, {@link TagResolver} composition, and stray-close policy
 * shared across {@code FlectoneMiniMessage}, Tier 0 rendering, and JIT runtime.
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public final class RenderOptionSupport {

    private RenderOptionSupport() {
    }

    public static boolean hasRenderHooks(@NonNull RenderOptions options) {
        return options.runCommandClickHandler() != null
                || options.missingTagPredicate() != null
                || options.ignoreStraySelfClosingTags()
                || options.preserveOpenColorTags();
    }

    public static int hooksMask(@NonNull RenderOptions options) {
        int mask = 0;
        if (options.preserveOpenColorTags()) mask |= 1;
        if (options.runCommandClickHandler() != null) mask |= 2;
        if (options.missingTagPredicate() != null) mask |= 4;
        if (options.ignoreStraySelfClosingTags()) mask |= 8;
        return mask;
    }

    public static @NonNull TagResolver combineResolvers(@NonNull TagResolver base, @NonNull TagResolver extra) {
        if (base == TagResolver.empty()) return extra;
        if (extra == TagResolver.empty()) return base;
        return LazyTagResolver.append(base, extra);
    }

    public static @NonNull TagResolver withMissingTagFallback(@NonNull TagResolver base,
                                                              @NonNull RenderOptions options) {
        Predicate<String> missingPredicate = options.missingTagPredicate();
        if (missingPredicate == null) {
            return base;
        }
        Tag replacement = options.missingTagReplacement();
        return LazyTagResolver.append(base, new MissingTagFallbackResolver(base, missingPredicate, replacement));
    }

    /**
     * Returns {@code true} if a stray close tag for an unresolved tag name should be silently dropped
     * (as opposed to emitted as raw text).
     */
    public static boolean shouldDropUnresolvedClose(@NonNull String name, @NonNull RenderOptions options) {
        Predicate<String> missingPredicate = options.missingTagPredicate();
        if (missingPredicate == null || !missingPredicate.test(name)) {
            return false;
        }
        if (options.ignoreStraySelfClosingTags()) {
            return true;
        }
        Tag replacement = options.missingTagReplacement();
        return !(replacement instanceof Inserting inserting && !inserting.allowsChildren());
    }

    /**
     * Returns {@code true} if a stray close tag whose resolved {@link Tag} is {@code resolvedTag}
     * should be silently dropped rather than emitted as raw text.
     */
    public static boolean shouldDropResolvedStrayClose(@Nullable Tag resolvedTag, @NonNull RenderOptions options) {
        if (resolvedTag == ParserDirective.RESET) {
            return true;
        }
        return options.ignoreStraySelfClosingTags()
                && resolvedTag instanceof Inserting inserting
                && !inserting.allowsChildren();
    }

    private static final class MissingTagFallbackResolver implements TagResolver {

        private final TagResolver existing;
        private final Predicate<String> missingPredicate;
        private final Tag replacement;

        private MissingTagFallbackResolver(@NonNull TagResolver existing,
                                           @NonNull Predicate<String> missingPredicate,
                                           @NonNull Tag replacement) {
            this.existing = existing;
            this.missingPredicate = missingPredicate;
            this.replacement = replacement;
        }

        @Override
        public @Nullable Tag resolve(@NonNull String name, @NonNull ArgumentQueue arguments, @NonNull Context ctx) {
            if (!missingPredicate.test(name) || existing.has(name)) {
                return null;
            }
            return replacement;
        }

        @Override
        public boolean has(@NonNull String name) {
            return missingPredicate.test(name);
        }

    }

}
