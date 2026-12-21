package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.CompiledTemplate;
import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.internal.template.TemplateAst;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.function.Function;

/**
 * Narrow bridge interface exposing engine capabilities to JIT-compiled runners and the
 * background compilation pipeline without leaking internal methods on {@code FlectoneMiniMessage}.
 *
 * <p>In production there is a single concrete implementation ({@code EngineJitHost}), enabling
 * HotSpot C2 CHA devirtualization and inlining on the hot path.</p>
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public interface JitHost {

    @NonNull TagResolver defaultTags();

    int defaultFastMask();

    @NonNull Context context();

    int maxPreProcessDepth();

    @NonNull TemplateAst compileAst(@NonNull String source);

    @NonNull Function<String, TemplateAst> astCompiler();

    @Nullable Component renderStaticTemplate(@NonNull TemplateAst ast);

    @NonNull Component handleTrap(@NonNull CompiledTemplate template,
                                  @NonNull TagResolver extraResolver,
                                  @NonNull RenderOptions options,
                                  @NonNull TrapReason reason);

    @NonNull Component fallbackDeserializeDirect(@NonNull String source,
                                                 @NonNull TagResolver resolver,
                                                 @NonNull RenderOptions options);

    @NonNull Component fallbackDeserializeWithExtra(@NonNull String source,
                                                    @NonNull TagResolver extraResolver,
                                                    @NonNull RenderOptions options);

    void recordTier2StaticRender();

    void recordTier2DynamicRender();

    void recordTier1Render();

    void recordFallbackDirectRender();

}
