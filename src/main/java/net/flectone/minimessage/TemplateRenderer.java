package net.flectone.minimessage;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import net.flectone.minimessage.color.GradientColorizer;
import net.flectone.minimessage.color.RainbowColorizer;
import net.flectone.minimessage.internal.jit.TagSiteProfile;
import net.flectone.minimessage.internal.jit.TemplateProfile;
import net.flectone.minimessage.internal.template.ArgumentQueues;
import net.flectone.minimessage.internal.template.CompiledTag;
import net.flectone.minimessage.internal.template.CompiledTag.ClickTag;
import net.flectone.minimessage.internal.template.CompiledTag.GradientTag;
import net.flectone.minimessage.internal.template.CompiledTag.HoverTag;
import net.flectone.minimessage.internal.template.CompiledTag.InvalidTag;
import net.flectone.minimessage.internal.template.CompiledTag.NewlineTag;
import net.flectone.minimessage.internal.template.CompiledTag.RainbowTag;
import net.flectone.minimessage.internal.template.CompiledTag.ResetTag;
import net.flectone.minimessage.internal.template.CompiledTag.StyleTag;
import net.flectone.minimessage.internal.template.ComponentFrameAssembler;
import net.flectone.minimessage.internal.template.FallbackCause;
import net.flectone.minimessage.internal.template.FallbackTriggerKind;
import net.flectone.minimessage.internal.template.PreProcessArgExpander;
import net.flectone.minimessage.internal.template.RenderOptionSupport;
import net.flectone.minimessage.internal.template.TemplateAst;
import net.flectone.minimessage.internal.template.TemplateOp;
import net.flectone.minimessage.internal.template.TemplateOp.CloseTagOp;
import net.flectone.minimessage.internal.template.TemplateOp.LiteralOp;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.flectone.minimessage.internal.template.TemplateSyntaxSupport;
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
 * Tier 0 interpreter rendering a {@link TemplateAst} directly into an Adventure {@link Component} tree
 * while optionally populating a {@link TemplateProfile}.
 *
 * <p>Returns {@code null} if an unsupported feature (such as a custom {@link Modifying} tag)
 * is encountered so the caller can fall back to Adventure's {@link MiniMessage}.</p>
 */
@Accessors(fluent = true)
final class TemplateRenderer implements PreProcessArgExpander.FallbackSink {

    private final TagResolver resolver;
    private final int fastTagsMask;
    private final MiniMessage fallbackMiniMessage;
    private final Context context;
    private final Function<String, TemplateAst> astLookup;
    private final RenderOptions options;
    private final @Nullable TemplateProfile profile;
    private final int maxPreProcessDepth;

    private final StringBuilder text = new StringBuilder();
    private final List<TemplateFrame> stack = new ArrayList<>();
    private int resetDepth = 1;
    private int preProcessDepth;
    private boolean unsupported;
    @Getter(AccessLevel.PACKAGE)
    private @Nullable OpenTagOp fallbackTriggerOp;
    @Getter(AccessLevel.PACKAGE)
    private @NonNull FallbackTriggerKind fallbackTriggerKind = FallbackTriggerKind.NONE;
    @Getter(AccessLevel.PACKAGE)
    private @NonNull FallbackCause fallbackCause = FallbackCause.OTHER;

    TemplateRenderer(@NonNull TagResolver resolver,
                     int fastTagsMask,
                     @NonNull MiniMessage fallbackMiniMessage,
                     @NonNull Context context,
                     @NonNull Function<String, TemplateAst> astLookup,
                     @NonNull RenderOptions options,
                     @Nullable TemplateProfile profile,
                     int maxPreProcessDepth) {
        this.resolver = resolver;
        this.fastTagsMask = fastTagsMask;
        this.fallbackMiniMessage = fallbackMiniMessage;
        this.context = context;
        this.astLookup = astLookup;
        this.options = options;
        this.profile = profile;
        this.maxPreProcessDepth = Math.max(1, maxPreProcessDepth);
        this.stack.add(TemplateFrame.styleFrame(null, List.of(), Style.empty()));
    }

