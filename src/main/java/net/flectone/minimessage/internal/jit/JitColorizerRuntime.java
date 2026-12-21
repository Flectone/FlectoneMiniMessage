package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.internal.template.ComponentFrameAssembler;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.flectone.minimessage.tag.StandardTag;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Polymorphic Java/Bedrock gradient helper invoked by hidden JIT classes.
 */
final class JitColorizerRuntime {

    private static final int GRADIENT_BIT = StandardTagIndex.bit(StandardTag.GRADIENT);

    private JitColorizerRuntime() {
    }

    static @Nullable Component buildJavaOrBedrockGradient(@NonNull JitHost host,
                                                          @NonNull TagResolver extraResolver,
                                                          @NonNull OpenTagOp op,
                                                          TextColor @NonNull [] colors,
                                                          double phase,
                                                          @NonNull RenderOptions options,
                                                          Component @NonNull ... rawChildren) {
        if (options.preserveOpenColorTags()) {
            return JitSlotEvaluator.trapSentinel();
        }
        TagResolver base = host.defaultTags();
        int fastMask = StandardTagIndex.fastStandardTagsMask(base, extraResolver);
        if ((fastMask & GRADIENT_BIT) != 0
                || StandardTagIndex.isStandardOwner(base, extraResolver, op.name(), StandardTag.GRADIENT)) {
            return ComponentFrameAssembler.buildGradient(colors, phase, rawChildren);
        }
        Tag custom = JitTagResolver.resolveStaticArgs(host, extraResolver, op.name(), op.staticArgs());
        return JitSlotEvaluator.applyCustomGradientOverride(custom, rawChildren);
    }

}
