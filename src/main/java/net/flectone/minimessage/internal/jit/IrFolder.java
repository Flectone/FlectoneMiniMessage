package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.internal.jit.IrNode.IrColorizerNode;
import net.flectone.minimessage.internal.jit.IrNode.IrFlexLeaf;
import net.flectone.minimessage.internal.jit.IrNode.IrFrameNode;
import net.flectone.minimessage.internal.jit.IrNode.IrInsertingContainer;
import net.flectone.minimessage.internal.jit.IrNode.IrInsertingLeaf;
import net.flectone.minimessage.internal.jit.IrNode.IrPreProcessFrame;
import net.flectone.minimessage.internal.jit.IrNode.IrPreProcessPlain;
import net.flectone.minimessage.internal.jit.IrNode.IrStaticComp;
import net.flectone.minimessage.internal.jit.IrNode.IrStrayCustomClose;
import net.flectone.minimessage.internal.jit.IrNode.IrStrayNewlineClose;
import net.flectone.minimessage.internal.jit.IrNode.IrUnresolvedGuard;
import net.flectone.minimessage.internal.jit.StyleExpr.ConstStyle;
import net.flectone.minimessage.internal.jit.StyleExpr.HoverStyle;
import net.flectone.minimessage.internal.template.ComponentFrameAssembler;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.Style;
import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure bottom-up partial evaluation pass over {@link IrNode}:
 * <ul>
 *   <li>folds pure static frame, colorizer, and speculative-const PreProcess subtrees into immutable {@link Component} constants</li>
 *   <li>folds static hover bodies into constant {@link Style} instances</li>
 *   <li>merges contiguous joinable static text siblings without introducing synthetic wrappers</li>
 *   <li>unwraps redundant empty-style single-child frames</li>
 * </ul>
 */
final class IrFolder {

    private IrFolder() {
    }

    static @NonNull IrNode fold(@NonNull IrNode node) {
        if (node instanceof IrStaticComp
                || node instanceof IrInsertingLeaf
                || node instanceof IrPreProcessPlain
                || node instanceof IrFlexLeaf
                || node instanceof IrUnresolvedGuard
                || node instanceof IrStrayNewlineClose
                || node instanceof IrStrayCustomClose) {
            return node;
        }

        if (node instanceof IrColorizerNode colorizer) {
            List<IrNode> foldedChildren = foldChildren(colorizer.children(), Style.empty());
            if (allStatic(foldedChildren) && !colorizer.bedrockAware() && colorizer.closedExplicitly()) {
                Component[] comps = extractStatic(foldedChildren);
                Component built = colorizer.gradient() != null
                        ? ComponentFrameAssembler.buildGradient(colorizer.gradient().normalizedColors(), colorizer.gradient().normalizedPhase(), comps)
                        : ComponentFrameAssembler.buildRainbow(colorizer.rainbow().reversed(), colorizer.rainbow().dividedPhase(), comps);
                return new IrStaticComp(built == null ? Component.empty() : built);
            }
            return new IrColorizerNode(colorizer.op(), colorizer.gradient(), colorizer.rainbow(),
                    colorizer.bedrockAware(), colorizer.closedExplicitly(), foldedChildren);
        }

        if (node instanceof IrInsertingContainer container) {
            return new IrInsertingContainer(container.op(), container.rawComponent(),
                    foldChildren(container.children(), Style.empty()));
        }

        if (node instanceof IrPreProcessFrame pp) {
            return foldPreProcessFrame(pp);
        }

        IrFrameNode frame = (IrFrameNode) node;
        StyleExpr styleExpr = frame.styleExpr();
        if (styleExpr instanceof HoverStyle hover) {
            IrNode foldedHover = fold(hover.hoverBody());
            if (foldedHover instanceof IrStaticComp staticHover) {
                styleExpr = new ConstStyle(Style.style(HoverEvent.showText(staticHover.component())));
            } else {
                styleExpr = new HoverStyle(foldedHover);
            }
        }

        Style constFrameStyle = styleExpr instanceof ConstStyle cs ? cs.style() : Style.empty();
        List<IrNode> foldedChildren = foldChildren(frame.children(), constFrameStyle);

        if (styleExpr instanceof ConstStyle cs && allStatic(foldedChildren)) {
            Component built = ComponentFrameAssembler.buildFrameN(cs.style(), extractStatic(foldedChildren));
            return new IrStaticComp(built == null ? Component.empty() : built);
        }

        if (styleExpr instanceof ConstStyle cs && cs.style().isEmpty() && foldedChildren.size() == 1) {
            return foldedChildren.getFirst();
        }

        return new IrFrameNode(styleExpr, foldedChildren);
    }

    private static @NonNull IrPreProcessFrame foldPreProcessFrame(@NonNull IrPreProcessFrame pp) {
        List<IrNode> foldedChildren = foldChildren(pp.children(), Style.empty());
        boolean hasFoldedStatic = false;
        Component foldedStatic = null;

        if (pp.speculativeConst() && pp.expectedValue() != null && allStatic(foldedChildren)) {
            if (pp.expectedStyle() != null) {
                foldedStatic = ComponentFrameAssembler.buildFrameN(pp.expectedStyle(), extractStatic(foldedChildren));
                hasFoldedStatic = true;
            } else if (pp.expectedGrad() != null) {
                foldedStatic = ComponentFrameAssembler.buildGradient(
                        pp.expectedGrad().normalizedColors(),
                        pp.expectedGrad().normalizedPhase(),
                        extractStatic(foldedChildren));
                hasFoldedStatic = true;
            }
        }

        return new IrPreProcessFrame(
                pp.op(), pp.expectedValue(), pp.expectedStyle(), pp.expectedGrad(),
                pp.expandedName(), pp.expandedStdTag(), pp.forbiddenCloseNames(),
                pp.speculativeConst(), pp.closedExplicitly(),
                foldedChildren, hasFoldedStatic, foldedStatic
        );
    }

    private static @NonNull List<IrNode> foldChildren(@NonNull List<IrNode> children, @NonNull Style frameStyle) {
        List<IrNode> folded = new ArrayList<>(children.size());
        for (IrNode child : children) {
            IrNode next = fold(child);
            if (next instanceof IrStaticComp sc) {
                Component normalized = ComponentFrameAssembler.normalizeChild(frameStyle, sc.component());
                if (normalized == null) {
                    continue;
                }
                if (!folded.isEmpty() && folded.getLast() instanceof IrStaticComp prev) {
                    if (ComponentFrameAssembler.canJoinText(prev.component(), normalized)) {
                        Component joined = ComponentFrameAssembler.joinText(
                                (TextComponent) prev.component(), (TextComponent) normalized);
                        folded.set(folded.size() - 1, new IrStaticComp(joined));
                        continue;
                    }
                }
                folded.add(normalized == sc.component() ? sc : new IrStaticComp(normalized));
            } else {
                folded.add(next);
            }
        }
        return List.copyOf(folded);
    }

    static boolean allStatic(@NonNull List<IrNode> nodes) {
        for (int i = 0; i < nodes.size(); i++) {
            if (!(nodes.get(i) instanceof IrStaticComp)) return false;
        }
        return true;
    }

    static Component @NonNull [] extractStatic(@NonNull List<IrNode> nodes) {
        Component[] comps = new Component[nodes.size()];
        for (int i = 0; i < comps.length; i++) {
            comps[i] = ((IrStaticComp) nodes.get(i)).component();
        }
        return comps;
    }

}
