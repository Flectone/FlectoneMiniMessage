package net.flectone.minimessage;

import net.flectone.minimessage.CompiledTemplate.ClickTag;
import net.flectone.minimessage.CompiledTemplate.CloseTagOp;
import net.flectone.minimessage.CompiledTemplate.CompiledTag;
import net.flectone.minimessage.CompiledTemplate.GradientTag;
import net.flectone.minimessage.CompiledTemplate.HoverTag;
import net.flectone.minimessage.CompiledTemplate.InvalidTag;
import net.flectone.minimessage.CompiledTemplate.LiteralOp;
import net.flectone.minimessage.CompiledTemplate.NewlineTag;
import net.flectone.minimessage.CompiledTemplate.OpenTagOp;
import net.flectone.minimessage.CompiledTemplate.RainbowTag;
import net.flectone.minimessage.CompiledTemplate.ResetTag;
import net.flectone.minimessage.CompiledTemplate.StyleTag;
import net.flectone.minimessage.CompiledTemplate.TemplateOp;
import net.flectone.minimessage.TemplateProfile.TagSiteProfile;
import net.flectone.minimessage.tag.StandardTag;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import org.codehaus.janino.ClassLoaderIClassLoader;
import org.codehaus.janino.Java;
import org.codehaus.janino.Parser;
import org.codehaus.janino.Scanner;
import org.codehaus.janino.UnitCompiler;
import org.codehaus.janino.util.ClassFile;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.StringReader;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * Profile-guided multi-tier JIT compiler (v2) that lowers hot {@link CompiledTemplate}s into
 * a typed IR, performs partial evaluation / constant folding, emits injection-proof Java source
 * (zero template string literals — all values live in {@code classData}), compiles via Janino,
 * and loads the result as a GC-unloadable hidden class via
 * {@link MethodHandles.Lookup#defineHiddenClassWithClassData}.
 */
final class TemplateJitCompiler {

    static final int PROFILE_START_THRESHOLD = 4;
    static final int COMPILE_THRESHOLD = 64;
    static final int FALLBACK_DIRECT_THRESHOLD = 2;

    // Runtime-resolved package and type names (100% ShadowJar relocation-safe)
    private static final String THIS_PACKAGE = TemplateJitCompiler.class.getPackageName();
    private static final String TYPE_COMPONENT = Component.class.getName();
    private static final String TYPE_STYLE = Style.class.getName();
    private static final String TYPE_TEXT_COLOR = TextColor.class.getName();
    private static final String TYPE_TEXT_COLOR_ARRAY = TextColor.class.getName() + "[]";
    private static final String TYPE_TAG = Tag.class.getName();
    private static final String TYPE_TAG_ARGUMENT = Tag.Argument.class.getCanonicalName();
    private static final String TYPE_TAG_RESOLVER = TagResolver.class.getName();
    private static final String TYPE_STANDARD_TAG_ARRAY = StandardTag.class.getName() + "[]";
    private static final String TYPE_OPEN_TAG_OP = OpenTagOp.class.getCanonicalName();

    private static final AtomicLong CLASS_SEQ = new AtomicLong(1);
    private static final MethodHandles.Lookup PACKAGE_LOOKUP = MethodHandles.lookup();
    private static final MethodType NO_ARG_CTOR = MethodType.methodType(void.class);

    private final FlectoneMiniMessageProperties properties;
    private final HiddenClassTracker classTracker = new HiddenClassTracker();
    private final JitWorkerPool workerPool;
    // Confined strictly to the single active worker inside workerPool; JMM happens-before across
    // idle thread expiry and respawn is guaranteed by ThreadPoolExecutor's internal ctl handoff.
    private final ClassLoaderIClassLoader iclassLoader =
            new ClassLoaderIClassLoader(TemplateJitCompiler.class.getClassLoader());

    TemplateJitCompiler(@NonNull FlectoneMiniMessageProperties properties) {
        this.properties = properties;
        this.workerPool = new JitWorkerPool(properties.jitQueueCapacity(), properties.jitWorkerIdleTimeoutSeconds());
    }

    int activeJitClassCount() {
        return classTracker.activeCount();
    }

    boolean isWorkerAlive() {
        return workerPool.isWorkerAlive();
    }

    void close() {
        workerPool.close();
        classTracker.clear();
    }

    void enqueueCompile(@NonNull FlectoneMiniMessage engine,
                        @NonNull CompiledTemplate template,
                        @NonNull TemplateProfile profile,
                        boolean speculative) {
        if (workerPool.isClosed()) {
            return;
        }
        boolean collectMetrics = properties.metricsEnabled();
        if (profile.totalOpCount() > properties.jitMaxOps()) {
            if (profile.markTooManyOpsPermanent()) {
                if (profile.tryClaimFeaturesRecorded() && collectMetrics) {
                    engine.metrics().recordProfileFeatures(template, profile);
                }
                if (collectMetrics) {
                    engine.metrics().recordReject(JitRejectReason.TOO_MANY_OPS, template, profile, 0);
                    engine.metrics().recordDeoptToPermanent(template, profile, false);
                }
            }
            return;
        }
        if (classTracker.activeCount() >= properties.jitMaxActiveClasses()) {
            if (collectMetrics) {
                engine.metrics().recordReject(JitRejectReason.ACTIVE_CLASS_CAP, template, profile, 0);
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
                        compileAndInstall(engine, template, live, req);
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
            if (!workerPool.isClosed() && collectMetrics) {
                engine.metrics().recordReject(JitRejectReason.QUEUE_FULL, template, profile, 0);
            }
        }
    }

    void awaitIdle(long timeoutMs) {
        workerPool.awaitIdle(timeoutMs);
    }

    private void compileAndInstall(@NonNull FlectoneMiniMessage engine,
                                   @NonNull CompiledTemplate template,
                                   @NonNull TemplateProfile profile,
                                   TemplateProfile.@NonNull CompileRequest req) {
        int epoch = req.epoch();
        ProfileSnapshot snap = req.snapshot();
        if (workerPool.isClosed()) {
            profile.onCompileRejected(epoch);
            return;
        }
        boolean collectMetrics = properties.metricsEnabled();
        boolean speculative = req.speculative() && properties.jitSpeculative();
        long startNanos = System.nanoTime();
        boolean isDeoptRecompile = !speculative && snap.recompileCount > 0;
        try {
            if (profile.tryClaimFeaturesRecorded() && collectMetrics) {
                engine.metrics().recordProfileFeatures(template, profile);
            }

            if (classTracker.activeCount() >= properties.jitMaxActiveClasses()) {
                profile.onCompileRejected(epoch);
                if (collectMetrics) {
                    engine.metrics().recordReject(JitRejectReason.ACTIVE_CLASS_CAP, template, profile, 0);
                }
                return;
            }

            int maxClassfileBytes = properties.jitMaxClassfileBytes();
            int[] bytecodeBytesOut = new int[1];

            // Tier 2 Static Constant-Folded Specialization
            if (speculative
                    && snap.staticallyStandardOnly
                    && !snap.hasRunCommandClick
                    && !snap.hasStrayCloseSensitiveTags
                    && !snap.sawPreserveOpenColorTags
                    && !snap.isPoisoned(TemplateProfile.POISON_STATIC_CONST)
                    && !snap.isPoisoned(TemplateProfile.POISON_STANDARD_OWNERSHIP)) {
                JitRunner staticRunner = compileStaticRunner(engine, template, profile, snap, maxClassfileBytes, bytecodeBytesOut);
                if (workerPool.isClosed()) {
                    profile.onCompileRejected(epoch);
                    return;
                }
                if (staticRunner != null) {
                    if (profile.tryInstall(epoch, staticRunner, JitTier.TIER2_SPECULATIVE) && collectMetrics) {
                        engine.metrics().recordCompiled(true, JitTier.TIER2_SPECULATIVE, bytecodeBytesOut[0],
                                snap.totalOpCount, System.nanoTime() - startNanos);
                    }
                    return;
                }
            }

            // Dynamic IR Partial Evaluation (Tier 2 speculative or Tier 1 conservative)
            JitRejectReason[] rejectOut = new JitRejectReason[1];
            IrNode root = IrBuilder.build(engine.templateCompiler(), template, snap, speculative, rejectOut);
            if (root == null) {
                if (speculative) {
                    rejectOut[0] = null;
                    root = IrBuilder.build(engine.templateCompiler(), template, snap, false, rejectOut);
                    speculative = false;
                }
                if (root == null) {
                    JitRejectReason reason = rejectOut[0] != null ? rejectOut[0] : JitRejectReason.UNSUPPORTED_SITE_KIND;
                    profile.setLastRejectReason(reason.name());
                    if (profile.markPermanentDeopt(epoch) && collectMetrics) {
                        engine.metrics().recordReject(reason, template, profile, 0);
                        engine.metrics().recordDeoptToPermanent(template, profile, false);
                    }
                    return;
                }
            }

            IrNode folded = IrBuilder.fold(root);
            JitTier targetTier = speculative ? JitTier.TIER2_SPECULATIVE : JitTier.TIER1_CONSERVATIVE;
            bytecodeBytesOut[0] = 0;
            JitRunner runner = compileDynamicRunner(engine, template, profile, snap, folded, targetTier, maxClassfileBytes, bytecodeBytesOut);
            if (workerPool.isClosed()) {
                profile.onCompileRejected(epoch);
                return;
            }
            if (runner == null) {
                profile.setLastRejectReason(JitRejectReason.BYTECODE_TOO_LARGE.name());
                if (profile.markPermanentDeopt(epoch) && collectMetrics) {
                    engine.metrics().recordReject(JitRejectReason.BYTECODE_TOO_LARGE, template, profile, bytecodeBytesOut[0]);
                    engine.metrics().recordDeoptToPermanent(template, profile, false);
                }
                return;
            }
            if (profile.tryInstall(epoch, runner, targetTier) && collectMetrics) {
                engine.metrics().recordCompiled(false, targetTier, bytecodeBytesOut[0],
                        snap.totalOpCount, System.nanoTime() - startNanos);
                if (isDeoptRecompile && targetTier == JitTier.TIER1_CONSERVATIVE) {
                    engine.metrics().recordDeoptTier2ToTier1();
                }
            }
        } catch (Throwable t) {
            profile.setLastCompileError(t);
            if (profile.markPermanentDeopt(epoch) && !workerPool.isClosed() && collectMetrics) {
                engine.metrics().recordJaninoError(t, template, profile);
                engine.metrics().recordDeoptToPermanent(template, profile, false);
            }
        }
    }

    private @Nullable JitRunner compileStaticRunner(@NonNull FlectoneMiniMessage engine,
                                                    @NonNull CompiledTemplate template,
                                                    @NonNull TemplateProfile profile,
                                                    @NonNull ProfileSnapshot snap,
                                                    int maxClassfileBytes,
                                                    int[] bytecodeBytesOut) throws Throwable {
        Component prebuilt = new TemplateRenderer(
                StandardTags.defaults(),
                StandardTagIndex.ALL_TAGS_MASK,
                engine.fallbackMiniMessage(),
                engine.context(),
                engine.compilerFunction(),
                RenderOptions.DEFAULT,
                null
        ).render(template);
        if (prebuilt == null) return null;

        String className = "JitStatic$" + CLASS_SEQ.getAndIncrement();
        ConstPool pool = new ConstPool();
        int kResult = pool.add(TYPE_COMPONENT, prebuilt);
        int kTmpl = pool.add("CompiledTemplate", template);
        int kProf = pool.add("TemplateProfile", profile);
        int kStdNames = pool.add("String[]", snap.requiredStandardNames);
        int kStdTags = pool.add(TYPE_STANDARD_TAG_ARRAY, snap.requiredStandardTags);

        StringBuilder src = new StringBuilder(640);
        src.append("package ").append(THIS_PACKAGE).append(";\n");
        src.append("import ").append(TYPE_COMPONENT).append(";\n");
        src.append("import ").append(TYPE_TAG_RESOLVER).append(";\n");
        src.append("import java.lang.invoke.MethodHandles;\n");
        src.append("public final class ").append(className).append(" implements JitRunner {\n");
        pool.emitDeclarations(src);
        src.append("  public Component render(FlectoneMiniMessage engine, TagResolver extraResolver, RenderOptions options) {\n");
        if (snap.hasColorizerTag) {
            src.append("    if (options.preserveOpenColorTags()) {\n");
            src.append("      return TemplateJitRuntime.trap(engine, K").append(kTmpl)
                    .append(", extraResolver, options, TrapReason.OPTIONS_HOOKS_PRESENT);\n");
            src.append("    }\n");
        }
        if (snap.requiredStandardMask != 0) {
            src.append("    if (!TemplateJitRuntime.checkStandardTags(engine, extraResolver, ")
                    .append(snap.requiredStandardMask).append(", K").append(kStdNames).append(", K").append(kStdTags).append(")) {\n");
            src.append("      return TemplateJitRuntime.trap(engine, K").append(kTmpl)
                    .append(", extraResolver, options, TrapReason.STATIC_GUARD_FAILED);\n");
            src.append("    }\n");
        }
        src.append("    K").append(kProf).append(".recordFastExecution();\n");
        src.append("    engine.recordTier2StaticRender();\n");
        src.append("    return K").append(kResult).append(";\n");
        src.append("  }\n");
        src.append("  public JitTier tier() { return JitTier.TIER2_SPECULATIVE; }\n");
        src.append("}\n");

        return defineHiddenRunner(engine, src.toString(), pool.toArray(), maxClassfileBytes, bytecodeBytesOut);
    }

    private @Nullable JitRunner compileDynamicRunner(@NonNull FlectoneMiniMessage engine,
                                                     @NonNull CompiledTemplate template,
                                                     @NonNull TemplateProfile profile,
                                                     @NonNull ProfileSnapshot snap,
                                                     @NonNull IrNode root,
                                                     @NonNull JitTier tier,
                                                     int maxClassfileBytes,
                                                     int[] bytecodeBytesOut) throws Throwable {
        String className = (tier == JitTier.TIER2_SPECULATIVE ? "JitTier2$" : "JitTier1$") + CLASS_SEQ.getAndIncrement();
        ConstPool pool = new ConstPool();
        int kTmpl = pool.add("CompiledTemplate", template);
        int kProf = pool.add("TemplateProfile", profile);

        Map<String, StandardTag> reqStd = new LinkedHashMap<>();
        String[] profReqNames = snap.requiredStandardNames;
        StandardTag[] profReqTags = snap.requiredStandardTags;
        for (int i = 0; i < profReqNames.length; i++) {
            reqStd.put(profReqNames[i], profReqTags[i]);
        }
        boolean[] flags = new boolean[]{false, false}; // [0]=hasBedrockGradient, [1]=hasUnclosedColorizer
        collectDynamicRequirements(root, reqStd, flags);

        // If gradient is handled polymorphically (Java/Bedrock), don't fail entry guard on GRADIENT
        if (flags[0]) {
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

        int kStdNames = reqNames.length > 0 ? pool.add("String[]", reqNames) : -1;
        int kStdTags = reqTags.length > 0 ? pool.add(TYPE_STANDARD_TAG_ARRAY, reqTags) : -1;

        StringBuilder body = new StringBuilder(1024);
        CodeEmitter emitter = new CodeEmitter(pool, body, kTmpl);
        String resultVar = emitter.emitNode(root);

        StringBuilder src = new StringBuilder(body.length() + 1024);
        src.append("package ").append(THIS_PACKAGE).append(";\n");
        src.append("import ").append(TYPE_COMPONENT).append(";\n");
        src.append("import ").append(TYPE_STYLE).append(";\n");
        src.append("import ").append(TYPE_TEXT_COLOR).append(";\n");
        src.append("import ").append(TYPE_TAG).append(";\n");
        src.append("import ").append(TYPE_TAG_RESOLVER).append(";\n");
        src.append("import java.lang.invoke.MethodHandles;\n");
        src.append("import java.util.List;\n");
        src.append("import java.util.function.Function;\n");
        src.append("public final class ").append(className).append(" implements JitRunner {\n");
        pool.emitDeclarations(src);
        src.append("  public Component render(FlectoneMiniMessage engine, TagResolver extraResolver, RenderOptions options) {\n");
        if (flags[1]) {
            src.append("    if (options.preserveOpenColorTags()) {\n");
            src.append("      return TemplateJitRuntime.trap(engine, K").append(kTmpl)
                    .append(", extraResolver, options, TrapReason.OPTIONS_HOOKS_PRESENT);\n");
            src.append("    }\n");
        }
        if (requiredMask != 0) {
            src.append("    if (!TemplateJitRuntime.checkStandardTags(engine, extraResolver, ")
                    .append(requiredMask).append(", K").append(kStdNames).append(", K").append(kStdTags).append(")) {\n");
            src.append("      return TemplateJitRuntime.trap(engine, K").append(kTmpl)
                    .append(", extraResolver, options, TrapReason.STANDARD_TAG_SHADOWED);\n");
            src.append("    }\n");
        }

        String recordCall = tier == JitTier.TIER2_SPECULATIVE
                ? "engine.recordTier2DynamicRender();"
                : "engine.recordTier1Render();";
        if (emitter.usesResolver) {
            src.append("    Object[] slot = AdventureContextBridge.slot();\n");
            src.append("    TagResolver prevBase = AdventureContextBridge.base(slot);\n");
            src.append("    TagResolver prevExtra = AdventureContextBridge.extra(slot);\n");
            src.append("    AdventureContextBridge.set(slot, engine.defaultTags(), extraResolver);\n");
            src.append("    try {\n");
            src.append(body);
            src.append("      K").append(kProf).append(".recordFastExecution();\n");
            src.append("      ").append(recordCall).append('\n');
            src.append("      return TemplateJitRuntime.nonNull(").append(resultVar).append(");\n");
            src.append("    } finally {\n");
            src.append("      AdventureContextBridge.set(slot, prevBase, prevExtra);\n");
            src.append("    }\n");
        } else {
            src.append(body);
            src.append("    K").append(kProf).append(".recordFastExecution();\n");
            src.append("    ").append(recordCall).append('\n');
            src.append("    return TemplateJitRuntime.nonNull(").append(resultVar).append(");\n");
        }

        src.append("  }\n");
        src.append("  public JitTier tier() { return JitTier.").append(tier.name()).append("; }\n");
        src.append("}\n");

        return defineHiddenRunner(engine, src.toString(), pool.toArray(), maxClassfileBytes, bytecodeBytesOut);
    }

    private static void collectDynamicRequirements(@NonNull IrNode node,
                                                   @NonNull Map<String, StandardTag> reqStd,
                                                   boolean[] flags) {
        if (node instanceof IrColorizerNode colorizer) {
            if (colorizer.bedrockAware()) {
                flags[0] = true;
            }
            if (!colorizer.closedExplicitly()) {
                flags[1] = true;
            }
            for (IrNode child : colorizer.children()) {
                collectDynamicRequirements(child, reqStd, flags);
            }
            return;
        }
        if (node instanceof IrPreProcessFrame pp) {
            if (pp.speculativeConst() && pp.expandedName() != null && pp.expandedStdTag() != null) {
                reqStd.putIfAbsent(pp.expandedName(), pp.expandedStdTag());
            }
            if (!pp.closedExplicitly() && (pp.expectedGrad() != null || !pp.speculativeConst())) {
                flags[1] = true;
            }
            for (IrNode child : pp.children()) {
                collectDynamicRequirements(child, reqStd, flags);
            }
            return;
        }
        if (node instanceof IrInsertingContainer container) {
            for (IrNode child : container.children()) {
                collectDynamicRequirements(child, reqStd, flags);
            }
            return;
        }
        if (node instanceof IrFrameNode frame) {
            if (frame.styleExpr() instanceof HoverStyle hover) {
                collectDynamicRequirements(hover.hoverBody(), reqStd, flags);
            }
            for (IrNode child : frame.children()) {
                collectDynamicRequirements(child, reqStd, flags);
            }
        }
    }

    private @Nullable JitRunner defineHiddenRunner(@NonNull FlectoneMiniMessage engine,
                                                   @NonNull String source,
                                                   Object @NonNull [] classData,
                                                   int maxClassfileBytes,
                                                   int[] bytecodeBytesOut) throws Throwable {
        classTracker.drainRetired();
        byte[] bytecode = compileJavaSourceWithJanino(source);
        bytecodeBytesOut[0] = bytecode.length;
        if (bytecode.length > maxClassfileBytes || workerPool.isClosed()) {
            return null;
        }
        MethodHandles.Lookup hidden = PACKAGE_LOOKUP.defineHiddenClassWithClassData(bytecode, classData, true);
        JitRunner runner = (JitRunner) hidden.findConstructor(hidden.lookupClass(), NO_ARG_CTOR).invoke();
        int active = classTracker.register(runner);
        if (engine.metricsEnabled()) {
            engine.metrics().recordActiveClasses(active);
        }
        return runner;
    }

    private byte @NonNull [] compileJavaSourceWithJanino(@NonNull String source) throws Exception {
        Parser parser = new Parser(new Scanner(null, new StringReader(source)));
        Java.AbstractCompilationUnit cu = parser.parseAbstractCompilationUnit();
        UnitCompiler uc = new UnitCompiler(cu, iclassLoader);
        uc.setTargetVersion(8);
        List<ClassFile> classFiles = new ArrayList<>(1);
        uc.compileUnit(false, false, false, classFiles);
        return classFiles.getFirst().toByteArray();
    }

    static @NonNull JitRunner createFallbackDirectRunner(@NonNull CompiledTemplate template,
                                                         int fastMask,
                                                         boolean emptyExtraDirect,
                                                         @Nullable OpenTagOp triggerOp,
                                                         byte triggerKind) {
        return new FallbackDirectRunner(template, fastMask, emptyExtraDirect, triggerOp, triggerKind);
    }

    // ---- Constant Pool (zero string literals in generated source) ----

    private static final class ConstPool {

        private final List<Object> values = new ArrayList<>(16);
        private final List<String> types = new ArrayList<>(16);

        int add(@NonNull String typeName, @NonNull Object value) {
            int idx = values.size();
            values.add(value);
            types.add(typeName);
            return idx;
        }

        void emitDeclarations(@NonNull StringBuilder out) {
            out.append("  private static final Object[] D = TemplateJitRuntime.loadClassData(MethodHandles.lookup());\n");
            for (int i = 0; i < values.size(); i++) {
                String type = types.get(i);
                out.append("  private static final ").append(type).append(" K").append(i)
                        .append(" = (").append(type).append(") D[").append(i).append("];\n");
            }
        }

        Object @NonNull [] toArray() {
            return values.toArray();
        }

    }

    // ---- High-Level Typed IR & Partial Evaluator ----

    private sealed interface StyleExpr permits ConstStyle, StaticRunCommandClickStyle, SpeculativeClickStyle, DynamicClickStyle, HoverStyle {
    }

    private record ConstStyle(@NonNull Style style) implements StyleExpr {
    }

    private record StaticRunCommandClickStyle(@NonNull String command,
                                              @Nullable Style standardStyle,
                                              @Nullable Function<String, ClickEvent<?>> cachedHandler,
                                              @Nullable Style cachedCustomStyle) implements StyleExpr {
    }

    private record SpeculativeClickStyle(@NonNull String action,
                                         @NonNull String command,
                                         @NonNull Style standardStyle,
                                         @Nullable Function<String, ClickEvent<?>> cachedHandler,
                                         @Nullable Style cachedCustomStyle,
                                         String @NonNull [] embeddedTagNames) implements StyleExpr {
    }

    private record DynamicClickStyle(@NonNull OpenTagOp op,
                                     @NonNull String action) implements StyleExpr {
    }

    private record HoverStyle(@NonNull IrNode hoverBody) implements StyleExpr {
    }

    private sealed interface IrNode permits IrStaticComp, IrInsertingLeaf, IrPreProcessPlain, IrFlexLeaf,
            IrUnresolvedGuard, IrStrayNewlineClose, IrStrayCustomClose, IrInsertingContainer, IrPreProcessFrame, IrFrameNode, IrColorizerNode {
    }

    private record IrStaticComp(@NonNull Component component) implements IrNode {
    }

    private record IrInsertingLeaf(@NonNull OpenTagOp op) implements IrNode {
    }

    private record IrPreProcessPlain(@NonNull OpenTagOp op) implements IrNode {
    }

    private record IrFlexLeaf(@NonNull OpenTagOp op, @NonNull Component rawComponent) implements IrNode {
    }

    private record IrUnresolvedGuard(@NonNull OpenTagOp op, @NonNull Component rawComponent) implements IrNode {
    }

    private record IrStrayNewlineClose(@NonNull Component rawComponent) implements IrNode {
    }

    private record IrStrayCustomClose(@NonNull String name, @NonNull Component rawComponent) implements IrNode {
    }

    private record IrInsertingContainer(@NonNull OpenTagOp op,
                                        @NonNull Component rawComponent,
                                        @NonNull List<IrNode> children) implements IrNode {
    }

    private record IrPreProcessFrame(@NonNull OpenTagOp op,
                                     @Nullable String expectedValue,
                                     @Nullable Style expectedStyle,
                                     @Nullable GradientTag expectedGrad,
                                     @Nullable String expandedName,
                                     @Nullable StandardTag expandedStdTag,
                                     String @NonNull [] forbiddenCloseNames,
                                     boolean speculativeConst,
                                     boolean closedExplicitly,
                                     @NonNull List<IrNode> children) implements IrNode {
    }

    private record IrFrameNode(@NonNull StyleExpr styleExpr, @NonNull List<IrNode> children) implements IrNode {
    }

    private record IrColorizerNode(@NonNull OpenTagOp op,
                                   @Nullable GradientTag gradient,
                                   @Nullable RainbowTag rainbow,
                                   boolean bedrockAware,
                                   boolean closedExplicitly,
                                   @NonNull List<IrNode> children) implements IrNode {
    }

    private static final class IrBuilder {

        private static final class StackFrame {
            final @Nullable String name;
            final @NonNull List<String> arguments;
            final @Nullable OpenTagOp openOp;
            final @Nullable StyleExpr styleExpr;
            final @Nullable GradientTag gradient;
            final @Nullable RainbowTag rainbow;
            final boolean bedrockAware;
            final boolean insertingContainer;
            final @Nullable IrPreProcessFrame preProcessSpec;
            final @Nullable Set<String> forbiddenCloseNames;
            final List<IrNode> children = new ArrayList<>(4);
            final StringBuilder pendingText = new StringBuilder();

            StackFrame(@Nullable String name,
                       @NonNull List<String> arguments,
                       @Nullable OpenTagOp openOp,
                       @Nullable StyleExpr styleExpr,
                       @Nullable GradientTag gradient,
                       @Nullable RainbowTag rainbow,
                       boolean bedrockAware,
                       boolean insertingContainer,
                       @Nullable IrPreProcessFrame preProcessSpec,
                       @Nullable Set<String> forbiddenCloseNames) {
                this.name = name;
                this.arguments = arguments;
                this.openOp = openOp;
                this.styleExpr = styleExpr;
                this.gradient = gradient;
                this.rainbow = rainbow;
                this.bedrockAware = bedrockAware;
                this.insertingContainer = insertingContainer;
                this.preProcessSpec = preProcessSpec;
                this.forbiddenCloseNames = forbiddenCloseNames;
            }

            void flushText() {
                if (!pendingText.isEmpty()) {
                    children.add(new IrStaticComp(Component.text(pendingText.toString())));
                    pendingText.setLength(0);
                }
            }

            IrNode finish(boolean closedExplicitly) {
                flushText();
                List<IrNode> builtChildren = List.copyOf(children);
                if (gradient != null || rainbow != null) {
                    return new IrColorizerNode(openOp, gradient, rainbow, bedrockAware, closedExplicitly, builtChildren);
                }
                if (insertingContainer) {
                    return new IrInsertingContainer(openOp, Component.text(openOp.raw), builtChildren);
                }
                if (preProcessSpec != null) {
                    String[] forbidden = forbiddenCloseNames != null
                            ? forbiddenCloseNames.toArray(new String[0])
                            : preProcessSpec.forbiddenCloseNames();
                    return new IrPreProcessFrame(
                            preProcessSpec.op(),
                            preProcessSpec.expectedValue(),
                            preProcessSpec.expectedStyle(),
                            preProcessSpec.expectedGrad(),
                            preProcessSpec.expandedName(),
                            preProcessSpec.expandedStdTag(),
                            forbidden,
                            preProcessSpec.speculativeConst(),
                            closedExplicitly,
                            builtChildren
                    );
                }
                return new IrFrameNode(styleExpr != null ? styleExpr : new ConstStyle(Style.empty()), builtChildren);
            }
        }

        static @Nullable IrNode build(@NonNull TemplateCompiler templateCompiler,
                                      @NonNull CompiledTemplate template,
                                      @NonNull ProfileSnapshot profile,
                                      boolean speculative,
                                      @Nullable JitRejectReason @NonNull [] rejectOut) {
            return buildOps(templateCompiler, template.ops(), profile, speculative, rejectOut);
        }

        private static @Nullable IrNode buildOps(@NonNull TemplateCompiler templateCompiler,
                                                 @NonNull List<TemplateOp> ops,
                                                 @NonNull ProfileSnapshot profile,
                                                 boolean speculative,
                                                 @Nullable JitRejectReason @NonNull [] rejectOut) {
            List<StackFrame> stack = new ArrayList<>(8);
            stack.add(new StackFrame(null, List.of(), null, new ConstStyle(Style.empty()), null, null, false, false, null, null));

            for (TemplateOp op : ops) {
                if (op instanceof LiteralOp literal) {
                    stack.getLast().pendingText.append(literal.text());
                } else if (op instanceof OpenTagOp open) {
                    if (!lowerOpenTag(templateCompiler, open, stack, profile, speculative, rejectOut)) {
                        return null;
                    }
                } else if (op instanceof CloseTagOp close) {
                    if (!lowerCloseTag(close, stack, rejectOut)) {
                        return null;
                    }
                }
            }

            while (stack.size() > 1) {
                StackFrame top = stack.removeLast();
                stack.getLast().flushText();
                stack.getLast().children.add(top.finish(false));
            }

            return stack.getFirst().finish(false);
        }

        private static boolean reject(@Nullable JitRejectReason @NonNull [] rejectOut, @NonNull JitRejectReason reason) {
            if (rejectOut[0] == null) {
                rejectOut[0] = reason;
            }
            return false;
        }

        private static boolean lowerOpenTag(@NonNull TemplateCompiler templateCompiler,
                                            @NonNull OpenTagOp open,
                                            @NonNull List<StackFrame> stack,
                                            @NonNull ProfileSnapshot profile,
                                            boolean speculative,
                                            @Nullable JitRejectReason @NonNull [] rejectOut) {
            ProfileSnapshot.SiteSnapshot site = profile.site(open.siteIndex());
            TagSiteProfile.SiteState snap = site != null ? site.state() : null;

            if (open.standardTag != null && open.compiled != null) {
                if (snap != null && snap.kind() != TagSiteProfile.KIND_NONE && snap.kind() != TagSiteProfile.KIND_STANDARD) {
                    // Special case: Bedrock shadows <gradient> (standardTagWasShadowed)
                    if (!(open.standardTag == StandardTag.GRADIENT && site.standardTagWasShadowed())) {
                        return reject(rejectOut, snap.kind() == TagSiteProfile.KIND_POLY
                                ? JitRejectReason.POLY_SITE
                                : JitRejectReason.UNSUPPORTED_STANDARD_TAG);
                    }
                }

                CompiledTag compiled = open.compiled;
                if (compiled instanceof InvalidTag) {
                    stack.getLast().pendingText.append(open.raw);
                    return true;
                }
                if (compiled instanceof StyleTag styleTag) {
                    if (!open.selfClosing) {
                        stack.getLast().flushText();
                        stack.add(new StackFrame(open.name, open.arguments, open, new ConstStyle(styleTag.style()), null, null, false, false, null, null));
                    }
                    return true;
                }
                if (compiled instanceof ResetTag) {
                    while (stack.size() > 1) {
                        StackFrame top = stack.removeLast();
                        stack.getLast().flushText();
                        stack.getLast().children.add(top.finish(true));
                    }
                    return true;
                }
                if (compiled instanceof NewlineTag) {
                    stack.getLast().flushText();
                    stack.getLast().children.add(new IrStaticComp(Component.newline()));
                    return true;
                }
                if (compiled instanceof GradientTag gradient) {
                    if (!open.selfClosing) {
                        boolean bedrockAware = (site != null && site.standardTagWasShadowed())
                                || (!speculative && profile.isPoisoned(TemplateProfile.POISON_STANDARD_OWNERSHIP));
                        stack.getLast().flushText();
                        stack.add(new StackFrame(open.name, open.arguments, open, null, gradient, null, bedrockAware, false, null, null));
                    }
                    return true;
                }
                if (compiled instanceof RainbowTag rainbow) {
                    if (!open.selfClosing) {
                        stack.getLast().flushText();
                        stack.add(new StackFrame(open.name, open.arguments, open, null, null, rainbow, false, false, null, null));
                    }
                    return true;
                }
                if (compiled instanceof ClickTag click) {
                    if (open.selfClosing) return true;
                    boolean isRunCmd = "run_command".equals(click.action());
                    Function<String, ClickEvent<?>> cachedHandler = isRunCmd ? profile.monomorphicRunClickHandler : null;
                    StyleExpr clickExpr;
                    if (!click.dynamicValue()) {
                        if (click.standardStyle() == null) {
                            stack.getLast().pendingText.append(open.raw);
                            return true;
                        }
                        if (isRunCmd) {
                            String cmd = open.arguments.get(1);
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
                        String[] embedded = open.unquotedDynamicArgMask == 0 ? extractSimpleTagNames(open.arguments) : null;
                        boolean canSpeculate = speculative
                                && open.unquotedDynamicArgMask == 0
                                && !profile.isPoisoned(TemplateProfile.POISON_STATIC_CLICK_ARG)
                                && (site == null || !site.clickArgHadPreProcess())
                                && embedded != null;
                        if (canSpeculate) {
                            String val = open.arguments.get(1);
                            String nbt = open.arguments.size() >= 3 ? open.arguments.get(2) : null;
                            ClickEvent<?> ev = TemplateCompiler.buildClickEvent(click.action(), val, nbt, null);
                            if (ev == null) return reject(rejectOut, JitRejectReason.UNSUPPORTED_STANDARD_TAG);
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
                    stack.add(new StackFrame(open.name, open.arguments, open, clickExpr, null, null, false, false, null, null));
                    return true;
                }
                if (compiled instanceof HoverTag hover) {
                    if (open.selfClosing) return true;
                    StyleExpr hoverExpr;
                    if (hover.staticStyle() != null) {
                        hoverExpr = new ConstStyle(hover.staticStyle());
                    } else {
                        IrNode innerNode = buildOps(templateCompiler, hover.template().ops(), profile, speculative, rejectOut);
                        if (innerNode == null) return false;
                        hoverExpr = new HoverStyle(innerNode);
                    }
                    stack.getLast().flushText();
                    stack.add(new StackFrame(open.name, open.arguments, open, hoverExpr, null, null, false, false, null, null));
                    return true;
                }
                return reject(rejectOut, JitRejectReason.UNSUPPORTED_STANDARD_TAG);
            }

            // Custom / non-precompiled tag: rely on runtime site profile
            if (snap == null) {
                return reject(rejectOut, JitRejectReason.UNSUPPORTED_SITE_KIND);
            }

            if (snap.kind() == TagSiteProfile.KIND_INSERTING_LEAF) {
                stack.getLast().flushText();
                if (speculative && !profile.isPoisoned(TemplateProfile.POISON_TAG_SPECULATION)) {
                    stack.getLast().children.add(new IrInsertingLeaf(open));
                } else {
                    if (hasUnclosedTagStart(stack.getLast().pendingText)) {
                        return reject(rejectOut, JitRejectReason.UNCLOSED_ANGLE_BEFORE_TAG);
                    }
                    stack.getLast().children.add(new IrFlexLeaf(open, Component.text(open.raw)));
                }
                return true;
            }

            if (snap.kind() == TagSiteProfile.KIND_PREPROCESS_PLAIN) {
                if (hasUnclosedTagStart(stack.getLast().pendingText)) {
                    return reject(rejectOut, JitRejectReason.UNCLOSED_ANGLE_BEFORE_TAG);
                }
                stack.getLast().flushText();
                if (speculative && !profile.isPoisoned(TemplateProfile.POISON_TAG_SPECULATION)) {
                    stack.getLast().children.add(new IrPreProcessPlain(open));
                } else {
                    stack.getLast().children.add(new IrFlexLeaf(open, Component.text(open.raw)));
                }
                return true;
            }

            if (snap.kind() == TagSiteProfile.KIND_FLEX_LEAF) {
                if (hasUnclosedTagStart(stack.getLast().pendingText)) {
                    return reject(rejectOut, JitRejectReason.UNCLOSED_ANGLE_BEFORE_TAG);
                }
                stack.getLast().flushText();
                stack.getLast().children.add(new IrFlexLeaf(open, Component.text(open.raw)));
                return true;
            }

            if (snap.kind() == TagSiteProfile.KIND_INSERTING_CONTAINER || snap.kind() == TagSiteProfile.KIND_FLEX_CONTAINER) {
                stack.getLast().flushText();
                stack.add(new StackFrame(open.name, open.arguments, open, null, null, null, false, true, null, null));
                return true;
            }

            if ((snap.kind() == TagSiteProfile.KIND_PREPROCESS_CONST_STYLE
                    || snap.kind() == TagSiteProfile.KIND_PREPROCESS_CONST_GRADIENT
                    || snap.kind() == TagSiteProfile.KIND_PREPROCESS_VAR_FRAME)
                    && !profile.isPoisoned(TemplateProfile.POISON_PREPROCESS_STYLE)) {
                if (hasUnclosedTagStart(stack.getLast().pendingText)) {
                    return reject(rejectOut, JitRejectReason.UNCLOSED_ANGLE_BEFORE_TAG);
                }
                stack.getLast().flushText();

                boolean canConstStyle = speculative
                        && snap.kind() == TagSiteProfile.KIND_PREPROCESS_CONST_STYLE
                        && snap.expectedPreProcessValue() != null
                        && snap.expectedPreProcessStyle() != null
                        && !profile.isPoisoned(TemplateProfile.POISON_PREPROCESS_CONST);

                boolean canConstGrad = speculative
                        && snap.kind() == TagSiteProfile.KIND_PREPROCESS_CONST_GRADIENT
                        && snap.expectedPreProcessValue() != null
                        && snap.expectedPreProcessGradient() != null
                        && !profile.isPoisoned(TemplateProfile.POISON_PREPROCESS_CONST)
                        && !profile.isPoisoned(TemplateProfile.POISON_STANDARD_OWNERSHIP);

                if (canConstStyle || canConstGrad) {
                    CompiledTemplate expanded = templateCompiler.compile(snap.expectedPreProcessValue());
                    if (expanded.ops().size() != 1
                            || !(expanded.ops().getFirst() instanceof OpenTagOp expOpen)
                            || expOpen.standardTag == null) {
                        return reject(rejectOut, JitRejectReason.UNSUPPORTED_SITE_KIND);
                    }
                    IrPreProcessFrame spec = new IrPreProcessFrame(
                            open,
                            snap.expectedPreProcessValue(),
                            canConstStyle ? snap.expectedPreProcessStyle() : null,
                            canConstGrad ? snap.expectedPreProcessGradient() : null,
                            expOpen.name,
                            expOpen.standardTag,
                            new String[0],
                            true,
                            false,
                            List.of()
                    );
                    stack.add(new StackFrame(expOpen.name, expOpen.arguments, open, null, null, null, false, false, spec, null));
                } else {
                    Set<String> forbidden = new LinkedHashSet<>(2);
                    IrPreProcessFrame spec = new IrPreProcessFrame(
                            open, null, null, null, null, null, new String[0], false, false, List.of()
                    );
                    stack.add(new StackFrame(null, List.of(), open, null, null, null, false, false, spec, forbidden));
                }
                return true;
            }

            if (snap.kind() == TagSiteProfile.KIND_UNRESOLVED) {
                stack.getLast().flushText();
                if (speculative && !profile.isPoisoned(TemplateProfile.POISON_TAG_SPECULATION)) {
                    stack.getLast().children.add(new IrUnresolvedGuard(open, Component.text(open.raw)));
                } else {
                    if (hasUnclosedTagStart(stack.getLast().pendingText)) {
                        return reject(rejectOut, JitRejectReason.UNCLOSED_ANGLE_BEFORE_TAG);
                    }
                    stack.getLast().children.add(new IrFlexLeaf(open, Component.text(open.raw)));
                }
                return true;
            }

            if (snap.kind() == TagSiteProfile.KIND_STANDARD && open.standardTag != null) {
                return reject(rejectOut, JitRejectReason.UNSUPPORTED_STANDARD_TAG);
            }
            return reject(rejectOut, snap.kind() == TagSiteProfile.KIND_POLY
                    ? JitRejectReason.POLY_SITE
                    : JitRejectReason.UNSUPPORTED_SITE_KIND);
        }

        private static boolean lowerCloseTag(@NonNull CloseTagOp close,
                                             @NonNull List<StackFrame> stack,
                                             @Nullable JitRejectReason @NonNull [] rejectOut) {
            if (close.standardTag() == null) {
                for (int i = stack.size() - 1; i >= 1; i--) {
                    StackFrame frame = stack.get(i);
                    if (frame.forbiddenCloseNames != null) {
                        frame.forbiddenCloseNames.add(close.name());
                    }
                    if (close.name().equals(frame.name)) {
                        return reject(rejectOut, JitRejectReason.CUSTOM_MATCHING_CLOSE);
                    }
                }
                stack.getLast().flushText();
                stack.getLast().children.add(new IrStrayCustomClose(close.name(), Component.text(close.raw())));
                return true;
            }
            if (close.standardTag() == StandardTag.RESET) {
                return true;
            }
            if (close.standardTag() == StandardTag.NEWLINE) {
                stack.getLast().flushText();
                stack.getLast().children.add(new IrStrayNewlineClose(Component.text(close.raw())));
                return true;
            }

            int matchIndex = -1;
            for (int i = stack.size() - 1; i >= 1; i--) {
                StackFrame frame = stack.get(i);
                if (frame.forbiddenCloseNames != null) {
                    frame.forbiddenCloseNames.add(close.name());
                }
                if (close.name().equals(frame.name) && closes(close.arguments(), frame.arguments)) {
                    matchIndex = i;
                    break;
                }
            }

            if (matchIndex < 0) {
                stack.getLast().pendingText.append(close.raw());
            } else {
                while (stack.size() - 1 >= matchIndex) {
                    StackFrame top = stack.removeLast();
                    stack.getLast().flushText();
                    stack.getLast().children.add(top.finish(true));
                }
            }
            return true;
        }

        private static boolean closes(@NonNull List<String> closeArgs, @NonNull List<String> openArgs) {
            if (closeArgs.size() > openArgs.size()) return false;
            for (int i = 0; i < closeArgs.size(); i++) {
                if (!closeArgs.get(i).equals(openArgs.get(i))) return false;
            }
            return true;
        }

        private static boolean hasUnclosedTagStart(@NonNull StringBuilder buffer) {
            int len = buffer.length();
            for (int i = len - 1; i >= 0; i--) {
                char c = buffer.charAt(i);
                if (c == '>') return false;
                if (c == '<') return i + 1 == len || buffer.charAt(i + 1) != ' ';
            }
            return false;
        }

        private static String @Nullable [] extractSimpleTagNames(@NonNull List<String> args) {
            Set<String> names = new LinkedHashSet<>(2);
            for (int a = 1; a < args.size() && a <= 2; a++) {
                String arg = args.get(a);
                if (arg.indexOf('\\') >= 0) return null;
                int len = arg.length();
                for (int i = 0; i < len; i++) {
                    if (arg.charAt(i) != '<') continue;
                    int end = arg.indexOf('>', i + 1);
                    if (end <= i + 1) return null;
                    if (arg.charAt(i + 1) == '/') {
                        i = end;
                        continue;
                    }
                    String inside = arg.substring(i + 1, end);
                    if (inside.indexOf('<') >= 0 || inside.indexOf(':') >= 0 || inside.indexOf('\'') >= 0 || inside.indexOf('"') >= 0) {
                        return null;
                    }
                    if (inside.endsWith("/")) {
                        inside = inside.substring(0, inside.length() - 1);
                    }
                    String lower = inside.toLowerCase(Locale.ROOT);
                    if (StandardTagIndex.tagForName(lower) != null) {
                        return null;
                    }
                    names.add(lower);
                    i = end;
                }
            }
            return names.toArray(new String[0]);
        }

        /**
         * Bottom-up partial evaluation: folds pure static subtrees into immutable {@link Component} constants.
         * Also folds contiguous runs of static siblings inside large frames (e.g., 64-hex pixel-art greeting!)
         * so bytecode size stays tiny even for 140-op templates.
         */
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
                List<IrNode> foldedChildren = foldChildren(colorizer.children());
                boolean allStatic = allStatic(foldedChildren);
                if (allStatic && !colorizer.bedrockAware() && colorizer.closedExplicitly()) {
                    Component[] comps = extractStatic(foldedChildren);
                    Component built = colorizer.gradient() != null
                            ? TemplateJitRuntime.buildGradient(colorizer.gradient().normalizedColors(), colorizer.gradient().normalizedPhase(), comps)
                            : TemplateJitRuntime.buildRainbow(colorizer.rainbow().reversed(), colorizer.rainbow().dividedPhase(), comps);
                    return new IrStaticComp(built == null ? Component.empty() : built);
                }
                return new IrColorizerNode(colorizer.op(), colorizer.gradient(), colorizer.rainbow(),
                        colorizer.bedrockAware(), colorizer.closedExplicitly(), foldedChildren);
            }

            if (node instanceof IrInsertingContainer container) {
                return new IrInsertingContainer(container.op(), container.rawComponent(), foldChildren(container.children()));
            }

            if (node instanceof IrPreProcessFrame pp) {
                return new IrPreProcessFrame(
                        pp.op(), pp.expectedValue(), pp.expectedStyle(), pp.expectedGrad(),
                        pp.expandedName(), pp.expandedStdTag(), pp.forbiddenCloseNames(),
                        pp.speculativeConst(), pp.closedExplicitly(),
                        foldChildren(pp.children())
                );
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

            List<IrNode> foldedChildren = foldChildren(frame.children());
            if (styleExpr instanceof ConstStyle cs && allStatic(foldedChildren)) {
                Component built = TemplateJitRuntime.buildFrameN(cs.style(), extractStatic(foldedChildren));
                return new IrStaticComp(built == null ? Component.empty() : built);
            }

            if (styleExpr instanceof ConstStyle cs && cs.style().isEmpty() && foldedChildren.size() == 1) {
                return foldedChildren.getFirst();
            }

            return new IrFrameNode(styleExpr, foldedChildren);
        }

        private static @NonNull List<IrNode> foldChildren(@NonNull List<IrNode> children) {
            List<IrNode> folded = new ArrayList<>(children.size());
            for (IrNode child : children) {
                folded.add(fold(child));
            }
            return List.copyOf(folded);
        }

        private static boolean allStatic(@NonNull List<IrNode> nodes) {
            for (int i = 0; i < nodes.size(); i++) {
                if (!(nodes.get(i) instanceof IrStaticComp)) return false;
            }
            return true;
        }

        private static Component @NonNull [] extractStatic(@NonNull List<IrNode> nodes) {
            Component[] comps = new Component[nodes.size()];
            for (int i = 0; i < comps.length; i++) {
                comps[i] = ((IrStaticComp) nodes.get(i)).component();
            }
            return comps;
        }

    }

    // ---- Injection-Proof Java Source Emitter ----

    private static final class CodeEmitter {

        private final ConstPool pool;
        private final StringBuilder out;
        private final int kTmpl;
        private int varSeq;
        boolean usesResolver;

        CodeEmitter(@NonNull ConstPool pool, @NonNull StringBuilder out, int kTmpl) {
            this.pool = pool;
            this.out = out;
            this.kTmpl = kTmpl;
        }

        private static boolean allStatic(@NonNull List<IrNode> children) {
            for (int i = 0; i < children.size(); i++) {
                if (!(children.get(i) instanceof IrStaticComp)) return false;
            }
            return true;
        }

        private @NonNull String nextVar(@NonNull String prefix) {
            return prefix + (varSeq++);
        }

        private void emitTrap(@NonNull String reasonName) {
            out.append("      return TemplateJitRuntime.trap(engine, K").append(kTmpl)
                    .append(", extraResolver, options, TrapReason.").append(reasonName).append(");\n");
        }

        private @NonNull String emitResolveOpenTag(@NonNull OpenTagOp op) {
            usesResolver = true;
            String tagVar = nextVar("t");
            if (op.hasDynamicArgs) {
                int kOp = pool.add(TYPE_OPEN_TAG_OP, op);
                out.append("      final Tag ").append(tagVar)
                        .append(" = TemplateJitRuntime.resolveDynamicArgs(engine, extraResolver, K").append(kOp).append(");\n");
                return tagVar;
            }
            int kName = pool.add("String", op.name);
            List<Tag.Argument> staticArgs = op.staticArgs();
            if (staticArgs.isEmpty()) {
                out.append("      final Tag ").append(tagVar)
                        .append(" = TemplateJitRuntime.resolveZeroArg(engine, extraResolver, K").append(kName).append(");\n");
            } else if (staticArgs.size() == 1) {
                int kArg0 = pool.add(TYPE_TAG_ARGUMENT, staticArgs.getFirst());
                out.append("      final Tag ").append(tagVar)
                        .append(" = TemplateJitRuntime.resolveOneArg(engine, extraResolver, K").append(kName)
                        .append(", K").append(kArg0).append(");\n");
            } else {
                int kArgs = pool.add("List", staticArgs);
                out.append("      final Tag ").append(tagVar)
                        .append(" = TemplateJitRuntime.resolveStaticArgs(engine, extraResolver, K").append(kName)
                        .append(", K").append(kArgs).append(");\n");
            }
            return tagVar;
        }

        private void emitChildVarArgs(@NonNull List<String> childVars) {
            for (String cv : childVars) {
                out.append(", ").append(cv);
            }
        }

        @NonNull String emitNode(@NonNull IrNode node) {
            if (node instanceof IrStaticComp staticComp) {
                int kComp = pool.add("Component", staticComp.component());
                return "K" + kComp;
            }

            if (node instanceof IrStrayNewlineClose stray) {
                int kRaw = pool.add("Component", stray.rawComponent());
                return "(options.ignoreStraySelfClosingTags() ? null : K" + kRaw + ")";
            }

            if (node instanceof IrStrayCustomClose stray) {
                usesResolver = true;
                int kName = pool.add("String", stray.name());
                int kRaw = pool.add("Component", stray.rawComponent());
                String compVar = nextVar("c");
                out.append("      final Component ").append(compVar)
                        .append(" = TemplateJitRuntime.resolveStrayCustomClose(engine, extraResolver, options, K")
                        .append(kName).append(", K").append(kRaw).append(");\n");
                out.append("      if (").append(compVar).append(" == TemplateJitRuntime.TRAP_SENTINEL) {\n");
                emitTrap("TAG_KIND_MISMATCH");
                out.append("      }\n");
                return compVar;
            }

            if (node instanceof IrInsertingLeaf leaf) {
                String tagVar = emitResolveOpenTag(leaf.op());
                String compVar = nextVar("c");
                out.append("      final Component ").append(compVar)
                        .append(" = TemplateJitRuntime.extractLeafInserting(").append(tagVar)
                        .append(", ").append(leaf.op().selfClosing).append(");\n");
                out.append("      if (").append(compVar).append(" == TemplateJitRuntime.TRAP_SENTINEL) {\n");
                emitTrap("TAG_KIND_MISMATCH");
                out.append("      }\n");
                return compVar;
            }

            if (node instanceof IrPreProcessPlain ppPlain) {
                String tagVar = emitResolveOpenTag(ppPlain.op());
                String compVar = nextVar("c");
                out.append("      final Component ").append(compVar)
                        .append(" = TemplateJitRuntime.extractPreProcessPlain(").append(tagVar).append(");\n");
                out.append("      if (").append(compVar).append(" == TemplateJitRuntime.TRAP_SENTINEL) {\n");
                emitTrap("TAG_KIND_MISMATCH");
                out.append("      }\n");
                return compVar;
            }

            if (node instanceof IrFlexLeaf flex) {
                String tagVar = emitResolveOpenTag(flex.op());
                int kName = pool.add("String", flex.op().name);
                int kRaw = pool.add("Component", flex.rawComponent());
                String compVar = nextVar("c");
                out.append("      final Component ").append(compVar)
                        .append(" = TemplateJitRuntime.extractFlexLeaf(").append(tagVar)
                        .append(", ").append(flex.op().selfClosing)
                        .append(", options, K").append(kName).append(", K").append(kRaw).append(");\n");
                out.append("      if (").append(compVar).append(" == TemplateJitRuntime.TRAP_SENTINEL) {\n");
                emitTrap("TAG_KIND_MISMATCH");
                out.append("      }\n");
                return compVar;
            }

            if (node instanceof IrUnresolvedGuard guard) {
                usesResolver = true;
                int kName = pool.add("String", guard.op().name);
                int kRaw = pool.add("Component", guard.rawComponent());
                out.append("      if (TemplateJitRuntime.hasTag(engine, extraResolver, K").append(kName).append(")) {\n");
                emitTrap("TAG_KIND_MISMATCH");
                out.append("      }\n");
                String compVar = nextVar("c");
                out.append("      final Component ").append(compVar)
                        .append(" = TemplateJitRuntime.resolveMissingOrRaw(options, K").append(kName)
                        .append(", K").append(kRaw).append(");\n");
                out.append("      if (").append(compVar).append(" == TemplateJitRuntime.TRAP_SENTINEL) {\n");
                emitTrap("OPTIONS_HOOKS_PRESENT");
                out.append("      }\n");
                return compVar;
            }

            if (node instanceof IrInsertingContainer container) {
                String tagVar = emitResolveOpenTag(container.op());
                List<String> childVars = new ArrayList<>(container.children().size());
                for (IrNode child : container.children()) {
                    childVars.add(emitNode(child));
                }
                int kName = pool.add("String", container.op().name);
                int kRaw = pool.add("Component", container.rawComponent());
                String compVar = nextVar("c");
                out.append("      final Component ").append(compVar)
                        .append(" = TemplateJitRuntime.buildInsertingContainer(").append(tagVar)
                        .append(", ").append(container.op().selfClosing)
                        .append(", options, K").append(kName).append(", K").append(kRaw);
                emitChildVarArgs(childVars);
                out.append(");\n");
                out.append("      if (").append(compVar).append(" == TemplateJitRuntime.TRAP_SENTINEL) {\n");
                emitTrap("TAG_KIND_MISMATCH");
                out.append("      }\n");
                return compVar;
            }

            if (node instanceof IrPreProcessFrame pp) {
                String tagVar = emitResolveOpenTag(pp.op());
                List<IrNode> children = pp.children();

                if (pp.speculativeConst() && pp.expectedValue() != null) {
                    int kVal = pool.add("String", pp.expectedValue());
                    out.append("      if (!TemplateJitRuntime.matchesPreProcessValue(").append(tagVar)
                            .append(", K").append(kVal).append(")) {\n");
                    emitTrap("PREPROCESS_VALUE_CHANGED");
                    out.append("      }\n");

                    if (pp.expectedStyle() != null) {
                        if (allStatic(children)) {
                            Component[] comps = new Component[children.size()];
                            for (int i = 0; i < comps.length; i++) {
                                comps[i] = ((IrStaticComp) children.get(i)).component();
                            }
                            Component prebuilt = TemplateJitRuntime.buildFrameN(pp.expectedStyle(), comps);
                            if (prebuilt == null) return "null";
                            int kComp = pool.add("Component", prebuilt);
                            return "K" + kComp;
                        }
                        int kStyle = pool.add("Style", pp.expectedStyle());
                        return emitStyledChildren("K" + kStyle, children);
                    }

                    if (pp.expectedGrad() != null) {
                        if (allStatic(children)) {
                            Component[] comps = new Component[children.size()];
                            for (int i = 0; i < comps.length; i++) {
                                comps[i] = ((IrStaticComp) children.get(i)).component();
                            }
                            Component prebuilt = TemplateJitRuntime.buildGradient(
                                    pp.expectedGrad().normalizedColors(), pp.expectedGrad().normalizedPhase(), comps);
                            if (prebuilt == null) return "null";
                            int kComp = pool.add("Component", prebuilt);
                            return "K" + kComp;
                        }
                        List<String> childVars = new ArrayList<>(children.size());
                        for (IrNode child : children) {
                            childVars.add(emitNode(child));
                        }
                        int kColors = pool.add("TextColor[]", pp.expectedGrad().normalizedColors());
                        String compVar = nextVar("c");
                        out.append("      final Component ").append(compVar)
                                .append(" = TemplateJitRuntime.buildGradient(K").append(kColors)
                                .append(", ").append(pp.expectedGrad().normalizedPhase()).append("d");
                        emitChildVarArgs(childVars);
                        out.append(");\n");
                        return compVar;
                    }
                }

                // Conservative dynamic PreProcess frame (handles hex, multi-style, gradient, rainbow, Bedrock, empty!)
                List<String> childVars = new ArrayList<>(children.size());
                for (IrNode child : children) {
                    childVars.add(emitNode(child));
                }
                int kForbidden = pool.add("String[]", pp.forbiddenCloseNames());
                String compVar = nextVar("c");
                out.append("      final Component ").append(compVar)
                        .append(" = TemplateJitRuntime.applyDynamicPreProcessFrame(engine, extraResolver, ")
                        .append(tagVar).append(", options, K").append(kForbidden);
                emitChildVarArgs(childVars);
                out.append(");\n");
                out.append("      if (").append(compVar).append(" == TemplateJitRuntime.TRAP_SENTINEL) {\n");
                emitTrap("PREPROCESS_STRUCTURE_CHANGED");
                out.append("      }\n");
                return compVar;
            }

            if (node instanceof IrColorizerNode colorizer) {
                List<String> childVars = new ArrayList<>(colorizer.children().size());
                for (IrNode child : colorizer.children()) {
                    childVars.add(emitNode(child));
                }
                String compVar = nextVar("c");
                if (colorizer.gradient() != null && colorizer.bedrockAware()) {
                    usesResolver = true;
                    int kOp = pool.add(TYPE_OPEN_TAG_OP, colorizer.op());
                    int kColors = pool.add(TYPE_TEXT_COLOR_ARRAY, colorizer.gradient().normalizedColors());
                    out.append("      final Component ").append(compVar)
                            .append(" = TemplateJitRuntime.buildJavaOrBedrockGradient(engine, extraResolver, K").append(kOp)
                            .append(", K").append(kColors)
                            .append(", ").append(colorizer.gradient().normalizedPhase()).append("d, options");
                    emitChildVarArgs(childVars);
                    out.append(");\n");
                    out.append("      if (").append(compVar).append(" == TemplateJitRuntime.TRAP_SENTINEL) {\n");
                    emitTrap("STANDARD_TAG_SHADOWED");
                    out.append("      }\n");
                    return compVar;
                }
                if (colorizer.gradient() != null) {
                    int kColors = pool.add("TextColor[]", colorizer.gradient().normalizedColors());
                    out.append("      final Component ").append(compVar)
                            .append(" = TemplateJitRuntime.buildGradient(K").append(kColors)
                            .append(", ").append(colorizer.gradient().normalizedPhase()).append("d");
                } else {
                    out.append("      final Component ").append(compVar)
                            .append(" = TemplateJitRuntime.buildRainbow(")
                            .append(colorizer.rainbow().reversed())
                            .append(", ").append(colorizer.rainbow().dividedPhase()).append("d");
                }
                emitChildVarArgs(childVars);
                out.append(");\n");
                return compVar;
            }

            IrFrameNode frame = (IrFrameNode) node;
            String styleExprCode = emitStyleExpr(frame.styleExpr());
            return emitStyledChildren(styleExprCode, frame.children());
        }

        private @NonNull String emitStyledChildren(@NonNull String styleExprCode, @NonNull List<IrNode> children) {
            int n = children.size();
            if (n == 0) {
                String compVar = nextVar("c");
                out.append("      final Component ").append(compVar)
                        .append(" = TemplateJitRuntime.buildFrame1(").append(styleExprCode).append(", null);\n");
                return compVar;
            }

            List<String> childVars = new ArrayList<>(n);
            for (IrNode child : children) {
                childVars.add(emitNode(child));
            }

            String compVar = nextVar("c");
            if (n == 1) {
                out.append("      final Component ").append(compVar)
                        .append(" = TemplateJitRuntime.buildFrame1(").append(styleExprCode)
                        .append(", ").append(childVars.get(0)).append(");\n");
            } else if (n == 2) {
                out.append("      final Component ").append(compVar)
                        .append(" = TemplateJitRuntime.buildFrame2(").append(styleExprCode)
                        .append(", ").append(childVars.get(0))
                        .append(", ").append(childVars.get(1)).append(");\n");
            } else if (n == 3) {
                out.append("      final Component ").append(compVar)
                        .append(" = TemplateJitRuntime.buildFrame3(").append(styleExprCode)
                        .append(", ").append(childVars.get(0))
                        .append(", ").append(childVars.get(1))
                        .append(", ").append(childVars.get(2)).append(");\n");
            } else if (n == 4) {
                out.append("      final Component ").append(compVar)
                        .append(" = TemplateJitRuntime.buildFrame4(").append(styleExprCode)
                        .append(", ").append(childVars.get(0))
                        .append(", ").append(childVars.get(1))
                        .append(", ").append(childVars.get(2))
                        .append(", ").append(childVars.get(3)).append(");\n");
            } else {
                out.append("      final Component ").append(compVar)
                        .append(" = TemplateJitRuntime.buildFrameN(").append(styleExprCode)
                        .append(", new Component[]{");
                for (int i = 0; i < n; i++) {
                    if (i > 0) out.append(", ");
                    out.append(childVars.get(i));
                }
                out.append("});\n");
            }
            return compVar;
        }

        private @NonNull String emitStyleExpr(@NonNull StyleExpr styleExpr) {
            if (styleExpr instanceof ConstStyle cs) {
                int kStyle = pool.add("Style", cs.style());
                return "K" + kStyle;
            }

            if (styleExpr instanceof StaticRunCommandClickStyle runClick) {
                int kCmd = pool.add("String", runClick.command());
                String stdRef = runClick.standardStyle() != null ? "K" + pool.add("Style", runClick.standardStyle()) : "null";
                String handlerRef = runClick.cachedHandler() != null ? "K" + pool.add("Function", runClick.cachedHandler()) : "null";
                String customRef = runClick.cachedCustomStyle() != null ? "K" + pool.add("Style", runClick.cachedCustomStyle()) : "null";
                String styleVar = nextVar("s");
                out.append("      final Style ").append(styleVar)
                        .append(" = TemplateJitRuntime.resolveStaticRunCommandStyle(K").append(kCmd)
                        .append(", ").append(stdRef).append(", ").append(handlerRef).append(", ").append(customRef)
                        .append(", options);\n");
                out.append("      if (").append(styleVar).append(" == null) {\n");
                emitTrap("CLICK_ARG_PREPROCESS");
                out.append("      }\n");
                return styleVar;
            }

            if (styleExpr instanceof SpeculativeClickStyle clickSpec) {
                if (clickSpec.embeddedTagNames().length > 0) {
                    usesResolver = true;
                    int kEmbedded = pool.add("String[]", clickSpec.embeddedTagNames());
                    out.append("      if (!TemplateJitRuntime.noPreProcessInArg(engine, extraResolver, K")
                            .append(kEmbedded).append(")) {\n");
                    emitTrap("CLICK_ARG_PREPROCESS");
                    out.append("      }\n");
                }
                if ("run_command".equals(clickSpec.action())) {
                    int kCmd = pool.add("String", clickSpec.command());
                    int kStd = pool.add("Style", clickSpec.standardStyle());
                    String handlerRef = clickSpec.cachedHandler() != null ? "K" + pool.add("Function", clickSpec.cachedHandler()) : "null";
                    String customRef = clickSpec.cachedCustomStyle() != null ? "K" + pool.add("Style", clickSpec.cachedCustomStyle()) : "null";
                    String styleVar = nextVar("s");
                    out.append("      final Style ").append(styleVar)
                            .append(" = TemplateJitRuntime.resolveStaticRunCommandStyle(K").append(kCmd)
                            .append(", K").append(kStd).append(", ").append(handlerRef).append(", ").append(customRef)
                            .append(", options);\n");
                    out.append("      if (").append(styleVar).append(" == null) {\n");
                    emitTrap("CLICK_ARG_PREPROCESS");
                    out.append("      }\n");
                    return styleVar;
                }
                int kStyle = pool.add("Style", clickSpec.standardStyle());
                return "K" + kStyle;
            }

            if (styleExpr instanceof DynamicClickStyle clickDyn) {
                usesResolver = true;
                int kOp = pool.add(TYPE_OPEN_TAG_OP, clickDyn.op());
                int kAction = pool.add("String", clickDyn.action());
                String styleVar = nextVar("s");
                out.append("      final Style ").append(styleVar)
                        .append(" = TemplateJitRuntime.resolveDynamicClickStyle(engine, extraResolver, K")
                        .append(kOp).append(", K").append(kAction).append(", options);\n");
                out.append("      if (").append(styleVar).append(" == null) {\n");
                emitTrap("CLICK_ARG_PREPROCESS");
                out.append("      }\n");
                return styleVar;
            }

            HoverStyle hover = (HoverStyle) styleExpr;
            String hoverBodyVar = emitNode(hover.hoverBody());
            String styleVar = nextVar("s");
            out.append("      final Style ").append(styleVar)
                    .append(" = TemplateJitRuntime.hoverStyle(").append(hoverBodyVar).append(");\n");
            return styleVar;
        }

    }

}
