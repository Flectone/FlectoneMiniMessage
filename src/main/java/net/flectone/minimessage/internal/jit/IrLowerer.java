package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.internal.jit.IrNode.IrStrayCustomClose;
import net.flectone.minimessage.internal.jit.IrNode.IrStrayNewlineClose;
import net.flectone.minimessage.internal.jit.LoweringFrame.StyleFrame;
import net.flectone.minimessage.internal.jit.StyleExpr.ConstStyle;
import net.flectone.minimessage.internal.template.TemplateAst;
import net.flectone.minimessage.internal.template.TemplateOp;
import net.flectone.minimessage.internal.template.TemplateOp.CloseTagOp;
import net.flectone.minimessage.internal.template.TemplateOp.LiteralOp;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.flectone.minimessage.tag.StandardTag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.Style;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Pure lowering pass transforming a flat {@link TemplateAst} + immutable {@link ProfileSnapshot}
 * into a structured {@link IrNode} tree (or typed {@link LoweringResult.Rejected}).
 */
final class IrLowerer {

    private IrLowerer() {
    }

    static @NonNull LoweringResult lower(@NonNull TemplateAst ast,
                                         @NonNull ProfileSnapshot profile,
                                         boolean speculative,
                                         @NonNull Function<String, TemplateAst> astCompiler) {
        return lowerOps(ast.ops(), profile, speculative, astCompiler);
    }

    static @NonNull LoweringResult lowerOps(@NonNull List<TemplateOp> ops,
                                            @NonNull ProfileSnapshot profile,
                                            boolean speculative,
                                            @NonNull Function<String, TemplateAst> astCompiler) {
        List<LoweringFrame> stack = new ArrayList<>(8);
        stack.add(new StyleFrame(null, List.of(), new ConstStyle(Style.empty())));

        for (TemplateOp op : ops) {
            if (op instanceof LiteralOp literal) {
                stack.getLast().appendText(literal.text());
            } else if (op instanceof OpenTagOp open) {
                JitRejectReason reject = lowerOpenTag(open, stack, profile, speculative, astCompiler);
                if (reject != null) {
                    return new LoweringResult.Rejected(reject);
                }
            } else if (op instanceof CloseTagOp close) {
                JitRejectReason reject = lowerCloseTag(close, stack);
                if (reject != null) {
                    return new LoweringResult.Rejected(reject);
                }
            }
        }

        while (stack.size() > 1) {
            LoweringFrame top = stack.removeLast();
            stack.getLast().addChild(top.finish(false));
        }

        return new LoweringResult.Lowered(stack.getFirst().finish(false));
    }

    private static @Nullable JitRejectReason lowerOpenTag(@NonNull OpenTagOp open,
                                                          @NonNull List<LoweringFrame> stack,
                                                          @NonNull ProfileSnapshot profile,
                                                          boolean speculative,
                                                          @NonNull Function<String, TemplateAst> astCompiler) {
        ProfileSnapshot.SiteSnapshot site = profile.site(open.siteIndex());
        SiteState snap = site != null ? site.state() : null;

        if (open.standardTag() != null && open.compiled() != null) {
            return StandardTagLowerer.lower(open, site, snap, stack, profile, speculative, astCompiler);
        }
        return CustomSiteLowerer.lower(open, snap, stack, profile, speculative, astCompiler);
    }

    private static @Nullable JitRejectReason lowerCloseTag(@NonNull CloseTagOp close,
                                                           @NonNull List<LoweringFrame> stack) {
        if (close.standardTag() == null) {
            for (int i = stack.size() - 1; i >= 1; i--) {
                LoweringFrame frame = stack.get(i);
                frame.recordCloseName(close.name());
                if (close.name().equals(frame.name())) {
                    return JitRejectReason.CUSTOM_MATCHING_CLOSE;
                }
            }
            stack.getLast().addChild(new IrStrayCustomClose(close.name(), Component.text(close.raw())));
            return null;
        }
        if (close.standardTag() == StandardTag.RESET) {
            return null;
        }
        if (close.standardTag() == StandardTag.NEWLINE) {
            stack.getLast().addChild(new IrStrayNewlineClose(Component.text(close.raw())));
            return null;
        }

        int matchIndex = -1;
        for (int i = stack.size() - 1; i >= 1; i--) {
            LoweringFrame frame = stack.get(i);
            frame.recordCloseName(close.name());
            if (frame.matchesClose(close.name(), close.arguments())) {
                matchIndex = i;
                break;
            }
        }

        if (matchIndex < 0) {
            stack.getLast().appendText(close.raw());
        } else {
            while (stack.size() - 1 >= matchIndex) {
                LoweringFrame top = stack.removeLast();
                stack.getLast().addChild(top.finish(true));
            }
        }
        return null;
    }

}
