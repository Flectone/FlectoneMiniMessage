package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.internal.template.CompiledTag.GradientTag;
import net.flectone.minimessage.internal.template.CompiledTag.RainbowTag;
import net.flectone.minimessage.internal.template.CompiledTag.StyleTag;
import net.flectone.minimessage.internal.template.TemplateOp;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.kyori.adventure.text.Component;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Pure classifier mapping an expanded {@code PreProcess} value and its parsed AST ops
 * to the corresponding {@link SiteState} lattice join.
 */
final class PreProcessClassifier {

    private PreProcessClassifier() {
    }

    static @NonNull SiteState classifyAndJoin(@NonNull SiteState current,
                                              @NonNull String value,
                                              @Nullable Component innerPlain,
                                              @NonNull List<TemplateOp> innerOps) {
        if (value.isEmpty()) {
            return SiteStateLattice.joinPreProcessVarFrame(current);
        }
        if (innerPlain != null) {
            return (value.indexOf('<') < 0 && value.indexOf('\\') < 0)
                    ? SiteStateLattice.joinPreProcessPlain(current)
                    : SiteState.POLY;
        }
        if (innerOps.size() == 1
                && innerOps.getFirst() instanceof OpenTagOp exp
                && !exp.selfClosing()
                && exp.standardTag() != null) {
            if (exp.compiled() instanceof StyleTag styleTag) {
                return SiteStateLattice.joinPreProcessStyle(current, value, styleTag.style());
            }
            if (exp.compiled() instanceof GradientTag gradientTag) {
                return SiteStateLattice.joinPreProcessGradient(current, value, gradientTag);
            }
            if (exp.compiled() instanceof RainbowTag) {
                return SiteStateLattice.joinPreProcessVarFrame(current);
            }
            return SiteState.POLY;
        }
        if (isAllOpeningStyleTags(innerOps)) {
            return SiteStateLattice.joinPreProcessVarFrame(current);
        }
        return SiteState.POLY;
    }

    private static boolean isAllOpeningStyleTags(@NonNull List<TemplateOp> ops) {
        if (ops.isEmpty()) return false;
        for (int i = 0; i < ops.size(); i++) {
            if (!(ops.get(i) instanceof OpenTagOp open)
                    || open.selfClosing()
                    || open.standardTag() == null
                    || !(open.compiled() instanceof StyleTag)) {
                return false;
            }
        }
        return true;
    }

}
