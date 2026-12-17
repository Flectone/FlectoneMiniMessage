package net.flectone.minimessage.tag;

import lombok.Getter;
import lombok.experimental.Accessors;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/**
 * Per-message caching tag resolver: if the same tag (with identical arguments) appears
 * multiple times in one message, its handler runs only once.
 */
public final class CachingTagResolver implements TagResolver {

    @Getter
    @Accessors(fluent = true)
    private final @Nullable Set<String> names;
    @Getter
    @Accessors(fluent = true)
    private final @Nullable String singleName;
    private final @NonNull BiFunction<ArgumentQueue, Context, Tag> handler;
    private final @Nullable Consumer<ParsingException> errorHandler;

    private @Nullable Map<String, Tag> cache;

    /**
     * Creates a caching resolver for a single tag name.
     *
     * @param name the lowercase tag name
     * @param handler tag supplier invoked at most once per unique argument list
     */
    public CachingTagResolver(@NonNull String name, @NonNull BiFunction<ArgumentQueue, Context, Tag> handler) {
        this(name, handler, null);
    }

    /**
     * Creates a caching resolver for a single tag name with an optional error callback.
     *
     * @param name the lowercase tag name
     * @param handler tag supplier invoked at most once per unique argument list
     * @param errorHandler optional consumer notified when {@code handler} throws a {@link ParsingException}
     */
    public CachingTagResolver(@NonNull String name,
                              @NonNull BiFunction<ArgumentQueue, Context, Tag> handler,
                              @Nullable Consumer<ParsingException> errorHandler) {
        this.names = null;
        this.singleName = name;
        this.handler = handler;
        this.errorHandler = errorHandler;
    }

    /**
     * Creates a caching resolver for a set of tag names.
     *
     * @param names the lowercase tag names handled by this resolver
     * @param handler tag supplier invoked at most once per unique {@code name:args} key
     */
    public CachingTagResolver(@NonNull Set<String> names, @NonNull BiFunction<ArgumentQueue, Context, Tag> handler) {
        this(names, handler, null);
    }

    /**
     * Creates a caching resolver for a set of tag names with an optional error callback.
     *
     * @param names the lowercase tag names handled by this resolver
     * @param handler tag supplier invoked at most once per unique {@code name:args} key
     * @param errorHandler optional consumer notified when {@code handler} throws a {@link ParsingException}
     */
    public CachingTagResolver(@NonNull Set<String> names,
                              @NonNull BiFunction<ArgumentQueue, Context, Tag> handler,
                              @Nullable Consumer<ParsingException> errorHandler) {
        this.names = names;
        this.singleName = null;
        this.handler = handler;
        this.errorHandler = errorHandler;
    }

    @Override
    public @Nullable Tag resolve(@NonNull String name, @NonNull ArgumentQueue arguments, @NonNull Context context) throws ParsingException {
        if (!matches(name)) return null;

        String key = arguments.hasNext() ? name + ":" + arguments : name;
        if (cache != null && cache.containsKey(key)) {
            return cache.get(key);
        }

        try {
            Tag tag = handler.apply(arguments, context);
            if (cache == null) {
                cache = new HashMap<>(4);
            }

            cache.put(key, tag);
            return tag;
        } catch (ParsingException e) {
            if (errorHandler != null) {
                errorHandler.accept(e);
            }

            return null;
        }
    }

    @Override
    public boolean has(@NonNull String name) {
        return matches(name);
    }

    private boolean matches(@NonNull String name) {
        return singleName != null ? singleName.equals(name) : names != null && names.contains(name);
    }

}
