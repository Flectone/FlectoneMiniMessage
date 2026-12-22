package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.RenderOptions;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;

/**
 * Compiled template renderer contract implemented by generated GC-unloadable hidden classes
 * and {@code FallbackDirectRunner}.
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public interface JitRunner {

    @NonNull Component render(@NonNull JitHost host, @NonNull TagResolver extraResolver, @NonNull RenderOptions options);

    @NonNull JitTier tier();

}
