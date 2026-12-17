package net.flectone.minimessage;

import lombok.Builder;
import lombok.Getter;
import lombok.experimental.Accessors;
import net.flectone.minimessage.converter.ComponentConverter;
import net.flectone.minimessage.converter.LegacyColorConverter;
import net.flectone.minimessage.tag.LazyTagResolver;
import net.flectone.minimessage.tag.StandardTag;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * High-performance compiled MiniMessage engine with built-in legacy color conversion,
 * zero-compaction rendering, and Adventure 5.2 compatibility.
 */
public final class FlectoneMiniMessage {

    private static final String CONTEXT_TAG = "__flectone_minimessage_context__";
    private static final FlectoneMiniMessage INSTANCE = builder().build();

    private final MiniMessage fallbackMiniMessage;
    private final MiniMessage serializerMiniMessage;
    private final TagResolver defaultTags;
    @Getter
    @Accessors(fluent = true)
    private final LegacyColorConverter legacyConverter;
    private final TemplateCache templateCache;
    private final RenderOptions defaultOptions;
    private final Context context;
    private final Function<String, CompiledTemplate> compiler = this::compile;
    private final ThreadLocal<TagResolver> currentResolver = new ThreadLocal<>();

    @Builder
    private FlectoneMiniMessage(@Nullable MiniMessage miniMessage,
                                @Nullable TagResolver tags,
                                @Nullable LegacyColorConverter legacyConverter,
                                @Nullable TemplateCache templateCache,
                                @Nullable RenderOptions defaultOptions) {
        this.defaultTags = tags != null ? tags : StandardTags.defaults();
        this.fallbackMiniMessage = miniMessage != null
                ? miniMessage
                : MiniMessage.builder().tags(TagResolver.empty()).build();
        this.serializerMiniMessage = miniMessage != null
                ? miniMessage
                : MiniMessage.builder().tags(this.defaultTags).build();
        this.legacyConverter = legacyConverter != null ? legacyConverter : LegacyColorConverter.DEFAULT;
        this.templateCache = templateCache != null ? templateCache : TemplateCache.bounded(4096);
        this.defaultOptions = defaultOptions != null ? defaultOptions : RenderOptions.DEFAULT;
        this.context = captureContext();
    }

    /**
     * Returns the shared default {@link FlectoneMiniMessage} instance configured with
     * {@link StandardTags#defaults()}, {@link LegacyColorConverter#DEFAULT}, and a bounded template cache.
     *
     * @return the shared default instance
     */
    public static @NonNull FlectoneMiniMessage flectoneMiniMessage() {
        return INSTANCE;
    }

    /**
     * Compiles a MiniMessage string into a reusable {@link CompiledTemplate}, consulting the configured
     * {@link TemplateCache} first.
     *
     * @param message the raw MiniMessage markup
     * @return the compiled template
     */
    public @NonNull CompiledTemplate compile(@NonNull String message) {
        if (message.isEmpty()) return CompiledTemplate.EMPTY;

        CompiledTemplate cached = templateCache.getIfPresent(message);
        if (cached != null) return cached;

        CompiledTemplate compiled = TemplateCompiler.compile(message);
        templateCache.put(message, compiled);
        return compiled;
    }

    /**
     * Returns the lowercase names of all tags present in the given MiniMessage string.
     *
     * @param message the raw MiniMessage markup
     * @return an unmodifiable set of tag names found in the template
     */
    public @NonNull Set<String> presentTags(@NonNull String message) {
        return compile(message).presentTags();
    }

    /**
     * Converts legacy and plugin hex color codes in the given string into MiniMessage markup
     * using this instance's configured {@link LegacyColorConverter}.
     *
     * @param message the input string
     * @return the converted MiniMessage string
     */
    public @NonNull String convertLegacy(@NonNull String message) {
        return legacyConverter.convert(message);
    }

    /**
     * Deserializes a MiniMessage string using this instance's default tags and default {@link RenderOptions}.
     *
     * @param message the input string
     * @return the rendered Adventure component
     */
    public @NonNull Component deserialize(@NonNull String message) {
        return deserialize(message, TagResolver.empty(), defaultOptions);
    }

    /**
     * Deserializes a MiniMessage string with an extra {@link TagResolver} and this instance's default {@link RenderOptions}.
     *
     * @param message the input string
     * @param resolver additional tag resolver layered on top of this instance's default tags
     * @return the rendered Adventure component
     */
    public @NonNull Component deserialize(@NonNull String message, @NonNull TagResolver resolver) {
        return deserialize(message, resolver, defaultOptions);
    }

    /**
     * Deserializes a MiniMessage string using custom {@link RenderOptions} and this instance's default tags.
     *
     * @param message the input string
     * @param options per-render options
     * @return the rendered Adventure component
     */
    public @NonNull Component deserialize(@NonNull String message, @NonNull RenderOptions options) {
        return deserialize(message, TagResolver.empty(), options);
    }

    /**
     * Deserializes a MiniMessage string with both an extra {@link TagResolver} and custom {@link RenderOptions}.
     *
     * @param message the input string
     * @param resolver additional tag resolver layered on top of this instance's default tags
     * @param options per-render options
     * @return the rendered Adventure component
     */
    public @NonNull Component deserialize(@NonNull String message, @NonNull TagResolver resolver, @NonNull RenderOptions options) {
        if (message.isEmpty()) return Component.empty();

        String prepared = prepareInput(message, options);
        return deserialize(compile(prepared), resolver, options);
    }

