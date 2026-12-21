package net.flectone.minimessage;

import net.flectone.minimessage.internal.jit.JitHost;
import net.flectone.minimessage.internal.jit.TrapReason;
import net.flectone.minimessage.internal.template.TemplateAst;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.function.Function;

/**
 * Single concrete {@link JitHost} adapter owned by {@link FlectoneMiniMessage}.
 *
 * <p>Keeps internal JIT hooks off the public {@link FlectoneMiniMessage} class while remaining
 * monomorphic for HotSpot C2 CHA inlining.</p>
 */
final class EngineJitHost implements JitHost {

    private final FlectoneMiniMessage engine;
    private final Function<String, TemplateAst> astCompiler = this::compileAst;

    EngineJitHost(@NonNull FlectoneMiniMessage engine) {
        this.engine = engine;
    }

    @Override
    public @NonNull TagResolver defaultTags() {
        return engine.defaultTags();
    }

    @Override
    public int defaultFastMask() {
        return engine.defaultFastMask();
    }

    @Override
    public @NonNull Context context() {
        return engine.context();
    }

    @Override
    public int maxPreProcessDepth() {
        return engine.properties().maxPreprocessDepth();
    }

    @Override
    public @NonNull TemplateAst compileAst(@NonNull String source) {
        return engine.compile(source).ast();
    }

    @Override
    public @NonNull Function<String, TemplateAst> astCompiler() {
        return astCompiler;
    }

    @Override
    public @Nullable Component renderStaticTemplate(@NonNull TemplateAst ast) {
        return new TemplateRenderer(
                StandardTags.defaults(),
                StandardTagIndex.ALL_TAGS_MASK,
                engine.fallbackMiniMessage(),
                engine.context(),
                astCompiler,
                RenderOptions.DEFAULT,
                null,
                engine.properties().maxPreprocessDepth()
        ).render(ast);
    }

    @Override
    public @NonNull Component handleTrap(@NonNull CompiledTemplate template,
                                         @NonNull TagResolver extraResolver,
                                         @NonNull RenderOptions options,
                                         @NonNull TrapReason reason) {
        return engine.handleTrap(template, extraResolver, options, reason);
    }

    @Override
    public @NonNull Component fallbackDeserializeDirect(@NonNull String source,
                                                        @NonNull TagResolver resolver,
                                                        @NonNull RenderOptions options) {
        return engine.fallbackDeserializeDirect(source, resolver, options);
    }

    @Override
    public @NonNull Component fallbackDeserializeWithExtra(@NonNull String source,
                                                           @NonNull TagResolver extraResolver,
                                                           @NonNull RenderOptions options) {
        return engine.fallbackDeserializeWithExtra(source, extraResolver, options);
    }

    @Override
    public void recordTier2StaticRender() {
        engine.recordTier2StaticRender();
    }

    @Override
    public void recordTier2DynamicRender() {
        engine.recordTier2DynamicRender();
    }

    @Override
    public void recordTier1Render() {
        engine.recordTier1Render();
    }

    @Override
    public void recordFallbackDirectRender() {
        engine.recordFallbackDirectRender();
    }

}
