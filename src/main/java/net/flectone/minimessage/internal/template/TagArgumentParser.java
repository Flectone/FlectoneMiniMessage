package net.flectone.minimessage.internal.template;

import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure MiniMessage tag-body argument splitting, unquoting, unescaping, nested-tag scanning,
 * and tag identifier validation.
 */
final class TagArgumentParser {

    record SplitResult(@NonNull List<String> parts, int unquotedDynamicArgMask) {
    }

    private TagArgumentParser() {
    }

    static void appendUnescapedText(@NonNull String source,
                                    int start,
                                    int end,
                                    boolean hasBackslash,
                                    @NonNull StringBuilder out) {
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

    static @NonNull SplitResult splitParts(@NonNull String source, int start, int end) {
        List<String> parts = new ArrayList<>();
        int unquotedDynamicMask = 0;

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
                    unquotedDynamicMask |= addPart(parts, source, marker, i);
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
            unquotedDynamicMask |= addPart(parts, source, start, end);
        } else if (lastTokenEnd != end) {
            unquotedDynamicMask |= addPart(parts, source, lastTokenEnd + 1, end);
        }

        return new SplitResult(parts, unquotedDynamicMask);
    }

    private static int addPart(@NonNull List<String> parts,
                               @NonNull String source,
                               int partStart,
                               int partEnd) {
        int partIdx = parts.size();
        String value = partStart == partEnd ? "" : unquoteAndEscape(source, partStart, partEnd);
        parts.add(value);
        if (partIdx >= 1 && partIdx <= 31 && partStart < partEnd) {
            char first = source.charAt(partStart);
            boolean fullyQuoted = (first == '\'' || first == '"')
                    && partEnd - partStart >= 2
                    && source.charAt(partEnd - 1) == first;
            if (!fullyQuoted && value.indexOf('<') >= 0) {
                return 1 << (partIdx - 1);
            }
        }
        return 0;
    }

    /**
     * Checks whether {@code <} at {@code nestedStart} inside an open tag starting at {@code marker}
     * belongs to an unquoted nested PreProcess argument (such as {@code <sprite:<atlas>:<sprite>>},
     * {@code <lang:<name>>}, or {@code <click:copy_to_clipboard:<seed>>}).
     */
    static int tryScanOuterTagWithNested(@NonNull String source, int marker, int nestedStart, int length) {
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

    static int findNestedSimpleTagEnd(@NonNull String source, int start, int limit) {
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

    static boolean isValidTagNameRange(@NonNull String source, int start, int end) {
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

    static @NonNull String unquoteAndEscape(@NonNull String text, int start, int end) {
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

    static boolean isValidTagName(@NonNull String name) {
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
