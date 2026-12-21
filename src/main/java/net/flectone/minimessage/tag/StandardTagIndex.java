package net.flectone.minimessage.tag;

import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Indexes Adventure's standard tags using {@link EnumSet} and builds immutable
 * {@link TagResolver} bundles with precomputed tag ownership.
 */
public final class StandardTagIndex {

    private static final EnumSet<StandardTag> ALL_TAGS = EnumSet.allOf(StandardTag.class);
    private static final EnumSet<StandardTag> NO_TAGS = EnumSet.noneOf(StandardTag.class);
    public static final int ALL_TAGS_MASK = (1 << StandardTag.values().length) - 1;

    private static final Map<TagResolver, Set<StandardTag>> STANDARD_RESOLVERS = new IdentityHashMap<>(24);
    private static final Map<TagResolver, Integer> STANDARD_RESOLVER_MASKS = new IdentityHashMap<>(24);

    static {
        registerStandard(StandardTags.color(), EnumSet.of(StandardTag.COLOR));
        registerStandard(StandardTags.decorations(), EnumSet.of(StandardTag.DECORATION));
        registerStandard(StandardTags.reset(), EnumSet.of(StandardTag.RESET));
        registerStandard(StandardTags.newline(), EnumSet.of(StandardTag.NEWLINE));
        registerStandard(StandardTags.gradient(), EnumSet.of(StandardTag.GRADIENT));
        registerStandard(StandardTags.rainbow(), EnumSet.of(StandardTag.RAINBOW));
        registerStandard(StandardTags.pride(), EnumSet.of(StandardTag.PRIDE));
        registerStandard(StandardTags.transition(), EnumSet.of(StandardTag.TRANSITION));
        registerStandard(StandardTags.clickEvent(), EnumSet.of(StandardTag.CLICK));
        registerStandard(StandardTags.hoverEvent(), EnumSet.of(StandardTag.HOVER));
        registerStandard(StandardTags.insertion(), EnumSet.of(StandardTag.INSERT));
        registerStandard(StandardTags.font(), EnumSet.of(StandardTag.FONT));
        registerStandard(StandardTags.shadowColor(), EnumSet.of(StandardTag.SHADOW));
        registerStandard(StandardTags.keybind(), NO_TAGS);
        registerStandard(StandardTags.translatable(), NO_TAGS);
        registerStandard(StandardTags.translatableFallback(), NO_TAGS);
        registerStandard(StandardTags.selector(), NO_TAGS);
        registerStandard(StandardTags.score(), NO_TAGS);
        registerStandard(StandardTags.nbt(), NO_TAGS);
        registerStandard(StandardTags.defaults(), ALL_TAGS);
    }

    private static void registerStandard(@NonNull TagResolver resolver, @NonNull Set<StandardTag> tags) {
        STANDARD_RESOLVERS.put(resolver, tags);
        STANDARD_RESOLVER_MASKS.put(resolver, toMask(tags));
    }

    public static int bit(@NonNull StandardTag tag) {
        return 1 << tag.ordinal();
    }

    private static int toMask(@NonNull Set<StandardTag> tags) {
        int mask = 0;
        for (StandardTag tag : tags) {
            mask |= bit(tag);
        }
        return mask;
    }

    private enum Owner {
        NONE, STANDARD, CUSTOM
    }

    private StandardTagIndex() {
    }

    /**
     * Wraps a set of standard (and optional override) tag resolvers into a single immutable
     * resolver carrying precomputed standard-tag ownership.
     *
     * @param resolvers resolvers ordered from lowest to highest priority
     * @return an indexed tag resolver bundle
     */
    public static @NonNull TagResolver bundle(TagResolver @NonNull ... resolvers) {
        if (resolvers.length == 0) return TagResolver.empty();

        EnumSet<StandardTag> fast = EnumSet.noneOf(StandardTag.class);
        EnumSet<StandardTag> blocked = EnumSet.noneOf(StandardTag.class);

        for (int i = resolvers.length - 1; i >= 0; i--) {
            if (resolvers[i] != null) {
                scan(resolvers[i], fast, blocked);
            }
        }

        return new StandardTagBundle(resolvers.clone(), fast, blocked);
    }

