package net.flectone.minimessage;

import net.flectone.minimessage.CompiledTemplate.ClickTag;
import net.flectone.minimessage.CompiledTemplate.CloseTagOp;
import net.flectone.minimessage.CompiledTemplate.CompiledTag;
import net.flectone.minimessage.CompiledTemplate.GradientTag;
import net.flectone.minimessage.CompiledTemplate.HoverTag;
import net.flectone.minimessage.CompiledTemplate.InvalidTag;
import net.flectone.minimessage.CompiledTemplate.LiteralOp;
import net.flectone.minimessage.CompiledTemplate.NewlineTag;
import net.flectone.minimessage.CompiledTemplate.OpenTagOp;
import net.flectone.minimessage.CompiledTemplate.RainbowTag;
import net.flectone.minimessage.CompiledTemplate.ResetTag;
import net.flectone.minimessage.CompiledTemplate.StyleTag;
import net.flectone.minimessage.CompiledTemplate.TemplateOp;
import net.flectone.minimessage.color.PrideColors;
import net.flectone.minimessage.tag.StandardTag;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.key.InvalidKeyException;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Compiles a MiniMessage string into an immutable {@link CompiledTemplate} of typed instructions.
 */
final class TemplateCompiler {

    private static final Style SHADOW_NONE = Style.style(ShadowColor.none());

    private final int maxHoverCompileDepth;
    private final int maxColorCacheSize;
    private final @Nullable ConcurrentHashMap<String, TextColor> colorCache;

    private enum LexState {
        NORMAL, TAG, QUOTED
    }

    TemplateCompiler(@NonNull FlectoneMiniMessageProperties props) {
        this.maxHoverCompileDepth = props.maxHoverCompileDepth();
        this.maxColorCacheSize = props.colorCacheSize();
        this.colorCache = maxColorCacheSize > 0 ? new ConcurrentHashMap<>(64) : null;
    }

    void clearColorCache() {
        if (colorCache != null) {
            colorCache.clear();
        }
    }

    @NonNull CompiledTemplate compile(@NonNull String source) {
        return compile(source, 0, new int[1]);
    }

