package net.flectone.minimessage;

import net.flectone.minimessage.CompiledTemplate.GradientTag;
import net.flectone.minimessage.CompiledTemplate.OpenTagOp;
import net.flectone.minimessage.CompiledTemplate.RainbowTag;
import net.flectone.minimessage.CompiledTemplate.StyleTag;
import net.flectone.minimessage.CompiledTemplate.TemplateOp;
import net.flectone.minimessage.color.ColorTransform;
import net.flectone.minimessage.color.Colorizer;
import net.flectone.minimessage.color.GradientColorizer;
import net.flectone.minimessage.color.RainbowColorizer;
import net.flectone.minimessage.tag.StandardTag;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.VirtualComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.Inserting;
import net.kyori.adventure.text.minimessage.tag.Modifying;
import net.kyori.adventure.text.minimessage.tag.ParserDirective;
import net.kyori.adventure.text.minimessage.tag.PreProcess;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Runtime support helpers invoked by Janino-generated hidden JIT classes.
 *
 * <p>All methods are intentionally small and allocation-conscious so HotSpot C2 can inline
 * them directly into compiled template methods.</p>
 */
final class TemplateJitRuntime {

    static final Component TRAP_SENTINEL = Component.text("\u0000__fmm_trap__");
    private static final Tag UNSUPPORTED_SENTINEL = (Modifying) (current, depth) -> current;
    private static final int GRADIENT_BIT = StandardTagIndex.bit(StandardTag.GRADIENT);
    private static final int RAINBOW_BIT = StandardTagIndex.bit(StandardTag.RAINBOW);

    private TemplateJitRuntime() {
    }

    /**
     * Loads the class-data constant table attached to a hidden JIT class via
     * {@link MethodHandles.Lookup#defineHiddenClassWithClassData}.
     */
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

