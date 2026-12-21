package net.flectone.minimessage;

import net.flectone.minimessage.CompiledTemplate.ClickTag;
import net.flectone.minimessage.CompiledTemplate.CloseTagOp;
import net.flectone.minimessage.CompiledTemplate.CompiledTag;
import net.flectone.minimessage.CompiledTemplate.GradientTag;
import net.flectone.minimessage.CompiledTemplate.HoverTag;
import net.flectone.minimessage.CompiledTemplate.InvalidTag;
import net.flectone.minimessage.CompiledTemplate.ListArgumentQueue;
import net.flectone.minimessage.CompiledTemplate.LiteralOp;
import net.flectone.minimessage.CompiledTemplate.NewlineTag;
import net.flectone.minimessage.CompiledTemplate.OpenTagOp;
import net.flectone.minimessage.CompiledTemplate.RainbowTag;
import net.flectone.minimessage.CompiledTemplate.ResetTag;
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
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.MiniMessage;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Renders a {@link CompiledTemplate} directly into an Adventure {@link Component} tree.
 *
 * <p>Returns {@code null} if an unsupported feature (such as a custom {@link Modifying} tag)
 * is encountered so the caller can fall back to Adventure's {@link MiniMessage}.</p>
 */
final class TemplateRenderer {

    private static final int MAX_PREPROCESS_DEPTH = 10;

    static final byte FALLBACK_NONE = 0;
    static final byte FALLBACK_MODIFYING = 1;
    static final byte FALLBACK_PREPROCESS_UNCLOSED = 2;

    private final TagResolver resolver;
    private final int fastTagsMask;
    private final MiniMessage fallbackMiniMessage;
    private final Context context;
    private final Function<String, CompiledTemplate> templateLookup;
    private final RenderOptions options;
    private final @Nullable TemplateProfile profile;
    private final int maxPreProcessDepth;

    private final StringBuilder text = new StringBuilder();
    private final List<Frame> stack = new ArrayList<>();
    private int resetDepth = 1;
    private int preProcessDepth;
    private boolean unsupported;
    private @Nullable OpenTagOp fallbackTriggerOp;
    private byte fallbackTriggerKind;
    private @NonNull FallbackCause fallbackCause = FallbackCause.OTHER;

    TemplateRenderer(@NonNull TagResolver resolver,
                     int fastTagsMask,
                     @NonNull MiniMessage fallbackMiniMessage,
                     @NonNull Context context,
                     @NonNull Function<String, CompiledTemplate> templateLookup,
                     @NonNull RenderOptions options,
                     @Nullable TemplateProfile profile) {
        this(resolver, fastTagsMask, fallbackMiniMessage, context, templateLookup, options, profile,
                FlectoneMiniMessageProperties.DEFAULTS.maxPreprocessDepth());
    }

    TemplateRenderer(@NonNull TagResolver resolver,
                     int fastTagsMask,
                     @NonNull MiniMessage fallbackMiniMessage,
                     @NonNull Context context,
                     @NonNull Function<String, CompiledTemplate> templateLookup,
                     @NonNull RenderOptions options,
                     @Nullable TemplateProfile profile,
                     int maxPreProcessDepth) {
        this.resolver = resolver;
        this.fastTagsMask = fastTagsMask;
        this.fallbackMiniMessage = fallbackMiniMessage;
        this.context = context;
        this.templateLookup = templateLookup;
        this.options = options;
        this.profile = profile;
        this.maxPreProcessDepth = Math.max(1, maxPreProcessDepth);
        this.stack.add(Frame.styleFrame(null, List.of(), Style.empty()));
    }

    @Nullable String modifyingTagName() {
        return fallbackTriggerKind == FALLBACK_MODIFYING && fallbackTriggerOp != null ? fallbackTriggerOp.name : null;
    }

    @Nullable OpenTagOp fallbackTriggerOp() {
        return fallbackTriggerOp;
    }

    byte fallbackTriggerKind() {
        return fallbackTriggerKind;
    }

    @NonNull FallbackCause fallbackCause() {
        return fallbackCause;
    }

    private void markUnsupported(@NonNull FallbackCause cause) {
        if (!unsupported) {
            this.fallbackCause = cause;
            this.unsupported = true;
        }
    }