    private @NonNull CompiledTemplate compile(@NonNull String source, int hoverDepth, int[] nextSiteIndex) {
        if (source.isEmpty()) return CompiledTemplate.EMPTY;

        int firstOpen = source.indexOf('<');
        int firstBackslash = source.indexOf('\\');
        if (firstOpen < 0 && firstBackslash < 0) {
            return new CompiledTemplate(source, Component.text(source), List.of(), Set.of());
        }

        boolean hasBackslash = firstBackslash >= 0;
        List<TemplateOp> ops = new ArrayList<>();
        StringBuilder literal = new StringBuilder();

        LexState state = LexState.NORMAL;
        boolean escaped = false;
        boolean hasUnmatchedQuoteInTag = false;
        int currentTokenEnd = 0;
        int marker = -1;
        char currentQuote = 0;

        int length = source.length();
        for (int i = hasBackslash ? 0 : firstOpen; i < length; i++) {
            if (!hasBackslash) {
                if (state == LexState.NORMAL) {
                    int nextOpen = source.indexOf('<', i);
                    if (nextOpen < 0) break;

                    marker = nextOpen;
                    hasUnmatchedQuoteInTag = false;
                    state = LexState.TAG;
                    i = nextOpen;
                    continue;
                }

                if (state == LexState.QUOTED) {
                    int closeQuote = source.indexOf(currentQuote, i);
                    if (closeQuote < 0 || closeQuote == length - 1) {
                        i = marker;
                        state = LexState.NORMAL;
                        hasUnmatchedQuoteInTag = false;
                        continue;
                    }

                    state = LexState.TAG;
                    i = closeQuote;
                    continue;
                }
            }

            char ch = source.charAt(i);

            if (escaped) {
                escaped = false;
                continue;
            }

            if (hasBackslash && ch == '\\' && i + 1 < length) {
                char next = source.charAt(i + 1);
                if (state == LexState.NORMAL && (next == '<' || next == '\\')) {
                    escaped = true;
                    continue;
                }

                if (state == LexState.QUOTED && (next == currentQuote || next == '\\')) {
                    escaped = true;
                    continue;
                }

                if (state == LexState.TAG && next == '<') {
                    escaped = true;
                    state = LexState.NORMAL;
                    hasUnmatchedQuoteInTag = false;
                    continue;
                }
            }

            if (state == LexState.NORMAL) {
                if (ch == '<') {
                    marker = i;
                    hasUnmatchedQuoteInTag = false;
                    state = LexState.TAG;
                }
            } else if (state == LexState.TAG) {
                if (ch == '>') {
                    if (i == marker + 1) {
                        state = LexState.NORMAL;
                        hasUnmatchedQuoteInTag = false;
                    } else {
                        if (currentTokenEnd != marker) {
                            appendUnescapedText(source, currentTokenEnd, marker, hasBackslash, literal);
                        }

                        currentTokenEnd = i + 1;

                        boolean closing = marker + 1 < i && source.charAt(marker + 1) == '/';
                        boolean selfClosing = !closing && marker + 2 <= i && source.charAt(i - 1) == '/';
                        int bodyStart = closing ? marker + 2 : marker + 1;
                        int bodyEnd = selfClosing ? i - 1 : i;

                        TemplateOp op = parseTagOp(source, marker, currentTokenEnd, bodyStart, bodyEnd, closing, selfClosing, hoverDepth, nextSiteIndex);
                        if (op == null) {
                            appendUnescapedText(source, marker, currentTokenEnd, hasBackslash, literal);
                        } else {
                            if (!literal.isEmpty()) {
                                ops.add(new LiteralOp(literal.toString()));
                                literal.setLength(0);
                            }

                            ops.add(op);
                        }

                        state = LexState.NORMAL;
                        hasUnmatchedQuoteInTag = false;
                    }
                } else if (ch == '<') {
                    int outerEnd = !hasUnmatchedQuoteInTag
                            ? tryScanOuterTagWithNested(source, marker, i, length)
                            : -1;
                    if (outerEnd > i) {
                        if (currentTokenEnd != marker) {
                            appendUnescapedText(source, currentTokenEnd, marker, hasBackslash, literal);
                        }

                        currentTokenEnd = outerEnd + 1;

                        boolean selfClosing = marker + 2 <= outerEnd && source.charAt(outerEnd - 1) == '/';
                        int bodyStart = marker + 1;
                        int bodyEnd = selfClosing ? outerEnd - 1 : outerEnd;

                        TemplateOp op = parseTagOp(source, marker, currentTokenEnd, bodyStart, bodyEnd, false, selfClosing, hoverDepth, nextSiteIndex);
                        if (op == null) {
                            appendUnescapedText(source, marker, currentTokenEnd, hasBackslash, literal);
                        } else {
                            if (!literal.isEmpty()) {
                                ops.add(new LiteralOp(literal.toString()));
                                literal.setLength(0);
                            }

                            ops.add(op);
                        }

                        i = outerEnd;
                        state = LexState.NORMAL;
                        hasUnmatchedQuoteInTag = false;
                    } else {
                        marker = i;
                        hasUnmatchedQuoteInTag = false;
                    }
                } else if (ch == '\'' || ch == '"') {
                    if (source.indexOf(ch, i + 1) != -1) {
                        currentQuote = ch;
                        state = LexState.QUOTED;
                    } else {
                        hasUnmatchedQuoteInTag = true;
                    }
                }
            } else if (ch == currentQuote) {
                state = LexState.TAG;
            }

            // Rewind an unclosed tag or quote at EOF so it is treated as plain text
            if (i == length - 1 && state != LexState.NORMAL) {
                i = marker;
                state = LexState.NORMAL;
                escaped = false;
                hasUnmatchedQuoteInTag = false;
            }
        }

        if (currentTokenEnd < length) {
            appendUnescapedText(source, currentTokenEnd, length, hasBackslash, literal);
        }

        if (ops.isEmpty()) {
            String text = literal.toString();
            Component component = text.isEmpty() ? Component.empty() : Component.text(text);
            return new CompiledTemplate(source, component, List.of(), Set.of());
        }

        if (!literal.isEmpty()) {
            ops.add(new LiteralOp(literal.toString()));
        }

        return new CompiledTemplate(source, null, List.copyOf(ops), null);
    }

