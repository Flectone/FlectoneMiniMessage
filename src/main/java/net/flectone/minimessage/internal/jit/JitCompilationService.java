package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.CompiledTemplate;
import net.flectone.minimessage.FlectoneMiniMessageProperties;
import net.flectone.minimessage.internal.jit.BytecodeBackend.CompileResult;
import net.flectone.minimessage.internal.jit.JitCompilationPipeline.DynamicPlan;
import net.flectone.minimessage.internal.template.TemplateAst;
import net.kyori.adventure.text.Component;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Imperative shell orchestrating background JIT compilation: enforces resource caps, drives
 * {@link JitCompilationPipeline}, invokes the {@link BytecodeBackend}, defines hidden classes
 * via {@link HiddenClassLoader}, installs results into {@link TemplateProfile}, and records telemetry.
 */
final class JitCompilationService {

    private static final AtomicLong CLASS_SEQ = new AtomicLong(1);

    private final FlectoneMiniMessageProperties properties;
    private final @Nullable JitMetricsCollector metrics;
    private final HiddenClassTracker classTracker = new HiddenClassTracker();
    private final JitWorkerPool workerPool;
    private final BytecodeBackend bytecodeBackend;
    private final HiddenClassLoader classLoader;

    JitCompilationService(@NonNull FlectoneMiniMessageProperties properties,
                          @Nullable JitMetricsCollector metrics) {
        this(properties, metrics, new JaninoBytecodeCompiler(), new HiddenClassLoader());
    }

    JitCompilationService(@NonNull FlectoneMiniMessageProperties properties,
                          @Nullable JitMetricsCollector metrics,
                          @NonNull BytecodeBackend bytecodeBackend,
                          @NonNull HiddenClassLoader classLoader) {
        this.properties = properties;
        this.metrics = metrics;
        this.workerPool = new JitWorkerPool(properties.jitQueueCapacity(), properties.jitWorkerIdleTimeoutSeconds());
        this.bytecodeBackend = bytecodeBackend;
        this.classLoader = classLoader;
    }

    int activeJitClassCount() {
        return classTracker.activeCount();
    }

    boolean isWorkerAlive() {
        return workerPool.isWorkerAlive();
    }

    void awaitIdle(long timeoutMs) {
        workerPool.awaitIdle(timeoutMs);
    }

    void close() {
        workerPool.close();
        classTracker.clear();
    }

    void enqueueCompile(@NonNull JitHost host,
                        @NonNull CompiledTemplate template,
                        @NonNull TemplateAst ast,
                        @NonNull TemplateProfile profile,
                        boolean speculative) {
        if (workerPool.isClosed()) {
            return;
        }
        if (profile.totalOpCount() > properties.jitMaxOps()) {
            if (profile.markTooManyOpsPermanent()) {
                if (profile.tryClaimFeaturesRecorded() && metrics != null) {
                    metrics.recordProfileFeatures(profile);
                }
                if (metrics != null) {
                    metrics.recordReject(JitRejectReason.TOO_MANY_OPS, ast, profile, 0);
                    metrics.recordDeoptToPermanent(ast, profile, false);
                }
            }
            return;
        }
        if (classTracker.activeCount() >= properties.jitMaxActiveClasses()) {
            if (metrics != null) {
                metrics.recordReject(JitRejectReason.ACTIVE_CLASS_CAP, ast, profile, 0);
            }
            return;
        }
        TemplateProfile.CompileRequest req = profile.tryClaimCompile(
                properties.jitMaxRecompiles(), speculative && properties.jitSpeculative());
        if (req == null) {
            return;
        }

        WeakReference<TemplateProfile> profileRef = new WeakReference<>(profile);
        int epoch = req.epoch();
        JitWorkerPool.CancellableTask task = new JitWorkerPool.CancellableTask(
                () -> {
                    TemplateProfile live = profileRef.get();
                    if (live != null && !workerPool.isClosed()) {
                        compileAndInstall(host, template, ast, live, req);
                    }
                },
                () -> {
                    TemplateProfile live = profileRef.get();
                    if (live != null) {
                        live.onCompileRejected(epoch);
                    }
                }
        );

        if (!workerPool.submit(task)) {
            if (!workerPool.isClosed() && metrics != null) {
                metrics.recordReject(JitRejectReason.QUEUE_FULL, ast, profile, 0);
            }
        }
    }

