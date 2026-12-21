package net.flectone.minimessage;

import net.flectone.minimessage.CompiledTemplate.OpenTagOp;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Guarded direct-to-Adventure fallback runner for templates known to trigger unsupported features
 * (such as custom {@code Modifying} tags or unclosed angle brackets before {@code PreProcess}).
 */
final class FallbackDirectRunner implements JitRunner {

    private final CompiledTemplate template;
    private final int expectedFastMask;
    private final boolean emptyExtraDirect;
    private final @Nullable OpenTagOp triggerOp;
    private final byte triggerKind;

    FallbackDirectRunner(@NonNull CompiledTemplate template,
                         int expectedFastMask,
                         boolean emptyExtraDirect,
                         @Nullable OpenTagOp triggerOp,
                         byte triggerKind) {
        this.template = template;
        this.expectedFastMask = expectedFastMask;
        this.emptyExtraDirect = emptyExtraDirect;
        this.triggerOp = triggerOp;
        this.triggerKind = triggerKind;
    }

    @Override
    public @NonNull Component render(@NonNull FlectoneMiniMessage engine,
                                     @NonNull TagResolver extraResolver,
                                     @NonNull RenderOptions options) {
        if (engine.defaultFastMask() != expectedFastMask
                || options.runCommandClickHandler() != null
                || options.preserveOpenColorTags()) {
            return TemplateJitRuntime.trap(engine, template, extraResolver, options, TrapReason.FALLBACK_GUARD_FAILED);
        }

        if (emptyExtraDirect
                && extraResolver == TagResolver.empty()
                && !options.hasRenderHooks()) {
            engine.recordFallbackDirectRender();
            return engine.fallbackDeserializeDirect(template.source(), engine.defaultTags(), options);
        }

        if (triggerOp != null
                && triggerKind != TemplateRenderer.FALLBACK_NONE
                && TemplateJitRuntime.matchesFallbackTrigger(engine, extraResolver, triggerOp, triggerKind)) {
            engine.recordFallbackDirectRender();
            return engine.fallbackDeserializeWithExtra(template.source(), extraResolver, options);
        }

        return TemplateJitRuntime.trap(engine, template, extraResolver, options, TrapReason.FALLBACK_GUARD_FAILED);
    }

    @Override
    public @NonNull JitTier tier() {
        return JitTier.FALLBACK_DIRECT;
    }

}
