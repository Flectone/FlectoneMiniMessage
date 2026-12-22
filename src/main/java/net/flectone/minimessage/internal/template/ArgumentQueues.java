package net.flectone.minimessage.internal.template;

import lombok.RequiredArgsConstructor;
import net.kyori.adventure.text.minimessage.internal.parser.Token;
import net.kyori.adventure.text.minimessage.internal.parser.TokenParser;
import net.kyori.adventure.text.minimessage.internal.parser.TokenType;
import net.kyori.adventure.text.minimessage.internal.parser.node.TagPart;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.function.Supplier;

/**
 * Pure factories for lightweight {@link ArgumentQueue} instances and {@link Tag.Argument} values.
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public final class ArgumentQueues {

    private static final TokenParser.TagProvider NOOP_PROVIDER = (name, args, token) -> null;

    private static final ArgumentQueue EMPTY = new ArgumentQueue() {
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

    private ArgumentQueues() {
    }

    public static @NonNull ArgumentQueue empty() {
        return EMPTY;
    }

    public static @NonNull ArgumentQueue of(Tag.@NonNull Argument arg0) {
        return new SingleArgQueue(arg0);
    }

    public static @NonNull ArgumentQueue of(Tag.@NonNull Argument arg0, Tag.@NonNull Argument arg1) {
        return new TwoArgQueue(arg0, arg1);
    }

    public static @NonNull ArgumentQueue of(@NonNull List<Tag.Argument> arguments) {
        if (arguments.isEmpty()) return EMPTY;
        if (arguments.size() == 1) return new SingleArgQueue(arguments.getFirst());
        if (arguments.size() == 2) return new TwoArgQueue(arguments.get(0), arguments.get(1));
        return new ListArgumentQueue(arguments);
    }

    public static Tag.@NonNull Argument createArgument(@NonNull String value) {
        if (!value.isEmpty() && (value.charAt(0) == '\'' || value.charAt(0) == '"')) {
            String escaped = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
            return new TagPart(escaped, new Token(0, escaped.length(), TokenType.TAG_VALUE), NOOP_PROVIDER);
        }

        return new TagPart(value, new Token(0, value.length(), TokenType.TAG_VALUE), NOOP_PROVIDER);
    }

    @RequiredArgsConstructor
    private static final class SingleArgQueue implements ArgumentQueue {

        private final Tag.@NonNull Argument arg;
        private boolean consumed;

        @Override
        public Tag.@NonNull Argument pop() {
            return popOr("Missing argument for this tag!");
        }

        @Override
        public Tag.@NonNull Argument popOr(@NonNull String errorMessage) {
            if (consumed) {
                throw new IllegalStateException(errorMessage);
            }

            consumed = true;
            return arg;
        }

        @Override
        public Tag.@NonNull Argument popOr(@NonNull Supplier<String> errorMessage) {
            if (consumed) {
                throw new IllegalStateException(errorMessage.get());
            }

            consumed = true;
            return arg;
        }

        @Override
        public Tag.@Nullable Argument peek() {
            return consumed ? null : arg;
        }

        @Override
        public boolean hasNext() {
            return !consumed;
        }

        @Override
        public void reset() {
            consumed = false;
        }

        @Override
        public String toString() {
            return "[" + arg.value() + "]";
        }

    }

    @RequiredArgsConstructor
    private static final class TwoArgQueue implements ArgumentQueue {

        private final Tag.@NonNull Argument arg0;
        private final Tag.@NonNull Argument arg1;
        private int pointer;

        @Override
        public Tag.@NonNull Argument pop() {
            return popOr("Missing argument for this tag!");
        }

        @Override
        public Tag.@NonNull Argument popOr(@NonNull String errorMessage) {
            Tag.Argument next = nextOrNull();
            if (next == null) {
                throw new IllegalStateException(errorMessage);
            }

            return next;
        }

        @Override
        public Tag.@NonNull Argument popOr(@NonNull Supplier<String> errorMessage) {
            Tag.Argument next = nextOrNull();
            if (next == null) {
                throw new IllegalStateException(errorMessage.get());
            }

            return next;
        }

        private Tag.@Nullable Argument nextOrNull() {
            if (pointer == 0) {
                pointer = 1;
                return arg0;
            }

            if (pointer == 1) {
                pointer = 2;
                return arg1;
            }

            return null;
        }

        @Override
        public Tag.@Nullable Argument peek() {
            if (pointer == 0) return arg0;
            if (pointer == 1) return arg1;
            return null;
        }

        @Override
        public boolean hasNext() {
            return pointer < 2;
        }

        @Override
        public void reset() {
            pointer = 0;
        }

        @Override
        public String toString() {
            return "[" + arg0.value() + ", " + arg1.value() + "]";
        }

    }

    @RequiredArgsConstructor
    private static final class ListArgumentQueue implements ArgumentQueue {

        private final @NonNull List<Tag.Argument> arguments;
        private int pointer;

        @Override
        public Tag.@NonNull Argument pop() {
            return popOr("Missing argument for this tag!");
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
