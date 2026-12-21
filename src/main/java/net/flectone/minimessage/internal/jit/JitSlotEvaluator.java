package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.internal.template.CompiledTag.GradientTag;
import net.flectone.minimessage.internal.template.CompiledTag.RainbowTag;
import net.flectone.minimessage.internal.template.CompiledTag.StyleTag;
import net.flectone.minimessage.internal.template.ComponentFrameAssembler;
import net.flectone.minimessage.internal.template.TemplateAst;
import net.flectone.minimessage.internal.template.TemplateOp;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.flectone.minimessage.tag.StandardTag;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.minimessage.tag.Inserting;
import net.kyori.adventure.text.minimessage.tag.PreProcess;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.function.Predicate;

/**
 * Dynamic slot evaluators (leaf/container {@link Inserting}, plain/frame {@link PreProcess},
 * flexible slots, and missing-tag replacement) invoked by hidden JIT classes.
 */
final class JitSlotEvaluator {

    private static final Component TRAP_SENTINEL = Component.text("\u0000__fmm_trap__");

    private JitSlotEvaluator() {
    }

    static @NonNull Component trapSentinel() {
        return TRAP_SENTINEL;
    }

    static boolean isTrap(@Nullable Component component) {
        return component == TRAP_SENTINEL;
    }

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

    static @Nullable Component extractLeafInserting(@Nullable Tag tag, boolean selfClosing) {
        if (tag instanceof Inserting inserting && (selfClosing || !inserting.allowsChildren())) {
            return inserting.value();
        }
        return TRAP_SENTINEL;
    }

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

    static @Nullable Component buildInsertingContainer(@Nullable Tag tag,
                                                       boolean selfClosing,
                                                       @NonNull RenderOptions options,
                                                       @NonNull String name,
                                                       @NonNull Component rawComp,
                                                       Component @NonNull ... rawChildren) {
        if (tag == null) {
            Component fallback = resolveMissingOrRaw(options, name, rawComp);
            if (fallback == TRAP_SENTINEL) return TRAP_SENTINEL;
            return ComponentFrameAssembler.prependAndBuild(fallback, rawChildren);
        }
        if (!(tag instanceof Inserting inserting)) {
            return TRAP_SENTINEL;
        }
        Component base = inserting.value();
        if (selfClosing || !inserting.allowsChildren()) {
            return ComponentFrameAssembler.prependAndBuild(base, rawChildren);
        }
        if (ComponentFrameAssembler.isEmptyLeafText(base)) {
            return ComponentFrameAssembler.buildFrameN(base.style(), rawChildren);
        }
        List<Component> children = ComponentFrameAssembler.collectNormalized(Style.empty(), rawChildren);
        return ComponentFrameAssembler.mergeWithBaseChildren(base, children);
    }

    static @Nullable Component applyDynamicPreProcessFrame(@NonNull JitHost host,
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
            return ComponentFrameAssembler.buildFrameN(Style.empty(), rawChildren);
        }

        TemplateAst compiled = host.compileAst(value);
        List<TemplateOp> ops = compiled.ops();
        int opCount = ops.size();
        if (opCount == 0) {
            return TRAP_SENTINEL;
        }

        int fastMask = StandardTagIndex.fastStandardTagsMask(host.defaultTags(), extraResolver);

        if (opCount == 1 && ops.getFirst() instanceof OpenTagOp open && !open.selfClosing() && open.standardTag() != null) {
            return applySinglePreProcessOpenTag(host, extraResolver, fastMask, open, options, forbiddenCloseNames, rawChildren);
        }

        return applyMultiStylePreProcess(host, extraResolver, fastMask, ops, forbiddenCloseNames, rawChildren);
    }

    private static @Nullable Component applySinglePreProcessOpenTag(@NonNull JitHost host,
                                                                    @NonNull TagResolver extraResolver,
                                                                    int fastMask,
                                                                    @NonNull OpenTagOp open,
                                                                    @NonNull RenderOptions options,
                                                                    String @NonNull [] forbiddenCloseNames,
                                                                    Component @NonNull [] rawChildren) {
        if (isForbiddenClose(open.name(), forbiddenCloseNames)) {
            return TRAP_SENTINEL;
        }

        if (open.compiled() instanceof StyleTag styleTag) {
            if (!isSingleStandardOwned(host, extraResolver, fastMask, open.name(), open.standardTag())) {
                return TRAP_SENTINEL;
            }
            return ComponentFrameAssembler.buildFrameN(styleTag.style(), rawChildren);
        }

        if (open.compiled() instanceof GradientTag gradient) {
            if (options.preserveOpenColorTags()) {
                return TRAP_SENTINEL;
            }
            if (isSingleStandardOwned(host, extraResolver, fastMask, open.name(), StandardTag.GRADIENT)) {
                return ComponentFrameAssembler.buildGradient(gradient.normalizedColors(), gradient.normalizedPhase(), rawChildren);
            }
            Tag customGrad = JitTagResolver.resolveStaticArgs(host, extraResolver, open.name(), open.staticArgs());
            return applyCustomGradientOverride(customGrad, rawChildren);
        }

        if (open.compiled() instanceof RainbowTag rainbow) {
            if (options.preserveOpenColorTags()) {
                return TRAP_SENTINEL;
            }
            if (!isSingleStandardOwned(host, extraResolver, fastMask, open.name(), StandardTag.RAINBOW)) {
                return TRAP_SENTINEL;
            }
            return ComponentFrameAssembler.buildRainbow(rainbow.reversed(), rainbow.dividedPhase(), rawChildren);
        }

        return TRAP_SENTINEL;
    }

    private static @Nullable Component applyMultiStylePreProcess(@NonNull JitHost host,
                                                                 @NonNull TagResolver extraResolver,
                                                                 int fastMask,
                                                                 @NonNull List<TemplateOp> ops,
                                                                 String @NonNull [] forbiddenCloseNames,
                                                                 Component @NonNull [] rawChildren) {
        Style merged = Style.empty();
        for (int i = ops.size() - 1; i >= 0; i--) {
            if (!(ops.get(i) instanceof OpenTagOp open)
                    || open.selfClosing()
                    || open.standardTag() == null
                    || !(open.compiled() instanceof StyleTag styleTag)
                    || isForbiddenClose(open.name(), forbiddenCloseNames)
                    || !isSingleStandardOwned(host, extraResolver, fastMask, open.name(), open.standardTag())) {
                return TRAP_SENTINEL;
            }
            merged = merged.isEmpty()
                    ? styleTag.style()
                    : merged.merge(styleTag.style(), Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        }
        return ComponentFrameAssembler.buildFrameN(merged, rawChildren);
    }

    static @Nullable Component applyCustomGradientOverride(@Nullable Tag customGrad, Component @NonNull [] rawChildren) {
        if (customGrad instanceof Inserting ins) {
            Component val = ins.value();
            if (!ins.allowsChildren()) {
                return ComponentFrameAssembler.prependAndBuild(val, rawChildren);
            }
            if (ComponentFrameAssembler.isEmptyLeafText(val)) {
                return ComponentFrameAssembler.buildFrameN(val.style(), rawChildren);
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

    private static boolean isSingleStandardOwned(@NonNull JitHost host,
                                                 @NonNull TagResolver extraResolver,
                                                 int fastMask,
                                                 @NonNull String name,
                                                 @NonNull StandardTag tag) {
        return (fastMask & StandardTagIndex.bit(tag)) != 0
                || StandardTagIndex.isStandardOwner(host.defaultTags(), extraResolver, name, tag);
    }

}