    /**
     * Zero-allocation standard-tag ownership check working for both default-tagged engines
     * and {@code tags(TagResolver.empty())} engines (as in production FlectonePulse where
     * {@link StandardTagIndex#bundle(TagResolver...)} arrives via {@code extraResolver}).
     */
    static boolean checkStandardTags(@NonNull FlectoneMiniMessage engine,
                                     @NonNull TagResolver extraResolver,
                                     int requiredMask,
                                     String @NonNull [] requiredNames,
                                     StandardTag @NonNull [] requiredTags) {
        if (requiredMask == 0) return true;

        int fastMask = StandardTagIndex.fastStandardTagsMask(engine.defaultTags(), extraResolver);
        if ((fastMask & requiredMask) == requiredMask) {
            return true;
        }

        if ((engine.defaultFastMask & requiredMask) == requiredMask
                && (extraResolver == TagResolver.empty() || noShadow(extraResolver, requiredNames))) {
            return true;
        }

        TagResolver base = engine.defaultTags();
        for (int i = 0; i < requiredNames.length; i++) {
            StandardTag expected = requiredTags[i];
            if ((fastMask & StandardTagIndex.bit(expected)) != 0) continue;
            if (!StandardTagIndex.isStandardOwner(base, extraResolver, requiredNames[i], expected)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Guard helper verifying that {@code extraResolver} does not shadow any standard tag name
     * used by the compiled template.
     */
    static boolean noShadow(@NonNull TagResolver extraResolver, String @NonNull [] standardNames) {
        for (int i = 0; i < standardNames.length; i++) {
            if (extraResolver.has(standardNames[i])) {
                return false;
            }
        }
        return true;
    }

    /**
     * Guard helper checking that none of the tag names embedded inside a dynamic {@code <click>}
     * argument resolves to a {@link PreProcess} tag.
     */
    static boolean noPreProcessInArg(@NonNull FlectoneMiniMessage engine,
                                     @NonNull TagResolver extraResolver,
                                     String @NonNull [] tagNames) {
        for (int i = 0; i < tagNames.length; i++) {
            Tag tag = resolveZeroArg(engine, extraResolver, tagNames[i]);
            if (tag instanceof PreProcess) {
                return false;
            }
        }
        return true;
    }

    static @Nullable Tag resolveZeroArg(@NonNull FlectoneMiniMessage engine,
                                        @NonNull TagResolver extraResolver,
                                        @NonNull String name) {
        return resolveWithQueue(engine, extraResolver, name, CompiledTemplate.EMPTY_QUEUE);
    }

    static @Nullable Tag resolveOneArg(@NonNull FlectoneMiniMessage engine,
                                       @NonNull TagResolver extraResolver,
                                       @NonNull String name,
                                       Tag.@NonNull Argument arg0) {
        return resolveWithQueue(engine, extraResolver, name, new SingleArgQueue(arg0));
    }

    static @Nullable Tag resolveStaticArgs(@NonNull FlectoneMiniMessage engine,
                                           @NonNull TagResolver extraResolver,
                                           @NonNull String name,
                                           @NonNull List<Tag.Argument> args) {
        ArgumentQueue queue = args.isEmpty()
                ? CompiledTemplate.EMPTY_QUEUE
                : new CompiledTemplate.ListArgumentQueue(args);
        return resolveWithQueue(engine, extraResolver, name, queue);
    }

    static boolean isSafeUnquotedPreProcessValue(@NonNull String val, boolean isAtEndOfTag) {
        int len = val.length();
        for (int i = 0; i < len; i++) {
            char c = val.charAt(i);
            if (c == '<' || c == '>' || c == ':' || c == '\'' || c == '"' || c == '\\') {
                return false;
            }
        }
        return !isAtEndOfTag || len == 0 || val.charAt(len - 1) != '/';
    }

    static @Nullable String resolveArgValue(@NonNull FlectoneMiniMessage engine,
                                            @NonNull TagResolver extraResolver,
                                            @NonNull OpenTagOp op,
                                            int argIndex) {
        String rawArg = op.arguments.get(argIndex);
        if (rawArg.indexOf('<') < 0) return rawArg;

        boolean unquoted = (op.unquotedDynamicArgMask & (1 << argIndex)) != 0;
        boolean isLastArg = argIndex == op.arguments.size() - 1;
        String singleName = op.singleDynamicArgTagName(argIndex);
        if (singleName != null) {
            Tag tag = resolveZeroArg(engine, extraResolver, singleName);
            if (tag == UNSUPPORTED_SENTINEL) {
                return null;
            }
            if (tag instanceof PreProcess preProcess) {
                String val = preProcess.value();
                if (val.indexOf('<') < 0) {
                    if (unquoted && !isSafeUnquotedPreProcessValue(val, isLastArg)) {
                        return null;
                    }
                    return val;
                }
            } else {
                return unquoted ? null : rawArg;
            }
        }

        return unquoted
                ? engine.resolveUnquotedPreProcessString(rawArg, extraResolver, isLastArg)
                : engine.resolvePreProcessString(rawArg, extraResolver);
    }

    static @Nullable Tag resolveDynamicArgs(@NonNull FlectoneMiniMessage engine,
                                            @NonNull TagResolver extraResolver,
                                            @NonNull OpenTagOp op) {
        int size = op.arguments.size();
        ArgumentQueue queue;
        if (size == 0) {
            queue = CompiledTemplate.EMPTY_QUEUE;
        } else if (size == 1) {
            String v0 = resolveArgValue(engine, extraResolver, op, 0);
            if (v0 == null) return UNSUPPORTED_SENTINEL;
            queue = new SingleArgQueue(CompiledTemplate.createArgument(v0));
        } else if (size == 2) {
            String v0 = resolveArgValue(engine, extraResolver, op, 0);
            if (v0 == null) return UNSUPPORTED_SENTINEL;
            String v1 = resolveArgValue(engine, extraResolver, op, 1);
            if (v1 == null) return UNSUPPORTED_SENTINEL;
            queue = new TwoArgQueue(CompiledTemplate.createArgument(v0), CompiledTemplate.createArgument(v1));
        } else {
            List<Tag.Argument> resolved = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                String v = resolveArgValue(engine, extraResolver, op, i);
                if (v == null) return UNSUPPORTED_SENTINEL;
                resolved.add(CompiledTemplate.createArgument(v));
            }
            queue = new CompiledTemplate.ListArgumentQueue(resolved);
        }

        Tag tag = resolveWithQueue(engine, extraResolver, op.name, queue);
        if (tag == null && op.unquotedDynamicArgMask != 0) {
            return UNSUPPORTED_SENTINEL;
        }
        return tag;
    }

    static @Nullable Component resolveStrayCustomClose(@NonNull FlectoneMiniMessage engine,
                                                       @NonNull TagResolver extraResolver,
                                                       @NonNull RenderOptions options,
                                                       @NonNull String name,
                                                       @NonNull Component rawComp) {
        if (!hasTag(engine, extraResolver, name)) {
            Predicate<String> missingPredicate = options.missingTagPredicate();
            if (missingPredicate != null && missingPredicate.test(name)) {
                if (options.ignoreStraySelfClosingTags()) return null;
                Tag replacement = options.missingTagReplacement();
                if (replacement instanceof Inserting inserting && !inserting.allowsChildren()) {
                    return rawComp;
                }
                return null;
            }
            return rawComp;
        }

        Tag tag = resolveZeroArg(engine, extraResolver, name);
        if (tag == UNSUPPORTED_SENTINEL) return TRAP_SENTINEL;
        if (tag == ParserDirective.RESET) return null;
        if (options.ignoreStraySelfClosingTags() && tag instanceof Inserting inserting && !inserting.allowsChildren()) {
            return null;
        }
        return rawComp;
    }

    static boolean matchesFallbackTrigger(@NonNull FlectoneMiniMessage engine,
                                          @NonNull TagResolver extraResolver,
                                          @Nullable OpenTagOp triggerOp,
                                          byte triggerKind) {
        if (triggerOp == null || triggerKind == TemplateRenderer.FALLBACK_NONE) {
            return false;
        }

        FlectoneMiniMessage.ResolverSlot slot = engine.resolverSlot();
        TagResolver prevBase = slot.base;
        TagResolver prevExtra = slot.extra;
        slot.base = engine.defaultTags();
        slot.extra = extraResolver;
        try {
            Tag tag = triggerOp.arguments.isEmpty()
                    ? resolveZeroArg(engine, extraResolver, triggerOp.name)
                    : resolveStaticArgs(engine, extraResolver, triggerOp.name, triggerOp.staticArgs());
            if (triggerKind == TemplateRenderer.FALLBACK_MODIFYING) {
                return tag instanceof Modifying && tag != UNSUPPORTED_SENTINEL;
            }
            if (triggerKind == TemplateRenderer.FALLBACK_PREPROCESS_UNCLOSED) {
                return tag instanceof PreProcess;
            }
            return false;
        } finally {
            slot.base = prevBase;
            slot.extra = prevExtra;
        }
    }

    private static @Nullable Tag resolveWithQueue(@NonNull FlectoneMiniMessage engine,
                                                  @NonNull TagResolver extraResolver,
                                                  @NonNull String name,
                                                  @NonNull ArgumentQueue queue) {
        Context ctx = engine.context();
        try {
            if (extraResolver != TagResolver.empty() && extraResolver.has(name)) {
                Tag tag = extraResolver.resolve(name, queue, ctx);
                if (tag != null) return tag;
                queue.reset();
            }

            TagResolver defaults = engine.defaultTags();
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

    static boolean hasTag(@NonNull FlectoneMiniMessage engine,
                          @NonNull TagResolver extraResolver,
                          @NonNull String name) {
        if (extraResolver != TagResolver.empty() && extraResolver.has(name)) {
            return true;
        }
        TagResolver defaults = engine.defaultTags();
        return defaults != TagResolver.empty() && defaults.has(name);
    }

    /**
     * Resolves an unresolved tag according to {@link RenderOptions#missingTagPredicate()} and
     * {@link RenderOptions#missingTagReplacement()}, or returns {@code rawComp} if unmatched.
     */
    static @Nullable Component resolveMissingOrRaw(@NonNull RenderOptions options,
                                                   @NonNull String name,
                                                   @NonNull Component rawComp) {
        Predicate<String> pred = options.missingTagPredicate();
        if (pred != null && pred.test(name)) {
            Tag replacement = options.missingTagReplacement();
            if (replacement instanceof Inserting ins && !ins.allowsChildren()) {
                return ins.value();
            }
            return TRAP_SENTINEL;
        }
        return rawComp;
    }

    /**
     * Extracts the component from a resolved leaf-inserting tag, or {@link #TRAP_SENTINEL} on mismatch.
     */
    static @Nullable Component extractLeafInserting(@Nullable Tag tag, boolean selfClosing) {
        if (tag instanceof Inserting inserting && (selfClosing || !inserting.allowsChildren())) {
            return inserting.value();
        }
        return TRAP_SENTINEL;
    }

    /**
     * Extracts a plain-text {@link PreProcess} tag (zero templateCache lookup when no {@code <} or {@code \}),
     * or {@link #TRAP_SENTINEL} if the tag is not plain-text {@link PreProcess}.
     */
    static @Nullable Component extractPreProcessPlain(@Nullable Tag tag) {
        if (tag instanceof PreProcess preProcess) {
            String value = preProcess.value();
            if (value.isEmpty()) return null;
            if (value.indexOf('<') < 0 && value.indexOf('\\') < 0) {
                return Component.text(value);
            }
        }
        return TRAP_SENTINEL;
    }

    /**
     * Flexible leaf slot supporting {@link Inserting} leaves, plain-text {@link PreProcess},
     * and unresolved/missing-stripped tags (e.g. FlectonePulse {@code <delete>}, {@code <player>}, {@code <stream>}).
     */
    static @Nullable Component extractFlexLeaf(@Nullable Tag tag,
                                               boolean selfClosing,
                                               @NonNull RenderOptions options,
                                               @NonNull String name,
                                               @NonNull Component rawComp) {
        if (tag == null) {
            return resolveMissingOrRaw(options, name, rawComp);
        }
        if (tag instanceof Inserting inserting && (selfClosing || !inserting.allowsChildren())) {
            return inserting.value();
        }
        if (tag instanceof PreProcess preProcess) {
            String value = preProcess.value();
            if (value.isEmpty()) return null;
            if (value.indexOf('<') < 0 && value.indexOf('\\') < 0) {
                return Component.text(value);
            }
        }
        return TRAP_SENTINEL;
    }

    /**
     * Renders an {@link Inserting} container frame (both empty-style frames like {@code <world>} and
     * component frames like {@code <message>}/{@code <sprite_or>}/{@code <padding>}), and also gracefully
     * handles {@code selfClosingInserting} leaves (e.g. {@code EMPTY_TAG} on Bedrock) or missing-stripped tags.
     */
    static @Nullable Component buildInsertingContainer(@Nullable Tag tag,
                                                       boolean selfClosing,
                                                       @NonNull RenderOptions options,
                                                       @NonNull String name,
                                                       @NonNull Component rawComp,
                                                       Component @NonNull ... rawChildren) {
        if (tag == null) {
            Component fallback = resolveMissingOrRaw(options, name, rawComp);
            if (fallback == TRAP_SENTINEL) return TRAP_SENTINEL;
            return prependAndBuild(fallback, rawChildren);
        }
        if (!(tag instanceof Inserting inserting)) {
            return TRAP_SENTINEL;
        }
        Component base = inserting.value();
        if (selfClosing || !inserting.allowsChildren()) {
            return prependAndBuild(base, rawChildren);
        }
        if (isEmptyLeafText(base)) {
            return buildFrameN(base.style(), rawChildren);
        }
        List<Component> children = collectNormalized(Style.empty(), rawChildren);
        if (children.isEmpty()) {
            return base;
        }
        List<Component> baseChildren = base.children();
        if (baseChildren.isEmpty()) {
            return base.children(children);
        }
        List<Component> merged = new ArrayList<>(baseChildren.size() + children.size());
        merged.addAll(baseChildren);
        merged.addAll(children);
        return base.children(merged);
    }

    private static @Nullable Component prependAndBuild(@Nullable Component leading, Component @NonNull [] rawChildren) {
        if (rawChildren.length == 0) {
            return leading;
        }
        if (leading == null || isUnstyledEmptyLeaf(leading)) {
            return buildFrameN(Style.empty(), rawChildren);
        }
        Component[] all = new Component[rawChildren.length + 1];
        all[0] = leading;
        System.arraycopy(rawChildren, 0, all, 1, rawChildren.length);
        return buildFrameN(Style.empty(), all);
    }

    static boolean matchesPreProcessValue(@Nullable Tag tag, @NonNull String expectedValue) {
        return tag instanceof PreProcess preProcess && expectedValue.equals(preProcess.value());
    }

    /**
     * Conservative dynamic {@link PreProcess} frame handler supporting:
     * <ul>
     *   <li>empty string {@code ""}</li>
     *   <li>1 or more opening {@link StyleTag}s (e.g. {@code <#FF5555>}, {@code <bold><gold>})</li>
     *   <li>single opening {@link GradientTag} (Java standard or Bedrock {@code BEDROCK_GRADIENT_TAG} override!)</li>
     *   <li>single opening {@link RainbowTag}</li>
     * </ul>
     * Returns {@link #TRAP_SENTINEL} for any other structure so the caller traps to Tier 0.
     */
    static @Nullable Component applyDynamicPreProcessFrame(@NonNull FlectoneMiniMessage engine,
                                                           @NonNull TagResolver extraResolver,
                                                           @Nullable Tag tag,
                                                           @NonNull RenderOptions options,
                                                           String @NonNull [] forbiddenCloseNames,
                                                           Component @NonNull ... rawChildren) {
        if (!(tag instanceof PreProcess preProcess)) {
            return TRAP_SENTINEL;
        }
        String value = preProcess.value();
        if (value.isEmpty()) {
            return buildFrameN(Style.empty(), rawChildren);
        }

        CompiledTemplate compiled = engine.compile(value);
        List<TemplateOp> ops = compiled.ops;
        int opCount = ops.size();
        if (opCount == 0) {
            return TRAP_SENTINEL;
        }

        int fastMask = StandardTagIndex.fastStandardTagsMask(engine.defaultTags(), extraResolver);

        if (opCount == 1 && ops.getFirst() instanceof OpenTagOp open && !open.selfClosing && open.standardTag != null) {
            if (isForbiddenClose(open.name, forbiddenCloseNames)) {
                return TRAP_SENTINEL;
            }

            if (open.compiled instanceof StyleTag styleTag) {
                if (!isSingleStandardOwned(engine, extraResolver, fastMask, open.name, open.standardTag)) {
                    return TRAP_SENTINEL;
                }
                return buildFrameN(styleTag.style(), rawChildren);
            }

            if (open.compiled instanceof GradientTag gradient) {
                if (options.preserveOpenColorTags()) {
                    return TRAP_SENTINEL;
                }
                if (isSingleStandardOwned(engine, extraResolver, fastMask, open.name, StandardTag.GRADIENT)) {
                    return buildGradient(gradient.normalizedColors(), gradient.normalizedPhase(), rawChildren);
                }
                // Bedrock override (BEDROCK_GRADIENT_TAG returning Tag.styling(hex) or EMPTY_TAG)
                Tag customGrad = resolveStaticArgs(engine, extraResolver, open.name, open.staticArgs());
                return applyCustomGradientOverride(customGrad, rawChildren);
            }

            if (open.compiled instanceof RainbowTag rainbow) {
                if (options.preserveOpenColorTags()) {
                    return TRAP_SENTINEL;
                }
                if (!isSingleStandardOwned(engine, extraResolver, fastMask, open.name, StandardTag.RAINBOW)) {
                    return TRAP_SENTINEL;
                }
                return buildRainbow(rainbow.reversed(), rainbow.dividedPhase(), rawChildren);
            }
            return TRAP_SENTINEL;
        }

        // Multi-style PreProcess (e.g. "<bold><gold>" from legacy "&l&6"): apply inner-to-outer styles!
        Style merged = Style.empty();
        for (int i = opCount - 1; i >= 0; i--) {
            if (!(ops.get(i) instanceof OpenTagOp open)
                    || open.selfClosing
                    || open.standardTag == null
                    || !(open.compiled instanceof StyleTag styleTag)
                    || isForbiddenClose(open.name, forbiddenCloseNames)
                    || !isSingleStandardOwned(engine, extraResolver, fastMask, open.name, open.standardTag)) {
                return TRAP_SENTINEL;
            }
            merged = merged.isEmpty()
                    ? styleTag.style()
                    : merged.merge(styleTag.style(), Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        }
        return buildFrameN(merged, rawChildren);
    }

    /**
     * Java/Bedrock polymorphic {@code <gradient>} node: uses fast {@link GradientColorizer} when
     * {@link StandardTag#GRADIENT} is standard-owned, or invokes Bedrock's custom gradient resolver
     * (e.g. {@code BEDROCK_GRADIENT_TAG}) without trapping!
     */
    static @Nullable Component buildJavaOrBedrockGradient(@NonNull FlectoneMiniMessage engine,
                                                          @NonNull TagResolver extraResolver,
                                                          @NonNull OpenTagOp op,
                                                          TextColor @NonNull [] colors,
                                                          double phase,
                                                          @NonNull RenderOptions options,
                                                          Component @NonNull ... rawChildren) {
        if (options.preserveOpenColorTags()) {
            return TRAP_SENTINEL;
        }
        int fastMask = StandardTagIndex.fastStandardTagsMask(engine.defaultTags(), extraResolver);
        if ((fastMask & GRADIENT_BIT) != 0
                || StandardTagIndex.isStandardOwner(engine.defaultTags(), extraResolver, op.name, StandardTag.GRADIENT)) {
            return buildGradient(colors, phase, rawChildren);
        }
        Tag custom = resolveStaticArgs(engine, extraResolver, op.name, op.staticArgs());
        return applyCustomGradientOverride(custom, rawChildren);
    }

    private static @Nullable Component applyCustomGradientOverride(@Nullable Tag customGrad, Component @NonNull [] rawChildren) {
        if (customGrad instanceof Inserting ins) {
            Component val = ins.value();
            if (!ins.allowsChildren()) {
                return prependAndBuild(val, rawChildren);
            }
            if (isEmptyLeafText(val)) {
                return buildFrameN(val.style(), rawChildren);
            }
        }
        return TRAP_SENTINEL;
    }

    private static boolean isForbiddenClose(@NonNull String name, String @NonNull [] forbidden) {
        for (int i = 0; i < forbidden.length; i++) {
            if (name.equals(forbidden[i])) return true;
        }
        return false;
    }

    private static boolean isSingleStandardOwned(@NonNull FlectoneMiniMessage engine,
                                                 @NonNull TagResolver extraResolver,
                                                 int fastMask,
                                                 @NonNull String name,
                                                 @NonNull StandardTag tag) {
        return (fastMask & StandardTagIndex.bit(tag)) != 0
                || StandardTagIndex.isStandardOwner(engine.defaultTags(), extraResolver, name, tag);
    }

    /**
     * Resolves a static {@code <click:run_command:...>} style, honoring {@link RenderOptions#runCommandClickHandler()}
     * with a zero-allocation fast path for both {@code null} and the cached monomorphic handler.
     */
    static @Nullable Style resolveStaticRunCommandStyle(@NonNull String command,
                                                        @Nullable Style standardStyle,
                                                        @Nullable Function<String, ClickEvent<?>> cachedHandler,
                                                        @Nullable Style cachedCustomStyle,
                                                        @NonNull RenderOptions options) {
        Function<String, ClickEvent<?>> handler = options.runCommandClickHandler();
        if (handler == null) {
            return standardStyle;
        }
        if (handler == cachedHandler && cachedCustomStyle != null) {
            return cachedCustomStyle;
        }
        ClickEvent<?> ev = handler.apply(command);
        return ev == null ? null : Style.style(ev);
    }

    /**
     * Dynamic {@code <click>} style resolver honoring both {@link PreProcess} argument expansion
     * and {@link RenderOptions#runCommandClickHandler()}.
     */
    static @Nullable Style resolveDynamicClickStyle(@NonNull FlectoneMiniMessage engine,
                                                    @NonNull TagResolver extraResolver,
                                                    @NonNull OpenTagOp op,
                                                    @NonNull String action,
                                                    @NonNull RenderOptions options) {
        String val = resolveArgValue(engine, extraResolver, op, 1);
        if (val == null) return null;
        String nbt = null;
        if (op.arguments.size() >= 3) {
            nbt = resolveArgValue(engine, extraResolver, op, 2);
            if (nbt == null) return null;
        }
        ClickEvent<?> event = TemplateCompiler.buildClickEvent(action, val, nbt, options.runCommandClickHandler());
        return event == null ? null : Style.style(event);
    }

    static @NonNull Style hoverStyle(@Nullable Component hoverBody) {
        return Style.style(HoverEvent.showText(hoverBody == null ? Component.empty() : hoverBody));
    }

    static @Nullable Component buildGradient(TextColor @NonNull [] colors, double phase, Component @NonNull ... rawChildren) {
        return buildColorized(new GradientColorizer(colors, phase), rawChildren);
    }

    static @Nullable Component buildRainbow(boolean reversed, double dividedPhase, Component @NonNull ... rawChildren) {
        return buildColorized(new RainbowColorizer(reversed, dividedPhase), rawChildren);
    }

    private static @Nullable Component buildColorized(@NonNull Colorizer colorizer, Component @NonNull [] rawChildren) {
        List<Component> normalized = collectNormalized(Style.empty(), rawChildren);
        if (normalized.isEmpty()) return null;

        int size = ColorTransform.sizeOf(normalized);
        if (size <= 0) {
            return normalized.size() == 1 ? normalized.getFirst() : Component.text("", Style.empty()).children(normalized);
        }

        colorizer.init(size);
        List<Component> colored = new ArrayList<>(Math.max(4, size));
        ColorTransform.applyInto(normalized, colorizer, colored);

        if (colored.isEmpty()) return null;
        if (colored.size() == 1) return colored.getFirst();
        return Component.text("", Style.empty()).children(colored);
    }

    static @NonNull Component trap(@NonNull FlectoneMiniMessage engine,
                                   @NonNull CompiledTemplate template,
                                   @NonNull TagResolver extraResolver,
                                   @NonNull RenderOptions options,
                                   @NonNull TrapReason reason) {
        TemplateProfile profile = template.profile;
        if (profile != null && profile.recordTrap(reason, engine.metrics)) {
            profile.deoptimizeToConservative(engine);
        }
        return engine.deserializeAfterTrap(template, extraResolver, options, reason);
    }

    // ---- Exact Frame.addChild + Frame.build equivalents (zero-ArrayList fast paths) ----

    static @NonNull Component nonNull(@Nullable Component component) {
        return component == null ? Component.empty() : component;
    }

    static @Nullable Component buildFrame1(@NonNull Style style, @Nullable Component c0) {
        Component n0 = normalizeChild(style, c0);
        if (n0 == null) {
            return style.isEmpty() ? null : Component.text("", style);
        }
        return mergeFrameStyle(n0, style);
    }

    static @Nullable Component buildFrame2(@NonNull Style style, @Nullable Component c0, @Nullable Component c1) {
        Component n0 = normalizeChild(style, c0);
        Component n1 = normalizeChild(style, c1);

        if (n0 == null) {
            return n1 == null
                    ? (style.isEmpty() ? null : Component.text("", style))
                    : mergeFrameStyle(n1, style);
        }
        if (n1 == null) {
            return mergeFrameStyle(n0, style);
        }

        if (isEmptyLeafText(n1)) {
            Component only = isEmptyLeafText(n0) ? Component.empty() : n0;
            return mergeFrameStyle(only, style);
        }
        if (isEmptyLeafText(n0)) {
            return mergeFrameStyle(n1, style);
        }
        if (canJoinText(n0, n1)) {
            return mergeFrameStyle(joinText((TextComponent) n0, (TextComponent) n1), style);
        }

        return finalizeTwo(style, n0, n1);
    }

    static @Nullable Component buildFrame3(@NonNull Style style,
                                           @Nullable Component c0,
                                           @Nullable Component c1,
                                           @Nullable Component c2) {
        Component n0 = normalizeChild(style, c0);
        Component n1 = normalizeChild(style, c1);
        Component n2 = normalizeChild(style, c2);

        Component a = null;
        Component b = null;
        Component c = null;
        int count = 0;

        if (n0 != null) {
            a = n0;
            count = 1;
        }

        if (n1 != null) {
            if (count == 0) {
                a = n1;
                count = 1;
            } else if (isEmptyLeafText(n1)) {
                if (isEmptyLeafText(a)) a = Component.empty();
            } else if (isEmptyLeafText(a)) {
                a = n1;
            } else if (canJoinText(a, n1)) {
                a = joinText((TextComponent) a, (TextComponent) n1);
            } else {
                b = n1;
                count = 2;
            }
        }

        if (n2 != null) {
            if (count == 0) {
                a = n2;
                count = 1;
            } else if (count == 1) {
                if (isEmptyLeafText(n2)) {
                    if (isEmptyLeafText(a)) a = Component.empty();
                } else if (isEmptyLeafText(a)) {
                    a = n2;
                } else if (canJoinText(a, n2)) {
                    a = joinText((TextComponent) a, (TextComponent) n2);
                } else {
                    b = n2;
                    count = 2;
                }
            } else if (!isEmptyLeafText(n2)) {
                if (canJoinText(b, n2)) {
                    b = joinText((TextComponent) b, (TextComponent) n2);
                } else {
                    c = n2;
                    count = 3;
                }
            }
        }

        if (count == 0) return style.isEmpty() ? null : Component.text("", style);
        if (count == 1) return mergeFrameStyle(a, style);
        if (count == 2) return finalizeTwo(style, a, b);
        return finalizeThree(style, a, b, c);
    }

    static @Nullable Component buildFrame4(@NonNull Style style,
                                           @Nullable Component c0,
                                           @Nullable Component c1,
                                           @Nullable Component c2,
                                           @Nullable Component c3) {
        Component n0 = normalizeChild(style, c0);
        Component n1 = normalizeChild(style, c1);
        Component n2 = normalizeChild(style, c2);
        Component n3 = normalizeChild(style, c3);

        Component a = null;
        Component b = null;
        Component c = null;
        Component d = null;
        int count = 0;

        if (n0 != null) {
            a = n0;
            count = 1;
        }

        if (n1 != null) {
            if (count == 0) {
                a = n1;
                count = 1;
            } else if (isEmptyLeafText(n1)) {
                if (isEmptyLeafText(a)) a = Component.empty();
            } else if (isEmptyLeafText(a)) {
                a = n1;
            } else if (canJoinText(a, n1)) {
                a = joinText((TextComponent) a, (TextComponent) n1);
            } else {
                b = n1;
                count = 2;
            }
        }

        if (n2 != null) {
            if (count == 0) {
                a = n2;
                count = 1;
            } else if (count == 1) {
                if (isEmptyLeafText(n2)) {
                    if (isEmptyLeafText(a)) a = Component.empty();
                } else if (isEmptyLeafText(a)) {
                    a = n2;
                } else if (canJoinText(a, n2)) {
                    a = joinText((TextComponent) a, (TextComponent) n2);
                } else {
                    b = n2;
                    count = 2;
                }
            } else if (!isEmptyLeafText(n2)) {
                if (canJoinText(b, n2)) {
                    b = joinText((TextComponent) b, (TextComponent) n2);
                } else {
                    c = n2;
                    count = 3;
                }
            }
        }

        if (n3 != null) {
            if (count == 0) {
                a = n3;
                count = 1;
            } else if (count == 1) {
                if (isEmptyLeafText(n3)) {
                    if (isEmptyLeafText(a)) a = Component.empty();
                } else if (isEmptyLeafText(a)) {
                    a = n3;
                } else if (canJoinText(a, n3)) {
                    a = joinText((TextComponent) a, (TextComponent) n3);
                } else {
                    b = n3;
                    count = 2;
                }
            } else if (count == 2) {
                if (!isEmptyLeafText(n3)) {
                    if (canJoinText(b, n3)) {
                        b = joinText((TextComponent) b, (TextComponent) n3);
                    } else {
                        c = n3;
                        count = 3;
                    }
                }
            } else if (!isEmptyLeafText(n3)) {
                if (canJoinText(c, n3)) {
                    c = joinText((TextComponent) c, (TextComponent) n3);
                } else {
                    d = n3;
                    count = 4;
                }
            }
        }

        if (count == 0) return style.isEmpty() ? null : Component.text("", style);
        if (count == 1) return mergeFrameStyle(a, style);
        if (count == 2) return finalizeTwo(style, a, b);
        if (count == 3) return finalizeThree(style, a, b, c);
        return finalizeFour(style, a, b, c, d);
    }

    static @Nullable Component buildFrameN(@NonNull Style style, Component @NonNull [] rawChildren) {
        List<Component> children = collectNormalized(style, rawChildren);
        if (children.isEmpty()) {
            return style.isEmpty() ? null : Component.text("", style);
        }
        if (children.size() == 1) {
            return mergeFrameStyle(children.getFirst(), style);
        }
        if (children.size() == 2) {
            return finalizeTwo(style, children.get(0), children.get(1));
        }
        if (children.size() == 3) {
            return finalizeThree(style, children.get(0), children.get(1), children.get(2));
        }
        if (children.size() == 4) {
            return finalizeFour(style, children.get(0), children.get(1), children.get(2), children.get(3));
        }
        return finalizeList(style, children);
    }

    private static @NonNull List<Component> collectNormalized(@NonNull Style style, Component @NonNull [] rawChildren) {
        List<Component> children = new ArrayList<>(rawChildren.length);
        for (int i = 0; i < rawChildren.length; i++) {
            Component child = normalizeChild(style, rawChildren[i]);
            if (child == null) continue;

            if (children.isEmpty()) {
                children.add(child);
                continue;
            }
            if (isEmptyLeafText(child)) {
                if (children.size() == 1 && isEmptyLeafText(children.getFirst())) {
                    children.set(0, Component.empty());
                }
                continue;
            }
            if (children.size() == 1 && isEmptyLeafText(children.getFirst())) {
                children.set(0, child);
                continue;
            }
            int lastIdx = children.size() - 1;
            Component prev = children.get(lastIdx);
            if (canJoinText(prev, child)) {
                children.set(lastIdx, joinText((TextComponent) prev, (TextComponent) child));
                continue;
            }
            children.add(child);
        }
        return children;
    }

    private static @NonNull Component finalizeTwo(@NonNull Style style, @NonNull Component c0, @NonNull Component c1) {
        if (c0 instanceof TextComponent leadingText && !(c0 instanceof VirtualComponent) && leadingText.style().isEmpty()) {
            List<Component> leadingChildren = leadingText.children();
            if (leadingChildren.isEmpty()) {
                return Component.text(leadingText.content(), style).children(List.of(c1));
            }
            List<Component> hoisted = new ArrayList<>(leadingChildren.size() + 1);
            hoisted.addAll(leadingChildren);
            hoisted.add(c1);
            return Component.text(leadingText.content(), style).children(hoisted);
        }
        return Component.text("", style).children(List.of(c0, c1));
    }

    private static @NonNull Component finalizeThree(@NonNull Style style,
                                                    @NonNull Component c0,
                                                    @NonNull Component c1,
                                                    @NonNull Component c2) {
        if (c0 instanceof TextComponent leadingText && !(c0 instanceof VirtualComponent) && leadingText.style().isEmpty()) {
            List<Component> leadingChildren = leadingText.children();
            if (leadingChildren.isEmpty()) {
                return Component.text(leadingText.content(), style).children(List.of(c1, c2));
            }
            List<Component> hoisted = new ArrayList<>(leadingChildren.size() + 2);
            hoisted.addAll(leadingChildren);
            hoisted.add(c1);
            hoisted.add(c2);
            return Component.text(leadingText.content(), style).children(hoisted);
        }
        return Component.text("", style).children(List.of(c0, c1, c2));
    }

    private static @NonNull Component finalizeFour(@NonNull Style style,
                                                   @NonNull Component c0,
                                                   @NonNull Component c1,
                                                   @NonNull Component c2,
                                                   @NonNull Component c3) {
        if (c0 instanceof TextComponent leadingText && !(c0 instanceof VirtualComponent) && leadingText.style().isEmpty()) {
            List<Component> leadingChildren = leadingText.children();
            if (leadingChildren.isEmpty()) {
                return Component.text(leadingText.content(), style).children(List.of(c1, c2, c3));
            }
            List<Component> hoisted = new ArrayList<>(leadingChildren.size() + 3);
            hoisted.addAll(leadingChildren);
            hoisted.add(c1);
            hoisted.add(c2);
            hoisted.add(c3);
            return Component.text(leadingText.content(), style).children(hoisted);
        }
        return Component.text("", style).children(List.of(c0, c1, c2, c3));
    }

    private static @NonNull Component finalizeList(@NonNull Style style, @NonNull List<Component> children) {
        Component leading = children.getFirst();
        if (leading instanceof TextComponent leadingText && !(leading instanceof VirtualComponent) && leadingText.style().isEmpty()) {
            List<Component> leadingChildren = leadingText.children();
            if (leadingChildren.isEmpty()) {
                return Component.text(leadingText.content(), style).children(children.subList(1, children.size()));
            }
            List<Component> hoisted = new ArrayList<>(leadingChildren.size() + children.size() - 1);
            hoisted.addAll(leadingChildren);
            hoisted.addAll(children.subList(1, children.size()));
            return Component.text(leadingText.content(), style).children(hoisted);
        }
        return Component.text("", style).children(children);
    }

    private static @Nullable Component normalizeChild(@NonNull Style frameStyle, @Nullable Component child) {
        if (child == null || isUnstyledEmptyLeaf(child)) return null;

        if (!frameStyle.isEmpty() && child instanceof TextComponent tc && !(child instanceof VirtualComponent)) {
            if (tc.style().equals(frameStyle)) {
                child = tc.style(Style.empty());
                if (isUnstyledEmptyLeaf(child)) return null;
            }
        }
        return child;
    }

    private static @NonNull Component mergeFrameStyle(@NonNull Component child, @NonNull Style frameStyle) {
        if (frameStyle.isEmpty()) return child;

        Style childStyle = child.style();
        if (childStyle.isEmpty()) return child.style(frameStyle);

        return child.style(childStyle.merge(frameStyle, Style.Merge.Strategy.IF_ABSENT_ON_TARGET));
    }

    private static boolean isEmptyLeafText(@NonNull Component component) {
        return component instanceof TextComponent tc
                && !(component instanceof VirtualComponent)
                && tc.content().isEmpty()
                && tc.children().isEmpty();
    }

    private static boolean isUnstyledEmptyLeaf(@NonNull Component component) {
        return isEmptyLeafText(component) && component.style().isEmpty();
    }

    private static boolean canJoinText(@NonNull Component left, @NonNull Component right) {
        return left instanceof TextComponent leftText
                && !(left instanceof VirtualComponent)
                && leftText.children().isEmpty()
                && right instanceof TextComponent rightText
                && !(right instanceof VirtualComponent)
                && leftText.style().equals(rightText.style());
    }

    private static @NonNull TextComponent joinText(@NonNull TextComponent left, @NonNull TextComponent right) {
        String combined = left.content() + right.content();
        List<Component> rightChildren = right.children();
        return rightChildren.isEmpty()
                ? Component.text(combined, left.style())
                : Component.text(combined, left.style()).children(rightChildren);
    }

    static final class SingleArgQueue implements ArgumentQueue {

        private final Tag.Argument arg;
        private boolean consumed;

        SingleArgQueue(Tag.@NonNull Argument arg) {
            this.arg = arg;
        }

        @Override
        public Tag.@NonNull Argument pop() {
            if (consumed) {
                throw new IllegalStateException("Missing argument for this tag!");
            }
            consumed = true;
            return arg;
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

    static final class TwoArgQueue implements ArgumentQueue {

        private final Tag.Argument arg0;
        private final Tag.Argument arg1;
        private int pointer;

        TwoArgQueue(Tag.@NonNull Argument arg0, Tag.@NonNull Argument arg1) {
            this.arg0 = arg0;
            this.arg1 = arg1;
        }

        @Override
        public Tag.@NonNull Argument pop() {
            if (pointer == 0) {
                pointer = 1;
                return arg0;
            }
            if (pointer == 1) {
                pointer = 2;
                return arg1;
            }
            throw new IllegalStateException("Missing argument for this tag!");
        }

        @Override
        public Tag.@NonNull Argument popOr(@NonNull String errorMessage) {
            if (pointer == 0) {
                pointer = 1;
                return arg0;
            }
            if (pointer == 1) {
                pointer = 2;
                return arg1;
            }
            throw new IllegalStateException(errorMessage);
        }

        @Override
        public Tag.@NonNull Argument popOr(@NonNull Supplier<String> errorMessage) {
            if (pointer == 0) {
                pointer = 1;
                return arg0;
            }
            if (pointer == 1) {
                pointer = 2;
                return arg1;
            }
            throw new IllegalStateException(errorMessage.get());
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

}