    private @Nullable TemplateOp parseTagOp(@NonNull String source,
                                            int tokenStart,
                                            int tokenEnd,
                                            int bodyStart,
                                            int bodyEnd,
                                            boolean closing,
                                            boolean selfClosing,
                                            int hoverDepth,
                                            int[] nextSiteIndex) {
        if (bodyStart >= bodyEnd) return null;

        String raw = source.substring(tokenStart, tokenEnd);
        int[] unquotedDynamicMaskOut = new int[1];
        List<String> parts = splitParts(source, bodyStart, bodyEnd, unquotedDynamicMaskOut);
        if (parts.isEmpty()) return null;

        String name = parts.getFirst().toLowerCase(Locale.ROOT);
        if (!closing && !isValidTagName(name)) {
            return null;
        }

        List<String> arguments = parts.size() == 1 ? List.of() : List.copyOf(parts.subList(1, parts.size()));
        StandardTag standardTag = StandardTagIndex.tagForName(name);

        if (closing) {
            return new CloseTagOp(raw, name, arguments, standardTag);
        }

        int siteIndex = nextSiteIndex[0]++;
        boolean hasDynamicArgs = false;
        for (String arg : arguments) {
            if (arg.indexOf('<') >= 0) {
                hasDynamicArgs = true;
                break;
            }
        }

        int unquotedDynamicArgMask = unquotedDynamicMaskOut[0];
        CompiledTag compiled = standardTag != null
                ? compileStandardTag(standardTag, name, arguments, hasDynamicArgs, unquotedDynamicArgMask, hoverDepth, nextSiteIndex)
                : null;

        return new OpenTagOp(raw, name, arguments, selfClosing, hasDynamicArgs, unquotedDynamicArgMask, standardTag, compiled, siteIndex);
    }

