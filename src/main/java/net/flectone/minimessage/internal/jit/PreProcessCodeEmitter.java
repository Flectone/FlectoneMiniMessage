package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.internal.jit.IrNode.IrPreProcessFrame;
import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Emits Java source for speculative-constant and conservative-dynamic {@link IrPreProcessFrame} nodes.
 *
 * <p>Pure emitter: any constant folding of static children has already been performed by {@link IrFolder}.</p>
 */
final class PreProcessCodeEmitter {

    private PreProcessCodeEmitter() {
    }

    static @NonNull String emit(@NonNull EmitContext ctx,
                                @NonNull IrPreProcessFrame pp,
                                @NonNull Function<IrNode, String> emitNode) {
        String tagVar = ctx.emitResolveOpenTag(pp.op());
        List<IrNode> children = pp.children();

        if (pp.speculativeConst() && pp.expectedValue() != null) {
            String kVal = ctx.constRef("String", pp.expectedValue());
            ctx.out().append("      if (!JitGuards.matchesPreProcessValue(").append(tagVar)
                    .append(", ").append(kVal).append(")) {\n");
            ctx.emitTrap("PREPROCESS_VALUE_CHANGED");
            ctx.out().append("      }\n");

            if (pp.hasFoldedStatic()) {
                return pp.foldedStatic() == null ? "null" : ctx.constRef("Component", pp.foldedStatic());
            }

            if (pp.expectedStyle() != null) {
                String kStyle = ctx.constRef("Style", pp.expectedStyle());
                return FrameCodeEmitter.emitStyledChildren(ctx, kStyle, children, emitNode);
            }

            if (pp.expectedGrad() != null) {
                List<String> childVars = new ArrayList<>(children.size());
                for (IrNode child : children) {
                    childVars.add(emitNode.apply(child));
                }
                String kColors = ctx.constRef("TextColor[]", pp.expectedGrad().normalizedColors());
                String compVar = ctx.nextVar("c");
                ctx.out().append("      final Component ").append(compVar)
                        .append(" = ComponentFrameAssembler.buildGradient(").append(kColors)
                        .append(", ").append(pp.expectedGrad().normalizedPhase()).append("d");
                ctx.emitChildVarArgs(childVars);
                ctx.out().append(");\n");
                return compVar;
            }
        }

        List<String> childVars = new ArrayList<>(children.size());
        for (IrNode child : children) {
            childVars.add(emitNode.apply(child));
        }
        String kForbidden = ctx.constRef("String[]", pp.forbiddenCloseNames());
        String compVar = ctx.nextVar("c");
        ctx.out().append("      final Component ").append(compVar)
                .append(" = JitSlotEvaluator.applyDynamicPreProcessFrame(host, extraResolver, ")
                .append(tagVar).append(", options, ").append(kForbidden);
        ctx.emitChildVarArgs(childVars);
        ctx.out().append(");\n");
        ctx.emitTrapIfSentinel(compVar, "PREPROCESS_STRUCTURE_CHANGED");
        return compVar;
    }

}
