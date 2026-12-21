package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.Style;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.function.Function;

/**
 * Immutable IR representation of a frame's style computation.
 */
sealed interface StyleExpr permits
        StyleExpr.ConstStyle,
        StyleExpr.StaticRunCommandClickStyle,
        StyleExpr.SpeculativeClickStyle,
        StyleExpr.DynamicClickStyle,
        StyleExpr.HoverStyle {

    record ConstStyle(@NonNull Style style) implements StyleExpr {
    }

    record StaticRunCommandClickStyle(@NonNull String command,
                                      @Nullable Style standardStyle,
                                      @Nullable Function<String, ClickEvent<?>> cachedHandler,
                                      @Nullable Style cachedCustomStyle) implements StyleExpr {
    }

    record SpeculativeClickStyle(@NonNull String action,
                                 @NonNull String command,
                                 @NonNull Style standardStyle,
                                 @Nullable Function<String, ClickEvent<?>> cachedHandler,
                                 @Nullable Style cachedCustomStyle,
                                 String @NonNull [] embeddedTagNames) implements StyleExpr {
    }

    record DynamicClickStyle(@NonNull OpenTagOp op,
                             @NonNull String action) implements StyleExpr {
    }

    record HoverStyle(@NonNull IrNode hoverBody) implements StyleExpr {
    }

}
