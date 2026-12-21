package net.flectone.minimessage;

import lombok.Builder;
import lombok.Getter;
import lombok.experimental.Accessors;
import net.flectone.minimessage.converter.ComponentConverter;
import net.flectone.minimessage.converter.LegacyColorConverter;
import net.flectone.minimessage.tag.LazyTagResolver;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * High-performance compiled MiniMessage engine with built-in legacy color conversion,
 * zero-compaction rendering, profile-guided multi-tier JIT compilation, and Adventure 5.2 compatibility.
 */
public final class FlectoneMiniMessage {

    private static final String CONTEXT_TAG = "__flectone_minimessage_context__";
    private static final int MAX_LEGACY_CACHE_SIZE = 4096;
    private static final FlectoneMiniMessage INSTANCE = builder().build();
    private static final ThreadLocal<ResolverSlot> RESOLVER_SLOT = ThreadLocal.withInitial(ResolverSlot::new);

    private final MiniMessage fallbackMiniMessage;
    private final MiniMessage serializerMiniMessage;
    private final TagResolver defaultTags;
    final int defaultFastMask;
    @Getter
    @Accessors(fluent = true)
    private final LegacyColorConverter legacyConverter;
    private final TemplateCache templateCache;
    private final @Nullable ConcurrentHashMap<String, CompiledTemplate> legacyTemplateCache;
    private final RenderOptions defaultOptions;
    private final Context context;
    private final Function<String, CompiledTemplate> compiler = this::compile;
    final JitMetricsCollector metrics;
    private final Set<String> knownDefaultModifyingTags = ConcurrentHashMap.newKeySet(4);
    private volatile String @NonNull [] knownModifyingPrefixes = new String[0];

    static final class ResolverSlot {
        @Nullable TagResolver base;
        @Nullable TagResolver extra;

        @Nullable Tag resolve(@NonNull String name, @NonNull ArgumentQueue arguments, @NonNull Context ctx) throws ParsingException {
            ParsingException thrown = null;
            TagResolver e = this.extra;
            if (e != null && e != TagResolver.empty() && e.has(name)) {
                try {
                    Tag tag = e.resolve(name, arguments, ctx);
                    if (tag != null) return tag;
                } catch (ParsingException ex) {
                    arguments.reset();
                    thrown = ex;
                }
            }

            TagResolver b = this.base;
            if (b != null && b != TagResolver.empty() && b.has(name)) {
                try {
                    Tag tag = b.resolve(name, arguments, ctx);
                    if (tag != null) return tag;
                } catch (ParsingException ex) {
                    arguments.reset();
                    if (thrown == null) {
                        thrown = ex;
                    } else {
                        thrown.addSuppressed(ex);
                    }
                }
            }

            if (thrown != null) {
                throw thrown;
            }
            return null;
        }

        boolean has(@NonNull String name) {
            TagResolver e = this.extra;
            if (e != null && e != TagResolver.empty() && e.has(name)) return true;
            TagResolver b = this.base;
            return b != null && b != TagResolver.empty() && b.has(name);
        }
    }

    @Builder
    private FlectoneMiniMessage(@Nullable MiniMessage miniMessage,
                                @Nullable TagResolver tags,
                                @Nullable LegacyColorConverter legacyConverter,
                                @Nullable TemplateCache templateCache,
                                @Nullable RenderOptions defaultOptions) {
        this.defaultTags = tags != null ? tags : StandardTags.defaults();
        this.defaultFastMask = StandardTagIndex.fastStandardTagsMask(this.defaultTags);
        this.fallbackMiniMessage = miniMessage != null
                ? miniMessage
                : MiniMessage.builder().tags(TagResolver.empty()).build();
        this.serializerMiniMessage = miniMessage != null
                ? miniMessage
                : MiniMessage.builder().tags(this.defaultTags).build();
        this.legacyConverter = legacyConverter != null ? legacyConverter : LegacyColorConverter.DEFAULT;
        this.templateCache = templateCache != null ? templateCache : TemplateCache.bounded(4096);
        this.legacyTemplateCache = this.templateCache == TemplateCache.none()
                ? null
                : new ConcurrentHashMap<>(128);
        this.defaultOptions = defaultOptions != null ? defaultOptions : RenderOptions.DEFAULT;
        this.metrics = new JitMetricsCollector(this.defaultTags == TagResolver.empty());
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
        metrics.recordAstCompile();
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

        if (options.legacyColors()) {
            metrics.recordLegacyRender();
            ConcurrentHashMap<String, CompiledTemplate> legacyCache = this.legacyTemplateCache;
            if (legacyCache != null) {
                CompiledTemplate cached = legacyCache.get(message);
                if (cached != null) {
                    return deserialize(cached, resolver, options);
                }
                String prepared = legacyConverter.convert(message);
                CompiledTemplate compiled = compile(prepared);
                if (legacyCache.size() >= MAX_LEGACY_CACHE_SIZE) {
                    legacyCache.clear();
                    metrics.recordLegacyCacheClear();
                }
                legacyCache.put(message, compiled);
                return deserialize(compiled, resolver, options);
            }
            return deserialize(compile(legacyConverter.convert(message)), resolver, options);
        }

        String prepared = message.indexOf('§') >= 0 ? message.replace('§', '&') : message;

        // Fast-bail for uncached strings known to contain a Modifying tag from defaultTags
        String[] modPrefixes = this.knownModifyingPrefixes;
        if (modPrefixes.length > 0 && resolver == TagResolver.empty()) {
            CompiledTemplate cached = templateCache.getIfPresent(prepared);
            if (cached != null) {
                return deserialize(cached, resolver, options);
            }
            if (containsAnyModifyingTag(prepared, modPrefixes)) {
                metrics.recordOptions(options);
                metrics.recordDefaultModifyingFastBail();
                metrics.recordAdventureFallbackRender();
                return fallbackDeserialize(prepared, defaultTags, options);
            }
        }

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
            metrics.recordPlainRender();
            return template.plainComponent;
        }