    @Nullable Component render(@NonNull CompiledTemplate template) {
        Component plain = template.plainComponent();
        if (plain != null) {
            return plain;
        }

        executeOps(template.ops());
        if (unsupported) return null;

        flushText();
        while (stack.size() > 1) {
            closeTop(true);
        }

        Component result = stack.getFirst().build();
        return result == null ? Component.empty() : result;
    }

    private void executeOps(@NonNull List<TemplateOp> ops) {
        for (TemplateOp op : ops) {
            if (unsupported) return;

            switch (op) {
                case LiteralOp literal -> text.append(literal.text());
                case OpenTagOp open -> handleOpenTag(open);
                case CloseTagOp close -> handleCloseTag(close);
            }
        }
    }

    private void handleOpenTag(@NonNull OpenTagOp op) {
        TemplateProfile.TagSiteProfile site = profile != null && preProcessDepth == 0 ? profile.site(op.siteIndex()) : null;

        if (isStandardOwned(op.name, op.standardTag)) {
            if (op.compiled != null) {
                if (site != null) site.recordStandard();
                handleCompiledTag(op, op.compiled, site);
                return;
            }

            if (op.standardTag == StandardTag.CLICK && handleDynamicClick(op)) {
                if (site != null) site.recordStandard();
                return;
            }
        } else if (site != null && op.standardTag != null) {
            site.recordStandardShadowed();
        }

        boolean fromMissingHook = !resolver.has(op.name);
        Tag tag = resolveOpenTag(op);
        if (unsupported) return;
        if (tag == null) {
            if (op.unquotedDynamicArgMask != 0) {
                markUnsupported(FallbackCause.UNQUOTED_NESTED_UNRESOLVED);
                return;
            }
            if (site != null) site.recordUnresolved();
            text.append(op.raw);
            return;
        }
        if (fromMissingHook && site != null) {
            site.recordUnresolved();
            site = null;
        }

        if (tag == ParserDirective.RESET) {
            if (site != null) site.recordPoly();
            flushText();
            while (stack.size() > resetDepth) {
                closeTop(false);
            }

            return;
        }

        if (tag instanceof PreProcess preProcess) {
            handlePreProcess(preProcess.value(), op, site);
            return;
        }

        if (tag instanceof Inserting inserting) {
            flushText();
            Component value = inserting.value();
            if (op.selfClosing || !inserting.allowsChildren()) {
                if (site != null) site.recordInsertingLeaf();
                stack.getLast().addChild(value);
            } else {
                if (site != null) site.recordInsertingContainer();
                if (isEmptyLeafText(value)) {
                    stack.add(Frame.styleFrame(op.name, op.arguments, value.style()));
                } else {
                    stack.add(Frame.componentFrame(op.name, op.arguments, value));
                }
            }

            return;
        }

        if (tag instanceof Modifying) {
            if (site != null) site.recordPoly();
            fallbackTriggerOp = op;
            fallbackTriggerKind = FALLBACK_MODIFYING;
            markUnsupported(FallbackCause.CUSTOM_MODIFYING_TAG);
            return;
        }

        if (site != null) site.recordPoly();
        if (op.unquotedDynamicArgMask != 0) {
            markUnsupported(FallbackCause.UNQUOTED_NESTED_UNRESOLVED);
            return;
        }
        text.append(op.raw);
    }