    private @Nullable CompiledTag compileStandardTag(@NonNull StandardTag standardTag,
                                                     @NonNull String name,
                                                     @NonNull List<String> arguments,
                                                     boolean hasDynamicArgs,
                                                     int unquotedDynamicArgMask,
                                                     int hoverDepth,
                                                     int[] nextSiteIndex) {
        if (standardTag == StandardTag.HOVER) {
            if (unquotedDynamicArgMask != 0) return null;
            if (arguments.size() >= 2 && arguments.get(0).equalsIgnoreCase("show_text") && hoverDepth < maxHoverCompileDepth) {
                CompiledTemplate inner = compile(arguments.get(1), hoverDepth + 1, nextSiteIndex);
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
            case COLOR -> toStyleTag(compileColor(name, arguments));
            case DECORATION -> toStyleTag(compileDecoration(name, arguments));
            case RESET -> ResetTag.INSTANCE;
            case NEWLINE -> NewlineTag.INSTANCE;
            case GRADIENT -> orInvalid(compileGradient(arguments));
            case RAINBOW -> orInvalid(compileRainbow(arguments));
            case PRIDE -> orInvalid(compilePride(arguments));
            case TRANSITION -> toStyleTag(compileTransition(arguments));
            case INSERT -> arguments.isEmpty() ? InvalidTag.INSTANCE : new StyleTag(Style.style(b -> b.insertion(arguments.getFirst())));
            case FONT -> toStyleTag(compileFont(arguments));
            case SHADOW -> toStyleTag(compileShadow(name, arguments));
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

    private @Nullable TextColor compileColor(@NonNull String name, @NonNull List<String> arguments) {
        if (name.equals("color") || name.equals("colour") || name.equals("c")) {
            if (arguments.isEmpty()) return null;
            return parseColor(arguments.getFirst().toLowerCase(Locale.ROOT));
        }

        return parseColor(name);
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

    private @Nullable GradientTag compileGradient(@NonNull List<String> arguments) {
        if (arguments.isEmpty()) {
            return new GradientTag(PrideColors.DEFAULT_GRADIENT, 0.0);
        }

        List<TextColor> colors = new ArrayList<>(arguments.size());
        double phase = 0.0;

        for (int i = 0; i < arguments.size(); i++) {
            TextColor color = parseColor(arguments.get(i));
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
        return normalizeGradient(stops, phase);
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
        return colors == null ? null : normalizeGradient(colors, phase);
    }

    private @Nullable TextColor compileTransition(@NonNull List<String> arguments) {
        if (arguments.isEmpty()) {
            return transitionColor(PrideColors.DEFAULT_GRADIENT, 0.0f);
        }

        List<TextColor> colors = new ArrayList<>(arguments.size());
        float phase = 0.0f;

        for (int i = 0; i < arguments.size(); i++) {
            TextColor color = parseColor(arguments.get(i));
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

        return transitionColor(colors.toArray(new TextColor[0]), phase);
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
        ClickEvent<?> event = buildClickEvent(action, arguments.get(1), nbt, null);
        return event == null ? null : new ClickTag(action, Style.style(event), false);
    }

    @SuppressWarnings("PatternValidation")
    static @Nullable ClickEvent<?> buildClickEvent(@NonNull String action,
                                                   @NonNull String value,
                                                   @Nullable String nbt,
                                                   @Nullable Function<String, ClickEvent<?>> runCommandHandler) {
        try {
            return switch (action) {
                case "open_url" -> ClickEvent.openUrl(value);
                case "open_file" -> ClickEvent.openFile(value);
                case "run_command" -> runCommandHandler != null ? runCommandHandler.apply(value) : ClickEvent.runCommand(value);
                case "suggest_command" -> ClickEvent.suggestCommand(value);
                case "change_page" -> ClickEvent.changePage(Integer.parseInt(value));
                case "copy_to_clipboard" -> ClickEvent.copyToClipboard(value);
                case "custom" -> ClickEvent.custom(Key.key(value), nbt == null ? null : BinaryTagHolder.binaryTagHolder(nbt));
                default -> null;
            };
        } catch (IllegalArgumentException | InvalidKeyException ignored) {
            return null;
        }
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

    private @Nullable Style compileShadow(@NonNull String name, @NonNull List<String> arguments) {
        if (name.equals("!shadow")) return arguments.isEmpty() ? SHADOW_NONE : null;
        if (arguments.isEmpty()) return null;

        String colorStr = arguments.getFirst().toLowerCase(Locale.ROOT);
        if (colorStr.length() == 9 && colorStr.startsWith("#")) {
            ShadowColor color = ShadowColor.fromHexString(colorStr);
            return color == null ? null : Style.style(color);
        }

        TextColor textColor = parseColor(colorStr);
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

    private static @NonNull GradientTag normalizeGradient(TextColor @NonNull [] colors, double phase) {
        if (phase < 0.0) {
            return new GradientTag(reverse(colors), 1.0 + phase);
        }

        return new GradientTag(colors, phase);
    }

    private static @NonNull TextColor transitionColor(TextColor @NonNull [] colors, float phase) {
        boolean reversed = phase < 0f;
        TextColor[] values = reversed ? reverse(colors) : colors;
        float adjustedPhase = reversed ? phase + 1f : phase;

        float step = 1f / (values.length - 1);
        for (int i = 1; i < values.length; i++) {
            float point = i * step;
            if (point >= adjustedPhase) {
                float factor = 1f + (adjustedPhase - point) * (values.length - 1);
                return reversed
                        ? TextColor.lerp(1f - factor, values[i], values[i - 1])
                        : TextColor.lerp(factor, values[i - 1], values[i]);
            }
        }

        return values[0];
    }

    private static TextColor @NonNull [] reverse(TextColor @NonNull [] colors) {
        TextColor[] reversed = new TextColor[colors.length];
        for (int i = 0; i < colors.length; i++) {
            reversed[i] = colors[colors.length - 1 - i];
        }

        return reversed;
    }

    @Nullable TextColor parseColor(@NonNull String value) {
        if (value.isEmpty()) return null;

        ConcurrentHashMap<String, TextColor> cache = this.colorCache;
        if (cache != null) {
            TextColor cached = cache.get(value);
            if (cached != null) return cached;
        }

        TextColor color;
        if (value.startsWith("#")) {
            color = TextColor.fromHexString(value);
        } else {
            color = NamedTextColor.NAMES.value(value);
            if (color == null && value.equals("dark_grey")) color = NamedTextColor.DARK_GRAY;
            if (color == null && value.equals("grey")) color = NamedTextColor.GRAY;
        }

        if (color != null && cache != null) {
            if (cache.size() >= maxColorCacheSize) {
                cache.clear();
            }

            cache.put(value, color);
        }

        return color;
    }

    private static void appendUnescapedText(@NonNull String source, int start, int end, boolean hasBackslash, @NonNull StringBuilder out) {
        if (!hasBackslash) {
            out.append(source, start, end);
            return;
        }

        int last = start;
        int i = source.indexOf('\\', start);
        while (i >= 0 && i + 1 < end) {
            char next = source.charAt(i + 1);
            if (next == '<' || next == '\\') {
                out.append(source, last, i).append(next);
                i += 2;
                last = i;
            } else {
                i++;
            }

            i = source.indexOf('\\', i);
        }

        if (last < end) {
            out.append(source, last, end);
        }
    }

    private static @NonNull List<String> splitParts(@NonNull String source, int start, int end, int[] unquotedDynamicMaskOut) {
        List<String> parts = new ArrayList<>();

        boolean inString = false;
        boolean escaped = false;
        char currentQuote = 0;
        int marker = start;
        int lastTokenEnd = -1;

        for (int i = start; i < end; i++) {
            char ch = source.charAt(i);

            if (escaped) {
                escaped = false;
                continue;
            }

            if (ch == '\\' && i + 1 < source.length()) {
                char next = source.charAt(i + 1);
                boolean isEscape = inString ? (next == currentQuote || next == '\\') : (next == '<' || next == '\\');
                if (isEscape) {
                    escaped = true;
                    continue;
                }
            }

            if (!inString) {
                if (ch == ':') {
                    // Keep URL schemes such as https:// intact
                    if (i + 2 < source.length() && source.charAt(i + 1) == '/' && source.charAt(i + 2) == '/') {
                        continue;
                    }

                    addPart(parts, source, marker, i, unquotedDynamicMaskOut);
                    lastTokenEnd = i;
                    marker = i + 1;
                } else if (ch == '<') {
                    int nestedEnd = findNestedSimpleTagEnd(source, i, end);
                    if (nestedEnd > i) {
                        i = nestedEnd;
                    }
                } else if (ch == '\'' || ch == '"') {
                    inString = true;
                    currentQuote = ch;
                }
            } else if (ch == currentQuote) {
                inString = false;
            }
        }

        if (parts.isEmpty()) {
            addPart(parts, source, start, end, unquotedDynamicMaskOut);
        } else if (lastTokenEnd != end) {
            addPart(parts, source, lastTokenEnd + 1, end, unquotedDynamicMaskOut);
        }

        return parts;
    }

    private static void addPart(@NonNull List<String> parts,
                                @NonNull String source,
                                int partStart,
                                int partEnd,
                                int[] unquotedDynamicMaskOut) {
        int partIdx = parts.size();
        String value = partStart == partEnd ? "" : unquoteAndEscape(source, partStart, partEnd);
        parts.add(value);
        if (partIdx >= 1 && partIdx <= 31 && partStart < partEnd) {
            char first = source.charAt(partStart);
            boolean fullyQuoted = (first == '\'' || first == '"')
                    && partEnd - partStart >= 2
                    && source.charAt(partEnd - 1) == first;
            if (!fullyQuoted && value.indexOf('<') >= 0) {
                unquotedDynamicMaskOut[0] |= (1 << (partIdx - 1));
            }
        }
    }

    /**
     * Checks whether {@code <} at {@code nestedStart} inside an open tag starting at {@code marker}
     * belongs to an unquoted nested PreProcess argument (such as {@code <sprite:<atlas>:<sprite>>},
     * {@code <lang:<name>>}, or {@code <click:copy_to_clipboard:<seed>>}).
     *
     * <p>Returns the index of the outer closing {@code >} if valid, or {@code -1} to preserve
     * standard lexer rewind behavior (e.g. {@code <<display_name>>}, {@code <fake:a <red>hi</red>}).</p>
     */
    private static int tryScanOuterTagWithNested(@NonNull String source, int marker, int nestedStart, int length) {
        if (marker + 1 >= nestedStart || source.charAt(marker + 1) == '/') return -1;

        int colonPos = source.indexOf(':', marker + 1);
        if (colonPos <= marker + 1 || colonPos >= nestedStart) return -1;
        if (!isValidTagNameRange(source, marker + 1, colonPos)) return -1;

        int argIndex = 0;
        for (int k = colonPos; k < nestedStart; k++) {
            if (source.charAt(k) == ':') {
                argIndex++;
                if (argIndex > 30) return -1;
            }
        }

        char inQuote = 0;
        for (int pos = nestedStart; pos < length; pos++) {
            char c = source.charAt(pos);
            if (inQuote != 0) {
                if (c == '\\' && pos + 1 < length) {
                    char next = source.charAt(pos + 1);
                    if (next == inQuote || next == '\\') {
                        pos++;
                        continue;
                    }
                }
                if (c == inQuote) {
                    inQuote = 0;
                }
                continue;
            }

            if (c == '\\' && pos + 1 < length && source.charAt(pos + 1) == '<') {
                return -1;
            }
            if (c == '\'' || c == '"') {
                if (source.indexOf(c, pos + 1) == -1) return -1;
                inQuote = c;
                continue;
            }
            if (c == '<') {
                int innerEnd = findNestedSimpleTagEnd(source, pos, length);
                if (innerEnd < 0) return -1;
                pos = innerEnd;
                continue;
            }
            if (c == ':') {
                if (!(pos + 2 < length && source.charAt(pos + 1) == '/' && source.charAt(pos + 2) == '/')) {
                    argIndex++;
                    if (argIndex > 30) return -1;
                }
                continue;
            }
            if (c == '>') {
                return pos;
            }
        }

        return -1;
    }

    private static int findNestedSimpleTagEnd(@NonNull String source, int start, int limit) {
        if (start + 2 >= limit || source.charAt(start + 1) == '/') return -1;

        char quote = 0;
        int nameEnd = -1;
        for (int i = start + 1; i < limit; i++) {
            char c = source.charAt(i);
            if (quote != 0) {
                if (c == '\\' && i + 1 < limit) {
                    char next = source.charAt(i + 1);
                    if (next == quote || next == '\\') {
                        i++;
                        continue;
                    }
                }
                if (c == quote) {
                    quote = 0;
                }
                continue;
            }

            if (c == '\\' && i + 1 < limit && source.charAt(i + 1) == '<') {
                return -1;
            }
            if (c == '<') {
                return -1;
            }
            if (c == '\'' || c == '"') {
                if (source.indexOf(c, i + 1) == -1) return -1;
                quote = c;
                continue;
            }
            if (c == ':' && nameEnd < 0) {
                nameEnd = i;
                continue;
            }
            if (c == '>') {
                int endOfName = nameEnd >= 0 ? nameEnd : (i > start + 1 && source.charAt(i - 1) == '/' ? i - 1 : i);
                return isValidTagNameRange(source, start + 1, endOfName) ? i : -1;
            }
        }

        return -1;
    }

    private static boolean isValidTagNameRange(@NonNull String source, int start, int end) {
        if (start >= end) return false;

        char first = source.charAt(start);
        int idx = (first == '!' || first == '?' || first == '#') ? start + 1 : start;
        if (idx >= end) return false;

        for (int i = idx; i < end; i++) {
            char c = source.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '-')) {
                return false;
            }
        }

        return true;
    }

    private static @NonNull String unquoteAndEscape(@NonNull String text, int start, int end) {
        if (start >= end) return "";

        char first = text.charAt(start);
        if (first != '\'' && first != '"') {
            return text.substring(start, end);
        }

        int contentStart = start + 1;
        int contentEnd = end;
        char last = text.charAt(end - 1);
        if (last == '\'' || last == '"') {
            contentEnd--;
        }

        if (contentStart > contentEnd) {
            return text.substring(start, end);
        }

        int backslash = text.indexOf('\\', contentStart);
        if (backslash < 0 || backslash >= contentEnd) {
            return text.substring(contentStart, contentEnd);
        }

        StringBuilder out = new StringBuilder(contentEnd - contentStart);
        int lastCopy = contentStart;
        for (int i = contentStart; i < contentEnd; i++) {
            if (text.charAt(i) == '\\' && i + 1 < contentEnd) {
                char next = text.charAt(i + 1);
                if (next == first || next == '\\') {
                    out.append(text, lastCopy, i).append(next);
                    i++;
                    lastCopy = i + 1;
                }
            }
        }

        if (lastCopy < contentEnd) {
            out.append(text, lastCopy, contentEnd);
        }

        return out.toString();
    }

    private static boolean isValidTagName(@NonNull String name) {
        if (name.isEmpty()) return false;

        char first = name.charAt(0);
        int start = (first == '!' || first == '?' || first == '#') ? 1 : 0;

        for (int i = start; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-')) {
                return false;
            }
        }

        return true;
    }

}
