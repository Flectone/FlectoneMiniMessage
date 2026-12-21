package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.internal.jit.IrNode.IrStaticComp;
import net.flectone.minimessage.internal.jit.LoweringFrame.ColorizerFrame;
import net.flectone.minimessage.internal.jit.LoweringFrame.StyleFrame;
import net.flectone.minimessage.internal.jit.StyleExpr.ConstStyle;
import net.flectone.minimessage.internal.jit.StyleExpr.DynamicClickStyle;
import net.flectone.minimessage.internal.jit.StyleExpr.HoverStyle;
import net.flectone.minimessage.internal.jit.StyleExpr.SpeculativeClickStyle;
import net.flectone.minimessage.internal.jit.StyleExpr.StaticRunCommandClickStyle;
import net.flectone.minimessage.internal.template.CompiledTag;
import net.flectone.minimessage.internal.template.CompiledTag.ClickTag;
import net.flectone.minimessage.internal.template.CompiledTag.GradientTag;
import net.flectone.minimessage.internal.template.CompiledTag.HoverTag;
import net.flectone.minimessage.internal.template.CompiledTag.InvalidTag;
import net.flectone.minimessage.internal.template.CompiledTag.NewlineTag;
import net.flectone.minimessage.internal.template.CompiledTag.RainbowTag;
import net.flectone.minimessage.internal.template.CompiledTag.ResetTag;
import net.flectone.minimessage.internal.template.CompiledTag.StyleTag;
import net.flectone.minimessage.internal.template.TemplateAst;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.flectone.minimessage.internal.template.TemplateSyntaxSupport;
import net.flectone.minimessage.tag.StandardTag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.Style;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.function.Function;

/**
 * Pure lowering logic for compiled standard Adventure tags.
 */
final class StandardTagLowerer {

    private StandardTagLowerer() {
    }

    static @Nullable JitRejectReason lower(@NonNull OpenTagOp open,
                                           ProfileSnapshot.@Nullable SiteSnapshot site,
                                           @Nullable SiteState snap,
                                           @NonNull List<LoweringFrame> stack,
                                           @NonNull ProfileSnapshot profile,
                                           boolean speculative,
                                           @NonNull Function<String, TemplateAst> astCompiler) {
        if (snap != null && snap.kind() != SiteKind.NONE && snap.kind() != SiteKind.STANDARD) {
            if (!(open.standardTag() == StandardTag.GRADIENT && site.standardTagWasShadowed())) {
                return snap.kind() == SiteKind.POLY
                        ? JitRejectReason.POLY_SITE
                        : JitRejectReason.UNSUPPORTED_STANDARD_TAG;
            }
        }

        CompiledTag compiled = open.compiled();
        if (compiled instanceof InvalidTag) {
            stack.getLast().appendText(open.raw());
            return null;
        }
        if (compiled instanceof StyleTag styleTag) {
            if (!open.selfClosing()) {
                stack.getLast().flushText();
                stack.add(new StyleFrame(open.name(), open.arguments(), new ConstStyle(styleTag.style())));
            }
            return null;
        }
        if (compiled instanceof ResetTag) {
            while (stack.size() > 1) {
                LoweringFrame top = stack.removeLast();
                stack.getLast().addChild(top.finish(true));
            }
            return null;
        }
        if (compiled instanceof NewlineTag) {
            stack.getLast().addChild(new IrStaticComp(Component.newline()));
            return null;
        }
        if (compiled instanceof GradientTag gradient) {
            if (!open.selfClosing()) {
                boolean bedrockAware = (site != null && site.standardTagWasShadowed())
                        || (!speculative && profile.isPoisoned(PoisonFlags.STANDARD_OWNERSHIP));
                stack.getLast().flushText();
                stack.add(new ColorizerFrame(open, gradient, null, bedrockAware));
            }
            return null;
        }
        if (compiled instanceof RainbowTag rainbow) {
            if (!open.selfClosing()) {
                stack.getLast().flushText();
                stack.add(new ColorizerFrame(open, null, rainbow, false));
            }
            return null;
        }
        if (compiled instanceof ClickTag click) {
            return lowerClick(open, click, site, stack, profile, speculative);
        }
        if (compiled instanceof HoverTag hover) {
            return lowerHover(open, hover, stack, profile, speculative, astCompiler);
        }
        return JitRejectReason.UNSUPPORTED_STANDARD_TAG;
    }

