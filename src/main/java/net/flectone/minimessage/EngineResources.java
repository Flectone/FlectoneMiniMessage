package net.flectone.minimessage;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Engine-owned mutable resources container detached atomically on {@link FlectoneMiniMessage#close()}.
 *
 * <p>Holding all caches, modifying-tag prefixes, per-template JIT slots, and the background JIT compiler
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

    final Object ownerToken = new Object();
    final TemplateCache templateCache;
    final @Nullable BoundedCache<String, CompiledTemplate> legacyCache;
    final Set<String> knownModifyingPrefixes = ConcurrentHashMap.newKeySet(4);
    final TemplateCompiler templateCompiler;
    final @Nullable TemplateJitCompiler jitCompiler;
    final @Nullable BoundedCache<CompiledTemplate, TemplateProfile> slotMap;

    EngineResources(@NonNull TemplateCache templateCache,
                    @NonNull FlectoneMiniMessageProperties properties,
                    boolean jitEnabled) {
        this.templateCache = templateCache;
        this.legacyCache = (templateCache != TemplateCache.none() && properties.legacyCacheSize() > 0)
                ? new BoundedCache<>(properties.legacyCacheSize(), 128)
                : null;
        this.templateCompiler = new TemplateCompiler(properties);
        this.jitCompiler = jitEnabled ? new TemplateJitCompiler(properties) : null;
        int slotCapacity = Math.max(properties.templateCacheSize(), 256);
        this.slotMap = jitEnabled ? new BoundedCache<>(slotCapacity, 256) : null;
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
            return new TemplateProfile(template);
        }
        TemplateProfile profile = slotMap.computeIfAbsent(template, TemplateProfile::new);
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
        if (jitCompiler != null) {
            jitCompiler.close();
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