    private void compileAndInstall(@NonNull JitHost host,
                                   @NonNull CompiledTemplate template,
                                   @NonNull TemplateAst ast,
                                   @NonNull TemplateProfile profile,
                                   TemplateProfile.@NonNull CompileRequest req) {
        int epoch = req.epoch();
        ProfileSnapshot snap = req.snapshot();
        if (workerPool.isClosed()) {
            profile.onCompileRejected(epoch);
            return;
        }
        boolean speculative = req.speculative() && properties.jitSpeculative();
        long startNanos = System.nanoTime();
        boolean isDeoptRecompile = !speculative && snap.recompileCount() > 0;
        try {
            if (profile.tryClaimFeaturesRecorded() && metrics != null) {
                metrics.recordProfileFeatures(profile);
            }

            if (classTracker.activeCount() >= properties.jitMaxActiveClasses()) {
                profile.onCompileRejected(epoch);
                if (metrics != null) {
                    metrics.recordReject(JitRejectReason.ACTIVE_CLASS_CAP, ast, profile, 0);
                }
                return;
            }

            int maxClassfileBytes = properties.jitMaxClassfileBytes();

            // 1. Tier 2 Static Constant-Folded Specialization
            if (JitCompilationPipeline.isEligibleForStaticSpecialization(speculative, snap)) {
                Component prebuilt = host.renderStaticTemplate(ast);
                if (prebuilt != null) {
                    String className = "JitStatic$" + CLASS_SEQ.getAndIncrement();
                    GeneratedSource generated = StaticRunnerEmitter.emit(className, prebuilt, template, profile, snap);
                    DefinedRunner defined = compileAndDefine(generated, maxClassfileBytes);
                    if (workerPool.isClosed()) {
                        profile.onCompileRejected(epoch);
                        return;
                    }
                    if (defined instanceof DefinedRunner.Ready(JitRunner runner, int bytes)) {
                        if (profile.tryInstall(epoch, runner, JitTier.TIER2_SPECULATIVE) && metrics != null) {
                            metrics.recordCompiled(true, JitTier.TIER2_SPECULATIVE, bytes,
                                    snap.metadata().totalOpCount(), System.nanoTime() - startNanos);
                        }
                        return;
                    }
                }
            }

            // 2. Dynamic IR Lowering -> Folding -> Guard Analysis -> Code Emission
            DynamicPlan plan = JitCompilationPipeline.buildDynamicSource(
                    template, ast, profile, snap, speculative, host.astCompiler(), CLASS_SEQ::getAndIncrement);
            if (plan instanceof DynamicPlan.Rejected(JitRejectReason reason)) {
                profile.lastRejectReason(reason.name());
                if (profile.markPermanentDeopt(epoch) && metrics != null) {
                    metrics.recordReject(reason, ast, profile, 0);
                    metrics.recordDeoptToPermanent(ast, profile, false);
                }
                return;
            }

            DynamicPlan.SourceReady ready = (DynamicPlan.SourceReady) plan;
            DefinedRunner defined = compileAndDefine(ready.generated(), maxClassfileBytes);
            if (workerPool.isClosed()) {
                profile.onCompileRejected(epoch);
                return;
            }
            if (defined instanceof DefinedRunner.TooLarge(int bytes)) {
                profile.lastRejectReason(JitRejectReason.BYTECODE_TOO_LARGE.name());
                if (profile.markPermanentDeopt(epoch) && metrics != null) {
                    metrics.recordReject(JitRejectReason.BYTECODE_TOO_LARGE, ast, profile, bytes);
                    metrics.recordDeoptToPermanent(ast, profile, false);
                }
                return;
            }
            if (defined instanceof DefinedRunner.Ready(JitRunner runner, int bytes)) {
                JitTier targetTier = ready.targetTier();
                if (profile.tryInstall(epoch, runner, targetTier) && metrics != null) {
                    metrics.recordCompiled(false, targetTier, bytes,
                            snap.metadata().totalOpCount(), System.nanoTime() - startNanos);
                    if (isDeoptRecompile && targetTier == JitTier.TIER1_CONSERVATIVE) {
                        metrics.recordDeoptTier2ToTier1();
                    }
                }
            }
        } catch (Throwable t) {
            profile.lastCompileError(t);
            if (profile.markPermanentDeopt(epoch) && !workerPool.isClosed() && metrics != null) {
                metrics.recordJaninoError(t, ast, profile);
                metrics.recordDeoptToPermanent(ast, profile, false);
            }
        }
    }

    private @NonNull DefinedRunner compileAndDefine(@NonNull GeneratedSource source,
                                                    int maxClassfileBytes) throws Throwable {
        classTracker.drainRetired();
        CompileResult compiled = bytecodeBackend.compile(source, maxClassfileBytes);
        if (compiled instanceof CompileResult.TooLarge(int bytes)) {
            return new DefinedRunner.TooLarge(bytes);
        }
        if (workerPool.isClosed()) {
            return DefinedRunner.CANCELLED;
        }
        byte[] bytecode = ((CompileResult.Compiled) compiled).bytecode();
        JitRunner runner = classLoader.defineRunner(bytecode, source.classData());
        int active = classTracker.register(runner);
        // Dekker post-check: if close() ran concurrently with register(), clean up immediately
        if (workerPool.isClosed()) {
            classTracker.clear();
            return DefinedRunner.CANCELLED;
        }
        if (metrics != null) {
            metrics.recordActiveClasses(active);
        }
        return new DefinedRunner.Ready(runner, bytecode.length);
    }

    private sealed interface DefinedRunner permits DefinedRunner.Ready, DefinedRunner.TooLarge, DefinedRunner.Cancelled {
        Cancelled CANCELLED = new Cancelled();

        record Ready(@NonNull JitRunner runner, int bytecodeBytes) implements DefinedRunner {
        }

        record TooLarge(int bytecodeBytes) implements DefinedRunner {
        }

        record Cancelled() implements DefinedRunner {
        }
    }

}
