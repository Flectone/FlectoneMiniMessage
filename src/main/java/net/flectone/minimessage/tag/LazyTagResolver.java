package net.flectone.minimessage.tag;

import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;

/**
 * Flat stack of tag resolvers.
 *
 * <p>Unlike {@link TagResolver#resolver(TagResolver...)}, this resolver does not merge entries
 * into a map on every addition; it walks the flat array from newest to oldest.</p>
 */
public final class LazyTagResolver implements TagResolver {

    private final TagResolver[] resolvers;

    private LazyTagResolver(TagResolver @NonNull [] resolvers) {
        this.resolvers = resolvers;
    }

    /**
     * Appends {@code resolver} on top of {@code current} without merging entries into a map.
     *
     * @param current the existing resolver, or {@code null}
     * @param resolver the resolver to append on top, or {@code null}
     * @return a combined resolver
     */
    public static @NonNull TagResolver append(@Nullable TagResolver current, @Nullable TagResolver resolver) {
        if (resolver == null || resolver == TagResolver.empty()) {
            return current == null ? TagResolver.empty() : current;
        }

        return appendAll(current, resolver);
    }

    /**
     * Appends multiple resolvers on top of {@code current}, where later elements take higher priority.
     *
     * @param current the existing resolver, or {@code null}
     * @param added resolvers to append
     * @return a combined resolver
     */
    public static @NonNull TagResolver appendAll(@Nullable TagResolver current, TagResolver @NonNull ... added) {
        if (added.length == 0) return current == null ? TagResolver.empty() : current;

        if (current == null || current == TagResolver.empty()) {
            return added.length == 1 ? added[0] : new LazyTagResolver(Arrays.copyOf(added, added.length));
        }

        if (current instanceof LazyTagResolver lazy) {
            TagResolver[] merged = Arrays.copyOf(lazy.resolvers, lazy.resolvers.length + added.length);
            System.arraycopy(added, 0, merged, lazy.resolvers.length, added.length);
            return new LazyTagResolver(merged);
        }

        TagResolver[] merged = new TagResolver[added.length + 1];
        merged[0] = current;
        System.arraycopy(added, 0, merged, 1, added.length);
        return new LazyTagResolver(merged);
    }

    /**
     * Wraps a pre-allocated array of resolvers ordered from lowest to highest priority.
     *
     * @param resolvers the resolver stack
     * @return a flat resolver wrapping {@code resolvers}
     */
    public static @NonNull TagResolver of(TagResolver @NonNull [] resolvers) {
        if (resolvers.length == 0) return TagResolver.empty();
        if (resolvers.length == 1) return resolvers[0];

        return new LazyTagResolver(resolvers);
    }

    @Override
    public @Nullable Tag resolve(@NonNull String name, @NonNull ArgumentQueue arguments, @NonNull Context ctx) throws ParsingException {
        ParsingException thrown = null;

        for (int index = resolvers.length - 1; index >= 0; index--) {
            TagResolver resolver = resolvers[index];
            if (!resolver.has(name)) continue;

            try {
                Tag tag = resolver.resolve(name, arguments, ctx);
                if (tag != null) return tag;
            } catch (ParsingException e) {
                arguments.reset();

                if (thrown == null) {
                    thrown = e;
                } else {
                    thrown.addSuppressed(e);
                }
            } catch (Exception e) {
                arguments.reset();
                ParsingException error = ctx.newException("Exception thrown while parsing <" + name + ">", e, arguments);

                if (thrown == null) {
                    thrown = error;
                } else {
                    thrown.addSuppressed(error);
                }
            }
        }

        if (thrown != null) {
            throw thrown;
        }

        return null;
    }

    @Override
    public boolean has(@NonNull String name) {
        for (int index = resolvers.length - 1; index >= 0; index--) {
            if (resolvers[index].has(name)) return true;
        }

        return false;
    }

    /**
     * Returns the number of resolvers in this stack.
     *
     * @return resolver count
     */
    public int size() {
        return resolvers.length;
    }

    /**
     * Returns the resolver at the given index (0 is lowest priority).
     *
     * @param index stack index
     * @return the resolver at {@code index}
     */
    public @NonNull TagResolver get(int index) {
        return resolvers[index];
    }

}
