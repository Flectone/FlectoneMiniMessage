package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.CompiledTemplate;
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
import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure Java source emitter for Tier 1 conservative and Tier 2 dynamic runners.
 */
final class DynamicRunnerEmitter {

    private DynamicRunnerEmitter() {
    }

    static @NonNull GeneratedSource emit(@NonNull String className,
                                         @NonNull IrNode root,
                                         @NonNull GuardPlan guardPlan,
                                         @NonNull JitTier tier,
                                         @NonNull CompiledTemplate template,
                                         @NonNull TemplateProfile profile) {
        ConstPoolBuilder pool = new ConstPoolBuilder();
        int kTmpl = pool.add("CompiledTemplate", template);
        int kProf = pool.add("TemplateProfile", profile);

        int kStdNames = guardPlan.requiredStandardMask() != 0
                ? pool.add("String[]", guardPlan.requiredStandardNames())
                : -1;
        int kStdTags = guardPlan.requiredStandardMask() != 0
                ? pool.add("StandardTag[]", guardPlan.requiredStandardTags())
                : -1;

        StringBuilder body = new StringBuilder(1024);
        EmitContext ctx = new EmitContext(pool, body, kTmpl);
        String resultVar = emitNode(ctx, root);

        StringBuilder src = new StringBuilder(body.length() + 1024);
        appendClassHeader(src, className, pool);
        appendEntryGuards(src, guardPlan, kTmpl, kStdNames, kStdTags);
        appendBodyAndReturn(src, body, resultVar, kProf, tier, ctx.usesResolver());
        src.append("  public JitTier tier() { return JitTier.").append(tier.name()).append("; }\n");
        src.append("}\n");

        return new GeneratedSource(className, src.toString(), pool.toArray());
    }

    private static void appendClassHeader(@NonNull StringBuilder src,
                                          @NonNull String className,
                                          @NonNull ConstPoolBuilder pool) {
        src.append("package ").append(GeneratedTypes.RUNTIME_PACKAGE).append(";\n");
        src.append("import ").append(GeneratedTypes.IMPORT_COMPILED_TEMPLATE).append(";\n");
        src.append("import ").append(GeneratedTypes.IMPORT_RENDER_OPTIONS).append(";\n");
        src.append("import ").append(GeneratedTypes.IMPORT_FRAME_ASSEMBLER).append(";\n");
        src.append("import ").append(GeneratedTypes.IMPORT_STANDARD_TAG).append(";\n");
        src.append("import ").append(GeneratedTypes.IMPORT_COMPONENT).append(";\n");
        src.append("import ").append(GeneratedTypes.IMPORT_STYLE).append(";\n");
        src.append("import ").append(GeneratedTypes.IMPORT_TEXT_COLOR).append(";\n");
        src.append("import ").append(GeneratedTypes.IMPORT_TAG).append(";\n");
        src.append("import ").append(GeneratedTypes.IMPORT_TAG_RESOLVER).append(";\n");
        src.append("import java.lang.invoke.MethodHandles;\n");
        src.append("import java.util.List;\n");
        src.append("import java.util.function.Function;\n");
        src.append("public final class ").append(className).append(" implements JitRunner {\n");
        pool.emitDeclarations(src);
        src.append("  public Component render(JitHost host, TagResolver extraResolver, RenderOptions options) {\n");
    }

    private static void appendEntryGuards(@NonNull StringBuilder src,
                                          @NonNull GuardPlan guardPlan,
                                          int kTmpl,
                                          int kStdNames,
                                          int kStdTags) {
        if (guardPlan.checkPreserveOpenColorTags()) {
            src.append("    if (options.preserveOpenColorTags()) {\n");
            src.append("      return JitGuards.trap(host, K").append(kTmpl)
                    .append(", extraResolver, options, TrapReason.OPTIONS_HOOKS_PRESENT);\n");
            src.append("    }\n");
        }
        if (guardPlan.requiredStandardMask() != 0) {
            src.append("    if (!JitGuards.checkStandardTags(host, extraResolver, ")
                    .append(guardPlan.requiredStandardMask()).append(", K").append(kStdNames)
                    .append(", K").append(kStdTags).append(")) {\n");
            src.append("      return JitGuards.trap(host, K").append(kTmpl)
                    .append(", extraResolver, options, TrapReason.STANDARD_TAG_SHADOWED);\n");
            src.append("    }\n");
        }
    }

    private static void appendBodyAndReturn(@NonNull StringBuilder src,
                                            @NonNull StringBuilder body,
                                            @NonNull String resultVar,
                                            int kProf,
                                            @NonNull JitTier tier,
                                            boolean usesResolver) {
        String recordCall = tier == JitTier.TIER2_SPECULATIVE
                ? "host.recordTier2DynamicRender();"
                : "host.recordTier1Render();";
        if (usesResolver) {
            src.append("    Object[] slot = AdventureContextBridge.slot();\n");
            src.append("    TagResolver prevBase = AdventureContextBridge.base(slot);\n");
            src.append("    TagResolver prevExtra = AdventureContextBridge.extra(slot);\n");
            src.append("    AdventureContextBridge.set(slot, host.defaultTags(), extraResolver);\n");
            src.append("    try {\n");
            src.append(body);
            src.append("      K").append(kProf).append(".recordFastExecution();\n");
            src.append("      ").append(recordCall).append('\n');
            src.append("      return ComponentFrameAssembler.nonNull(").append(resultVar).append(");\n");
            src.append("    } finally {\n");
            src.append("      AdventureContextBridge.set(slot, prevBase, prevExtra);\n");
            src.append("    }\n");
        } else {
            src.append(body);
            src.append("    K").append(kProf).append(".recordFastExecution();\n");
            src.append("    ").append(recordCall).append('\n');
            src.append("    return ComponentFrameAssembler.nonNull(").append(resultVar).append(");\n");
        }
        src.append("  }\n");
    }

