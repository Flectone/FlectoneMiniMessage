package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.internal.jit.IrNode.IrFlexLeaf;
import net.flectone.minimessage.internal.jit.IrNode.IrInsertingLeaf;
import net.flectone.minimessage.internal.jit.IrNode.IrPreProcessFrame;
import net.flectone.minimessage.internal.jit.IrNode.IrPreProcessPlain;
import net.flectone.minimessage.internal.jit.IrNode.IrUnresolvedGuard;
import net.flectone.minimessage.internal.jit.LoweringFrame.InsertingContainerFrame;
import net.flectone.minimessage.internal.jit.LoweringFrame.PreProcessLoweringFrame;
import net.flectone.minimessage.internal.template.TemplateAst;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.kyori.adventure.text.Component;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.function.Function;

/**
 * Pure lowering logic for profiled custom and speculative {@code PreProcess} open-tag sites.
 */
final class CustomSiteLowerer {

    private CustomSiteLowerer() {
    }

    static @Nullable JitRejectReason lower(@NonNull OpenTagOp open,
                                           @Nullable SiteState snap,
                                           @NonNull List<LoweringFrame> stack,
                                           @NonNull ProfileSnapshot profile,
                                           boolean speculative,
                                           @NonNull Function<String, TemplateAst> astCompiler) {
        if (snap == null) {
            return JitRejectReason.UNSUPPORTED_SITE_KIND;
        }

        LoweringFrame current = stack.getLast();
        SiteKind kind = snap.kind();

        if (kind == SiteKind.INSERTING_LEAF) {
            if (speculative && !profile.isPoisoned(PoisonFlags.TAG_SPECULATION)) {
                current.addChild(new IrInsertingLeaf(open));
            } else {
                if (current.hasUnclosedTagStart()) {
                    return JitRejectReason.UNCLOSED_ANGLE_BEFORE_TAG;
                }
                current.addChild(new IrFlexLeaf(open, Component.text(open.raw())));
            }
            return null;
        }

        if (kind == SiteKind.PREPROCESS_PLAIN) {
            if (current.hasUnclosedTagStart()) {
                return JitRejectReason.UNCLOSED_ANGLE_BEFORE_TAG;
            }
            if (speculative && !profile.isPoisoned(PoisonFlags.TAG_SPECULATION)) {
                current.addChild(new IrPreProcessPlain(open));
            } else {
                current.addChild(new IrFlexLeaf(open, Component.text(open.raw())));
            }
            return null;
        }

        if (kind == SiteKind.FLEX_LEAF) {
            if (current.hasUnclosedTagStart()) {
                return JitRejectReason.UNCLOSED_ANGLE_BEFORE_TAG;
            }
            current.addChild(new IrFlexLeaf(open, Component.text(open.raw())));
            return null;
        }

        if (kind == SiteKind.INSERTING_CONTAINER || kind == SiteKind.FLEX_CONTAINER) {
            current.flushText();
            stack.add(new InsertingContainerFrame(open));
            return null;
        }

        if ((kind == SiteKind.PREPROCESS_CONST_STYLE
                || kind == SiteKind.PREPROCESS_CONST_GRADIENT
                || kind == SiteKind.PREPROCESS_VAR_FRAME)
                && !profile.isPoisoned(PoisonFlags.PREPROCESS_STYLE)) {
            return lowerPreProcessFrame(open, snap, kind, stack, profile, speculative, astCompiler);
        }

        if (kind == SiteKind.UNRESOLVED) {
            if (speculative && !profile.isPoisoned(PoisonFlags.TAG_SPECULATION)) {
                current.addChild(new IrUnresolvedGuard(open, Component.text(open.raw())));
            } else {
                if (current.hasUnclosedTagStart()) {
                    return JitRejectReason.UNCLOSED_ANGLE_BEFORE_TAG;
                }
                current.addChild(new IrFlexLeaf(open, Component.text(open.raw())));
            }
            return null;
        }

        if (kind == SiteKind.STANDARD && open.standardTag() != null) {
            return JitRejectReason.UNSUPPORTED_STANDARD_TAG;
        }
        return kind == SiteKind.POLY
                ? JitRejectReason.POLY_SITE
                : JitRejectReason.UNSUPPORTED_SITE_KIND;
    }

    private static @Nullable JitRejectReason lowerPreProcessFrame(@NonNull OpenTagOp open,
                                                                  @NonNull SiteState snap,
                                                                  @NonNull SiteKind kind,
                                                                  @NonNull List<LoweringFrame> stack,
                                                                  @NonNull ProfileSnapshot profile,
                                                                  boolean speculative,
                                                                  @NonNull Function<String, TemplateAst> astCompiler) {
        LoweringFrame current = stack.getLast();
        if (current.hasUnclosedTagStart()) {
            return JitRejectReason.UNCLOSED_ANGLE_BEFORE_TAG;
        }
        current.flushText();

        boolean canConstStyle = speculative
                && kind == SiteKind.PREPROCESS_CONST_STYLE
                && snap.expectedPreProcessValue() != null
                && snap.expectedPreProcessStyle() != null
                && !profile.isPoisoned(PoisonFlags.PREPROCESS_CONST);

        boolean canConstGrad = speculative
                && kind == SiteKind.PREPROCESS_CONST_GRADIENT
                && snap.expectedPreProcessValue() != null
                && snap.expectedPreProcessGradient() != null
                && !profile.isPoisoned(PoisonFlags.PREPROCESS_CONST)
                && !profile.isPoisoned(PoisonFlags.STANDARD_OWNERSHIP);

        if (canConstStyle || canConstGrad) {
            TemplateAst expanded = astCompiler.apply(snap.expectedPreProcessValue());
            if (expanded.ops().size() != 1
                    || !(expanded.ops().getFirst() instanceof OpenTagOp expOpen)
                    || expOpen.standardTag() == null) {
                return JitRejectReason.UNSUPPORTED_SITE_KIND;
            }
            IrPreProcessFrame spec = new IrPreProcessFrame(
                    open,
                    snap.expectedPreProcessValue(),
                    canConstStyle ? snap.expectedPreProcessStyle() : null,
                    canConstGrad ? snap.expectedPreProcessGradient() : null,
                    expOpen.name(),
                    expOpen.standardTag(),
                    new String[0],
                    true,
                    false,
                    List.of(),
                    false,
                    null
            );
            stack.add(new PreProcessLoweringFrame(expOpen.name(), expOpen.arguments(), spec, false));
        } else {
            IrPreProcessFrame spec = new IrPreProcessFrame(
                    open, null, null, null, null, null, new String[0], false, false, List.of(), false, null
            );
            stack.add(new PreProcessLoweringFrame(null, List.of(), spec, true));
        }
        return null;
    }

}
