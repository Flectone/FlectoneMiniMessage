package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.internal.jit.StyleExpr.ConstStyle;
import net.flectone.minimessage.internal.jit.StyleExpr.DynamicClickStyle;
import net.flectone.minimessage.internal.jit.StyleExpr.HoverStyle;
import net.flectone.minimessage.internal.jit.StyleExpr.SpeculativeClickStyle;
import net.flectone.minimessage.internal.jit.StyleExpr.StaticRunCommandClickStyle;
import org.jspecify.annotations.NonNull;

import java.util.function.Function;

/**
 * Emits Java source for {@link StyleExpr} nodes (constant, click, and hover styles).
 */
final class StyleCodeEmitter {

    private StyleCodeEmitter() {
    }

    static @NonNull String emit(@NonNull EmitContext ctx,
                                @NonNull StyleExpr styleExpr,
                                @NonNull Function<IrNode, String> emitNode) {
        if (styleExpr instanceof ConstStyle cs) {
            return ctx.constRef("Style", cs.style());
        }

        if (styleExpr instanceof StaticRunCommandClickStyle runClick) {
            String kCmd = ctx.constRef("String", runClick.command());
            String stdRef = runClick.standardStyle() != null ? ctx.constRef("Style", runClick.standardStyle()) : "null";
            String handlerRef = runClick.cachedHandler() != null ? ctx.constRef("Function", runClick.cachedHandler()) : "null";
            String customRef = runClick.cachedCustomStyle() != null ? ctx.constRef("Style", runClick.cachedCustomStyle()) : "null";
            String styleVar = ctx.nextVar("s");
            ctx.out().append("      final Style ").append(styleVar)
                    .append(" = JitStyleRuntime.resolveStaticRunCommandStyle(").append(kCmd)
                    .append(", ").append(stdRef).append(", ").append(handlerRef).append(", ").append(customRef)
                    .append(", options);\n");
            ctx.out().append("      if (").append(styleVar).append(" == null) {\n");
            ctx.emitTrap("CLICK_ARG_PREPROCESS");
            ctx.out().append("      }\n");
            return styleVar;
        }

        if (styleExpr instanceof SpeculativeClickStyle clickSpec) {
            if (clickSpec.embeddedTagNames().length > 0) {
                ctx.markUsesResolver();
                String kEmbedded = ctx.constRef("String[]", clickSpec.embeddedTagNames());
                ctx.out().append("      if (!JitGuards.noPreProcessInArg(host, extraResolver, ")
                        .append(kEmbedded).append(")) {\n");
                ctx.emitTrap("CLICK_ARG_PREPROCESS");
                ctx.out().append("      }\n");
            }
            if ("run_command".equals(clickSpec.action())) {
                String kCmd = ctx.constRef("String", clickSpec.command());
                String kStd = ctx.constRef("Style", clickSpec.standardStyle());
                String handlerRef = clickSpec.cachedHandler() != null ? ctx.constRef("Function", clickSpec.cachedHandler()) : "null";
                String customRef = clickSpec.cachedCustomStyle() != null ? ctx.constRef("Style", clickSpec.cachedCustomStyle()) : "null";
                String styleVar = ctx.nextVar("s");
                ctx.out().append("      final Style ").append(styleVar)
                        .append(" = JitStyleRuntime.resolveStaticRunCommandStyle(").append(kCmd)
                        .append(", ").append(kStd).append(", ").append(handlerRef).append(", ").append(customRef)
                        .append(", options);\n");
                ctx.out().append("      if (").append(styleVar).append(" == null) {\n");
                ctx.emitTrap("CLICK_ARG_PREPROCESS");
                ctx.out().append("      }\n");
                return styleVar;
            }
            return ctx.constRef("Style", clickSpec.standardStyle());
        }

        if (styleExpr instanceof DynamicClickStyle clickDyn) {
            ctx.markUsesResolver();
            String kOp = ctx.constRef(GeneratedTypes.TYPE_OPEN_TAG_OP, clickDyn.op());
            String kAction = ctx.constRef("String", clickDyn.action());
            String styleVar = ctx.nextVar("s");
            ctx.out().append("      final Style ").append(styleVar)
                    .append(" = JitStyleRuntime.resolveDynamicClickStyle(host, extraResolver, ")
                    .append(kOp).append(", ").append(kAction).append(", options);\n");
            ctx.out().append("      if (").append(styleVar).append(" == null) {\n");
            ctx.emitTrap("CLICK_ARG_PREPROCESS");
            ctx.out().append("      }\n");
            return styleVar;
        }

        HoverStyle hover = (HoverStyle) styleExpr;
        String hoverBodyVar = emitNode.apply(hover.hoverBody());
        String styleVar = ctx.nextVar("s");
        ctx.out().append("      final Style ").append(styleVar)
                .append(" = JitStyleRuntime.hoverStyle(").append(hoverBodyVar).append(");\n");
        return styleVar;
    }

}