    private static @NonNull String emitNode(@NonNull EmitContext ctx, @NonNull IrNode node) {
        if (node instanceof IrStaticComp staticComp) {
            return ctx.constRef("Component", staticComp.component());
        }

        if (node instanceof IrStrayNewlineClose stray) {
            String kRaw = ctx.constRef("Component", stray.rawComponent());
            return "(options.ignoreStraySelfClosingTags() ? null : " + kRaw + ")";
        }

        if (node instanceof IrStrayCustomClose stray) {
            ctx.markUsesResolver();
            String kName = ctx.constRef("String", stray.name());
            String kRaw = ctx.constRef("Component", stray.rawComponent());
            String compVar = ctx.nextVar("c");
            ctx.out().append("      final Component ").append(compVar)
                    .append(" = JitTagResolver.resolveStrayCustomClose(host, extraResolver, options, ")
                    .append(kName).append(", ").append(kRaw).append(");\n");
            ctx.emitTrapIfSentinel(compVar, "TAG_KIND_MISMATCH");
            return compVar;
        }

        if (node instanceof IrInsertingLeaf leaf) {
            String tagVar = ctx.emitResolveOpenTag(leaf.op());
            String compVar = ctx.nextVar("c");
            ctx.out().append("      final Component ").append(compVar)
                    .append(" = JitSlotEvaluator.extractLeafInserting(").append(tagVar)
                    .append(", ").append(leaf.op().selfClosing()).append(");\n");
            ctx.emitTrapIfSentinel(compVar, "TAG_KIND_MISMATCH");
            return compVar;
        }

        if (node instanceof IrPreProcessPlain ppPlain) {
            String tagVar = ctx.emitResolveOpenTag(ppPlain.op());
            String compVar = ctx.nextVar("c");
            ctx.out().append("      final Component ").append(compVar)
                    .append(" = JitSlotEvaluator.extractPreProcessPlain(").append(tagVar).append(");\n");
            ctx.emitTrapIfSentinel(compVar, "TAG_KIND_MISMATCH");
            return compVar;
        }

        if (node instanceof IrFlexLeaf flex) {
            String tagVar = ctx.emitResolveOpenTag(flex.op());
            String kName = ctx.constRef("String", flex.op().name());
            String kRaw = ctx.constRef("Component", flex.rawComponent());
            String compVar = ctx.nextVar("c");
            ctx.out().append("      final Component ").append(compVar)
                    .append(" = JitSlotEvaluator.extractFlexLeaf(").append(tagVar)
                    .append(", ").append(flex.op().selfClosing())
                    .append(", options, ").append(kName).append(", ").append(kRaw).append(");\n");
            ctx.emitTrapIfSentinel(compVar, "TAG_KIND_MISMATCH");
            return compVar;
        }

        if (node instanceof IrUnresolvedGuard guard) {
            ctx.markUsesResolver();
            String kName = ctx.constRef("String", guard.op().name());
            String kRaw = ctx.constRef("Component", guard.rawComponent());
            ctx.out().append("      if (JitGuards.hasTag(host, extraResolver, ").append(kName).append(")) {\n");
            ctx.emitTrap("TAG_KIND_MISMATCH");
            ctx.out().append("      }\n");
            String compVar = ctx.nextVar("c");
            ctx.out().append("      final Component ").append(compVar)
                    .append(" = JitSlotEvaluator.resolveMissingOrRaw(options, ").append(kName)
                    .append(", ").append(kRaw).append(");\n");
            ctx.emitTrapIfSentinel(compVar, "OPTIONS_HOOKS_PRESENT");
            return compVar;
        }

        if (node instanceof IrInsertingContainer container) {
            String tagVar = ctx.emitResolveOpenTag(container.op());
            List<String> childVars = new ArrayList<>(container.children().size());
            for (IrNode child : container.children()) {
                childVars.add(emitNode(ctx, child));
            }
            String kName = ctx.constRef("String", container.op().name());
            String kRaw = ctx.constRef("Component", container.rawComponent());
            String compVar = ctx.nextVar("c");
            ctx.out().append("      final Component ").append(compVar)
                    .append(" = JitSlotEvaluator.buildInsertingContainer(").append(tagVar)
                    .append(", ").append(container.op().selfClosing())
                    .append(", options, ").append(kName).append(", ").append(kRaw);
            ctx.emitChildVarArgs(childVars);
            ctx.out().append(");\n");
            ctx.emitTrapIfSentinel(compVar, "TAG_KIND_MISMATCH");
            return compVar;
        }

        if (node instanceof IrPreProcessFrame pp) {
            return PreProcessCodeEmitter.emit(ctx, pp, child -> emitNode(ctx, child));
        }

        if (node instanceof IrColorizerNode colorizer) {
            return FrameCodeEmitter.emitColorizer(ctx, colorizer, child -> emitNode(ctx, child));
        }

        IrFrameNode frame = (IrFrameNode) node;
        String styleExprCode = StyleCodeEmitter.emit(ctx, frame.styleExpr(), child -> emitNode(ctx, child));
        return FrameCodeEmitter.emitStyledChildren(ctx, styleExprCode, frame.children(), child -> emitNode(ctx, child));
    }

}
