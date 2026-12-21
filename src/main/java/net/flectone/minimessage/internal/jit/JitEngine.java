package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.CompiledTemplate;
import net.flectone.minimessage.FlectoneMiniMessageProperties;
import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.internal.template.FallbackTriggerKind;
import net.flectone.minimessage.internal.template.RenderOptionSupport;
import net.flectone.minimessage.internal.template.TemplateAst;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Single entry point to the consolidated {@code internal.jit} subsystem owned by {@code EngineResources}.
 *
 * <p>Orchestrates compiled runner dispatch, Tier 0 profile warmup, trap deoptimization,
 * fallback-direct promotion, and background compilation via {@link JitCompilationService}.</p>
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public final class JitEngine {

    private final FlectoneMiniMessageProperties properties;
    private final @Nullable JitMetricsCollector metrics;
    private final JitCompilationService compilationService;

    public JitEngine(@NonNull FlectoneMiniMessageProperties properties,
                     @Nullable JitMetricsCollector metrics) {
        this.properties = properties;
        this.metrics = metrics;
        this.compilationService = new JitCompilationService(properties, metrics);
    }

    public int activeJitClassCount() {
        return compilationService.activeJitClassCount();
    }

    public boolean isWorkerAlive() {
        return compilationService.isWorkerAlive();
    }

    public void awaitIdle(long timeoutMs) {
        compilationService.awaitIdle(timeoutMs);
    }

    public void close() {
        compilationService.close();
    }

    public @Nullable Component tryExecute(@NonNull JitHost host,
                                          @Nullable TemplateProfile profile,
                                          @NonNull TagResolver resolver,
                                          @NonNull RenderOptions options) {
        if (profile == null) {
            return null;
        }
        JitRunner runner = profile.runner();
        return runner != null ? runner.render(host, resolver, options) : null;
    }

    /**
     * Records a Tier 0 interpreter invocation on {@code profile}, triggering background compilation
     * once the warmup threshold is reached. Returns {@code true} if the caller should collect per-site
     * observations during this Tier 0 render.
     */
    public boolean beginInterpreterRender(@NonNull JitHost host,
                                          @NonNull CompiledTemplate template,
                                          @NonNull TemplateAst ast,
                                          @NonNull TemplateProfile profile,
                                          @NonNull RenderOptions options) {
        if (profile.tier() != JitTier.INTERPRETER) {
            return false;
        }
        profile.recordOptions(options);
        int inv = profile.incrementInvocations();
        if (inv >= properties.jitCompileThreshold() && !profile.isCompileInFlight()) {
            compilationService.enqueueCompile(
                    host, template, ast, profile,
                    profile.shouldSpeculate(properties.jitSpeculative()));
        }
        return true;
    }

    public void recordTrap(@NonNull JitHost host,
                           @NonNull CompiledTemplate template,
                           @NonNull TemplateAst ast,
                           @Nullable TemplateProfile profile,
                           @NonNull TrapReason reason) {
        if (profile == null) {
            return;
        }
        TrapOutcome outcome = profile.recordTrap(reason, properties.jitMaxRecompiles());
        if (metrics != null) {
            metrics.recordTrap(reason, outcome.poisonedNow());
            if (outcome.deoptTier2ToTier1()) {
                metrics.recordDeoptTier2ToTier1();
            }
            if (outcome.deoptToPermanent()) {
                metrics.recordDeoptToPermanent(ast, profile, outcome.tier1Bailout());
            }
        }
        if (outcome.needsConservativeRecompile()) {
            compilationService.enqueueCompile(host, template, ast, profile, false);
        }
    }

    public void maybePromoteFallbackDirect(@NonNull CompiledTemplate template,
                                           @Nullable TemplateProfile profile,
                                           int defaultFastMask,
                                           @NonNull TagResolver extraResolver,
                                           @NonNull RenderOptions options,
                                           @Nullable OpenTagOp triggerOp,
                                           @NonNull FallbackTriggerKind triggerKind) {
        if (!properties.jitFallbackDirect()
                || profile == null
                || options.runCommandClickHandler() != null
                || options.preserveOpenColorTags()) {
            return;
        }
        boolean emptyExtraDirect = extraResolver == TagResolver.empty() && !RenderOptionSupport.hasRenderHooks(options);
        boolean triggerDirect = triggerOp != null
                && !triggerOp.hasDynamicArgs()
                && triggerKind != FallbackTriggerKind.NONE;
        if (!emptyExtraDirect && !triggerDirect) {
            return;
        }
        if (profile.isPoisoned(PoisonFlags.FALLBACK_DIRECT) || profile.runner() != null) {
            return;
        }
        if (profile.incrementFallbackHits() >= properties.jitFallbackDirectThreshold()) {
            JitRunner fallbackRunner = new FallbackDirectRunner(
                    template, defaultFastMask, emptyExtraDirect, triggerOp, triggerKind);
            if (profile.installFallbackDirect(fallbackRunner) && metrics != null) {
                metrics.recordFallbackDirectPromoted();
            }
        }
    }

}