    /**
     * Renders a precompiled {@link CompiledTemplate} with the given {@link TagResolver} and {@link RenderOptions}.
     *
     * @param template the precompiled template
     * @param resolver additional tag resolver layered on top of this instance's default tags
     * @param options per-render options
     * @return the rendered Adventure component
     */
    public @NonNull Component deserialize(@NonNull CompiledTemplate template, @NonNull TagResolver resolver, @NonNull RenderOptions options) {
        if (template.plainComponent != null) {
            return template.plainComponent;
        }

        TagResolver effectiveResolver = combineWithDefaultTags(resolver);
        Set<StandardTag> fastTags = StandardTagIndex.fastStandardTags(effectiveResolver);

        TagResolver previous = currentResolver.get();
        currentResolver.set(effectiveResolver);

        try {
            Component rendered = new TemplateRenderer(
                    effectiveResolver,
                    fastTags,
                    fallbackMiniMessage,
                    context,
                    compiler,
                    options
            ).render(template);

            if (rendered != null) return rendered;
        } catch (Exception ignored) {
            // Fall back to Adventure MiniMessage below
        } finally {
            if (previous == null) {
                currentResolver.remove();
            } else {
                currentResolver.set(previous);
            }
        }

        return fallbackDeserialize(template.source(), effectiveResolver, options);
    }

    /**
     * Serializes an Adventure {@link Component} back into MiniMessage markup.
     *
     * @param component the component to serialize
     * @return the serialized MiniMessage string
     */
    public @NonNull String serialize(@NonNull Component component) {
        return serializerMiniMessage.serialize(component);
    }

    /**
     * Recursively converts embedded legacy color codes and MiniMessage markup inside an existing
     * {@link Component} tree using the given resolver and options.
     *
     * @param component the component tree to convert, or {@code null}
     * @param resolver tag resolver used when parsing embedded text
     * @param options per-render options
     * @return the converted component, or {@code null} if {@code component} was {@code null}
     */
    public @Nullable Component convertComponent(@Nullable Component component, @NonNull TagResolver resolver, @NonNull RenderOptions options) {
        return new ComponentConverter(text -> deserialize(text, resolver, options)).convert(component);
    }

    /**
     * Recursively converts embedded legacy color codes and MiniMessage markup inside an existing
     * {@link Component} tree with legacy color conversion enabled.
     *
     * @param component the component tree to convert, or {@code null}
     * @return the converted component, or {@code null} if {@code component} was {@code null}
     */
    public @Nullable Component convertComponent(@Nullable Component component) {
        return convertComponent(component, TagResolver.empty(), defaultOptions.toBuilder().legacyColors(true).build());
    }

    /**
     * Clears all cached compiled templates from this instance's {@link TemplateCache}.
     */
    public void invalidateCache() {
        templateCache.invalidateAll();
    }

    private @NonNull String prepareInput(@NonNull String message, @NonNull RenderOptions options) {
        if (options.legacyColors()) {
            return legacyConverter.convert(message);
        }

        // Prevent Adventure from rejecting stray section symbols on fallback
        return message.indexOf('§') >= 0 ? message.replace('§', '&') : message;
    }

    private @NonNull TagResolver combineWithDefaultTags(@NonNull TagResolver resolver) {
        if (defaultTags == TagResolver.empty()) return resolver;
        if (resolver == TagResolver.empty()) return defaultTags;
        return LazyTagResolver.append(defaultTags, resolver);
    }

    private @NonNull Component fallbackDeserialize(@NonNull String source, @NonNull TagResolver resolver, @NonNull RenderOptions options) {
        TagResolver effective = resolver;
        Predicate<String> missingPredicate = options.missingTagPredicate();
        if (missingPredicate != null) {
            Tag replacement = options.missingTagReplacement();
            TagResolver existing = resolver;
            effective = LazyTagResolver.append(existing, new TagResolver() {
                @Override
                public @Nullable Tag resolve(@NonNull String name, @NonNull ArgumentQueue arguments, @NonNull Context ctx) {
                    if (!missingPredicate.test(name) || existing.has(name)) return null;
                    return replacement;
                }

                @Override
                public boolean has(@NonNull String name) {
                    return missingPredicate.test(name);
                }
            });
        }

        return fallbackMiniMessage.deserialize(source, effective);
    }

    private @NonNull Context captureContext() {
        Context[] captured = new Context[1];

        TagResolver delegated = new TagResolver() {
            @Override
            public @Nullable Tag resolve(@NonNull String name, @NonNull ArgumentQueue arguments, @NonNull Context ctx) {
                TagResolver current = currentResolver.get();
                return current == null ? null : current.resolve(name, arguments, ctx);
            }

            @Override
            public boolean has(@NonNull String name) {
                TagResolver current = currentResolver.get();
                return current != null && current.has(name);
            }
        };

        TagResolver capture = TagResolver.resolver(CONTEXT_TAG, (args, ctx) -> {
            captured[0] = ctx;
            return Tag.selfClosingInserting(Component.empty());
        });

        fallbackMiniMessage.deserialize("<" + CONTEXT_TAG + ">", TagResolver.resolver(delegated, capture));

        if (captured[0] == null) {
            throw new IllegalStateException("Failed to capture an Adventure Context");
        }

        return captured[0];
    }

}
