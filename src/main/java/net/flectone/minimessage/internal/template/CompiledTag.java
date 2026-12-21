package net.flectone.minimessage.internal.template;

import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Strongly-typed precompiled representation of a standard Adventure tag.
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public sealed interface CompiledTag permits
        CompiledTag.InvalidTag,
        CompiledTag.StyleTag,
        CompiledTag.ResetTag,
        CompiledTag.NewlineTag,
        CompiledTag.GradientTag,
        CompiledTag.RainbowTag,
        CompiledTag.ClickTag,
        CompiledTag.HoverTag {

    record InvalidTag() implements CompiledTag {
        public static final InvalidTag INSTANCE = new InvalidTag();
    }

    record StyleTag(@NonNull Style style) implements CompiledTag {
    }

    record ResetTag() implements CompiledTag {
        public static final ResetTag INSTANCE = new ResetTag();
    }

    record NewlineTag() implements CompiledTag {
        public static final NewlineTag INSTANCE = new NewlineTag();
    }

    record GradientTag(TextColor @NonNull [] normalizedColors, double normalizedPhase) implements CompiledTag {
    }

    record RainbowTag(boolean reversed, double dividedPhase) implements CompiledTag {
    }

    record ClickTag(@NonNull String action, @Nullable Style standardStyle, boolean dynamicValue) implements CompiledTag {
    }

    record HoverTag(@NonNull TemplateAst ast, @Nullable Style staticStyle) implements CompiledTag {
    }

}
