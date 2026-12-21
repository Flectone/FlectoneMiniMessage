package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.internal.jit.IrNode.IrColorizerNode;
import net.flectone.minimessage.internal.jit.IrNode.IrFrameNode;
import net.flectone.minimessage.internal.jit.IrNode.IrInsertingContainer;
import net.flectone.minimessage.internal.jit.IrNode.IrPreProcessFrame;
import net.flectone.minimessage.internal.jit.StyleExpr.HoverStyle;
import net.flectone.minimessage.tag.StandardTag;
import net.flectone.minimessage.tag.StandardTagIndex;
import org.jspecify.annotations.NonNull;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Pure pass that inspects a folded {@link IrNode} tree and {@link ProfileSnapshot} to derive
 * the exact entry guards ({@link GuardPlan}) required by the generated runner.
 */
final class GuardAnalyzer {

    private GuardAnalyzer() {
    }

    static @NonNull GuardPlan analyze(@NonNull IrNode root, @NonNull ProfileSnapshot snapshot) {
        TemplateMetadata meta = snapshot.metadata();
        Map<String, StandardTag> reqStd = new LinkedHashMap<>();
        String[] profReqNames = meta.requiredStandardNames();
        StandardTag[] profReqTags = meta.requiredStandardTags();
        for (int i = 0; i < profReqNames.length; i++) {
            reqStd.put(profReqNames[i], profReqTags[i]);
        }

        ScanState scan = new ScanState();
        walk(root, reqStd, scan);

        // If gradient is handled polymorphically (Java/Bedrock), don't fail entry guard on GRADIENT
        if (scan.hasBedrockGradient()) {
            reqStd.entrySet().removeIf(e -> e.getValue() == StandardTag.GRADIENT);
        }

        int requiredMask = 0;
        String[] reqNames = new String[reqStd.size()];
        StandardTag[] reqTags = new StandardTag[reqStd.size()];
        int idx = 0;
        for (Map.Entry<String, StandardTag> e : reqStd.entrySet()) {
            requiredMask |= StandardTagIndex.bit(e.getValue());
            reqNames[idx] = e.getKey();
            reqTags[idx] = e.getValue();
            idx++;
        }

        return new GuardPlan(requiredMask, reqNames, reqTags, scan.hasUnclosedColorizer());
    }

    private static void walk(@NonNull IrNode node,
                             @NonNull Map<String, StandardTag> reqStd,
                             @NonNull ScanState scan) {
        if (node instanceof IrColorizerNode colorizer) {
            if (colorizer.bedrockAware()) {
                scan.markBedrockGradient();
            }
            if (!colorizer.closedExplicitly()) {
                scan.markUnclosedColorizer();
            }
            for (IrNode child : colorizer.children()) {
                walk(child, reqStd, scan);
            }
            return;
        }
        if (node instanceof IrPreProcessFrame pp) {
            if (pp.speculativeConst() && pp.expandedName() != null && pp.expandedStdTag() != null) {
                reqStd.putIfAbsent(pp.expandedName(), pp.expandedStdTag());
            }
            if (!pp.closedExplicitly() && (pp.expectedGrad() != null || !pp.speculativeConst())) {
                scan.markUnclosedColorizer();
            }
            for (IrNode child : pp.children()) {
                walk(child, reqStd, scan);
            }
            return;
        }
        if (node instanceof IrInsertingContainer container) {
            for (IrNode child : container.children()) {
                walk(child, reqStd, scan);
            }
            return;
        }
        if (node instanceof IrFrameNode frame) {
            if (frame.styleExpr() instanceof HoverStyle hover) {
                walk(hover.hoverBody(), reqStd, scan);
            }
            for (IrNode child : frame.children()) {
                walk(child, reqStd, scan);
            }
        }
    }

    private static final class ScanState {

        private boolean hasBedrockGradient;
        private boolean hasUnclosedColorizer;

        private boolean hasBedrockGradient() {
            return hasBedrockGradient;
        }

        private boolean hasUnclosedColorizer() {
            return hasUnclosedColorizer;
        }

        private void markBedrockGradient() {
            hasBedrockGradient = true;
        }

        private void markUnclosedColorizer() {
            hasUnclosedColorizer = true;
        }

    }

}