    private static @Nullable JitRejectReason lowerClick(@NonNull OpenTagOp open,
                                                        @NonNull ClickTag click,
                                                        ProfileSnapshot.@Nullable SiteSnapshot site,
                                                        @NonNull List<LoweringFrame> stack,
                                                        @NonNull ProfileSnapshot profile,
                                                        boolean speculative) {
        if (open.selfClosing()) return null;
        boolean isRunCmd = "run_command".equals(click.action());
        Function<String, ClickEvent<?>> cachedHandler = isRunCmd ? profile.monomorphicRunClickHandler() : null;
        StyleExpr clickExpr;
        if (!click.dynamicValue()) {
            if (click.standardStyle() == null) {
                stack.getLast().appendText(open.raw());
                return null;
            }
            if (isRunCmd) {
                String cmd = open.arguments().get(1);
                Style customStyle = null;
                if (cachedHandler != null) {
                    ClickEvent<?> ev = cachedHandler.apply(cmd);
                    if (ev != null) customStyle = Style.style(ev);
                }
                clickExpr = new StaticRunCommandClickStyle(cmd, click.standardStyle(), cachedHandler, customStyle);
            } else {
                clickExpr = new ConstStyle(click.standardStyle());
            }
        } else {
            String[] embedded = open.unquotedDynamicArgMask() == 0
                    ? TemplateSyntaxSupport.extractSimpleTagNames(open.arguments())
                    : null;
            boolean canSpeculate = speculative
                    && open.unquotedDynamicArgMask() == 0
                    && !profile.isPoisoned(PoisonFlags.STATIC_CLICK_ARG)
                    && (site == null || !site.clickArgHadPreProcess())
                    && embedded != null;
            if (canSpeculate) {
                String val = open.arguments().get(1);
                String nbt = open.arguments().size() >= 3 ? open.arguments().get(2) : null;
                ClickEvent<?> ev = TemplateSyntaxSupport.buildClickEvent(click.action(), val, nbt, null);
                if (ev == null) return JitRejectReason.UNSUPPORTED_STANDARD_TAG;
                Style customStyle = null;
                if (isRunCmd && cachedHandler != null) {
                    ClickEvent<?> cev = cachedHandler.apply(val);
                    if (cev != null) customStyle = Style.style(cev);
                }
                clickExpr = new SpeculativeClickStyle(click.action(), val, Style.style(ev), cachedHandler, customStyle, embedded);
            } else {
                clickExpr = new DynamicClickStyle(open, click.action());
            }
        }
        stack.getLast().flushText();
        stack.add(new StyleFrame(open.name(), open.arguments(), clickExpr));
        return null;
    }

    private static @Nullable JitRejectReason lowerHover(@NonNull OpenTagOp open,
                                                        @NonNull HoverTag hover,
                                                        @NonNull List<LoweringFrame> stack,
                                                        @NonNull ProfileSnapshot profile,
                                                        boolean speculative,
                                                        @NonNull Function<String, TemplateAst> astCompiler) {
        if (open.selfClosing()) return null;
        StyleExpr hoverExpr;
        if (hover.staticStyle() != null) {
            hoverExpr = new ConstStyle(hover.staticStyle());
        } else {
            LoweringResult inner = IrLowerer.lowerOps(hover.ast().ops(), profile, speculative, astCompiler);
            if (inner instanceof LoweringResult.Rejected(JitRejectReason reason)) {
                return reason;
            }
            hoverExpr = new HoverStyle(((LoweringResult.Lowered) inner).root());
        }
        stack.getLast().flushText();
        stack.add(new StyleFrame(open.name(), open.arguments(), hoverExpr));
        return null;
    }

}
