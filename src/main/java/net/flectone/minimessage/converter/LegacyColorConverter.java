package net.flectone.minimessage.converter;

import lombok.Builder;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Single-pass, allocation-light converter from Minecraft legacy and plugin hex color formats
 * ({@code &a}, {@code §c}, {@code &#RRGGBB}, {@code &x&R&R&G&G&B&B}, {@code <##RRGGBB>},
 * standalone {@code #RRGGBB}, CMI {@code {#RRGGBB}}, {@code &k-&o}, {@code &r}, {@code \&}, {@code &&})
 * into MiniMessage markup.
 */
@Builder
public final class LegacyColorConverter {

    /** Default converter with all legacy, hex, CMI, and {@code fastReset} options enabled. */
    public static final LegacyColorConverter DEFAULT = builder().build();

    @Builder.Default private final boolean colors = true;
    @Builder.Default private final boolean decorations = true;
    @Builder.Default private final boolean reset = true;
    @Builder.Default private final boolean hexAmpersand = true;
    @Builder.Default private final boolean hexBungee = true;
    @Builder.Default private final boolean hexStandalone = true;
    @Builder.Default private final boolean hexCmi = true;
    @Builder.Default private final boolean hexDoubleHash = true;
    @Builder.Default private final boolean doubleAmpersand = true;
    @Builder.Default private final boolean fastReset = true;

    /**
     * Converts legacy and hex color codes using {@link #DEFAULT}.
     *
     * @param text the input text
     * @return the converted MiniMessage string, or the original {@code text} reference if unchanged
     */
    public static @NonNull String toMiniMessage(@NonNull String text) {
        return DEFAULT.convert(text);
    }

    /**
     * Quickly checks whether the string appears to contain any legacy or hex color markers.
     *
     * @param text the input text
     * @return {@code true} if at least one legacy or hex code pattern is present
     */
    public static boolean containsLegacyCodes(@NonNull String text) {
        int length = text.length();
        for (int i = 0; i + 1 < length; i++) {
            char ch = text.charAt(i);
            if (ch == '&' || ch == '§') {
                char next = text.charAt(i + 1);
                if (colorTag(next) != null || decorationTag(next) != null || next == 'r' || next == 'R'
                        || next == '&' || next == '#' || next == 'x' || next == 'X') {
                    return true;
                }
            } else if (ch == '#' && i + 6 < length && isHex6(text, i + 1)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Converts legacy and hex color codes in {@code text} into MiniMessage markup according to this converter's options.
     *
     * <p>Returns the original {@code text} instance without allocating a {@link StringBuilder} when no changes are needed.</p>
     *
     * @param text the input text
     * @return the converted MiniMessage string
     */
    public @NonNull String convert(@NonNull String text) {
        if (text.isEmpty()) return text;
        int firstAmp = text.indexOf('&');
        int firstSec = text.indexOf('§');
        int firstHash = text.indexOf('#');
        if (firstAmp < 0 && firstSec < 0 && firstHash < 0) return text;

        char singleMarker = 0;
        int startIndex = 0;

        if (firstHash < 0 && text.indexOf('\\') < 0) {
            if (firstAmp >= 0 && firstSec < 0) {
                singleMarker = '&';
                startIndex = firstAmp;
            } else if (firstSec >= 0 && firstAmp < 0) {
                singleMarker = '§';
                startIndex = firstSec;
            }
        }

        StringBuilder out = null;
        int length = text.length();
        int lastCopy = 0;
        int openTags = 0;

        for (int i = startIndex; i < length; ) {
            if (singleMarker != 0) {
                int next = text.indexOf(singleMarker, i);
                if (next < 0) break;

                i = next;
            }

            char ch = text.charAt(i);

            // Escaped marker: \& or \§ -> &
            if (ch == '\\' && i + 1 < length) {
                char next = text.charAt(i + 1);
                if (next == '&' || next == '§') {
                    out = ensureBuilder(out, text, lastCopy, i);
                    out.append('&');
                    i += 2;
                    lastCopy = i;
                    continue;
                }

                i++;
                continue;
            }

            // Double-hash hex: <##RRGGBB> -> <#RRGGBB>
            if (hexDoubleHash && ch == '<' && i + 9 < length && text.charAt(i + 1) == '#' && text.charAt(i + 2) == '#' && text.charAt(i + 9) == '>' && isHex6(text, i + 3)) {
                out = ensureBuilder(out, text, lastCopy, i);
                out.append("<#").append(text, i + 3, i + 9).append('>');
                i += 10;
                lastCopy = i;
                continue;
            }

            // CMI hex: {#RRGGBB} -> <color:#RRGGBB>
            if (hexCmi && ch == '{' && i + 8 < length && text.charAt(i + 1) == '#' && text.charAt(i + 8) == '}' && isHex6(text, i + 2)) {
                out = ensureBuilder(out, text, lastCopy, i);
                out.append("<color:#").append(text, i + 2, i + 8).append('>');
                i += 9;
                lastCopy = i;
                continue;
            }

            // Standalone hex: #RRGGBB -> <color:#RRGGBB>
            if (hexStandalone && ch == '#' && isStandaloneHex(text, i)) {
                out = ensureBuilder(out, text, lastCopy, i);
                out.append("<color:").append(text, i, i + 7).append('>');
                i += 7;
                lastCopy = i;
                continue;
            }

            if (ch != '&' && ch != '§') {
                i++;
                continue;
            }

            // Legacy marker: & or §
            int nextIdx = i + 1;

            // Collapse doubled && into a single & marker if configured
            if (doubleAmpersand && ch == '&' && nextIdx < length && text.charAt(nextIdx) == '&') {
                nextIdx++;
            }

            if (nextIdx >= length) {
                if (ch == '§' || nextIdx > i + 1) {
                    out = ensureBuilder(out, text, lastCopy, i);
                    out.append('&');
                    i = nextIdx;
                    lastCopy = i;
                } else {
                    i++;
                }

                continue;
            }

            char code = text.charAt(nextIdx);

            // &#RRGGBB
            if (colors && hexAmpersand && code == '#' && nextIdx + 6 < length && isHex6(text, nextIdx + 1)) {
                out = ensureBuilder(out, text, lastCopy, i);
                if (fastReset && openTags > 1) out.append("<reset>");
                out.append("<#").append(text, nextIdx + 1, nextIdx + 7).append('>');
                openTags = 1;
                i = nextIdx + 7;
                lastCopy = i;
                continue;
            }

            // &x&R&R&G&G&B&B or §x§R§R§G§G§B§B
            if (colors && hexBungee && (code == 'x' || code == 'X') && isBungeeHex(text, nextIdx + 1)) {
                out = ensureBuilder(out, text, lastCopy, i);
                if (fastReset && openTags > 1) out.append("<reset>");
                out.append("<#");

                for (int d = 0; d < 6; d++) {
                    out.append(text.charAt(nextIdx + 2 + d * 2));
                }

                out.append('>');
                openTags = 1;
                i = nextIdx + 13;
                lastCopy = i;
                continue;
            }

            // &r / &R
            if (reset && (code == 'r' || code == 'R')) {
                out = ensureBuilder(out, text, lastCopy, i);
                out.append("<reset>");
                openTags = 0;
                i = nextIdx + 1;
                lastCopy = i;
                continue;
            }

            // &k, &l, &m, &n, &o
            String decTag = decorations ? decorationTag(code) : null;
            if (decTag != null) {
                out = ensureBuilder(out, text, lastCopy, i);
                out.append(decTag);
                openTags++;
                i = nextIdx + 1;
                lastCopy = i;
                continue;
            }

            // &0..&9, &a..&f
            String colorTag = colors ? colorTag(code) : null;
            if (colorTag != null) {
                out = ensureBuilder(out, text, lastCopy, i);
                if (fastReset && openTags > 1) out.append("<reset>");
                out.append(colorTag);
                openTags = 1;
                i = nextIdx + 1;
                lastCopy = i;
                continue;
            }

            // Unknown code after § or &&: normalize marker to a single '&'
            if (ch == '§' || nextIdx > i + 1) {
                out = ensureBuilder(out, text, lastCopy, i);
                out.append('&');
                i = nextIdx;
                lastCopy = i;
                continue;
            }

            i++;
        }

        if (out == null) return text;

        if (lastCopy < length) {
            out.append(text, lastCopy, length);
        }

        return out.toString();
    }

    private static @NonNull StringBuilder ensureBuilder(@Nullable StringBuilder out, @NonNull String text, int lastCopy, int end) {
        if (out == null) {
            out = new StringBuilder(text.length() + 32);
        }

        if (end > lastCopy) {
            out.append(text, lastCopy, end);
        }

        return out;
    }

    private static boolean isStandaloneHex(@NonNull String text, int index) {
        if (index + 6 >= text.length()) return false;

        char prev = index == 0 ? ' ' : text.charAt(index - 1);
        char next = index + 7 >= text.length() ? ' ' : text.charAt(index + 7);

        if (prev == '&' || prev == '§') return false; // &#123456
        if (prev == '<' && next == '>') return false; // <#123456>
        if (prev == '/' && next == '>') return false; // </#123456>
        if (prev == ':' && (next == '>' || next == ':' || isHexDigit(next))) return false; // <color:#123456>, <gradient:#123456:#654321>, <shadow:#12345678>

        return isHex6(text, index + 1);
    }

    private static boolean isBungeeHex(@NonNull String text, int start) {
        if (start + 12 > text.length()) return false;

        for (int d = 0; d < 6; d++) {
            char marker = text.charAt(start + d * 2);
            if (marker != '&' && marker != '§') return false;
            if (!isHexDigit(text.charAt(start + d * 2 + 1))) return false;
        }

        return true;
    }

    private static boolean isHex6(@NonNull String text, int start) {
        for (int i = start; i < start + 6; i++) {
            if (!isHexDigit(text.charAt(i))) return false;
        }

        return true;
    }

    private static boolean isHexDigit(char ch) {
        return (ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f') || (ch >= 'A' && ch <= 'F');
    }

    private static @Nullable String colorTag(char code) {
        return switch (code) {
            case '0' -> "<black>";
            case '1' -> "<dark_blue>";
            case '2' -> "<dark_green>";
            case '3' -> "<dark_aqua>";
            case '4' -> "<dark_red>";
            case '5' -> "<dark_purple>";
            case '6' -> "<gold>";
            case '7' -> "<gray>";
            case '8' -> "<dark_gray>";
            case '9' -> "<blue>";
            case 'a', 'A' -> "<green>";
            case 'b', 'B' -> "<aqua>";
            case 'c', 'C' -> "<red>";
            case 'd', 'D' -> "<light_purple>";
            case 'e', 'E' -> "<yellow>";
            case 'f', 'F' -> "<white>";
            default -> null;
        };
    }

    private static @Nullable String decorationTag(char code) {
        return switch (code) {
            case 'k', 'K' -> "<obf>";
            case 'l', 'L' -> "<b>";
            case 'm', 'M' -> "<st>";
            case 'n', 'N' -> "<u>";
            case 'o', 'O' -> "<i>";
            default -> null;
        };
    }

}