        metrics.recordOptions(options);

        JitRunner runner = template.jitRunner;
        if (runner != null) {
            return runner.render(this, resolver, options);
        }

        return deserializeInterpreted(template, resolver, options, true);
    }

    @NonNull Component deserializeAfterTrap(@NonNull CompiledTemplate template,
                                            @NonNull TagResolver resolver,
                                            @NonNull RenderOptions options,
                                            @NonNull TrapReason reason) {
        return deserializeInterpreted(template, resolver, options, false);
    }

    private @NonNull Component deserializeInterpreted(@NonNull CompiledTemplate template,
                                                      @NonNull TagResolver resolver,
                                                      @NonNull RenderOptions options,
                                                      boolean allowProfileAndPromote) {
        TemplateProfile profile = template.profile;
        boolean collectProfile = false;
        if (allowProfileAndPromote) {
            if (profile == null) {
                if (++template.hits >= TemplateJitCompiler.PROFILE_START_THRESHOLD) {
                    profile = template.getOrCreateProfile();
                }
            }
            if (profile != null && profile.tier == JitTier.INTERPRETER) {
                collectProfile = true;
                profile.recordOptions(options);
                int inv = ++profile.invocations;
                if (inv >= TemplateJitCompiler.COMPILE_THRESHOLD && !profile.compileInFlight) {
                    TemplateJitCompiler.enqueueCompile(this, template, profile, true);
                }
            }
        }

        TagResolver effectiveResolver = combineWithDefaultTags(resolver);
        int fastMask = StandardTagIndex.fastStandardTagsMask(defaultTags, resolver);

        ResolverSlot slot = RESOLVER_SLOT.get();
        TagResolver prevBase = slot.base;
        TagResolver prevExtra = slot.extra;
        slot.base = defaultTags;
        slot.extra = resolver;

        String modifyingTag = null;
        CompiledTemplate.OpenTagOp triggerOp = null;
        byte triggerKind = TemplateRenderer.FALLBACK_NONE;
        FallbackCause fallbackCause = FallbackCause.OTHER;
        try {
            TemplateRenderer renderer = new TemplateRenderer(
                    effectiveResolver,
                    fastMask,
                    fallbackMiniMessage,
                    context,
                    compiler,
                    options,
                    collectProfile ? profile : null
            );
            Component rendered = renderer.render(template);
            if (rendered != null) {
                metrics.recordInterpreterRender();
                return rendered;
            }
            modifyingTag = renderer.modifyingTagName();
            triggerOp = renderer.fallbackTriggerOp();
            triggerKind = renderer.fallbackTriggerKind();
            fallbackCause = renderer.fallbackCause();
        } catch (Exception ignored) {
            fallbackCause = FallbackCause.RENDER_EXCEPTION;
        } finally {
            slot.base = prevBase;
            slot.extra = prevExtra;
        }

        metrics.recordAdventureFallbackRender();
        metrics.recordFallback(fallbackCause, template, profile);

        if (modifyingTag != null && resolver == TagResolver.empty() && defaultTags.has(modifyingTag)) {
            recordDefaultModifyingTag(modifyingTag);
        }

        boolean emptyExtraDirect = resolver == TagResolver.empty() && !options.hasRenderHooks();
        boolean triggerDirect = triggerOp != null
                && !triggerOp.hasDynamicArgs
                && triggerKind != TemplateRenderer.FALLBACK_NONE;
        if (allowProfileAndPromote
                && profile != null
                && options.runCommandClickHandler() == null
                && !options.preserveOpenColorTags()
                && (emptyExtraDirect || triggerDirect)
                && !profile.isPoisoned(TemplateProfile.POISON_FALLBACK_DIRECT)
                && template.jitRunner == null
                && ++profile.fallbackHits >= TemplateJitCompiler.FALLBACK_DIRECT_THRESHOLD) {
            if (profile.installFallbackDirect(
                    this, defaultFastMask,
                    TemplateJitCompiler.createFallbackDirectRunner(
                            this, template, defaultFastMask, emptyExtraDirect, triggerOp, triggerKind))) {
                metrics.recordFallbackDirectPromoted();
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
        if (legacyTemplateCache != null) {
            legacyTemplateCache.clear();
        }
    }

    /**
     * Returns a non-destructive anonymized telemetry snapshot of the current collection window
     * without resetting any counters.
     *
     * @return immutable metrics snapshot
     */
    public @NonNull JitMetricsSnapshot metricsSnapshot() {
        return metrics.snapshot();
    }

    /**
     * Returns an anonymized delta telemetry snapshot covering events since the previous drain
     * (or engine creation) and resets interval counters for the next collection window.
     *
     * <p>Designed for periodic telemetry reporters (e.g. every 15–30 minutes).</p>
     *
     * @return immutable delta metrics snapshot
     */
    public @NonNull JitMetricsSnapshot drainMetricsSnapshot() {
        return metrics.drainSnapshot();
    }

    /**
     * Stops the background JIT compiler thread and drains pending compilation tasks.
     *
     * <p>Plugins that support hot-reloading can invoke this method during {@code onDisable()}
     * so no background threads remain attached to the plugin's classloader. If rendering resumes
     * afterwards, a new worker thread is started lazily on demand.</p>
     */
    public static void shutdownJit() {
        TemplateJitCompiler.shutdown();
    }

    // ---- Package-private accessors for JIT runtime & compiler ----

    @NonNull TagResolver defaultTags() {
        return defaultTags;
    }

    @NonNull MiniMessage fallbackMiniMessage() {
        return fallbackMiniMessage;
    }

    @NonNull Context context() {
        return context;
    }

    @NonNull Function<String, CompiledTemplate> compilerFunction() {
        return compiler;
    }

    @NonNull ResolverSlot resolverSlot() {
        return RESOLVER_SLOT.get();
    }

    @NonNull String resolvePreProcessString(@NonNull String raw, @NonNull TagResolver extraResolver) {
        TagResolver effective = combineWithDefaultTags(extraResolver);
        int fastMask = StandardTagIndex.fastStandardTagsMask(defaultTags, extraResolver);
        return new TemplateRenderer(effective, fastMask, fallbackMiniMessage, context, compiler, RenderOptions.DEFAULT, null)
                .resolvePreProcessString(raw);
    }

    @Nullable String resolveUnquotedPreProcessString(@NonNull String raw, @NonNull TagResolver extraResolver, boolean isLastArg) {
        TagResolver effective = combineWithDefaultTags(extraResolver);
        int fastMask = StandardTagIndex.fastStandardTagsMask(defaultTags, extraResolver);
        return new TemplateRenderer(effective, fastMask, fallbackMiniMessage, context, compiler, RenderOptions.DEFAULT, null)
                .resolveUnquotedPreProcessString(raw, isLastArg);
    }

    @NonNull Component fallbackDeserializeDirect(@NonNull String source, @NonNull TagResolver resolver, @NonNull RenderOptions options) {
        return fallbackDeserialize(source, resolver, options);
    }

    @NonNull Component fallbackDeserializeWithExtra(@NonNull String source, @NonNull TagResolver extraResolver, @NonNull RenderOptions options) {
        return fallbackDeserialize(source, combineWithDefaultTags(extraResolver), options);
    }

    private void recordDefaultModifyingTag(@NonNull String tagName) {
        if (knownDefaultModifyingTags.add(tagName)) {
            String[] snapshot = new String[knownDefaultModifyingTags.size()];
            int i = 0;
            for (String name : knownDefaultModifyingTags) {
                snapshot[i++] = "<" + name;
            }
            this.knownModifyingPrefixes = snapshot;
        }
    }

    private static boolean containsAnyModifyingTag(@NonNull String source, String @NonNull [] prefixes) {
        for (int i = 0; i < prefixes.length; i++) {
            String prefix = prefixes[i];
            int idx = source.indexOf(prefix);
            while (idx >= 0) {
                int after = idx + prefix.length();
                if (after < source.length()) {
                    char next = source.charAt(after);
                    if (next == '>' || next == ':' || next == '/') {
                        return true;
                    }
                }
                idx = source.indexOf(prefix, idx + 1);
            }
        }
        return false;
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
            public @Nullable Tag resolve(@NonNull String name, @NonNull ArgumentQueue arguments, @NonNull Context ctx) throws ParsingException {
                return RESOLVER_SLOT.get().resolve(name, arguments, ctx);
            }

            @Override
            public boolean has(@NonNull String name) {
                return RESOLVER_SLOT.get().has(name);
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
