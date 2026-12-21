package net.flectone.minimessage.internal.template;

import lombok.Getter;
import lombok.experimental.Accessors;
import net.flectone.minimessage.tag.StandardTag;
import net.kyori.adventure.text.minimessage.tag.Tag;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Locale;

/**
 * Immutable instruction node inside a {@link TemplateAst}.
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public sealed interface TemplateOp permits TemplateOp.LiteralOp, TemplateOp.OpenTagOp, TemplateOp.CloseTagOp {

    record LiteralOp(@NonNull String text) implements TemplateOp {
    }

    record CloseTagOp(@NonNull String raw,
                      @NonNull String name,
                      @NonNull List<String> arguments,
                      @Nullable StandardTag standardTag) implements TemplateOp {
    }

    @Accessors(fluent = true)
    @Getter
    final class OpenTagOp implements TemplateOp {

        private static final String[] EMPTY_STRINGS = new String[0];

        private final @NonNull String raw;
        private final @NonNull String name;
        private final @NonNull List<String> arguments;
        private final boolean selfClosing;
        private final boolean hasDynamicArgs;
        private final int unquotedDynamicArgMask;
        private final @Nullable StandardTag standardTag;
        private final @Nullable CompiledTag compiled;
        private final int siteIndex;
        private final @NonNull List<Tag.Argument> staticArgs;
        private final @Nullable String @NonNull [] singleDynamicArgTagNames;

        public OpenTagOp(@NonNull String raw,
                         @NonNull String name,
                         @NonNull List<String> arguments,
                         boolean selfClosing,
                         boolean hasDynamicArgs,
                         int unquotedDynamicArgMask,
                         @Nullable StandardTag standardTag,
                         @Nullable CompiledTag compiled,
                         int siteIndex) {
            this.raw = raw;
            this.name = name;
            this.arguments = arguments;
            this.selfClosing = selfClosing;
            this.hasDynamicArgs = hasDynamicArgs;
            this.unquotedDynamicArgMask = unquotedDynamicArgMask;
            this.standardTag = standardTag;
            this.compiled = compiled;
            this.siteIndex = siteIndex;
            this.staticArgs = arguments.isEmpty()
                    ? List.of()
                    : arguments.stream().map(ArgumentQueues::createArgument).toList();
            if (hasDynamicArgs && !arguments.isEmpty()) {
                String[] names = new String[arguments.size()];
                for (int i = 0; i < arguments.size(); i++) {
                    names[i] = extractSingleSimpleTagName(arguments.get(i));
                }
                this.singleDynamicArgTagNames = names;
            } else {
                this.singleDynamicArgTagNames = EMPTY_STRINGS;
            }
        }

        public @Nullable String singleDynamicArgTagName(int argIndex) {
            return argIndex >= 0 && argIndex < singleDynamicArgTagNames.length
                    ? singleDynamicArgTagNames[argIndex]
                    : null;
        }

        private static @Nullable String extractSingleSimpleTagName(@NonNull String arg) {
            int len = arg.length();
            if (len < 3 || arg.charAt(0) != '<' || arg.charAt(len - 1) != '>') return null;
            char first = arg.charAt(1);
            if (first == '/') return null;
            for (int i = 1; i < len - 1; i++) {
                char c = arg.charAt(i);
                if (c == '<' || c == '>' || c == ':' || c == '\'' || c == '"' || c == '\\' || c == '/' || c <= ' ') {
                    return null;
                }
            }
            return arg.substring(1, len - 1).toLowerCase(Locale.ROOT);
        }

    }

}