    /**
     * Computes the set of standard tags guaranteed to be served directly by Adventure's
     * built-in resolvers without any custom override shadowing them.
     *
     * @param root the root tag resolver
     * @return set of fast-pathed standard tags
     */
    public static @NonNull Set<StandardTag> fastStandardTags(@NonNull TagResolver root) {
        if (root == TagResolver.empty()) return NO_TAGS;

        if (root instanceof StandardTagBundle bundle) {
            return bundle.fastTags;
        }

        Set<StandardTag> direct = STANDARD_RESOLVERS.get(root);
        if (direct != null) return direct;

        EnumSet<StandardTag> fast = EnumSet.noneOf(StandardTag.class);
        EnumSet<StandardTag> blocked = EnumSet.noneOf(StandardTag.class);
        scan(root, fast, blocked);
        return fast;
    }

    /**
     * Zero-allocation bitmask variant of {@link #fastStandardTags(TagResolver)}.
     *
     * @param root the root tag resolver
     * @return bitmask of fast-pathed {@link StandardTag} ordinals
     */
    public static int fastStandardTagsMask(@NonNull TagResolver root) {
        if (root == TagResolver.empty()) return 0;

        if (root instanceof StandardTagBundle bundle) {
            return bundle.fastMask;
        }

        Integer direct = STANDARD_RESOLVER_MASKS.get(root);
        if (direct != null) return direct;

        return (int) scanMask(root, 0L);
    }

    /**
     * Computes the combined fast-tag bitmask for {@code base} layered underneath {@code extra}
     * without allocating a wrapper resolver.
     *
     * @param base lower-priority resolver
     * @param extra higher-priority resolver
     * @return bitmask of fast-pathed {@link StandardTag} ordinals
     */
    public static int fastStandardTagsMask(@NonNull TagResolver base, @NonNull TagResolver extra) {
        if (extra == TagResolver.empty()) return fastStandardTagsMask(base);
        if (base == TagResolver.empty()) return fastStandardTagsMask(extra);

        long state = scanMask(extra, 0L);
        state = scanMask(base, state);
        return (int) state;
    }

    private static long scanMask(@NonNull TagResolver resolver, long state) {
        if (resolver == TagResolver.empty()) return state;

        int fast = (int) state;
        int blocked = (int) (state >>> 32);

        if (resolver instanceof StandardTagBundle bundle) {
            fast |= (bundle.fastMask & ~blocked);
            blocked |= bundle.blockedMask;
            return (fast & 0xFFFFFFFFL) | ((long) blocked << 32);
        }

        if (resolver instanceof LazyTagResolver lazy) {
            long cur = state;
            for (int i = lazy.size() - 1; i >= 0; i--) {
                cur = scanMask(lazy.get(i), cur);
            }
            return cur;
        }

        Integer standard = STANDARD_RESOLVER_MASKS.get(resolver);
        if (standard != null) {
            fast |= (standard & ~blocked);
            return (fast & 0xFFFFFFFFL) | ((long) blocked << 32);
        }

        if (resolver instanceof CachingTagResolver caching) {
            if (caching.singleName() != null) {
                StandardTag tag = tagForName(caching.singleName());
                if (tag != null) blocked |= bit(tag);
            } else if (caching.names() != null) {
                for (String name : caching.names()) {
                    StandardTag tag = tagForName(name);
                    if (tag != null) blocked |= bit(tag);
                }
            }
            return (fast & 0xFFFFFFFFL) | ((long) blocked << 32);
        }

        if (resolver instanceof TagResolver.Single single) {
            StandardTag tag = tagForName(single.key());
            if (tag != null) blocked |= bit(tag);
            return (fast & 0xFFFFFFFFL) | ((long) blocked << 32);
        }

        blocked |= (ALL_TAGS_MASK & ~fast);
        return (fast & 0xFFFFFFFFL) | ((long) blocked << 32);
    }

