package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.flectone.minimessage.internal.template.TemplateSyntaxSupport;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.function.Function;

/**
 * Click and hover style evaluation helpers invoked by hidden JIT classes.
 */
final class JitStyleRuntime {

    private JitStyleRuntime() {
    }

    static @Nullable Style resolveStaticRunCommandStyle(@NonNull String command,
                                                        @Nullable Style standardStyle,
                                                        @Nullable Function<String, ClickEvent<?>> cachedHandler,
                                                        @Nullable Style cachedCustomStyle,
                                                        @NonNull RenderOptions options) {
        Function<String, ClickEvent<?>> handler = options.runCommandClickHandler();
        if (handler == null) {
            return standardStyle;
        }

        if (handler == cachedHandler && cachedCustomStyle != null) {
            return cachedCustomStyle;
        }

        ClickEvent<?> ev = handler.apply(command);
        return ev == null ? null : Style.style(ev);
    }

    static @Nullable Style resolveDynamicClickStyle(@NonNull JitHost host,
                                                    @NonNull TagResolver extraResolver,
                                                    @NonNull OpenTagOp op,
                                                    @NonNull String action,
                                                    @NonNull RenderOptions options) {
        String val = JitTagResolver.resolveArgValue(host, extraResolver, op, 1);
        if (val == null) return null;
        String nbt = null;

        if (op.arguments().size() >= 3) {
            nbt = JitTagResolver.resolveArgValue(host, extraResolver, op, 2);
            if (nbt == null) return null;
        }

        ClickEvent<?> event = TemplateSyntaxSupport.buildClickEvent(action, val, nbt, options.runCommandClickHandler());
        return event == null ? null : Style.style(event);
    }

    static @NonNull Style hoverStyle(@Nullable Component hoverBody) {
        return Style.style(HoverEvent.showText(hoverBody == null ? Component.empty() : hoverBody));
    }

}
