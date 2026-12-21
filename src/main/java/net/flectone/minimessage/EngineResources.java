package net.flectone.minimessage;

import net.flectone.minimessage.internal.jit.JitEngine;
import net.flectone.minimessage.internal.jit.JitMetricsCollector;
import net.flectone.minimessage.internal.jit.TemplateProfile;
import net.flectone.minimessage.internal.template.TemplateSyntaxSupport;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Engine-owned mutable resources container detached atomically on {@link FlectoneMiniMessage#close()}.
 *
 * <p>Holding all caches, modifying-tag prefixes, per-template JIT slots, and the {@link JitEngine}
 * behind a single {@link EngineLifecycle} swap eliminates {@code close()}-vs-{@code put()} races and
 * cross-engine template contamination across plugin reloads.</p>
 */
final class EngineResources {

    sealed interface EngineLifecycle permits Open, Closed {
    }

    record Open(@NonNull EngineResources resources) implements EngineLifecycle {
    }

    enum Closed implements EngineLifecycle {
        INSTANCE
    }

    private final Object ownerToken = new Object();
    private final TemplateCache templateCache;
    private final @Nullable BoundedCache<String, CompiledTemplate> legacyCache;
    private final Set<String> knownModifyingPrefixes = ConcurrentHashMap.newKeySet(4);
    private final TemplateCompiler templateCompiler;
    private final @Nullable JitEngine jit;
    private final @Nullable BoundedCache<CompiledTemplate, TemplateProfile> slotMap;

    EngineResources(@NonNull TemplateCache templateCache,
                    @NonNull FlectoneMiniMessageProperties properties,
                    boolean jitEnabled,
                    @Nullable JitMetricsCollector metrics) {
        this.templateCache = templateCache;
        this.legacyCache = (templateCache != TemplateCache.none() && properties.legacyCacheSize() > 0)
                ? new BoundedCache<>(properties.legacyCacheSize(), 128)
                : null;
        this.templateCompiler = new TemplateCompiler(properties);
        this.jit = jitEnabled ? new JitEngine(properties, metrics) : null;
        int slotCapacity = Math.max(properties.templateCacheSize(), 256);
        this.slotMap = jitEnabled ? new BoundedCache<>(slotCapacity, 256) : null;
    }

    @Nullable CompiledTemplate getCachedTemplate(@NonNull String source) {
        return templateCache.getIfPresent(source);
    }

    void putCachedTemplate(@NonNull String source, @NonNull CompiledTemplate compiled) {
        templateCache.put(source, compiled);
    }

    @NonNull CompiledTemplate compileTemplate(@NonNull String source) {
        return templateCompiler.compile(source);
    }

    boolean hasLegacyCache() {
        return legacyCache != null;
    }

    @Nullable CompiledTemplate getCachedLegacy(@NonNull String source) {
        return legacyCache != null ? legacyCache.get(source) : null;
    }

    boolean putCachedLegacy(@NonNull String source, @NonNull CompiledTemplate compiled) {
        return legacyCache != null && legacyCache.put(source, compiled);
    }

    boolean hasKnownModifyingPrefixes() {
        return !knownModifyingPrefixes.isEmpty();
    }

    boolean matchesKnownModifyingPrefix(@NonNull String source) {
        return TemplateSyntaxSupport.containsAnyModifyingTag(source, knownModifyingPrefixes);
    }

    void recordKnownModifyingPrefix(@NonNull String tagName) {
        knownModifyingPrefixes.add("<" + tagName);
    }

    @Nullable JitEngine jit() {
        return jit;
    }

    int activeJitClassCount() {
        return jit != null ? jit.activeJitClassCount() : 0;
    }

    boolean isJitWorkerAlive() {
        return jit != null && jit.isWorkerAlive();
    }

    void awaitJitIdle(long timeoutMs) {
        if (jit != null) {
            jit.awaitIdle(timeoutMs);
        }
    }

    @Nullable TemplateProfile existingProfile(@NonNull CompiledTemplate template) {
        CompiledTemplate.BoundSlot bound = template.boundSlot();
        if (bound != null && bound.ownerToken() == ownerToken) {
            return bound.profile();
        }
        return slotMap != null ? slotMap.get(template) : null;
    }

    @NonNull TemplateProfile getOrCreateProfile(@NonNull CompiledTemplate template) {
        CompiledTemplate.BoundSlot bound = template.boundSlot();
        if (bound != null && bound.ownerToken() == ownerToken) {
            return bound.profile();
        }
        if (slotMap == null) {
            return new TemplateProfile(template.ast());
        }
        TemplateProfile profile = slotMap.computeIfAbsent(template, t -> new TemplateProfile(t.ast()));
        template.bindSlot(new CompiledTemplate.BoundSlot(ownerToken, profile));
        return profile;
    }

    void invalidateCaches() {
        templateCache.invalidateAll();
        if (legacyCache != null) {
            legacyCache.clear();
        }
    }

    void close() {
        if (jit != null) {
            jit.close();
        }
        templateCache.invalidateAll();
        if (legacyCache != null) {
            legacyCache.clear();
        }
        templateCompiler.clearColorCache();
        knownModifyingPrefixes.clear();
        if (slotMap != null) {
            slotMap.clear();
        }
    }

}