    private void handleCompiledTag(@NonNull OpenTagOp op,
                                   @NonNull CompiledTag compiled,
                                   TemplateProfile.@Nullable TagSiteProfile site) {
        switch (compiled) {
            case InvalidTag ignored -> text.append(op.raw);
            case StyleTag styleTag -> {
                if (!op.selfClosing) {
                    flushText();
                    stack.add(Frame.styleFrame(op.name, op.arguments, styleTag.style()));
                }
            }
            case ResetTag ignored -> {
                flushText();
                while (stack.size() > resetDepth) {
                    closeTop(false);
                }
            }
            case NewlineTag ignored -> {
                flushText();
                stack.getLast().addChild(Component.newline());
            }
            case GradientTag gradient -> {
                if (!op.selfClosing) {
                    flushText();
                    stack.add(Frame.colorizerFrame(op.name, op.arguments, new GradientColorizer(gradient.normalizedColors(), gradient.normalizedPhase())));
                }
            }
            case RainbowTag rainbow -> {
                if (!op.selfClosing) {
                    flushText();
                    stack.add(Frame.colorizerFrame(op.name, op.arguments, new RainbowColorizer(rainbow.reversed(), rainbow.dividedPhase())));
                }
            }
            case ClickTag click -> {
                Function<String, ClickEvent<?>> runHandler = options.runCommandClickHandler();
                Style style;
                if (!click.dynamicValue() && (runHandler == null || !click.action().equals("run_command"))) {
                    style = click.standardStyle();
                } else {
                    String rawVal = op.arguments.get(1);
                    String value = click.dynamicValue() ? resolveArgForOp(op, 1, rawVal) : rawVal;
                    if (value == null) {
                        unsupported = true;
                        return;
                    }
                    String rawNbt = op.arguments.size() >= 3 ? op.arguments.get(2) : null;
                    String nbt = rawNbt != null
                            ? (click.dynamicValue() ? resolveArgForOp(op, 2, rawNbt) : rawNbt)
                            : null;
                    if (rawNbt != null && nbt == null) {
                        unsupported = true;
                        return;
                    }
                    if (site != null && click.dynamicValue() && (!value.equals(rawVal) || (rawNbt != null && !nbt.equals(rawNbt)))) {
                        site.recordClickArgPreProcessed();
                    }
                    ClickEvent<?> event = TemplateCompiler.buildClickEvent(click.action(), value, nbt, runHandler);
                    if (event == null) {
                        if (op.unquotedDynamicArgMask != 0) {
                            markUnsupported(FallbackCause.UNQUOTED_NESTED_UNRESOLVED);
                            return;
                        }
                        text.append(op.raw);
                        return;
                    }

                    style = Style.style(event);
                }

                if (!op.selfClosing && style != null) {
                    flushText();
                    stack.add(Frame.styleFrame(op.name, op.arguments, style));
                }
            }
            case HoverTag hover -> {
                Style style = hover.staticStyle();
                if (style == null) {
                    Component hoverText = new TemplateRenderer(resolver, fastTagsMask, fallbackMiniMessage, context, templateLookup, options,
                            preProcessDepth == 0 ? profile : null, maxPreProcessDepth)
                            .render(hover.template());
                    if (hoverText == null) {
                        hoverText = fallbackMiniMessage.deserialize(hover.template().source(), resolver);
                    }

                    style = Style.style(HoverEvent.showText(hoverText));
                }

                if (!op.selfClosing) {
                    flushText();
                    stack.add(Frame.styleFrame(op.name, op.arguments, style));
                }
            }
        }
    }

    private boolean handleDynamicClick(@NonNull OpenTagOp op) {
        if (op.arguments.size() < 2) return false;

        String actionVal = resolveArgForOp(op, 0, op.arguments.get(0));
        String value = resolveArgForOp(op, 1, op.arguments.get(1));
        String nbt = op.arguments.size() >= 3 ? resolveArgForOp(op, 2, op.arguments.get(2)) : null;
        if (actionVal == null || value == null || (op.arguments.size() >= 3 && nbt == null)) {
            unsupported = true;
            return true;
        }

        String action = actionVal.toLowerCase(Locale.ROOT);
        ClickEvent<?> event = TemplateCompiler.buildClickEvent(action, value, nbt, options.runCommandClickHandler());
        if (event == null) {
            if (op.unquotedDynamicArgMask != 0) {
                markUnsupported(FallbackCause.UNQUOTED_NESTED_UNRESOLVED);
                return true;
            }
            text.append(op.raw);
            return true;
        }

        if (!op.selfClosing) {
            flushText();
            stack.add(Frame.styleFrame(op.name, op.arguments, Style.style(event)));
        }

        return true;
    }

