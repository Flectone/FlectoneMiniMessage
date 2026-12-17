package net.flectone.minimessage.tag;

import org.jspecify.annotations.NonNull;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Collects the tag names a MiniMessage string uses, so callers can skip building resolvers
 * for tags the message never mentions.
 */
public final class TagPresence {

    private TagPresence() {
    }

    /**
     * Collects all lowercase tag names appearing in the given MiniMessage string.
     *
     * @param message the raw MiniMessage string
     * @return set of lowercase tag names, or an empty set if no tags are present
     */
    public static @NonNull Set<String> scan(@NonNull String message) {
        int length = message.length();
        Set<String> names = null;

        for (int index = 0; index < length; index++) {
            if (message.charAt(index) != '<') continue;

            int nameStart = index + 1;
            while (nameStart < length) {
                char character = message.charAt(nameStart);
                if (character != '/' && character != '!') break;
                nameStart++;
            }

            int nameEnd = nameStart;
            while (nameEnd < length) {
                char character = message.charAt(nameEnd);
                if (character == ':' || character == '/' || character == '>'
                        || character == '\'' || character == '"' || Character.isWhitespace(character)) break;
                nameEnd++;
            }

            if (nameStart == nameEnd) continue;

            if (names == null) {
                names = new HashSet<>(4);
            }

            names.add(message.substring(nameStart, nameEnd).toLowerCase(Locale.ROOT));
        }

        return names == null ? Set.of() : names;
    }

    /**
     * Checks whether the given MiniMessage string contains a tag with the specified lowercase name.
     *
     * @param message the raw MiniMessage string
     * @param name the lowercase tag name to look for
     * @return {@code true} if the tag appears in {@code message}
     */
    public static boolean contains(@NonNull String message, @NonNull String name) {
        return scan(message).contains(name);
    }

}
