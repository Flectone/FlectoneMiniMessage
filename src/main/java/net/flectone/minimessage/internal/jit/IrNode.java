package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.internal.template.CompiledTag.GradientTag;
import net.flectone.minimessage.internal.template.CompiledTag.RainbowTag;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.flectone.minimessage.tag.StandardTag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.Style;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * High-level typed IR tree produced by {@link IrLowerer}, partially evaluated by {@link IrFolder},
 * analyzed by {@link GuardAnalyzer}, and lowered to Java source by {@link DynamicRunnerEmitter}.
 */
sealed interface IrNode permits
        IrNode.IrStaticComp,
        IrNode.IrInsertingLeaf,
        IrNode.IrPreProcessPlain,
        IrNode.IrFlexLeaf,
        IrNode.IrUnresolvedGuard,
        IrNode.IrStrayNewlineClose,
        IrNode.IrStrayCustomClose,
        IrNode.IrInsertingContainer,
        IrNode.IrPreProcessFrame,
        IrNode.IrFrameNode,
        IrNode.IrColorizerNode {

    record IrStaticComp(@NonNull Component component) implements IrNode {
    }

    record IrInsertingLeaf(@NonNull OpenTagOp op) implements IrNode {
    }

    record IrPreProcessPlain(@NonNull OpenTagOp op) implements IrNode {
    }

    record IrFlexLeaf(@NonNull OpenTagOp op, @NonNull Component rawComponent) implements IrNode {
    }

    record IrUnresolvedGuard(@NonNull OpenTagOp op, @NonNull Component rawComponent) implements IrNode {
    }

    record IrStrayNewlineClose(@NonNull Component rawComponent) implements IrNode {
    }

    record IrStrayCustomClose(@NonNull String name, @NonNull Component rawComponent) implements IrNode {
    }

    record IrInsertingContainer(@NonNull OpenTagOp op,
                                @NonNull Component rawComponent,
                                @NonNull List<IrNode> children) implements IrNode {
    }

    record IrPreProcessFrame(@NonNull OpenTagOp op,
                             @Nullable String expectedValue,
                             @Nullable Style expectedStyle,
                             @Nullable GradientTag expectedGrad,
                             @Nullable String expandedName,
                             @Nullable StandardTag expandedStdTag,
                             String @NonNull [] forbiddenCloseNames,
                             boolean speculativeConst,
                             boolean closedExplicitly,
                             @NonNull List<IrNode> children,
                             boolean hasFoldedStatic,
                             @Nullable Component foldedStatic) implements IrNode {
    }

    record IrFrameNode(@NonNull StyleExpr styleExpr, @NonNull List<IrNode> children) implements IrNode {
    }

    record IrColorizerNode(@NonNull OpenTagOp op,
                           @Nullable GradientTag gradient,
                           @Nullable RainbowTag rainbow,
                           boolean bedrockAware,
                           boolean closedExplicitly,
                           @NonNull List<IrNode> children) implements IrNode {
    }

}
