package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.internal.jit.IrNode.IrColorizerNode;
import net.flectone.minimessage.internal.jit.IrNode.IrFrameNode;
import net.flectone.minimessage.internal.jit.IrNode.IrInsertingContainer;
import net.flectone.minimessage.internal.jit.IrNode.IrPreProcessFrame;
import net.flectone.minimessage.internal.jit.IrNode.IrStaticComp;
import net.flectone.minimessage.internal.template.CompiledTag.GradientTag;
import net.flectone.minimessage.internal.template.CompiledTag.RainbowTag;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.flectone.minimessage.internal.template.TemplateSyntaxSupport;
import net.kyori.adventure.text.Component;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Encapsulated sealed stack-frame hierarchy used exclusively during {@link IrLowerer} execution.
 */
sealed abstract class LoweringFrame permits
        LoweringFrame.StyleFrame,
        LoweringFrame.ColorizerFrame,
        LoweringFrame.InsertingContainerFrame,
        LoweringFrame.PreProcessLoweringFrame {

    private final @Nullable String name;
    private final @NonNull List<String> arguments;
    private final List<IrNode> children = new ArrayList<>(4);
    private final StringBuilder pendingText = new StringBuilder();

    private LoweringFrame(@Nullable String name, @NonNull List<String> arguments) {
        this.name = name;
        this.arguments = arguments;
    }

    final @Nullable String name() {
        return name;
    }

    final @NonNull List<String> arguments() {
        return arguments;
    }

    final void appendText(@NonNull String text) {
        pendingText.append(text);
    }

    final boolean hasUnclosedTagStart() {
        return TemplateSyntaxSupport.hasUnclosedTagStart(pendingText);
    }

    final void flushText() {
        if (!pendingText.isEmpty()) {
            children.add(new IrStaticComp(Component.text(pendingText.toString())));
            pendingText.setLength(0);
        }
    }

    final void addChild(@NonNull IrNode child) {
        flushText();
        children.add(child);
    }

    final boolean matchesClose(@NonNull String closeName, @NonNull List<String> closeArgs) {
        return closeName.equals(name) && TemplateSyntaxSupport.closes(closeArgs, arguments);
    }

    void recordCloseName(@NonNull String closeName) {
        // Only dynamic PreProcess frames track forbidden close names
    }

    final @NonNull IrNode finish(boolean closedExplicitly) {
        flushText();
        return buildNode(closedExplicitly, List.copyOf(children));
    }

    protected abstract @NonNull IrNode buildNode(boolean closedExplicitly, @NonNull List<IrNode> builtChildren);

    static final class StyleFrame extends LoweringFrame {

        private final @NonNull StyleExpr styleExpr;

        StyleFrame(@Nullable String name, @NonNull List<String> arguments, @NonNull StyleExpr styleExpr) {
            super(name, arguments);
            this.styleExpr = styleExpr;
        }

        @Override
        protected @NonNull IrNode buildNode(boolean closedExplicitly, @NonNull List<IrNode> builtChildren) {
            return new IrFrameNode(styleExpr, builtChildren);
        }

    }

    static final class ColorizerFrame extends LoweringFrame {

        private final @NonNull OpenTagOp openOp;
        private final @Nullable GradientTag gradient;
        private final @Nullable RainbowTag rainbow;
        private final boolean bedrockAware;

        ColorizerFrame(@NonNull OpenTagOp openOp,
                       @Nullable GradientTag gradient,
                       @Nullable RainbowTag rainbow,
                       boolean bedrockAware) {
            super(openOp.name(), openOp.arguments());
            this.openOp = openOp;
            this.gradient = gradient;
            this.rainbow = rainbow;
            this.bedrockAware = bedrockAware;
        }

        @Override
        protected @NonNull IrNode buildNode(boolean closedExplicitly, @NonNull List<IrNode> builtChildren) {
            return new IrColorizerNode(openOp, gradient, rainbow, bedrockAware, closedExplicitly, builtChildren);
        }

    }

    static final class InsertingContainerFrame extends LoweringFrame {

        private final @NonNull OpenTagOp openOp;

        InsertingContainerFrame(@NonNull OpenTagOp openOp) {
            super(openOp.name(), openOp.arguments());
            this.openOp = openOp;
        }

        @Override
        protected @NonNull IrNode buildNode(boolean closedExplicitly, @NonNull List<IrNode> builtChildren) {
            return new IrInsertingContainer(openOp, Component.text(openOp.raw()), builtChildren);
        }

    }

    static final class PreProcessLoweringFrame extends LoweringFrame {

        private final @NonNull IrPreProcessFrame spec;
        private final @Nullable Set<String> forbiddenCloseNames;

        PreProcessLoweringFrame(@Nullable String name,
                                @NonNull List<String> arguments,
                                @NonNull IrPreProcessFrame spec,
                                boolean trackForbiddenCloses) {
            super(name, arguments);
            this.spec = spec;
            this.forbiddenCloseNames = trackForbiddenCloses ? new LinkedHashSet<>(2) : null;
        }

        @Override
        void recordCloseName(@NonNull String closeName) {
            if (forbiddenCloseNames != null) {
                forbiddenCloseNames.add(closeName);
            }
        }

        @Override
        protected @NonNull IrNode buildNode(boolean closedExplicitly, @NonNull List<IrNode> builtChildren) {
            String[] forbidden = forbiddenCloseNames != null
                    ? forbiddenCloseNames.toArray(new String[0])
                    : spec.forbiddenCloseNames();
            return new IrPreProcessFrame(
                    spec.op(),
                    spec.expectedValue(),
                    spec.expectedStyle(),
                    spec.expectedGrad(),
                    spec.expandedName(),
                    spec.expandedStdTag(),
                    forbidden,
                    spec.speculativeConst(),
                    closedExplicitly,
                    builtChildren,
                    false,
                    null
            );
        }

    }

}