    @Nullable String modifyingTagName() {
        return fallbackTriggerKind == FallbackTriggerKind.MODIFYING && fallbackTriggerOp != null
                ? fallbackTriggerOp.name()
                : null;
    }

    @Override
    public void report(@NonNull FallbackCause cause) {
        markUnsupported(cause);
    }

    private void markUnsupported(@NonNull FallbackCause cause) {
        if (!unsupported) {
            this.fallbackCause = cause;
            this.unsupported = true;
        }
    }

    @Nullable Component render(@NonNull TemplateAst ast) {
        Component plain = ast.plainComponent();
        if (plain != null) {
            return plain;
        }

        executeOps(ast.ops());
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
        TagSiteProfile site = profile != null && preProcessDepth == 0 ? profile.site(op.siteIndex()) : null;

        if (isStandardOwned(op.name(), op.standardTag())) {
            if (op.compiled() != null) {
                if (site != null) site.recordStandard();
                handleCompiledTag(op, op.compiled(), site);
                return;
            }
            if (op.standardTag() == StandardTag.CLICK && handleDynamicClick(op)) {
                if (site != null) site.recordStandard();
                return;
            }
        } else if (site != null && op.standardTag() != null) {
            site.recordStandardShadowed();
        }

        boolean fromMissingHook = !resolver.has(op.name());
        Tag tag = resolveOpenTag(op);
        if (unsupported) return;
        if (tag == null) {
            if (op.unquotedDynamicArgMask() != 0) {
                markUnsupported(FallbackCause.UNQUOTED_NESTED_UNRESOLVED);
                return;
            }
            if (site != null) site.recordUnresolved();
            text.append(op.raw());
            return;
        }
        if (fromMissingHook && site != null) {
            site.recordUnresolved();
            site = null;
        }

        applyResolvedTag(op, tag, site);
    }

    private void applyResolvedTag(@NonNull OpenTagOp op, @NonNull Tag tag, @Nullable TagSiteProfile site) {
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
            if (op.selfClosing() || !inserting.allowsChildren()) {
                if (site != null) site.recordInsertingLeaf();
                stack.getLast().addChild(value);
            } else {
                if (site != null) site.recordInsertingContainer();
                if (ComponentFrameAssembler.isEmptyLeafText(value)) {
                    stack.add(TemplateFrame.styleFrame(op.name(), op.arguments(), value.style()));
                } else {
                    stack.add(TemplateFrame.componentFrame(op.name(), op.arguments(), value));
                }
            }
            return;
        }

        if (tag instanceof Modifying) {
            if (site != null) site.recordPoly();
            fallbackTriggerOp = op;
            fallbackTriggerKind = FallbackTriggerKind.MODIFYING;
            markUnsupported(FallbackCause.CUSTOM_MODIFYING_TAG);
            return;
        }

