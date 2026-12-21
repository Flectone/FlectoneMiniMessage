package net.flectone.minimessage;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;

/**
 * Runtime-compiled (or specialized) renderer for a {@link CompiledTemplate}.
 */
interface JitRunner {

    @NonNull Component render(@NonNull FlectoneMiniMessage engine,
                              @NonNull TagResolver extraResolver,
                              @NonNull RenderOptions options);

    @NonNull JitTier tier();

}
