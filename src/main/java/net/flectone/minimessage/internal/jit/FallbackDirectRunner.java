package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.CompiledTemplate;
import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.internal.template.FallbackTriggerKind;
import net.flectone.minimessage.internal.template.RenderOptionSupport;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Guarded direct-to-Adventure fallback runner for templates known to trigger unsupported features
 * (such as custom {@code Modifying} tags or unclosed angle brackets before {@code PreProcess}).
 */
record FallbackDirectRunner(
        @NonNull CompiledTemplate template,
        int expectedFastMask,
        boolean emptyExtraDirect,
        @Nullable OpenTagOp triggerOp,
        @NonNull FallbackTriggerKind triggerKind
) implements JitRunner {

    @Override
    public @NonNull Component render(@NonNull JitHost host,
                                     @NonNull TagResolver extraResolver,
                                     @NonNull RenderOptions options) {
        if (host.defaultFastMask() != expectedFastMask
                || options.runCommandClickHandler() != null
                || options.preserveOpenColorTags()) {
            return JitGuards.trap(host, template, extraResolver, options, TrapReason.FALLBACK_GUARD_FAILED);
        }

        if (emptyExtraDirect
                && extraResolver == TagResolver.empty()
                && !RenderOptionSupport.hasRenderHooks(options)) {
            host.recordFallbackDirectRender();
            return host.fallbackDeserializeDirect(template.source(), host.defaultTags(), options);
        }

        if (triggerOp != null
                && triggerKind != FallbackTriggerKind.NONE
                && JitGuards.matchesFallbackTrigger(host, extraResolver, triggerOp, triggerKind)) {
            host.recordFallbackDirectRender();
            return host.fallbackDeserializeWithExtra(template.source(), extraResolver, options);
        }

        return JitGuards.trap(host, template, extraResolver, options, TrapReason.FALLBACK_GUARD_FAILED);
    }

    @Override
    public @NonNull JitTier tier() {
        return JitTier.FALLBACK_DIRECT;
    }

}
