package net.flectone.minimessage.internal.template;

import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.tag.LazyTagResolver;
import net.flectone.minimessage.tag.StandardTag;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.key.InvalidKeyException;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.Inserting;
import net.kyori.adventure.text.minimessage.tag.ParserDirective;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.function.Function;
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

    public static @NonNull TagResolver withFallbackOptions(@NonNull TagResolver base,
                                                           @NonNull TagResolver fallbackBaseTags,
                                                           @NonNull RenderOptions options) {
        Predicate<String> missingPredicate = options.missingTagPredicate();
        Function<String, ClickEvent<?>> runHandler = options.runCommandClickHandler();
        boolean overrideClick = runHandler != null
                && StandardTagIndex.isStandardOwner(fallbackBaseTags, base, "click", StandardTag.CLICK);

        if (missingPredicate == null && !overrideClick) {
            return base;
        }
        if (!overrideClick || fallbackBaseTags == TagResolver.empty()) {
            return new FallbackTagResolver(
                    base,
                    missingPredicate,
                    options.missingTagReplacement(),
                    overrideClick ? runHandler : null);
        }

        TagResolver effective = missingPredicate != null
                ? new FallbackTagResolver(base, missingPredicate, options.missingTagReplacement(), null)
                : base;
        TagResolver clickOverride = TagResolver.resolver("click", (arguments, ctx) ->
                resolveRunCommandClick(arguments, ctx, runHandler, StandardTags.clickEvent()));
        return TagResolver.resolver(effective, clickOverride);
    }

    private static @Nullable Tag resolveRunCommandClick(@NonNull ArgumentQueue arguments,
                                                        @NonNull Context ctx,
                                                        @NonNull Function<String, ClickEvent<?>> runCommandHandler,
                                                        @NonNull TagResolver fallbackClickResolver) throws ParsingException {
        if (arguments.hasNext()) {
            String action = arguments.pop().lowerValue();
            if ("run_command".equals(action) && arguments.hasNext()) {
                String command = arguments.pop().value();
                try {
                    ClickEvent<?> event = runCommandHandler.apply(command);
                    return event != null ? Tag.styling(event) : null;
                } catch (IllegalArgumentException | InvalidKeyException ignored) {
                    return null;
                }
            }
            arguments.reset();
        }
        return fallbackClickResolver.resolve("click", arguments, ctx);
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

    private static final class FallbackTagResolver implements TagResolver {

        private final TagResolver delegate;
        private final @Nullable Predicate<String> missingPredicate;
        private final Tag replacement;
        private final @Nullable Function<String, ClickEvent<?>> runCommandHandler;

        private FallbackTagResolver(@NonNull TagResolver delegate,
                                    @Nullable Predicate<String> missingPredicate,
                                    @NonNull Tag replacement,
                                    @Nullable Function<String, ClickEvent<?>> runCommandHandler) {
            this.delegate = delegate;
            this.missingPredicate = missingPredicate;
            this.replacement = replacement;
            this.runCommandHandler = runCommandHandler;
        }

        @Override
        public @Nullable Tag resolve(@NonNull String name, @NonNull ArgumentQueue arguments, @NonNull Context ctx) throws ParsingException {
            if (runCommandHandler != null && "click".equals(name)) {
                return resolveRunCommandClick(arguments, ctx, runCommandHandler, delegate);
            }
            if (delegate.has(name)) {
                try {
                    return delegate.resolve(name, arguments, ctx);
                } catch (ParsingException e) {
                    arguments.reset();
                    throw e;
                } catch (Exception e) {
                    arguments.reset();
                    throw ctx.newException("Exception thrown while parsing <" + name + ">", e, arguments);
                }
            }
            if (missingPredicate != null && missingPredicate.test(name)) {
                return replacement;
            }
            return null;
        }

        @Override
        public boolean has(@NonNull String name) {
            return delegate.has(name) || (missingPredicate != null && missingPredicate.test(name));
        }

    }

}
