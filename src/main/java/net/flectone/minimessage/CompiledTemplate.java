package net.flectone.minimessage;

import lombok.Getter;
import lombok.experimental.Accessors;
import net.flectone.minimessage.tag.StandardTag;
import net.flectone.minimessage.tag.TagPresence;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.internal.parser.Token;
import net.kyori.adventure.text.minimessage.internal.parser.TokenParser;
import net.kyori.adventure.text.minimessage.internal.parser.TokenType;
import net.kyori.adventure.text.minimessage.internal.parser.node.TagPart;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Immutable, pre-parsed MiniMessage template that can be rendered repeatedly
 * against different {@link net.kyori.adventure.text.minimessage.tag.resolver.TagResolver}s
 * without re-tokenizing the input string.
 */
public final class CompiledTemplate {

    /** Shared empty compiled template representing {@code ""}. */
    public static final CompiledTemplate EMPTY = new CompiledTemplate("", Component.empty(), List.of(), Set.of());

    private static final TokenParser.TagProvider NOOP_PROVIDER = (name, args, token) -> null;

    static final ArgumentQueue EMPTY_QUEUE = new ArgumentQueue() {
        @Override
        public Tag.@NonNull Argument pop() {
            throw new IllegalStateException("Missing argument for this tag!");
        }

        @Override
        public Tag.@NonNull Argument popOr(@NonNull String errorMessage) {
            throw new IllegalStateException(errorMessage);
        }

        @Override
        public Tag.@NonNull Argument popOr(@NonNull Supplier<String> errorMessage) {
            throw new IllegalStateException(errorMessage.get());
        }

        @Override
        public Tag.@Nullable Argument peek() {
            return null;
        }

        @Override
        public boolean hasNext() {
            return false;
        }

        @Override
        public void reset() {
        }

        @Override
        public String toString() {
            return "[]";
        }
    };

    @Getter
    @Accessors(fluent = true)
    final @NonNull String source;
    final @Nullable Component plainComponent;
    final @NonNull List<TemplateOp> ops;
    private volatile @Nullable Set<String> presentTags;

    int hits;
    volatile @Nullable TemplateProfile profile;
    volatile @Nullable JitRunner jitRunner;

    CompiledTemplate(@NonNull String source,
                     @Nullable Component plainComponent,
                     @NonNull List<TemplateOp> ops,
                     @Nullable Set<String> presentTags) {
        this.source = source;
        this.plainComponent = plainComponent;
        this.ops = ops;
        this.presentTags = presentTags;
    }

    @NonNull TemplateProfile getOrCreateProfile() {
        TemplateProfile existing = this.profile;
        if (existing != null) return existing;
        synchronized (this) {
            if (this.profile == null) {
                this.profile = new TemplateProfile(this);
            }
            return this.profile;
        }
    }

    /**
     * Returns the lowercase names of all tags referenced by this template, computed lazily on first access.
     *
     * @return an unmodifiable set of tag names
     */
    public @NonNull Set<String> presentTags() {
        if (presentTags != null) return presentTags;

        if (ops.isEmpty()) {
            presentTags = Set.of();
            return presentTags;
        }

        Set<String> tags = new HashSet<>();
        for (TemplateOp op : ops) {
            if (op instanceof OpenTagOp open) {
                if (!open.name.isEmpty()) {
                    tags.add(open.name);
                    if (open.name.startsWith("!") && open.name.length() > 1) {
                        tags.add(open.name.substring(1));
                    }
                }

                if (open.hasDynamicArgs) {
                    if (open.compiled instanceof HoverTag hover) {
                        tags.addAll(hover.template().presentTags());
                    } else {
                        for (String arg : open.arguments) {
                            if (arg.indexOf('<') >= 0) {
                                tags.addAll(TagPresence.scan(arg));
                            }
                        }
                    }
                }
            } else if (op instanceof CloseTagOp close && !close.name.isEmpty()) {
                tags.add(close.name);
            }
        }

        presentTags = tags.isEmpty() ? Set.of() : Set.copyOf(tags);
        return presentTags;
    }

    /**
     * Returns {@code true} if this template contains no tags and renders directly to a cached plain component.
     *
     * @return {@code true} when the template has no tags
     */
    public boolean isPlain() {
        return plainComponent != null;
    }

    static Tag.@NonNull Argument createArgument(@NonNull String value) {
        if (!value.isEmpty() && (value.charAt(0) == '\'' || value.charAt(0) == '"')) {
            String escaped = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
            return new TagPart(escaped, new Token(0, escaped.length(), TokenType.TAG_VALUE), NOOP_PROVIDER);
        }

        return new TagPart(value, new Token(0, value.length(), TokenType.TAG_VALUE), NOOP_PROVIDER);
    }

    sealed interface TemplateOp permits LiteralOp, OpenTagOp, CloseTagOp {
    }

    record LiteralOp(@NonNull String text) implements TemplateOp {
    }

