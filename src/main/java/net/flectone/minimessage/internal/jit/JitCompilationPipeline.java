package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.CompiledTemplate;
import net.flectone.minimessage.internal.template.TemplateAst;
import org.jspecify.annotations.NonNull;

import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Pure JIT compilation pipeline functions: static-specialization eligibility and
 * IR lowering -> folding -> guard analysis -> dynamic source emission.
 */
final class JitCompilationPipeline {

    sealed interface DynamicPlan permits DynamicPlan.SourceReady, DynamicPlan.Rejected {

        record SourceReady(@NonNull GeneratedSource generated, @NonNull JitTier targetTier) implements DynamicPlan {
        }

        record Rejected(@NonNull JitRejectReason reason) implements DynamicPlan {
        }

    }

    private JitCompilationPipeline() {
    }

    static boolean isEligibleForStaticSpecialization(boolean speculative, @NonNull ProfileSnapshot snap) {
        TemplateMetadata meta = snap.metadata();
        return speculative
                && meta.staticallyStandardOnly()
                && !meta.hasRunCommandClick()
                && !meta.hasStrayCloseSensitiveTags()
                && !snap.sawPreserveOpenColorTags()
                && !snap.isPoisoned(PoisonFlags.STATIC_CONST)
                && !snap.isPoisoned(PoisonFlags.STANDARD_OWNERSHIP);
    }

    static @NonNull DynamicPlan buildDynamicSource(@NonNull CompiledTemplate template,
                                                   @NonNull TemplateAst ast,
                                                   @NonNull TemplateProfile profile,
                                                   @NonNull ProfileSnapshot snap,
                                                   boolean speculative,
                                                   @NonNull Function<String, TemplateAst> astCompiler,
                                                   @NonNull LongSupplier classSequence) {
        boolean effectiveSpeculative = speculative;
        LoweringResult lowered = IrLowerer.lower(ast, snap, effectiveSpeculative, astCompiler);
        if (lowered instanceof LoweringResult.Rejected && effectiveSpeculative) {
            lowered = IrLowerer.lower(ast, snap, false, astCompiler);
            effectiveSpeculative = false;
        }
        if (lowered instanceof LoweringResult.Rejected(JitRejectReason reason)) {
            return new DynamicPlan.Rejected(reason);
        }

        IrNode folded = IrFolder.fold(((LoweringResult.Lowered) lowered).root());
        GuardPlan guardPlan = GuardAnalyzer.analyze(folded, snap);
        JitTier targetTier = effectiveSpeculative ? JitTier.TIER2_SPECULATIVE : JitTier.TIER1_CONSERVATIVE;
        String className = (targetTier == JitTier.TIER2_SPECULATIVE ? "JitTier2$" : "JitTier1$")
                + classSequence.getAsLong();

        GeneratedSource generated = DynamicRunnerEmitter.emit(
                className, folded, guardPlan, targetTier, template, profile);
        return new DynamicPlan.SourceReady(generated, targetTier);
    }

}
