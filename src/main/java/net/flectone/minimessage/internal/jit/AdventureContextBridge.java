package net.flectone.minimessage.internal.jit;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * ClassLoader-leak-safe bridge to Adventure's {@link Context} and per-thread active {@link TagResolver} pair.
 *
 * <p>Uses a bootstrap-loaded {@code Object[2]} ({@code [0]=base, [1]=extra}) inside a {@link ThreadLocal}
 * rather than a plugin-loaded slot class so long-lived server/Netty threads never pin a reloaded plugin's
 * {@link ClassLoader} via {@code ThreadLocalMap.Entry.value}.</p>
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public final class AdventureContextBridge {

    private static final String CONTEXT_TAG = "__flectone_minimessage_context__";
    private static final ThreadLocal<Object[]> RESOLVER_SLOT = ThreadLocal.withInitial(() -> new Object[2]);

    private AdventureContextBridge() {
    }

    public static Object @NonNull [] slot() {
        return RESOLVER_SLOT.get();
    }

    public static @Nullable TagResolver base(Object @NonNull [] slot) {
        return (TagResolver) slot[0];
    }

    public static @Nullable TagResolver extra(Object @NonNull [] slot) {
        return (TagResolver) slot[1];
    }

    public static void set(Object @NonNull [] slot, @Nullable TagResolver base, @Nullable TagResolver extra) {
        slot[0] = base;
        slot[1] = extra;
    }

    public static @NonNull Context captureContext(@NonNull MiniMessage fallbackMiniMessage) {
        Context[] captured = new Context[1];

        TagResolver delegated = new TagResolver() {
            @Override
            public @Nullable Tag resolve(@NonNull String name, @NonNull ArgumentQueue arguments, @NonNull Context ctx) throws ParsingException {
                return resolveCurrent(name, arguments, ctx);
            }

            @Override
            public boolean has(@NonNull String name) {
                return hasCurrent(name);
            }
        };

        TagResolver capture = TagResolver.resolver(CONTEXT_TAG, (args, ctx) -> {
            captured[0] = ctx;
            return Tag.selfClosingInserting(Component.empty());
        });

        fallbackMiniMessage.deserialize("<" + CONTEXT_TAG + ">", TagResolver.resolver(delegated, capture));

        if (captured[0] == null) {
            throw new IllegalStateException("Failed to capture an Adventure Context");
        }

        return captured[0];
    }

    private static @Nullable Tag resolveCurrent(@NonNull String name, @NonNull ArgumentQueue arguments, @NonNull Context ctx) throws ParsingException {
        Object[] slot = RESOLVER_SLOT.get();
        ParsingException thrown = null;
        TagResolver extra = (TagResolver) slot[1];
        if (extra != null && extra != TagResolver.empty() && extra.has(name)) {
            try {
                Tag tag = extra.resolve(name, arguments, ctx);
                if (tag != null) return tag;
            } catch (ParsingException ex) {
                arguments.reset();
                thrown = ex;
            }
        }

        TagResolver base = (TagResolver) slot[0];
        if (base != null && base != TagResolver.empty() && base.has(name)) {
            try {
                Tag tag = base.resolve(name, arguments, ctx);
                if (tag != null) return tag;
            } catch (ParsingException ex) {
                arguments.reset();
                if (thrown == null) {
                    thrown = ex;
                } else {
                    thrown.addSuppressed(ex);
                }
            }
        }

        if (thrown != null) {
            throw thrown;
        }
        return null;
    }

    private static boolean hasCurrent(@NonNull String name) {
        Object[] slot = RESOLVER_SLOT.get();
        TagResolver extra = (TagResolver) slot[1];
        if (extra != null && extra != TagResolver.empty() && extra.has(name)) return true;
        TagResolver base = (TagResolver) slot[0];
        return base != null && base != TagResolver.empty() && base.has(name);
    }

}
