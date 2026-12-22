package net.flectone.minimessage.internal.template;

import net.flectone.minimessage.color.PrideColors;
import net.flectone.minimessage.internal.template.CompiledTag.ClickTag;
import net.flectone.minimessage.internal.template.CompiledTag.GradientTag;
import net.flectone.minimessage.internal.template.CompiledTag.HoverTag;
import net.flectone.minimessage.internal.template.CompiledTag.InvalidTag;
import net.flectone.minimessage.internal.template.CompiledTag.NewlineTag;
import net.flectone.minimessage.internal.template.CompiledTag.RainbowTag;
import net.flectone.minimessage.internal.template.CompiledTag.ResetTag;
import net.flectone.minimessage.internal.template.CompiledTag.StyleTag;
import net.flectone.minimessage.tag.StandardTag;
import net.kyori.adventure.key.InvalidKeyException;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * Pure semantic compiler for standard Adventure MiniMessage tags.
 */
final class StandardTagCompiler {

    @FunctionalInterface
    interface NestedAstParser {
        @NonNull TemplateAst parse(@NonNull String source, int hoverDepth);
    }

    private static final Style SHADOW_NONE = Style.style(ShadowColor.none());

    private StandardTagCompiler() {
    }

    static @Nullable CompiledTag compile(@NonNull StandardTag standardTag,
                                         @NonNull String name,
                                         @NonNull List<String> arguments,
                                         boolean hasDynamicArgs,
                                         int unquotedDynamicArgMask,
                                         int hoverDepth,
                                         int maxHoverCompileDepth,
                                         @NonNull Function<String, @Nullable TextColor> colorLookup,
                                         @NonNull NestedAstParser nestedParser) {
        if (standardTag == StandardTag.HOVER) {
            if (unquotedDynamicArgMask != 0) return null;

            if (arguments.size() >= 2 && arguments.get(0).equalsIgnoreCase("show_text") && hoverDepth < maxHoverCompileDepth) {
                TemplateAst inner = nestedParser.parse(arguments.get(1), hoverDepth + 1);
                Component innerPlain = inner.plainComponent();
                Style staticStyle = innerPlain != null ? Style.style(HoverEvent.showText(innerPlain)) : null;
                return new HoverTag(inner, staticStyle);
            }

            return null;
        }

        if (standardTag == StandardTag.CLICK) {
            if (arguments.size() >= 2) {
                ClickTag click = compileClick(arguments, hasDynamicArgs);
                if (click != null) return click;
            }

            return hasDynamicArgs ? null : InvalidTag.INSTANCE;
        }

        if (hasDynamicArgs) return null;

        return switch (standardTag) {
            case COLOR -> toStyleTag(compileColor(name, arguments, colorLookup));
            case DECORATION -> toStyleTag(compileDecoration(name, arguments));
            case RESET -> ResetTag.INSTANCE;
            case NEWLINE -> NewlineTag.INSTANCE;
            case GRADIENT -> orInvalid(compileGradient(arguments, colorLookup));
            case RAINBOW -> orInvalid(compileRainbow(arguments));
            case PRIDE -> orInvalid(compilePride(arguments));
            case TRANSITION -> toStyleTag(compileTransition(arguments, colorLookup));
            case INSERT -> arguments.isEmpty() ? InvalidTag.INSTANCE : new StyleTag(Style.style(b -> b.insertion(arguments.getFirst())));
            case FONT -> toStyleTag(compileFont(arguments));
            case SHADOW -> toStyleTag(compileShadow(name, arguments, colorLookup));
            default -> null;
        };
    }

    private static @NonNull CompiledTag toStyleTag(@Nullable Style style) {
        return style == null ? InvalidTag.INSTANCE : new StyleTag(style);
    }

    private static @NonNull CompiledTag toStyleTag(@Nullable TextColor color) {
        return color == null ? InvalidTag.INSTANCE : new StyleTag(Style.style(color));
    }

    private static @NonNull CompiledTag orInvalid(@Nullable CompiledTag tag) {
        return tag == null ? InvalidTag.INSTANCE : tag;
    }

    private static @Nullable TextColor compileColor(@NonNull String name,
                                                    @NonNull List<String> arguments,
                                                    @NonNull Function<String, @Nullable TextColor> colorLookup) {
        if (name.equals("color") || name.equals("colour") || name.equals("c")) {
            if (arguments.isEmpty()) return null;
            return colorLookup.apply(arguments.getFirst().toLowerCase(Locale.ROOT));
        }

        return colorLookup.apply(name);
    }

    private static @Nullable Style compileDecoration(@NonNull String name, @NonNull List<String> arguments) {
        boolean negated = name.startsWith("!");
        if (negated && !arguments.isEmpty()) return null;

        boolean enabled = !negated && (arguments.isEmpty() || !arguments.getFirst().equalsIgnoreCase("false"));
        String base = negated ? name.substring(1) : name;

        TextDecoration decoration = switch (base) {
            case "b", "bold" -> TextDecoration.BOLD;
            case "i", "em", "italic" -> TextDecoration.ITALIC;
            case "u", "underlined" -> TextDecoration.UNDERLINED;
            case "st", "strikethrough" -> TextDecoration.STRIKETHROUGH;
            default -> TextDecoration.OBFUSCATED;
        };
        return Style.style(decoration.withState(enabled));
    }

