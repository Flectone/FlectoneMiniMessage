package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.CompiledTemplate;
import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.internal.template.FallbackTriggerKind;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.flectone.minimessage.tag.StandardTag;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.Modifying;
import net.kyori.adventure.text.minimessage.tag.PreProcess;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.invoke.MethodHandles;

/**
 * Class-data loader, speculative entry/inline guards, and trap entrypoint invoked by
 * hidden JIT classes and {@link FallbackDirectRunner}.
 */
final class JitGuards {

    private JitGuards() {
    }

    static Object @NonNull [] loadClassData(MethodHandles.@NonNull Lookup lookup) {
        try {
            Object[] data = MethodHandles.classData(lookup, "_", Object[].class);
            if (data == null) {
                throw new IllegalStateException("Missing classData for hidden JIT class");
            }
            return data;
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Failed to load classData for hidden JIT class", e);
        }
    }

    static boolean checkStandardTags(@NonNull JitHost host,
                                     @NonNull TagResolver extraResolver,
                                     int requiredMask,
                                     String @NonNull [] requiredNames,
                                     StandardTag @NonNull [] requiredTags) {
        if (requiredMask == 0) return true;

        TagResolver base = host.defaultTags();
        int fastMask = StandardTagIndex.fastStandardTagsMask(base, extraResolver);
        if ((fastMask & requiredMask) == requiredMask) {
            return true;
        }

        if ((host.defaultFastMask() & requiredMask) == requiredMask
                && (extraResolver == TagResolver.empty() || noShadow(extraResolver, requiredNames))) {
            return true;
        }

        for (int i = 0; i < requiredNames.length; i++) {
            StandardTag expected = requiredTags[i];
            if ((fastMask & StandardTagIndex.bit(expected)) != 0) continue;
            if (!StandardTagIndex.isStandardOwner(base, extraResolver, requiredNames[i], expected)) {
                return false;
            }
        }
        return true;
    }

    static boolean noShadow(@NonNull TagResolver extraResolver, String @NonNull [] standardNames) {
        for (int i = 0; i < standardNames.length; i++) {
            if (extraResolver.has(standardNames[i])) {
                return false;
            }
        }
        return true;
    }

    static boolean noPreProcessInArg(@NonNull JitHost host,
                                     @NonNull TagResolver extraResolver,
                                     String @NonNull [] tagNames) {
        for (int i = 0; i < tagNames.length; i++) {
            Tag tag = JitTagResolver.resolveZeroArg(host, extraResolver, tagNames[i]);
            if (tag instanceof PreProcess) {
                return false;
            }
        }
        return true;
    }

    static boolean hasTag(@NonNull JitHost host,
                          @NonNull TagResolver extraResolver,
                          @NonNull String name) {
        if (extraResolver != TagResolver.empty() && extraResolver.has(name)) {
            return true;
        }
        TagResolver defaults = host.defaultTags();
        return defaults != TagResolver.empty() && defaults.has(name);
    }

    static boolean matchesPreProcessValue(@Nullable Tag tag, @NonNull String expectedValue) {
        return tag instanceof PreProcess preProcess && expectedValue.equals(preProcess.value());
    }

    static boolean matchesFallbackTrigger(@NonNull JitHost host,
                                          @NonNull TagResolver extraResolver,
                                          @Nullable OpenTagOp triggerOp,
                                          @NonNull FallbackTriggerKind triggerKind) {
        if (triggerOp == null || triggerKind == FallbackTriggerKind.NONE) {
            return false;
        }

        Object[] slot = AdventureContextBridge.slot();
        TagResolver prevBase = AdventureContextBridge.base(slot);
        TagResolver prevExtra = AdventureContextBridge.extra(slot);
        AdventureContextBridge.set(slot, host.defaultTags(), extraResolver);
        try {
            Tag tag = triggerOp.arguments().isEmpty()
                    ? JitTagResolver.resolveZeroArg(host, extraResolver, triggerOp.name())
                    : JitTagResolver.resolveStaticArgs(host, extraResolver, triggerOp.name(), triggerOp.staticArgs());
            return switch (triggerKind) {
                case MODIFYING -> tag instanceof Modifying && !JitTagResolver.isUnsupported(tag);
                case PREPROCESS_UNCLOSED -> tag instanceof PreProcess;
                case NONE -> false;
            };
        } finally {
            AdventureContextBridge.set(slot, prevBase, prevExtra);
        }
    }

    static @NonNull Component trap(@NonNull JitHost host,
                                   @NonNull CompiledTemplate template,
                                   @NonNull TagResolver extraResolver,
                                   @NonNull RenderOptions options,
                                   @NonNull TrapReason reason) {
        return host.handleTrap(template, extraResolver, options, reason);
    }

}
