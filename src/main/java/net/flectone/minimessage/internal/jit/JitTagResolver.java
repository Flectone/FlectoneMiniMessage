package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.internal.template.ArgumentQueues;
import net.flectone.minimessage.internal.template.PreProcessArgExpander;
import net.flectone.minimessage.internal.template.RenderOptionSupport;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.Modifying;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Tag and dynamic-argument resolution helpers invoked by hidden JIT classes.
 */
final class JitTagResolver {

    private static final Tag UNSUPPORTED_SENTINEL = (Modifying) (current, depth) -> current;

    private JitTagResolver() {
    }

    static boolean isUnsupported(@Nullable Tag tag) {
        return tag == UNSUPPORTED_SENTINEL;
    }

    static @Nullable Tag resolveZeroArg(@NonNull JitHost host,
                                        @NonNull TagResolver extraResolver,
                                        @NonNull String name) {
        return resolveWithQueue(host, extraResolver, name, ArgumentQueues.empty());
    }

    static @Nullable Tag resolveOneArg(@NonNull JitHost host,
                                       @NonNull TagResolver extraResolver,
                                       @NonNull String name,
                                       Tag.@NonNull Argument arg0) {
        return resolveWithQueue(host, extraResolver, name, ArgumentQueues.of(arg0));
    }

    static @Nullable Tag resolveStaticArgs(@NonNull JitHost host,
                                           @NonNull TagResolver extraResolver,
                                           @NonNull String name,
                                           @NonNull List<Tag.Argument> args) {
        return resolveWithQueue(host, extraResolver, name, ArgumentQueues.of(args));
    }

    static @Nullable String resolveArgValue(@NonNull JitHost host,
                                            @NonNull TagResolver extraResolver,
                                            @NonNull OpenTagOp op,
                                            int argIndex) {
        String rawArg = op.arguments().get(argIndex);
        if (rawArg.indexOf('<') < 0) return rawArg;

        TagResolver base = host.defaultTags();
        TagResolver effective = RenderOptionSupport.combineResolvers(base, extraResolver);
        int fastMask = StandardTagIndex.fastStandardTagsMask(base, extraResolver);

        boolean[] failed = new boolean[1];
        String expanded = PreProcessArgExpander.resolveOpArgument(
                op, argIndex, effective, fastMask, host.context(),
                host.astCompiler(), host.maxPreProcessDepth(), ignored -> failed[0] = true);
        return failed[0] ? null : expanded;
    }

    static @Nullable Tag resolveDynamicArgs(@NonNull JitHost host,
                                            @NonNull TagResolver extraResolver,
                                            @NonNull OpenTagOp op) {
        int size = op.arguments().size();
        ArgumentQueue queue;
        if (size == 0) {
            queue = ArgumentQueues.empty();
        } else if (size == 1) {
            String v0 = resolveArgValue(host, extraResolver, op, 0);
            if (v0 == null) return UNSUPPORTED_SENTINEL;
            queue = ArgumentQueues.of(ArgumentQueues.createArgument(v0));
        } else if (size == 2) {
            String v0 = resolveArgValue(host, extraResolver, op, 0);
            if (v0 == null) return UNSUPPORTED_SENTINEL;
            String v1 = resolveArgValue(host, extraResolver, op, 1);
            if (v1 == null) return UNSUPPORTED_SENTINEL;
            queue = ArgumentQueues.of(ArgumentQueues.createArgument(v0), ArgumentQueues.createArgument(v1));
        } else {
            List<Tag.Argument> resolved = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                String v = resolveArgValue(host, extraResolver, op, i);
                if (v == null) return UNSUPPORTED_SENTINEL;
                resolved.add(ArgumentQueues.createArgument(v));
            }
            queue = ArgumentQueues.of(resolved);
        }

        Tag tag = resolveWithQueue(host, extraResolver, op.name(), queue);
        if (tag == null && op.unquotedDynamicArgMask() != 0) {
            return UNSUPPORTED_SENTINEL;
        }
        return tag;
    }

    static @Nullable Component resolveStrayCustomClose(@NonNull JitHost host,
                                                       @NonNull TagResolver extraResolver,
                                                       @NonNull RenderOptions options,
                                                       @NonNull String name,
                                                       @NonNull Component rawComp) {
        if (!JitGuards.hasTag(host, extraResolver, name)) {
            return RenderOptionSupport.shouldDropUnresolvedClose(name, options) ? null : rawComp;
        }

        Tag tag = resolveZeroArg(host, extraResolver, name);
        if (tag == UNSUPPORTED_SENTINEL) return JitSlotEvaluator.trapSentinel();
        return RenderOptionSupport.shouldDropResolvedStrayClose(tag, options) ? null : rawComp;
    }

    private static @Nullable Tag resolveWithQueue(@NonNull JitHost host,
                                                  @NonNull TagResolver extraResolver,
                                                  @NonNull String name,
                                                  @NonNull ArgumentQueue queue) {
        Context ctx = host.context();
        try {
            if (extraResolver != TagResolver.empty() && extraResolver.has(name)) {
                Tag tag = extraResolver.resolve(name, queue, ctx);
                if (tag != null) return tag;
                queue.reset();
            }

            TagResolver defaults = host.defaultTags();
            if (defaults != TagResolver.empty() && defaults.has(name)) {
                return defaults.resolve(name, queue, ctx);
            }

            return null;
        } catch (ParsingException ignored) {
            return null;
        } catch (RuntimeException ignored) {
            return UNSUPPORTED_SENTINEL;
        }
    }

}