    private void handlePreProcess(@NonNull String value,
                                  @NonNull OpenTagOp op,
                                  TemplateProfile.@Nullable TagSiteProfile site) {
        if (hasUnclosedTagStart(text)) {
            if (site != null) site.recordPoly();
            fallbackTriggerOp = op;
            fallbackTriggerKind = FALLBACK_PREPROCESS_UNCLOSED;
            markUnsupported(FallbackCause.PREPROCESS_AFTER_UNCLOSED_ANGLE);
            return;
        }

        if (preProcessDepth >= maxPreProcessDepth) {
            if (site != null) site.recordPoly();
            text.append(op.raw);
            return;
        }

        CompiledTemplate inner = templateLookup.apply(value);
        Component innerPlain = inner.plainComponent();
        List<TemplateOp> innerOps = inner.ops();
        if (site != null) {
            if (value.isEmpty()) {
                site.recordPreProcessVarFrame();
            } else if (innerPlain != null) {
                if (value.indexOf('<') < 0 && value.indexOf('\\') < 0) {
                    site.recordPreProcessPlain();
                } else {
                    site.recordPoly();
                }
            } else if (innerOps.size() == 1
                    && innerOps.getFirst() instanceof OpenTagOp exp
                    && !exp.selfClosing
                    && exp.standardTag != null) {
                if (exp.compiled instanceof StyleTag styleTag) {
                    site.recordPreProcessStyle(value, styleTag.style());
                } else if (exp.compiled instanceof GradientTag gradientTag) {
                    site.recordPreProcessGradient(value, gradientTag);
                } else if (exp.compiled instanceof RainbowTag) {
                    site.recordPreProcessVarFrame();
                } else {
                    site.recordPoly();
                }
            } else if (isAllOpeningStyleTags(innerOps)) {
                site.recordPreProcessVarFrame();
            } else {
                site.recordPoly();
            }
        }

        if (innerPlain != null) {
            String plain = ((TextComponent) innerPlain).content();
            if (!plain.isEmpty()) {
                text.append(plain);
            }

            return;
        }

        flushText();
        int previousResetDepth = resetDepth;
        resetDepth = stack.size();
        preProcessDepth++;

        try {
            executeOps(innerOps);
        } finally {
            resetDepth = previousResetDepth;
            preProcessDepth--;
        }
    }

    private static boolean isAllOpeningStyleTags(@NonNull List<TemplateOp> ops) {
        if (ops.isEmpty()) return false;
        for (int i = 0; i < ops.size(); i++) {
            if (!(ops.get(i) instanceof OpenTagOp open)
                    || open.selfClosing
                    || open.standardTag == null
                    || !(open.compiled instanceof StyleTag)) {
                return false;
            }
        }
        return true;
    }

    private void handleCloseTag(@NonNull CloseTagOp close) {
        if (isStandardOwned(close.name(), close.standardTag())) {
            if (close.standardTag() == StandardTag.RESET) return;
            if (close.standardTag() == StandardTag.NEWLINE) {
                if (!options.ignoreStraySelfClosingTags()) {
                    text.append(close.raw());
                }

                return;
            }

            int matchIndex = findFrameIndex(close.name(), close.arguments());
            if (matchIndex < 0) {
                text.append(close.raw());
            } else {
                closeDownTo(matchIndex);
            }

            return;
        }

        if (!resolver.has(close.name())) {
            Predicate<String> missingPredicate = options.missingTagPredicate();
            if (missingPredicate != null && missingPredicate.test(close.name())) {
                if (options.ignoreStraySelfClosingTags()) return;
                Tag replacement = options.missingTagReplacement();
                if (replacement instanceof Inserting inserting && !inserting.allowsChildren()) {
                    text.append(close.raw());
                }

                return;
            }

            text.append(close.raw());
            return;
        }

        int matchIndex = findFrameIndex(close.name(), close.arguments());
        if (matchIndex >= 0) {
            closeDownTo(matchIndex);
            return;
        }

        Tag tag = resolveSafely(close.name(), CompiledTemplate.EMPTY_QUEUE);
        if (tag == ParserDirective.RESET) return;
        if (options.ignoreStraySelfClosingTags() && tag instanceof Inserting inserting && !inserting.allowsChildren()) return;

        text.append(close.raw());
    }

    private void closeDownTo(int matchIndex) {
        while (stack.size() - 1 >= matchIndex) {
            closeTop(false);
        }
    }

    private int findFrameIndex(@NonNull String name, @NonNull List<String> closeArgs) {
        for (int i = stack.size() - 1; i >= 1; i--) {
            Frame frame = stack.get(i);
            if (name.equals(frame.name) && closes(closeArgs, frame.arguments)) {
                return i;
            }
        }

        return -1;
    }

    private static boolean closes(@NonNull List<String> closeArgs, @NonNull List<String> openArgs) {
        if (closeArgs.size() > openArgs.size()) return false;
        for (int i = 0; i < closeArgs.size(); i++) {
            if (!closeArgs.get(i).equals(openArgs.get(i))) return false;
        }

        return true;
    }

