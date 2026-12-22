package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.internal.jit.IrNode.IrColorizerNode;
import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Emits Java source for styled frames ({@code ComponentFrameAssembler.buildFrame1/2/N})
 * and colorizer nodes ({@code gradient} / {@code rainbow}).
 */
final class FrameCodeEmitter {

    private FrameCodeEmitter() {
    }

    static @NonNull String emitStyledChildren(@NonNull EmitContext ctx,
                                              @NonNull String styleExprCode,
                                              @NonNull List<IrNode> children,
                                              @NonNull Function<IrNode, String> emitNode) {
        int n = children.size();
        if (n == 0) {
            String compVar = ctx.nextVar("c");
            ctx.out().append("      final Component ").append(compVar)
                    .append(" = ComponentFrameAssembler.buildFrame1(").append(styleExprCode).append(", null);\n");
            return compVar;
        }

        List<String> childVars = new ArrayList<>(n);

        for (IrNode child : children) {
            childVars.add(emitNode.apply(child));
        }

        String compVar = ctx.nextVar("c");

        if (n == 1) {
            ctx.out().append("      final Component ").append(compVar)
                    .append(" = ComponentFrameAssembler.buildFrame1(").append(styleExprCode)
                    .append(", ").append(childVars.get(0)).append(");\n");
        } else if (n == 2) {
            ctx.out().append("      final Component ").append(compVar)
                    .append(" = ComponentFrameAssembler.buildFrame2(").append(styleExprCode)
                    .append(", ").append(childVars.get(0))
                    .append(", ").append(childVars.get(1)).append(");\n");
        } else {
            ctx.out().append("      final Component ").append(compVar)
                    .append(" = ComponentFrameAssembler.buildFrameN(").append(styleExprCode)
                    .append(", new Component[]{");
            for (int i = 0; i < n; i++) {
                if (i > 0) ctx.out().append(", ");
                ctx.out().append(childVars.get(i));
            }

            ctx.out().append("});\n");
        }

        return compVar;
    }

    static @NonNull String emitColorizer(@NonNull EmitContext ctx,
                                         @NonNull IrColorizerNode colorizer,
                                         @NonNull Function<IrNode, String> emitNode) {
        List<String> childVars = new ArrayList<>(colorizer.children().size());

        for (IrNode child : colorizer.children()) {
            childVars.add(emitNode.apply(child));
        }

        String compVar = ctx.nextVar("c");

        if (colorizer.gradient() != null && colorizer.bedrockAware()) {
            ctx.markUsesResolver();
            String kOp = ctx.constRef(GeneratedTypes.TYPE_OPEN_TAG_OP, colorizer.op());
            String kColors = ctx.constRef("TextColor[]", colorizer.gradient().normalizedColors());
            ctx.out().append("      final Component ").append(compVar)
                    .append(" = JitColorizerRuntime.buildJavaOrBedrockGradient(host, extraResolver, ").append(kOp)
                    .append(", ").append(kColors)
                    .append(", ").append(colorizer.gradient().normalizedPhase()).append("d, options");
            ctx.emitChildVarArgs(childVars);
            ctx.out().append(");\n");
            ctx.emitTrapIfSentinel(compVar, "STANDARD_TAG_SHADOWED");
            return compVar;
        }

        if (colorizer.gradient() != null) {
            String kColors = ctx.constRef("TextColor[]", colorizer.gradient().normalizedColors());
            ctx.out().append("      final Component ").append(compVar)
                    .append(" = ComponentFrameAssembler.buildGradient(").append(kColors)
                    .append(", ").append(colorizer.gradient().normalizedPhase()).append("d");
        } else {
            ctx.out().append("      final Component ").append(compVar)
                    .append(" = ComponentFrameAssembler.buildRainbow(")
                    .append(colorizer.rainbow().reversed())
                    .append(", ").append(colorizer.rainbow().dividedPhase()).append("d");
        }

        ctx.emitChildVarArgs(childVars);
        ctx.out().append(");\n");
        return compVar;
    }

}
