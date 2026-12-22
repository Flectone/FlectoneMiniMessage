package net.flectone.minimessage.internal.template;

import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.function.Function;

/**
 * Pure MiniMessage parser entrypoint translating raw markup into an immutable {@link TemplateAst}.
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public final class TemplateParser {

    private TemplateParser() {
    }

    public static @NonNull TemplateAst parse(@NonNull String source,
                                             int maxHoverCompileDepth,
                                             @NonNull Function<String, @Nullable TextColor> colorLookup) {
        if (source.isEmpty()) {
            return TemplateAst.EMPTY;
        }

        return TemplateLexer.lex(source, 0, maxHoverCompileDepth, new int[1], colorLookup);
    }

    public static @Nullable TextColor parseColorValue(@NonNull String value) {
        if (value.isEmpty()) return null;

        if (value.startsWith("#")) {
            return TextColor.fromHexString(value);
        }

        TextColor color = NamedTextColor.NAMES.value(value);
        if (color == null && value.equals("dark_grey")) return NamedTextColor.DARK_GRAY;
        if (color == null && value.equals("grey")) return NamedTextColor.GRAY;
        return color;
    }

}