        if (site != null) site.recordPoly();
        if (op.unquotedDynamicArgMask() != 0) {
            markUnsupported(FallbackCause.UNQUOTED_NESTED_UNRESOLVED);
            return;
        }
        text.append(op.raw());
    }

    private void handleCompiledTag(@NonNull OpenTagOp op,
                                   @NonNull CompiledTag compiled,
                                   @Nullable TagSiteProfile site) {
        switch (compiled) {
            case InvalidTag ignored -> text.append(op.raw());
            case StyleTag styleTag -> pushStyleFrame(op, styleTag.style());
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
                if (!op.selfClosing()) {
                    flushText();
                    stack.add(TemplateFrame.colorizerFrame(op.name(), op.arguments(),
                            new GradientColorizer(gradient.normalizedColors(), gradient.normalizedPhase())));
                }
            }
            case RainbowTag rainbow -> {
                if (!op.selfClosing()) {
                    flushText();
                    stack.add(TemplateFrame.colorizerFrame(op.name(), op.arguments(),
                            new RainbowColorizer(rainbow.reversed(), rainbow.dividedPhase())));
                }
            }
            case ClickTag click -> handleCompiledClick(op, click, site);
            case HoverTag hover -> handleCompiledHover(op, hover);
        }
    }

    private void handleCompiledClick(@NonNull OpenTagOp op,
                                     @NonNull ClickTag click,
                                     @Nullable TagSiteProfile site) {
        Function<String, ClickEvent<?>> runHandler = options.runCommandClickHandler();
        Style style;
        if (!click.dynamicValue() && (runHandler == null || !click.action().equals("run_command"))) {
            style = click.standardStyle();
        } else {
            String rawVal = op.arguments().get(1);
            String value = click.dynamicValue() ? resolveArgForOp(op, 1) : rawVal;
            if (value == null) {
                unsupported = true;
                return;
            }
            String rawNbt = op.arguments().size() >= 3 ? op.arguments().get(2) : null;
            String nbt = rawNbt != null ? (click.dynamicValue() ? resolveArgForOp(op, 2) : rawNbt) : null;
            if (rawNbt != null && nbt == null) {
                unsupported = true;
                return;
            }
            if (site != null && click.dynamicValue() && (!value.equals(rawVal) || (rawNbt != null && !nbt.equals(rawNbt)))) {
                site.recordClickArgPreProcessed();
            }
            ClickEvent<?> event = TemplateSyntaxSupport.buildClickEvent(click.action(), value, nbt, runHandler);
            if (event == null) {
                if (op.unquotedDynamicArgMask() != 0) {
                    markUnsupported(FallbackCause.UNQUOTED_NESTED_UNRESOLVED);
                    return;
                }
                text.append(op.raw());
                return;
            }
            style = Style.style(event);
        }

        if (style != null) {
            pushStyleFrame(op, style);
        }
    }

    private void handleCompiledHover(@NonNull OpenTagOp op, @NonNull HoverTag hover) {
        Style style = hover.staticStyle();
        if (style == null) {
            Component hoverText = new TemplateRenderer(resolver, fastTagsMask, fallbackMiniMessage, context,
                    astLookup, options, preProcessDepth == 0 ? profile : null, maxPreProcessDepth)
                    .render(hover.ast());
            if (hoverText == null) {
                hoverText = fallbackMiniMessage.deserialize(hover.ast().source(), resolver);
            }
            style = Style.style(HoverEvent.showText(hoverText));
        }
        pushStyleFrame(op, style);
    }

    private void pushStyleFrame(@NonNull OpenTagOp op, @NonNull Style style) {
        if (!op.selfClosing()) {
            flushText();
            stack.add(TemplateFrame.styleFrame(op.name(), op.arguments(), style));
        }
    }

    private boolean handleDynamicClick(@NonNull OpenTagOp op) {
        if (op.arguments().size() < 2) return false;

        String actionVal = resolveArgForOp(op, 0);
        String value = resolveArgForOp(op, 1);
        String nbt = op.arguments().size() >= 3 ? resolveArgForOp(op, 2) : null;
        if (actionVal == null || value == null || (op.arguments().size() >= 3 && nbt == null)) {
            unsupported = true;
            return true;
        }

        String action = actionVal.toLowerCase(Locale.ROOT);
        ClickEvent<?> event = TemplateSyntaxSupport.buildClickEvent(action, value, nbt, options.runCommandClickHandler());
        if (event == null) {
            if (op.unquotedDynamicArgMask() != 0) {
                markUnsupported(FallbackCause.UNQUOTED_NESTED_UNRESOLVED);
                return true;
            }
            text.append(op.raw());
            return true;
        }

        pushStyleFrame(op, Style.style(event));
        return true;
    }

    private void handlePreProcess(@NonNull String value,
                                  @NonNull OpenTagOp op,
                                  @Nullable TagSiteProfile site) {
        if (TemplateSyntaxSupport.hasUnclosedTagStart(text)) {
            if (site != null) site.recordPoly();
            fallbackTriggerOp = op;
            fallbackTriggerKind = FallbackTriggerKind.PREPROCESS_UNCLOSED;
            markUnsupported(FallbackCause.PREPROCESS_AFTER_UNCLOSED_ANGLE);
            return;
        }

        if (preProcessDepth >= maxPreProcessDepth) {
            if (site != null) site.recordPoly();
            text.append(op.raw());
            return;
        }

        TemplateAst inner = astLookup.apply(value);
        Component innerPlain = inner.plainComponent();
        List<TemplateOp> innerOps = inner.ops();
        if (site != null) {
            site.observePreProcess(value, innerPlain, innerOps);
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
            if (!RenderOptionSupport.shouldDropUnresolvedClose(close.name(), options)) {
                text.append(close.raw());
            }
            return;
        }

        int matchIndex = findFrameIndex(close.name(), close.arguments());
        if (matchIndex >= 0) {
            closeDownTo(matchIndex);
            return;
        }

        Tag tag = resolveSafely(close.name(), ArgumentQueues.empty());
        if (!RenderOptionSupport.shouldDropResolvedStrayClose(tag, options)) {
            text.append(close.raw());
        }
    }

    private void closeDownTo(int matchIndex) {
        while (stack.size() - 1 >= matchIndex) {
            closeTop(false);
        }
    }

    private int findFrameIndex(@NonNull String name, @NonNull List<String> closeArgs) {
        for (int i = stack.size() - 1; i >= 1; i--) {
            if (stack.get(i).matchesClose(name, closeArgs)) {
                return i;
            }
        }
        return -1;
    }

    private boolean isStandardOwned(@NonNull String name, @Nullable StandardTag standardTag) {
        if (standardTag == null) return false;
        return (fastTagsMask & StandardTagIndex.bit(standardTag)) != 0
                || StandardTagIndex.isStandardOwner(resolver, name, standardTag);
    }

    private @Nullable Tag resolveOpenTag(@NonNull OpenTagOp op) {
        if (!resolver.has(op.name())) {
            Predicate<String> missingPredicate = options.missingTagPredicate();
            if (missingPredicate != null && missingPredicate.test(op.name())) {
                if (op.unquotedDynamicArgMask() != 0 && !validateUnquotedDynamicArgs(op)) {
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

        return resolveSafely(op.name(), queue);
    }

    private boolean validateUnquotedDynamicArgs(@NonNull OpenTagOp op) {
        int mask = op.unquotedDynamicArgMask();
        int size = op.arguments().size();
        for (int i = 0; i < size; i++) {
            if ((mask & (1 << i)) != 0 && resolveArgForOp(op, i) == null) {
                return false;
            }
        }
        return true;
    }

    private @Nullable ArgumentQueue buildArgumentQueue(@NonNull OpenTagOp op) {
        if (op.arguments().isEmpty()) return ArgumentQueues.empty();
        if (!op.hasDynamicArgs()) return ArgumentQueues.of(op.staticArgs());

        int size = op.arguments().size();
        List<Tag.Argument> resolved = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            String value = resolveArgForOp(op, i);
            if (value == null) return null;
            resolved.add(ArgumentQueues.createArgument(value));
        }
        return ArgumentQueues.of(resolved);
    }

    private @Nullable String resolveArgForOp(@NonNull OpenTagOp op, int argIndex) {
        return PreProcessArgExpander.resolveOpArgument(
                op, argIndex, resolver, fastTagsMask, context, astLookup, maxPreProcessDepth, this);
    }

    private @Nullable Tag resolveSafely(@NonNull String name, @NonNull ArgumentQueue queue) {
        try {
            return resolver.resolve(name, queue, context);
        } catch (ParsingException ignored) {
            return null;
        } catch (ClassCastException ignored) {
            markUnsupported(FallbackCause.ARGUMENT_QUEUE_CLASS_CAST);
            return null;
        }
    }

    private void flushText() {
        if (text.isEmpty()) return;
        stack.getLast().addChild(Component.text(text.toString()));
        text.setLength(0);
    }

    private void closeTop(boolean endOfInput) {
        flushText();

        TemplateFrame frame = stack.removeLast();

        if (endOfInput && options.preserveOpenColorTags() && frame.isColorizer() && frame.needsPreserving()) {
            Modifying tag = resolveOpenColorTag(frame.name(), frame.arguments());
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
                ? ArgumentQueues.empty()
                : ArgumentQueues.of(arguments.stream().map(ArgumentQueues::createArgument).toList());
        Tag tag = resolveSafely(name, queue);
        return tag instanceof Modifying modifying ? modifying : null;
    }

}
