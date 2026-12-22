package net.flectone.minimessage.internal.template;

import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.key.InvalidKeyException;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.event.ClickEvent;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/**
 * Pure MiniMessage syntax, prefix scanning, and tag-matching helpers shared across parsing,
 * Tier 0 rendering, JIT IR lowering, JIT runtime, and telemetry.
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public final class TemplateSyntaxSupport {

    private TemplateSyntaxSupport() {
    }

    /**
     * Returns {@code true} if {@code source} contains any known modifying tag prefix followed by
     * a tag delimiter ({@code >}, {@code :}, or {@code /}).
     */
    public static boolean containsAnyModifyingTag(@NonNull String source, @NonNull Set<String> prefixes) {
        for (String prefix : prefixes) {
            int idx = source.indexOf(prefix);
            while (idx >= 0) {
                int after = idx + prefix.length();
                if (after < source.length()) {
                    char next = source.charAt(after);
                    if (next == '>' || next == ':' || next == '/') {
                        return true;
                    }
                }

                idx = source.indexOf(prefix, idx + 1);
            }
        }

        return false;
    }

    /**
     * Returns {@code true} if {@code text} contains an unclosed {@code <} (not immediately
     * followed by a space) after the last {@code >}.
     */
    public static boolean hasUnclosedTagStart(@NonNull CharSequence text) {
        int len = text.length();
        for (int i = len - 1; i >= 0; i--) {
            char c = text.charAt(i);
            if (c == '>') return false;
            if (c == '<') return i + 1 == len || text.charAt(i + 1) != ' ';
        }

        return false;
    }

    /**
     * Returns {@code true} when a closing tag's argument prefix matches an opening tag's arguments.
     */
    public static boolean closes(@NonNull List<String> closeArgs, @NonNull List<String> openArgs) {
        if (closeArgs.size() > openArgs.size()) return false;

        for (int i = 0; i < closeArgs.size(); i++) {
            if (!closeArgs.get(i).equals(openArgs.get(i))) return false;
        }

        return true;
    }

    /**
     * Returns {@code true} if an expanded unquoted {@code PreProcess} value contains no syntax
     * characters that could alter surrounding tag tokenization.
     */
    public static boolean isSafeUnquotedPreProcessValue(@NonNull String val, boolean isAtEndOfTag) {
        int len = val.length();
        for (int i = 0; i < len; i++) {
            char c = val.charAt(i);
            if (c == '<' || c == '>' || c == ':' || c == '\'' || c == '"' || c == '\\') {
                return false;
            }
        }

        return !isAtEndOfTag || len == 0 || val.charAt(len - 1) != '/';
    }

    /**
     * Finds the closing {@code >} of a simple non-nested tag starting at {@code start},
     * honoring quotes and escapes, or returns {@code -1} if invalid/unclosed.
     */
    public static int findSimpleTagEnd(@NonNull String source, int start, int len) {
        char quote = 0;
        boolean escaped = false;

        for (int i = start + 1; i < len; i++) {
            char ch = source.charAt(i);

            if (escaped) {
                escaped = false;
                continue;
            }

            if (ch == '\\' && i + 1 < len) {
                char next = source.charAt(i + 1);
                if (quote != 0 ? (next == quote || next == '\\') : next == '<') {
                    if (quote == 0) return -1;
                    escaped = true;
                    continue;
                }
            }

            if (quote != 0) {
                if (ch == quote) quote = 0;
                continue;
            }

            if ((ch == '\'' || ch == '"') && source.indexOf(ch, i + 1) != -1) {
                quote = ch;
                continue;
            }

            if (ch == '>') return i;
            if (ch == '<') return -1;
        }

        return -1;
    }

    /**
     * Extracts simple non-standard embedded tag names from {@code <click>} value/NBT arguments
     * so speculative JIT guards can verify none of them resolve to {@code PreProcess}.
     * Returns {@code null} if any embedded syntax is too complex for a simple tag-name guard.
     */
    public static String @Nullable [] extractSimpleTagNames(@NonNull List<String> args) {
        Set<String> names = new LinkedHashSet<>(2);

        for (int a = 1; a < args.size() && a <= 2; a++) {
            String arg = args.get(a);
            if (arg.indexOf('\\') >= 0) return null;
            int len = arg.length();
            for (int i = 0; i < len; i++) {
                if (arg.charAt(i) != '<') continue;
                int end = arg.indexOf('>', i + 1);
                if (end <= i + 1) return null;

                if (arg.charAt(i + 1) == '/') {
                    i = end;
                    continue;
                }

                String inside = arg.substring(i + 1, end);
                if (inside.indexOf('<') >= 0 || inside.indexOf(':') >= 0 || inside.indexOf('\'') >= 0 || inside.indexOf('"') >= 0) {
                    return null;
                }

                if (inside.endsWith("/")) {
                    inside = inside.substring(0, inside.length() - 1);
                }

                String lower = inside.toLowerCase(Locale.ROOT);
                if (StandardTagIndex.tagForName(lower) != null) {
                    return null;
                }

                names.add(lower);
                i = end;
            }
        }

        return names.toArray(new String[0]);
    }

    @SuppressWarnings("PatternValidation")
    public static @Nullable ClickEvent<?> buildClickEvent(@NonNull String action,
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

}