    record CloseTagOp(@NonNull String raw,
                      @NonNull String name,
                      @NonNull List<String> arguments,
                      @Nullable StandardTag standardTag) implements TemplateOp {
    }

    /**
     * Strongly-typed precompiled representation of a standard Adventure tag.
     */
    sealed interface CompiledTag permits InvalidTag, StyleTag, ResetTag, NewlineTag, GradientTag, RainbowTag, ClickTag, HoverTag {
    }

    record InvalidTag() implements CompiledTag {
        static final InvalidTag INSTANCE = new InvalidTag();
    }

    record StyleTag(@NonNull Style style) implements CompiledTag {
    }

    record ResetTag() implements CompiledTag {
        static final ResetTag INSTANCE = new ResetTag();
    }

    record NewlineTag() implements CompiledTag {
        static final NewlineTag INSTANCE = new NewlineTag();
    }

    record GradientTag(TextColor @NonNull [] normalizedColors, double normalizedPhase) implements CompiledTag {
    }

    record RainbowTag(boolean reversed, double dividedPhase) implements CompiledTag {
    }

    record ClickTag(@NonNull String action, @Nullable Style standardStyle, boolean dynamicValue) implements CompiledTag {
    }

    record HoverTag(@NonNull CompiledTemplate template, @Nullable Style staticStyle) implements CompiledTag {
    }

    static final class OpenTagOp implements TemplateOp {

        final @NonNull String raw;
        final @NonNull String name;
        final @NonNull List<String> arguments;
        final boolean selfClosing;
        final boolean hasDynamicArgs;
        final int unquotedDynamicArgMask;
        final @Nullable StandardTag standardTag;
        final @Nullable CompiledTag compiled;
        int siteIndex = -1;
        private volatile @Nullable List<Tag.Argument> staticArgs;
        private volatile @Nullable String @Nullable [] singleDynamicArgTagNames;

        OpenTagOp(@NonNull String raw,
                  @NonNull String name,
                  @NonNull List<String> arguments,
                  boolean selfClosing,
                  boolean hasDynamicArgs,
                  int unquotedDynamicArgMask,
                  @Nullable StandardTag standardTag,
                  @Nullable CompiledTag compiled) {
            this.raw = raw;
            this.name = name;
            this.arguments = arguments;
            this.selfClosing = selfClosing;
            this.hasDynamicArgs = hasDynamicArgs;
            this.unquotedDynamicArgMask = unquotedDynamicArgMask;
            this.standardTag = standardTag;
            this.compiled = compiled;
        }

        @Nullable String singleDynamicArgTagName(int argIndex) {
            if (!hasDynamicArgs || argIndex < 0 || argIndex >= arguments.size()) return null;
            String[] cached = this.singleDynamicArgTagNames;
            if (cached == null) {
                cached = new String[arguments.size()];
                for (int i = 0; i < arguments.size(); i++) {
                    cached[i] = extractSingleSimpleTagName(arguments.get(i));
                }
                this.singleDynamicArgTagNames = cached;
            }
            return cached[argIndex];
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
            return arg.substring(1, len - 1).toLowerCase(java.util.Locale.ROOT);
        }

        @NonNull List<Tag.Argument> staticArgs() {
            if (staticArgs != null) return staticArgs;
            if (arguments.isEmpty()) {
                staticArgs = List.of();
                return staticArgs;
            }

            List<Tag.Argument> built = arguments.stream().map(CompiledTemplate::createArgument).toList();
            staticArgs = built;
            return built;
        }

    }

    static final class ListArgumentQueue implements ArgumentQueue {

        private final List<Tag.Argument> arguments;
        private int pointer;

        ListArgumentQueue(@NonNull List<Tag.Argument> arguments) {
            this.arguments = arguments;
        }

        @Override
        public Tag.@NonNull Argument pop() {
            if (!hasNext()) {
                throw new IllegalStateException("Missing argument for this tag!");
            }

            return arguments.get(pointer++);
        }

        @Override
        public Tag.@NonNull Argument popOr(@NonNull String errorMessage) {
            if (!hasNext()) {
                throw new IllegalStateException(errorMessage);
            }

            return arguments.get(pointer++);
        }

        @Override
        public Tag.@NonNull Argument popOr(@NonNull Supplier<String> errorMessage) {
            if (!hasNext()) {
                throw new IllegalStateException(errorMessage.get());
            }

            return arguments.get(pointer++);
        }

        @Override
        public Tag.@Nullable Argument peek() {
            return hasNext() ? arguments.get(pointer) : null;
        }

        @Override
        public boolean hasNext() {
            return pointer < arguments.size();
        }

        @Override
        public void reset() {
            pointer = 0;
        }

        @Override
        public String toString() {
            if (arguments.isEmpty()) return "[]";

            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < arguments.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(arguments.get(i).value());
            }

            return sb.append(']').toString();
        }

    }

}