    /**
     * Checks whether the highest-priority resolver owning {@code name} in {@code root} is the
     * standard Adventure resolver for {@code expected}.
     *
     * @param root the root tag resolver
     * @param name the lowercase tag name
     * @param expected the expected standard tag category
     * @return {@code true} if the standard resolver owns this tag
     */
    public static boolean isStandardOwner(@NonNull TagResolver root, @NonNull String name, @NonNull StandardTag expected) {
        return checkOwner(root, name, expected) == Owner.STANDARD;
    }

    /**
     * Checks whether {@code base} layered underneath {@code extra} resolves {@code name} via the standard resolver.
     *
     * @param base lower-priority resolver
     * @param extra higher-priority resolver
     * @param name lowercase tag name
     * @param expected expected standard tag category
     * @return {@code true} if the standard resolver owns this tag
     */
    public static boolean isStandardOwner(@NonNull TagResolver base,
                                          @NonNull TagResolver extra,
                                          @NonNull String name,
                                          @NonNull StandardTag expected) {
        if (extra != TagResolver.empty()) {
            Owner extraOwner = checkOwner(extra, name, expected);
            if (extraOwner != Owner.NONE) return extraOwner == Owner.STANDARD;
        }
        return checkOwner(base, name, expected) == Owner.STANDARD;
    }

    /**
     * Maps a lowercase tag name to its corresponding {@link StandardTag}, or {@code null} if not a fast-pathed standard tag.
     *
     * @param name the lowercase tag name
     * @return the standard tag category, or {@code null}
     */
    public static @Nullable StandardTag tagForName(@NonNull String name) {
        return switch (name) {
            case "color", "colour", "c", "grey", "dark_grey",
                 "black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple",
                 "gold", "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple",
                 "yellow", "white" -> StandardTag.COLOR;
            case "b", "bold", "!b", "!bold",
                 "i", "em", "italic", "!i", "!em", "!italic",
                 "u", "underlined", "!u", "!underlined",
                 "st", "strikethrough", "!st", "!strikethrough",
                 "obf", "obfuscated", "!obf", "!obfuscated" -> StandardTag.DECORATION;
            case "reset" -> StandardTag.RESET;
            case "br", "newline" -> StandardTag.NEWLINE;
            case "gradient" -> StandardTag.GRADIENT;
            case "rainbow" -> StandardTag.RAINBOW;
            case "pride" -> StandardTag.PRIDE;
            case "transition" -> StandardTag.TRANSITION;
            case "click" -> StandardTag.CLICK;
            case "hover" -> StandardTag.HOVER;
            case "insert" -> StandardTag.INSERT;
            case "font" -> StandardTag.FONT;
            case "shadow", "!shadow" -> StandardTag.SHADOW;
            default -> {
                if (!name.isEmpty() && name.charAt(0) == '#' && TextColor.fromHexString(name) != null) {
                    yield StandardTag.COLOR;
                }

                yield NamedTextColor.NAMES.value(name) != null ? StandardTag.COLOR : null;
            }
        };
    }