    private boolean isStandardOwned(@NonNull String name, @Nullable StandardTag standardTag) {
        if (standardTag == null) return false;
        return (fastTagsMask & StandardTagIndex.bit(standardTag)) != 0
                || StandardTagIndex.isStandardOwner(resolver, name, standardTag);
    }

    private @Nullable Tag resolveOpenTag(@NonNull OpenTagOp op) {
        if (!resolver.has(op.name)) {
            Predicate<String> missingPredicate = options.missingTagPredicate();
            if (missingPredicate != null && missingPredicate.test(op.name)) {
                if (op.unquotedDynamicArgMask != 0 && !validateUnquotedDynamicArgs(op)) {
                    unsupported = true;
                    return null;
                }
                return options.missingTagReplacement();
            }

            return null;
        }

        ArgumentQueue queue = buildArgumentQueue(op);
        if (queue == null) {
            unsupported = true;
            return null;
        }

        return resolveSafely(op.name, queue);
    }

    private boolean validateUnquotedDynamicArgs(@NonNull OpenTagOp op) {
        int mask = op.unquotedDynamicArgMask;
        int size = op.arguments.size();
        for (int i = 0; i < size; i++) {
            if ((mask & (1 << i)) != 0) {
                if (resolveUnquotedPreProcessArg(op, i, op.arguments.get(i)) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    private @Nullable ArgumentQueue buildArgumentQueue(@NonNull OpenTagOp op) {
        if (op.arguments.isEmpty()) return CompiledTemplate.EMPTY_QUEUE;
        if (!op.hasDynamicArgs) return new ListArgumentQueue(op.staticArgs());

        int size = op.arguments.size();
        List<Tag.Argument> resolved = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            String rawArg = op.arguments.get(i);
            String value = resolveArgForOp(op, i, rawArg);
            if (value == null) return null;
            resolved.add(CompiledTemplate.createArgument(value));
        }

        return new ListArgumentQueue(resolved);
    }

    private @Nullable String resolveArgForOp(@NonNull OpenTagOp op, int argIndex, @NonNull String rawArg) {
        if (rawArg.indexOf('<') < 0) return rawArg;
        if ((op.unquotedDynamicArgMask & (1 << argIndex)) != 0) {
            return resolveUnquotedPreProcessArg(op, argIndex, rawArg);
        }
        return resolvePreProcessString(rawArg);
    }

    private @Nullable String resolveUnquotedPreProcessArg(@NonNull OpenTagOp op, int argIndex, @NonNull String rawArg) {
        boolean isLastArg = argIndex == op.arguments.size() - 1;
        String singleName = op.singleDynamicArgTagName(argIndex);
        if (singleName != null) {
            StandardTag std = StandardTagIndex.tagForName(singleName);
            if (std != null && (fastTagsMask & StandardTagIndex.bit(std)) != 0) {
                markUnsupported(FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
                return null;
            }
            if (!resolver.has(singleName)) {
                markUnsupported(FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
                return null;
            }
            Tag tag = resolveSafely(singleName, CompiledTemplate.EMPTY_QUEUE);
            if (!(tag instanceof PreProcess preProcess)) {
                markUnsupported(FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
                return null;
            }
            String val = preProcess.value();
            if (val.indexOf('<') < 0) {
                if (!TemplateJitRuntime.isSafeUnquotedPreProcessValue(val, isLastArg)) {
                    markUnsupported(FallbackCause.UNQUOTED_NESTED_UNSAFE_VALUE);
                    return null;
                }
                return val;
            }
        }

        String expanded = resolveUnquotedPreProcessString(rawArg, isLastArg);
        if (expanded == null && !unsupported) {
            markUnsupported(FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
        }
        return expanded;
    }

    @Nullable String resolveUnquotedPreProcessString(@NonNull String value, boolean isLastArg) {
        if (value.indexOf('<') < 0) return value;

        String current = value;
        for (int pass = 0; pass < maxPreProcessDepth && current.indexOf('<') >= 0; pass++) {
            String next = resolvePreProcessPassChecked(current, isLastArg);
            if (next == null) return null;
            if (next.equals(current)) break;
            current = next;
        }

        if (current.indexOf('<') >= 0 || current.indexOf('>') >= 0) {
            markUnsupported(FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
            return null;
        }

        return current;
    }

    private @Nullable String resolvePreProcessPassChecked(@NonNull String source, boolean isLastArg) {
        StringBuilder out = null;
        int lastCopy = 0;
        int len = source.length();

        for (int i = 0; i < len; i++) {
            char ch = source.charAt(i);
            if (ch == '\\' && i + 1 < len) {
                char next = source.charAt(i + 1);
                if (next == '<' || next == '\\') {
                    i++;
                    continue;
                }
            }

            if (ch != '<') continue;

            int tagEnd = findSimpleTagEnd(source, i, len);
            if (tagEnd <= i + 1) {
                markUnsupported(FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
                return null;
            }

            if (source.charAt(i + 1) == '/') {
                markUnsupported(FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
                return null;
            }

            CompiledTemplate compiled = templateLookup.apply(source.substring(i, tagEnd + 1));
            if (compiled.ops().size() != 1 || !(compiled.ops().getFirst() instanceof OpenTagOp open)) {
                markUnsupported(FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
                return null;
            }

            Tag tag = resolvePreProcessOnly(open);
            if (!(tag instanceof PreProcess preProcess)) {
                markUnsupported(FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
                return null;
            }

            String replacement = preProcess.value();
            boolean isAtEndOfTag = isLastArg && tagEnd == len - 1;
            if (replacement.indexOf('<') < 0) {
                if (!TemplateJitRuntime.isSafeUnquotedPreProcessValue(replacement, isAtEndOfTag)) {
                    markUnsupported(FallbackCause.UNQUOTED_NESTED_UNSAFE_VALUE);
                    return null;
                }
            } else {
                for (int k = 0; k < replacement.length(); k++) {
                    char rc = replacement.charAt(k);
                    if (rc == ':' || rc == '\'' || rc == '"' || rc == '\\') {
                        markUnsupported(FallbackCause.UNQUOTED_NESTED_UNSAFE_VALUE);
                        return null;
                    }
                }
                if (isAtEndOfTag && replacement.endsWith("/")) {
                    markUnsupported(FallbackCause.UNQUOTED_NESTED_UNSAFE_VALUE);
                    return null;
                }
            }

            if (out == null) {
                out = new StringBuilder(len + 16);
            }
            out.append(source, lastCopy, i).append(replacement);
            lastCopy = tagEnd + 1;
            i = tagEnd;
        }

        if (out == null) return source;
        if (lastCopy < len) {
            out.append(source, lastCopy, len);
        }
        return out.toString();
    }

    private @Nullable Tag resolveSafely(@NonNull String name, @NonNull ArgumentQueue queue) {
        try {
            return resolver.resolve(name, queue, context);
        } catch (ParsingException ignored) {
            return null;
        } catch (ClassCastException ignored) {
            // Custom resolver called Context.newException(msg, args) which casts to Adventure's package-private ArgumentQueueImpl
            markUnsupported(FallbackCause.ARGUMENT_QUEUE_CLASS_CAST);
            return null;
        }
    }

    @NonNull String resolvePreProcessString(@NonNull String value) {
        if (value.indexOf('<') < 0) return value;

        String current = value;
        for (int pass = 0; pass < maxPreProcessDepth && current.indexOf('<') >= 0; pass++) {
            String next = resolvePreProcessPass(current);
            if (next.equals(current)) break;
            current = next;
        }

        return current;
    }

    private @NonNull String resolvePreProcessPass(@NonNull String source) {
        StringBuilder out = null;
        int lastCopy = 0;
        int len = source.length();

        for (int i = 0; i < len; i++) {
            char ch = source.charAt(i);
            if (ch == '\\' && i + 1 < len) {
                char next = source.charAt(i + 1);
                if (next == '<' || next == '\\') {
                    i++;
                    continue;
                }
            }

            if (ch != '<') continue;

            int tagEnd = findSimpleTagEnd(source, i, len);
            if (tagEnd <= i + 1) continue;

            if (source.charAt(i + 1) != '/') {
                CompiledTemplate compiled = templateLookup.apply(source.substring(i, tagEnd + 1));
                if (compiled.ops().size() == 1 && compiled.ops().getFirst() instanceof OpenTagOp open) {
                    Tag tag = resolvePreProcessOnly(open);
                    if (tag instanceof PreProcess preProcess) {
                        if (out == null) {
                            out = new StringBuilder(len + 16);
                        }

                        out.append(source, lastCopy, i).append(preProcess.value());
                        lastCopy = tagEnd + 1;
                    }
                }
            }

            i = tagEnd;
        }

        if (out == null) return source;
        if (lastCopy < len) {
            out.append(source, lastCopy, len);
        }

        return out.toString();
    }

    private @Nullable Tag resolvePreProcessOnly(@NonNull OpenTagOp open) {
        if (open.standardTag != null && (fastTagsMask & StandardTagIndex.bit(open.standardTag)) != 0) return null;
        if (!resolver.has(open.name)) return null;

        ArgumentQueue queue = open.arguments.isEmpty()
                ? CompiledTemplate.EMPTY_QUEUE
                : new ListArgumentQueue(open.staticArgs());
        return resolveSafely(open.name, queue);
    }

    private static int findSimpleTagEnd(@NonNull String source, int start, int len) {
        char quote = 0;
        boolean escaped = false;
        for (int i = start + 1; i < len; i++) {
            char ch = source.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }

            if (ch == '\\' && i + 1 < len) {
                char next = source.charAt(i + 1);
                if (quote != 0 ? (next == quote || next == '\\') : next == '<') {
                    if (quote == 0) return -1;
                    escaped = true;
                    continue;
                }
            }

            if (quote != 0) {
                if (ch == quote) quote = 0;
                continue;
            }

            if ((ch == '\'' || ch == '"') && source.indexOf(ch, i + 1) != -1) {
                quote = ch;
                continue;
            }

            if (ch == '>') return i;
            if (ch == '<') return -1;
        }

        return -1;
    }

    private static boolean hasUnclosedTagStart(@NonNull StringBuilder buffer) {
        int len = buffer.length();
        for (int i = len - 1; i >= 0; i--) {
            char c = buffer.charAt(i);
            if (c == '>') return false;
            if (c == '<') return i + 1 == len || buffer.charAt(i + 1) != ' ';
        }

        return false;
    }

    private void flushText() {
        if (text.isEmpty()) return;

        stack.getLast().addChild(Component.text(text.toString()));
        text.setLength(0);
    }

    private void closeTop(boolean endOfInput) {
        flushText();

        Frame frame = stack.removeLast();

        if (endOfInput && options.preserveOpenColorTags() && frame.colorizer != null && frame.needsPreserving()) {
            Modifying tag = resolveOpenColorTag(frame.name, frame.arguments);
            if (tag != null) {
                Component wrapper = tag.apply(frame.contentForSerialization(), 0);
                if (wrapper instanceof VirtualComponent virtual) {
                    Component built = frame.build();
                    wrapper = virtual.children(List.of(built == null ? Component.empty() : built));
                }

                stack.getLast().addChild(wrapper);
                return;
            }
        }

        Component built = frame.build();
        if (built != null) {
            stack.getLast().addChild(built);
        }
    }

    private @Nullable Modifying resolveOpenColorTag(@Nullable String name, @NonNull List<String> arguments) {
        if (name == null) return null;

        ArgumentQueue queue = arguments.isEmpty()
                ? CompiledTemplate.EMPTY_QUEUE
                : new ListArgumentQueue(arguments.stream().map(CompiledTemplate::createArgument).toList());
        Tag tag = resolveSafely(name, queue);
        return tag instanceof Modifying modifying ? modifying : null;
    }

    private static boolean isEmptyLeafText(@NonNull Component component) {
        return component instanceof TextComponent tc
                && !(component instanceof VirtualComponent)
                && tc.content().isEmpty()
                && tc.children().isEmpty();
    }

    private static final class Frame {

        private final @Nullable String name;
        private final @NonNull List<String> arguments;
        private final @Nullable Style style;
        private final @Nullable Component base;
        private final @Nullable Colorizer colorizer;
        private final List<Component> children = new ArrayList<>();

        private Frame(@Nullable String name,
                      @NonNull List<String> arguments,
                      @Nullable Style style,
                      @Nullable Component base,
                      @Nullable Colorizer colorizer) {
            this.name = name;
            this.arguments = arguments;
            this.style = style;
            this.base = base;
            this.colorizer = colorizer;
        }

        private static @NonNull Frame styleFrame(@Nullable String name, @NonNull List<String> arguments, @NonNull Style style) {
            return new Frame(name, arguments, style, null, null);
        }

        private static @NonNull Frame componentFrame(@Nullable String name, @NonNull List<String> arguments, @NonNull Component base) {
            return new Frame(name, arguments, null, base, null);
        }

        private static @NonNull Frame colorizerFrame(@Nullable String name, @NonNull List<String> arguments, @NonNull Colorizer colorizer) {
            return new Frame(name, arguments, null, null, colorizer);
        }

        private void addChild(@NonNull Component child) {
            if (isUnstyledEmptyLeaf(child)) return;

            if (style != null && !style.isEmpty() && child instanceof TextComponent tc && !(child instanceof VirtualComponent)) {
                if (tc.style().equals(style)) {
                    child = tc.style(Style.empty());
                    if (isUnstyledEmptyLeaf(child)) return;
                }
            }

            if (children.isEmpty()) {
                children.add(child);
                return;
            }

            if (isEmptyLeafText(child)) {
                if (children.size() == 1 && isEmptyLeafText(children.getFirst())) {
                    children.set(0, Component.empty());
                }

                return;
            }

            if (children.size() == 1 && isEmptyLeafText(children.getFirst())) {
                children.set(0, child);
                return;
            }

            int lastIdx = children.size() - 1;
            Component prev = children.get(lastIdx);
            if (canJoinText(prev, child)) {
                children.set(lastIdx, joinText((TextComponent) prev, (TextComponent) child));
                return;
            }

            children.add(child);
        }

        private @Nullable Component build() {
            if (colorizer != null) {
                if (children.isEmpty()) return null;

                int size = ColorTransform.sizeOf(children);
                if (size <= 0) {
                    return children.size() == 1 ? children.getFirst() : Component.text("", Style.empty()).children(children);
                }

                colorizer.init(size);
                List<Component> colored = new ArrayList<>(Math.max(4, size));
                ColorTransform.applyInto(children, colorizer, colored);

                if (colored.isEmpty()) return null;
                if (colored.size() == 1) return colored.getFirst();
                return Component.text("", Style.empty()).children(colored);
            }

            if (base != null) {
                if (children.isEmpty()) return base;

                List<Component> baseChildren = base.children();
                if (baseChildren.isEmpty()) return base.children(children);

                List<Component> merged = new ArrayList<>(baseChildren.size() + children.size());
                merged.addAll(baseChildren);
                merged.addAll(children);
                return base.children(merged);
            }

            Style frameStyle = style == null ? Style.empty() : style;
            if (children.isEmpty()) {
                return frameStyle.isEmpty() ? null : Component.text("", frameStyle);
            }

            if (children.size() == 1) {
                return mergeFrameStyle(children.getFirst(), frameStyle);
            }

            // Hoist an unstyled leading text leaf into the parent node to match Adventure's compacted tree
            Component leading = children.getFirst();
            if (leading instanceof TextComponent leadingText && !(leading instanceof VirtualComponent) && leadingText.style().isEmpty()) {
                List<Component> leadingChildren = leadingText.children();
                if (leadingChildren.isEmpty()) {
                    return Component.text(leadingText.content(), frameStyle).children(children.subList(1, children.size()));
                }

                List<Component> hoisted = new ArrayList<>(leadingChildren.size() + children.size() - 1);
                hoisted.addAll(leadingChildren);
                hoisted.addAll(children.subList(1, children.size()));
                return Component.text(leadingText.content(), frameStyle).children(hoisted);
            }

            return Component.text("", frameStyle).children(children);
        }

        private @NonNull Component contentForSerialization() {
            if (children.isEmpty()) return Component.empty();
            return Component.text().append(children).build();
        }

        private boolean needsPreserving() {
            if (children.isEmpty()) return true;
            for (Component child : children) {
                if (hasText(child)) return true;
            }

            return false;
        }

        private static @NonNull Component mergeFrameStyle(@NonNull Component child, @NonNull Style frameStyle) {
            if (frameStyle.isEmpty()) return child;

            Style childStyle = child.style();
            if (childStyle.isEmpty()) return child.style(frameStyle);

            return child.style(childStyle.merge(frameStyle, Style.Merge.Strategy.IF_ABSENT_ON_TARGET));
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

        private static boolean hasText(@NonNull Component component) {
            if (!(component instanceof TextComponent tc)) return false;
            if (!tc.content().isEmpty()) return true;

            for (Component child : tc.children()) {
                if (hasText(child)) return true;
            }

            return false;
        }

    }

}