    private static @Nullable GradientTag compileGradient(@NonNull List<String> arguments,
                                                         @NonNull Function<String, @Nullable TextColor> colorLookup) {
        if (arguments.isEmpty()) {
            return new GradientTag(PrideColors.DEFAULT_GRADIENT, 0.0);
        }

        List<TextColor> colors = new ArrayList<>(arguments.size());
        double phase = 0.0;

        for (int i = 0; i < arguments.size(); i++) {
            TextColor color = colorLookup.apply(arguments.get(i));
            if (color != null) {
                colors.add(color);
                continue;
            }

            if (i == arguments.size() - 1) {
                try {
                    phase = Double.parseDouble(arguments.get(i));
                } catch (NumberFormatException ignored) {
                    return null;
                }

                if (phase < -1.0 || phase > 1.0) return null;
                break;
            }

            return null;
        }

        if (colors.size() == 1) return null;

        TextColor[] stops = colors.isEmpty() ? PrideColors.DEFAULT_GRADIENT : colors.toArray(new TextColor[0]);
        return GradientMath.normalizeGradient(stops, phase);
    }

    private static @Nullable RainbowTag compileRainbow(@NonNull List<String> arguments) {
        boolean reversed = false;
        int phase = 0;

        if (!arguments.isEmpty()) {
            String value = arguments.getFirst();
            if (value.startsWith("!")) {
                reversed = true;
                value = value.substring(1);
            }

            if (!value.isEmpty()) {
                try {
                    phase = Integer.parseInt(value);
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
        }

        return new RainbowTag(reversed, phase / 10.0);
    }

    private static @Nullable GradientTag compilePride(@NonNull List<String> arguments) {
        String flag = "pride";
        double phase = 0.0;

        if (!arguments.isEmpty()) {
            String first = arguments.getFirst().toLowerCase(Locale.ROOT);
            if (PrideColors.flag(first) != null) {
                flag = first;
            } else if (!first.isEmpty()) {
                try {
                    phase = Double.parseDouble(first);
                } catch (NumberFormatException ignored) {
                    return null;
                }

                if (phase < -1.0 || phase > 1.0) return null;
            }
        }

        TextColor[] colors = PrideColors.flag(flag);
        return colors == null ? null : GradientMath.normalizeGradient(colors, phase);
    }

    private static @Nullable TextColor compileTransition(@NonNull List<String> arguments,
                                                         @NonNull Function<String, @Nullable TextColor> colorLookup) {
        if (arguments.isEmpty()) {
            return GradientMath.transitionColor(PrideColors.DEFAULT_GRADIENT, 0.0f);
        }

        List<TextColor> colors = new ArrayList<>(arguments.size());
        float phase = 0.0f;

        for (int i = 0; i < arguments.size(); i++) {
            TextColor color = colorLookup.apply(arguments.get(i));
            if (color != null) {
                colors.add(color);
                continue;
            }

            if (i == arguments.size() - 1) {
                try {
                    phase = (float) Double.parseDouble(arguments.get(i));
                } catch (NumberFormatException ignored) {
                    return null;
                }

                if (phase < -1.0f || phase > 1.0f) return null;
                break;
            }

            return null;
        }

        if (colors.size() < 2) return null;
        return GradientMath.transitionColor(colors.toArray(new TextColor[0]), phase);
    }

    private static @Nullable ClickTag compileClick(@NonNull List<String> arguments, boolean hasDynamicArgs) {
        String action = arguments.get(0).toLowerCase(Locale.ROOT);
        if (action.indexOf('<') >= 0) return null;

        boolean supported = switch (action) {
            case "open_url", "open_file", "run_command", "suggest_command", "change_page", "copy_to_clipboard", "custom" -> true;
            default -> false;
        };
        if (!supported) return null;

        if (hasDynamicArgs) {
            return new ClickTag(action, null, true);
        }

        String nbt = arguments.size() >= 3 ? arguments.get(2) : null;
        ClickEvent<?> event = TemplateSyntaxSupport.buildClickEvent(action, arguments.get(1), nbt, null);
        return event == null ? null : new ClickTag(action, Style.style(event), false);
    }

    @SuppressWarnings("PatternValidation")
    private static @Nullable Style compileFont(@NonNull List<String> arguments) {
        if (arguments.isEmpty()) return null;

        try {
            Key font = arguments.size() == 1 ? Key.key(arguments.get(0)) : Key.key(arguments.get(0), arguments.get(1));
            return Style.style(b -> b.font(font));
        } catch (InvalidKeyException ignored) {
            return null;
        }
    }

    private static @Nullable Style compileShadow(@NonNull String name,
                                                 @NonNull List<String> arguments,
                                                 @NonNull Function<String, @Nullable TextColor> colorLookup) {
        if (name.equals("!shadow")) return arguments.isEmpty() ? SHADOW_NONE : null;
        if (arguments.isEmpty()) return null;

        String colorStr = arguments.getFirst().toLowerCase(Locale.ROOT);
        if (colorStr.length() == 9 && colorStr.startsWith("#")) {
            ShadowColor color = ShadowColor.fromHexString(colorStr);
            return color == null ? null : Style.style(color);
        }

        TextColor textColor = colorLookup.apply(colorStr);
        if (textColor == null) return null;

        float alpha = 0.25f;

        if (arguments.size() >= 2) {
            try {
                alpha = (float) Double.parseDouble(arguments.get(1));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }

        return Style.style(ShadowColor.shadowColor(textColor, (int) (alpha * 0xff)));
    }

}