    private static void scan(@NonNull TagResolver resolver,
                             @NonNull EnumSet<StandardTag> fast,
                             @NonNull EnumSet<StandardTag> blocked) {
        if (resolver == TagResolver.empty()) return;

        if (resolver instanceof StandardTagBundle bundle) {
            for (StandardTag tag : bundle.fastTags) {
                if (!blocked.contains(tag)) {
                    fast.add(tag);
                }
            }

            blocked.addAll(bundle.blockedTags);
            return;
        }

        if (resolver instanceof LazyTagResolver lazy) {
            for (int i = lazy.size() - 1; i >= 0; i--) {
                scan(lazy.get(i), fast, blocked);
            }

            return;
        }

        Set<StandardTag> standard = STANDARD_RESOLVERS.get(resolver);
        if (standard != null) {
            for (StandardTag tag : standard) {
                if (!blocked.contains(tag)) {
                    fast.add(tag);
                }
            }

            return;
        }

        if (resolver instanceof CachingTagResolver caching) {
            if (caching.singleName() != null) {
                StandardTag tag = tagForName(caching.singleName());
                if (tag != null) blocked.add(tag);
            } else if (caching.names() != null) {
                for (String name : caching.names()) {
                    StandardTag tag = tagForName(name);
                    if (tag != null) blocked.add(tag);
                }
            }

            return;
        }

        if (resolver instanceof TagResolver.Single single) {
            StandardTag tag = tagForName(single.key());
            if (tag != null) blocked.add(tag);
            return;
        }

        // An arbitrary resolver could shadow any standard tag not already claimed by a higher-priority resolver
        for (StandardTag tag : ALL_TAGS) {
            if (!fast.contains(tag)) {
                blocked.add(tag);
            }
        }
    }

    private static @NonNull Owner checkOwner(@NonNull TagResolver resolver, @NonNull String name, @NonNull StandardTag expected) {
        if (resolver == TagResolver.empty()) return Owner.NONE;

        if (resolver instanceof StandardTagBundle bundle) {
            if (!bundle.blockedTags.contains(expected)) {
                return bundle.fastTags.contains(expected) ? Owner.STANDARD : Owner.NONE;
            }

            for (int i = bundle.resolvers.length - 1; i >= 0; i--) {
                Owner owner = checkOwner(bundle.resolvers[i], name, expected);
                if (owner != Owner.NONE) return owner;
            }

            return Owner.NONE;
        }

        if (resolver instanceof LazyTagResolver lazy) {
            for (int i = lazy.size() - 1; i >= 0; i--) {
                Owner owner = checkOwner(lazy.get(i), name, expected);
                if (owner != Owner.NONE) return owner;
            }

            return Owner.NONE;
        }

        Set<StandardTag> standard = STANDARD_RESOLVERS.get(resolver);
        if (standard != null) {
            return standard.contains(expected) ? Owner.STANDARD : Owner.NONE;
        }

        return resolver.has(name) ? Owner.CUSTOM : Owner.NONE;
    }

    private static final class StandardTagBundle implements TagResolver {

        private final TagResolver[] resolvers;
        private final EnumSet<StandardTag> fastTags;
        private final EnumSet<StandardTag> blockedTags;
        private final int fastMask;
        private final int blockedMask;

        private StandardTagBundle(TagResolver @NonNull [] resolvers,
                                  @NonNull EnumSet<StandardTag> fastTags,
                                  @NonNull EnumSet<StandardTag> blockedTags) {
            this.resolvers = resolvers;
            this.fastTags = fastTags;
            this.blockedTags = blockedTags;
            this.fastMask = toMask(fastTags);
            this.blockedMask = toMask(blockedTags);
        }

        @Override
        public @Nullable Tag resolve(@NonNull String name, @NonNull ArgumentQueue arguments, @NonNull Context ctx) throws ParsingException {
            for (int i = resolvers.length - 1; i >= 0; i--) {
                TagResolver resolver = resolvers[i];
                if (!resolver.has(name)) continue;

                try {
                    Tag tag = resolver.resolve(name, arguments, ctx);
                    if (tag != null) return tag;
                } catch (ParsingException e) {
                    arguments.reset();
                    throw e;
                } catch (Exception e) {
                    arguments.reset();
                    throw ctx.newException("Exception thrown while parsing <" + name + ">", e, arguments);
                }
            }

            return null;
        }

        @Override
        public boolean has(@NonNull String name) {
            StandardTag tag = tagForName(name);
            if (tag != null && fastTags.contains(tag)) return true;

            for (int i = resolvers.length - 1; i >= 0; i--) {
                if (resolvers[i].has(name)) return true;
            }

            return false;
        }

    }

}
