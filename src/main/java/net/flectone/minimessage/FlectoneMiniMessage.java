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

import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * High-performance compiled MiniMessage engine with built-in legacy color conversion,
 * zero-compaction rendering, profile-guided multi-tier JIT compilation, and Adventure 5.2 compatibility.
 *
 * <p>Implements {@link AutoCloseable}: call {@link #close()} during plugin reload or shutdown to stop
 * this instance's background JIT worker thread and release cached templates and hidden classes.</p>
 */
public final class FlectoneMiniMessage implements AutoCloseable {

    private static final String CONTEXT_TAG = "__flectone_minimessage_context__";
    private static final ThreadLocal<ResolverSlot> RESOLVER_SLOT = ThreadLocal.withInitial(ResolverSlot::new);

    private final MiniMessage fallbackMiniMessage;
    private final MiniMessage serializerMiniMessage;
    private final TagResolver defaultTags;
    private final int defaultFastMask;
    @Getter
    @Accessors(fluent = true)
    private final LegacyColorConverter legacyConverter;
    private final TemplateCache templateCache;
    private final @Nullable ConcurrentHashMap<String, CompiledTemplate> legacyTemplateCache;
    private final RenderOptions defaultOptions;
    private final FlectoneMiniMessageProperties properties;
    private final boolean jitEnabled;
    private final boolean metricsEnabled;
    private final TemplateCompiler templateCompiler;
    private final @Nullable TemplateJitCompiler jitCompiler;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Context context;
    private final Function<String, CompiledTemplate> compiler = this::compile;
    private final @Nullable JitMetricsCollector metrics;
    private final Set<String> knownModifyingPrefixes = ConcurrentHashMap.newKeySet(4);

    static final class ResolverSlot {
        private @Nullable TagResolver base;
        private @Nullable TagResolver extra;

        @Nullable TagResolver base() {
            return base;
        }

        @Nullable TagResolver extra() {
            return extra;
        }

        void set(@Nullable TagResolver base, @Nullable TagResolver extra) {
            this.base = base;
            this.extra = extra;
        }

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
                                @Nullable RenderOptions defaultOptions,
                                @Nullable FlectoneMiniMessageProperties properties) {
        this.properties = properties != null ? properties : FlectoneMiniMessageProperties.fromEnvironment();
        this.jitEnabled = this.properties.jitEnabled();
        this.metricsEnabled = this.properties.metricsEnabled();
        this.defaultTags = tags != null ? tags : StandardTags.defaults();
        this.defaultFastMask = StandardTagIndex.fastStandardTagsMask(this.defaultTags);
        this.fallbackMiniMessage = miniMessage != null
                ? miniMessage
                : MiniMessage.builder().tags(TagResolver.empty()).build();
        this.serializerMiniMessage = miniMessage != null
                ? miniMessage
                : MiniMessage.builder().tags(this.defaultTags).build();
        this.legacyConverter = legacyConverter != null ? legacyConverter : LegacyColorConverter.DEFAULT;
        this.templateCache = templateCache != null
                ? templateCache
                : (this.properties.templateCacheSize() <= 0
                ? TemplateCache.none()
                : TemplateCache.bounded(this.properties.templateCacheSize()));
        this.legacyTemplateCache = (this.templateCache != TemplateCache.none() && this.properties.legacyCacheSize() > 0)
                ? new ConcurrentHashMap<>(128)
                : null;
        this.defaultOptions = defaultOptions != null ? defaultOptions : RenderOptions.DEFAULT;
        this.templateCompiler = new TemplateCompiler(this.properties);
        this.jitCompiler = this.jitEnabled ? new TemplateJitCompiler(this.properties) : null;
        this.metrics = this.metricsEnabled
                ? new JitMetricsCollector(
                this.defaultTags == TagResolver.empty(),
                this.properties,
                this.jitCompiler != null ? this.jitCompiler::activeJitClassCount : () -> 0)
                : null;
        this.context = captureContext();
    }

    /**
     * Returns the immutable {@link FlectoneMiniMessageProperties} bound to this instance.
     *
     * @return instance configuration properties
     */
    public @NonNull FlectoneMiniMessageProperties properties() {
        return properties;
    }

    /**
     * Returns {@code true} if {@link #close()} has been invoked on this instance.
     */
    public boolean isClosed() {
        return closed.get();
    }

    /**
     * Shuts down this instance's background JIT worker thread and releases all cached templates,
     * legacy/color caches, and JIT references so the instance and its hidden classes can be GC'd cleanly.
     *
     * <p>Safe to invoke while in-flight renders are completing on other threads: late renders
     * fall back cleanly to Tier 0 interpretation without starting any new background threads.</p>
     */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        if (jitCompiler != null) {
            jitCompiler.close();
        }
        templateCache.invalidateAll();
        if (legacyTemplateCache != null) {
            legacyTemplateCache.clear();
        }
        templateCompiler.clearColorCache();
        knownModifyingPrefixes.clear();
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

        if (!closed.get()) {
            CompiledTemplate cached = templateCache.getIfPresent(message);
            if (cached != null) return cached;
        }

        CompiledTemplate compiled = templateCompiler.compile(message);
        if (metricsEnabled) {
            metrics.recordAstCompile();
        }
        if (!closed.get()) {
            templateCache.put(message, compiled);
        }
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
            if (metricsEnabled) {
                metrics.recordLegacyRender();
            }
            int maxLegacySize = properties.legacyCacheSize();
            ConcurrentHashMap<String, CompiledTemplate> legacyCache = !closed.get() ? this.legacyTemplateCache : null;
            if (legacyCache != null) {
                CompiledTemplate cached = legacyCache.get(message);
                if (cached != null) {
                    return deserialize(cached, resolver, options);
                }
                String prepared = legacyConverter.convert(message);
                CompiledTemplate compiled = compile(prepared);
                if (legacyCache.size() >= maxLegacySize) {
                    legacyCache.clear();
                    if (metricsEnabled) {
                        metrics.recordLegacyCacheClear();
                    }
                }
                if (!closed.get()) {
                    legacyCache.put(message, compiled);
                }
                return deserialize(compiled, resolver, options);
            }
            return deserialize(compile(legacyConverter.convert(message)), resolver, options);
        }

        String prepared = message.indexOf('§') >= 0 ? message.replace('§', '&') : message;

        // Fast-bail for uncached strings known to contain a Modifying tag from defaultTags
        if (!knownModifyingPrefixes.isEmpty() && resolver == TagResolver.empty()) {
            CompiledTemplate cached = templateCache.getIfPresent(prepared);
            if (cached != null) {
                return deserialize(cached, resolver, options);
            }
            if (containsAnyModifyingTag(prepared, knownModifyingPrefixes)) {
                if (metricsEnabled) {
                    metrics.recordOptions(options);
                    metrics.recordDefaultModifyingFastBail();
                    metrics.recordAdventureFallbackRender();
                }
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
        Component plain = template.plainComponent();
        if (plain != null) {
            if (metricsEnabled) {
                metrics.recordPlainRender();
            }
            return plain;
        }

        if (metricsEnabled) {
            metrics.recordOptions(options);
        }

        if (jitEnabled && !closed.get()) {
            JitRunner runner = template.jitRunner();
            if (runner != null) {
                return runner.render(this, resolver, options);
            }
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
        boolean jitActive = jitEnabled && !closed.get();
        TemplateProfile profile = jitActive ? template.profile() : null;
        boolean collectProfile = false;
        if (allowProfileAndPromote && jitActive) {
            if (profile == null) {
                if (template.incrementHits() >= properties.jitProfileStartThreshold()) {
                    profile = template.getOrCreateProfile();
                }
            }
            if (profile != null && profile.tier() == JitTier.INTERPRETER) {
                collectProfile = true;
                profile.recordOptions(options);
                int inv = profile.incrementInvocations();
                if (inv >= properties.jitCompileThreshold() && !profile.isCompileInFlight()) {
                    enqueueJitCompile(template, profile, properties.jitSpeculative());
                }
            }
        }

        TagResolver effectiveResolver = combineWithDefaultTags(resolver);
        int fastMask = StandardTagIndex.fastStandardTagsMask(defaultTags, resolver);

        ResolverSlot slot = RESOLVER_SLOT.get();
        TagResolver prevBase = slot.base();
        TagResolver prevExtra = slot.extra();
        slot.set(defaultTags, resolver);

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
                    collectProfile ? profile : null,
                    properties.maxPreprocessDepth()
            );
            Component rendered = renderer.render(template);
            if (rendered != null) {
                if (metricsEnabled) {
                    metrics.recordInterpreterRender();
                }
                return rendered;
            }
            modifyingTag = renderer.modifyingTagName();
            triggerOp = renderer.fallbackTriggerOp();
            triggerKind = renderer.fallbackTriggerKind();
            fallbackCause = renderer.fallbackCause();
        } catch (Exception ignored) {
            fallbackCause = FallbackCause.RENDER_EXCEPTION;
        } finally {
            slot.set(prevBase, prevExtra);
        }

        if (metricsEnabled) {
            metrics.recordAdventureFallbackRender();
            metrics.recordFallback(fallbackCause, template, profile);
        }

        if (modifyingTag != null && !closed.get() && resolver == TagResolver.empty() && defaultTags.has(modifyingTag)) {
            recordDefaultModifyingTag(modifyingTag);
        }

        boolean emptyExtraDirect = resolver == TagResolver.empty() && !options.hasRenderHooks();
        boolean triggerDirect = triggerOp != null
                && !triggerOp.hasDynamicArgs
                && triggerKind != TemplateRenderer.FALLBACK_NONE;
        if (allowProfileAndPromote
                && jitActive
                && properties.jitFallbackDirect()
                && profile != null
                && options.runCommandClickHandler() == null
                && !options.preserveOpenColorTags()
                && (emptyExtraDirect || triggerDirect)
                && !profile.isPoisoned(TemplateProfile.POISON_FALLBACK_DIRECT)
                && template.jitRunner() == null
                && profile.incrementFallbackHits() >= properties.jitFallbackDirectThreshold()) {
            if (profile.installFallbackDirect(
                    TemplateJitCompiler.createFallbackDirectRunner(
                            this, template, defaultFastMask, emptyExtraDirect, triggerOp, triggerKind))) {
                if (metricsEnabled) {
                    metrics.recordFallbackDirectPromoted();
                }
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
        if (metrics == null) {
            return JitMetricsCollector.emptySnapshot(
                    defaultTags == TagResolver.empty(),
                    jitCompiler != null ? jitCompiler.activeJitClassCount() : 0);
        }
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
        if (metrics == null) {
            return JitMetricsCollector.emptySnapshot(
                    defaultTags == TagResolver.empty(),
                    jitCompiler != null ? jitCompiler.activeJitClassCount() : 0);
        }
        return metrics.drainSnapshot();
    }

    // ---- Package-private accessors for JIT runtime, compiler & tests ----

    int defaultFastMask() {
        return defaultFastMask;
    }

    boolean metricsEnabled() {
        return metricsEnabled;
    }

    @NonNull JitMetricsCollector metrics() {
        return Objects.requireNonNull(metrics);
    }

    @NonNull TemplateCompiler templateCompiler() {
        return templateCompiler;
    }

    void recordTier2StaticRender() {
        if (metricsEnabled) {
            metrics.recordTier2StaticRender();
        }
    }

    void recordTier2DynamicRender() {
        if (metricsEnabled) {
            metrics.recordTier2DynamicRender();
        }
    }

    void recordTier1Render() {
        if (metricsEnabled) {
            metrics.recordTier1Render();
        }
    }

    void recordFallbackDirectRender() {
        if (metricsEnabled) {
            metrics.recordFallbackDirectRender();
        }
    }

    void enqueueJitCompile(@NonNull CompiledTemplate template, @NonNull TemplateProfile profile, boolean speculative) {
        if (jitCompiler != null && !closed.get()) {
            jitCompiler.enqueueCompile(this, template, profile, speculative);
        }
    }

    void awaitJitIdle(long timeoutMs) {
        if (jitCompiler != null) {
            jitCompiler.awaitIdle(timeoutMs);
        }
    }

    boolean isJitWorkerAlive() {
        return jitCompiler != null && jitCompiler.isWorkerAlive();
    }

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
        return new TemplateRenderer(effective, fastMask, fallbackMiniMessage, context, compiler, RenderOptions.DEFAULT, null,
                properties().maxPreprocessDepth())
                .resolvePreProcessString(raw);
    }

    @Nullable String resolveUnquotedPreProcessString(@NonNull String raw, @NonNull TagResolver extraResolver, boolean isLastArg) {
        TagResolver effective = combineWithDefaultTags(extraResolver);
        int fastMask = StandardTagIndex.fastStandardTagsMask(defaultTags, extraResolver);
        return new TemplateRenderer(effective, fastMask, fallbackMiniMessage, context, compiler, RenderOptions.DEFAULT, null,
                properties().maxPreprocessDepth())
                .resolveUnquotedPreProcessString(raw, isLastArg);
    }

    @NonNull Component fallbackDeserializeDirect(@NonNull String source, @NonNull TagResolver resolver, @NonNull RenderOptions options) {
        return fallbackDeserialize(source, resolver, options);
    }

    @NonNull Component fallbackDeserializeWithExtra(@NonNull String source, @NonNull TagResolver extraResolver, @NonNull RenderOptions options) {
        return fallbackDeserialize(source, combineWithDefaultTags(extraResolver), options);
    }

    private void recordDefaultModifyingTag(@NonNull String tagName) {
        knownModifyingPrefixes.add("<" + tagName);
    }

    private static boolean containsAnyModifyingTag(@NonNull String source, @NonNull Set<String> prefixes) {
        for (String prefix : prefixes) {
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
