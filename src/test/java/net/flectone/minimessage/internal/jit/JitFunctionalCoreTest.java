package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.CompiledTemplate;
import net.flectone.minimessage.FlectoneMiniMessage;
import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.internal.jit.ExecutionTransitions.ClaimOutcome;
import net.flectone.minimessage.internal.jit.ExecutionTransitions.TransitionResult;
import net.flectone.minimessage.internal.jit.IrNode.IrFrameNode;
import net.flectone.minimessage.internal.jit.IrNode.IrPreProcessFrame;
import net.flectone.minimessage.internal.jit.IrNode.IrStaticComp;
import net.flectone.minimessage.internal.template.CompiledTag.GradientTag;
import net.flectone.minimessage.internal.template.CompiledTag.StyleTag;
import net.flectone.minimessage.internal.template.FallbackTriggerKind;
import net.flectone.minimessage.internal.template.TemplateAst;
import net.flectone.minimessage.internal.template.TemplateOp.CloseTagOp;
import net.flectone.minimessage.internal.template.TemplateOp.LiteralOp;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.flectone.minimessage.internal.template.TemplateParser;
import net.flectone.minimessage.tag.StandardTag;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure unit tests for the closed JIT functional core (analysis, lattice, trap policy, state transitions,
 * IR lowering/folding, guard analysis, constant pool deduplication, source emission, and concurrency fixes)
 * running completely without Janino.
 */
class JitFunctionalCoreTest {

    private static final JitRunner DUMMY_TIER1 = new JitRunner() {
        @Override
        public Component render(JitHost host, TagResolver extraResolver, RenderOptions options) {
            return Component.empty();
        }

        @Override
        public JitTier tier() {
            return JitTier.TIER1_CONSERVATIVE;
        }
    };

    private static final JitRunner DUMMY_TIER2 = new JitRunner() {
        @Override
        public Component render(JitHost host, TagResolver extraResolver, RenderOptions options) {
            return Component.empty();
        }

        @Override
        public JitTier tier() {
            return JitTier.TIER2_SPECULATIVE;
        }
    };

    @Test
    void siteStateLatticeIsMonotonicAndMergesCompatibleKinds() {
        SiteState s = SiteState.NONE;
        s = SiteStateLattice.joinInsertingLeaf(s);
        assertEquals(SiteKind.INSERTING_LEAF, s.kind());

        s = SiteStateLattice.joinPreProcessPlain(s);
        assertEquals(SiteKind.FLEX_LEAF, s.kind());

        s = SiteStateLattice.joinUnresolved(s);
        assertEquals(SiteKind.FLEX_LEAF, s.kind());

        s = SiteStateLattice.joinInsertingContainer(s);
        assertEquals(SiteKind.FLEX_CONTAINER, s.kind());

        s = SiteStateLattice.joinStandard(s);
        assertEquals(SiteKind.POLY, s.kind());

        Style red = Style.style(NamedTextColor.RED);
        Style blue = Style.style(NamedTextColor.BLUE);
        SiteState pp = SiteStateLattice.joinPreProcessStyle(SiteState.NONE, "<red>", red);
        assertEquals(SiteKind.PREPROCESS_CONST_STYLE, pp.kind());
        assertSame(pp, SiteStateLattice.joinPreProcessStyle(pp, "<red>", red));

        pp = SiteStateLattice.joinPreProcessStyle(pp, "<blue>", blue);
        assertEquals(SiteKind.PREPROCESS_VAR_FRAME, pp.kind());

        GradientTag grad = new GradientTag(new TextColor[]{NamedTextColor.RED, NamedTextColor.BLUE}, 0.0);
        SiteState g = SiteStateLattice.joinPreProcessGradient(SiteState.NONE, "<gradient:red:blue>", grad);
        assertEquals(SiteKind.PREPROCESS_CONST_GRADIENT, g.kind());
        assertEquals(SiteKind.PREPROCESS_VAR_FRAME, SiteStateLattice.joinPreProcessStyle(g, "<red>", red).kind());
    }

    @Test
    void trapPolicyAndExecutionTransitionsEnforceEpochsAndDeoptRules() {
        TrapWindow w1 = TrapPolicy.advanceWindow(null, 100);
        assertEquals(new TrapWindow(1, 1, 100), w1);
        TrapWindow w2 = TrapPolicy.advanceWindow(w1, 102);
        assertEquals(new TrapWindow(2, 2, 102), w2);
        TrapWindow w3 = TrapPolicy.advanceWindow(w2, 200);
        assertEquals(new TrapWindow(3, 1, 200), w3);

        assertFalse(TrapPolicy.shouldPoison(TrapReason.STATIC_GUARD_FAILED, new TrapWindow(3, 1, 500), 1000));
        assertTrue(TrapPolicy.shouldPoison(TrapReason.STATIC_GUARD_FAILED, new TrapWindow(3, 3, 500), 1000));
        assertTrue(TrapPolicy.shouldPoison(TrapReason.TAG_KIND_MISMATCH, new TrapWindow(2, 1, 500), 10_000));

        TransitionResult<ClaimOutcome> claim = ExecutionTransitions.claimCompile(ExecutionState.Profiling.INITIAL, 3);
        assertEquals(ClaimOutcome.CLAIMED, claim.outcome());
        assertNotNull(claim.nextState());
        assertTrue(claim.nextState().compileInFlight());

        assertNull(ExecutionTransitions.installCompiled(claim.nextState(), 99, DUMMY_TIER2, JitTier.TIER2_SPECULATIVE, 0L));

        ExecutionState tier2WithBackup = new ExecutionState.Tier2(1, 0, 1, 0L, DUMMY_TIER2, DUMMY_TIER1);
        TransitionResult<TrapOutcome> deopt = ExecutionTransitions.onTrap(
                tier2WithBackup, TrapReason.TAG_KIND_MISMATCH, new TrapWindow(2, 2, 50), 50, 3);
        assertTrue(deopt.outcome().poisonedNow());
        assertTrue(deopt.outcome().deoptTier2ToTier1());
        assertFalse(deopt.outcome().needsConservativeRecompile());
        ExecutionState.Tier1 tier1 = assertInstanceOf(ExecutionState.Tier1.class, deopt.nextState());
        assertSame(DUMMY_TIER1, tier1.runner());
        assertTrue(tier1.isPoisoned(PoisonFlags.TAG_SPECULATION));

        TransitionResult<TrapOutcome> bailout = ExecutionTransitions.onTrap(
                tier1, TrapReason.TAG_KIND_MISMATCH, new TrapWindow(8, 2, 100), 100, 3);
        assertEquals(TrapOutcome.TIER1_BAILOUT, bailout.outcome());
        assertInstanceOf(ExecutionState.PermanentDeopt.class, bailout.nextState());

        ExecutionState exhausted = new ExecutionState.Profiling(2, PoisonFlags.TAG_SPECULATION, 3, false, null);
        TransitionResult<ClaimOutcome> exhaustedClaim = ExecutionTransitions.claimCompile(exhausted, 3);
        assertEquals(ClaimOutcome.EXHAUSTED_TO_PERMANENT, exhaustedClaim.outcome());
        assertInstanceOf(ExecutionState.PermanentDeopt.class, exhaustedClaim.nextState());
    }

    @Test
    void staleEpochCompileNeverOverwritesFallbackDirect() {
        try (FlectoneMiniMessage engine = FlectoneMiniMessage.builder().build()) {
            CompiledTemplate ct = engine.compile("<#FFAA00>Hello <player>");
            TemplateAst ast = TemplateParser.parse("<#FFAA00>Hello <player>", 4, TemplateParser::parseColorValue);
            TemplateProfile profile = new TemplateProfile(ast);
            TemplateProfile.CompileRequest req = profile.tryClaimCompile(3, true);
            assertNotNull(req);

            JitRunner fallback = new FallbackDirectRunner(
                    ct, StandardTagIndex.ALL_TAGS_MASK, true, null, FallbackTriggerKind.NONE);
            assertTrue(profile.installFallbackDirect(fallback));
            assertEquals(JitTier.FALLBACK_DIRECT, profile.tier());

            assertFalse(profile.tryInstall(req.epoch(), DUMMY_TIER2, JitTier.TIER2_SPECULATIVE),
                    "Stale epoch compile must not overwrite FALLBACK_DIRECT");
            assertSame(fallback, profile.runner());
            assertEquals(JitTier.FALLBACK_DIRECT, profile.tier());
        }
    }

    @Test
    void templateAnalyzerExtractsMetadataInSinglePass() {
        OpenTagOp stdRed = new OpenTagOp("<red>", "red", List.of(), false, false, 0,
                StandardTag.COLOR, new StyleTag(Style.style(NamedTextColor.RED)), 0);
        OpenTagOp customUnquoted = new OpenTagOp("<lang:<k>>", "lang", List.of("<k>"), false, true, 1,
                null, null, 1);
        CloseTagOp strayCustom = new CloseTagOp("</foo>", "foo", List.of(), null);
        TemplateAst ast = TemplateAst.of("<red><lang:<k>></foo>", null, List.of(stdRed, customUnquoted, strayCustom), null);

        TemplateMetadata meta = TemplateAnalyzer.analyze(ast);
        assertEquals(2, meta.siteCount());
        assertEquals(3, meta.totalOpCount());
        assertFalse(meta.staticallyStandardOnly());
        assertTrue(meta.hasUnquotedNestedArgs());
        assertTrue(meta.hasStrayCustomClose());
        assertTrue(meta.hasStrayCloseSensitiveTags());
        assertEquals(StandardTagIndex.bit(StandardTag.COLOR), meta.requiredStandardMask());
    }

    @Test
    void irLowererFolderGuardAnalyzerConstPoolAndEmittersWorkPurelyWithoutJanino() {
        OpenTagOp red = new OpenTagOp("<red>", "red", List.of(), false, false, 0,
                StandardTag.COLOR, new StyleTag(Style.style(NamedTextColor.RED)), 0);
        OpenTagOp player = new OpenTagOp("<player>", "player", List.of(), false, false, 0,
                null, null, 1);
        CloseTagOp closeRed = new CloseTagOp("</red>", "red", List.of(), StandardTag.COLOR);
        OpenTagOp grad = new OpenTagOp("<gradient:red:blue>", "gradient", List.of("red", "blue"), false, false, 0,
                StandardTag.GRADIENT, new GradientTag(new TextColor[]{NamedTextColor.RED, NamedTextColor.BLUE}, 0.0), 2);

        TemplateAst ast = TemplateAst.of("<red>Hi there <player></red><gradient:red:blue>ok", null,
                List.of(red, new LiteralOp("Hi "), new LiteralOp("there "), player, closeRed, grad, new LiteralOp("ok")), null);
        TemplateMetadata meta = TemplateAnalyzer.analyze(ast);
        ProfileSnapshot.SiteSnapshot[] sites = {
                new ProfileSnapshot.SiteSnapshot(SiteState.STANDARD, false, false),
                new ProfileSnapshot.SiteSnapshot(SiteState.INSERTING_LEAF, false, false),
                new ProfileSnapshot.SiteSnapshot(SiteState.STANDARD, false, true)
        };
        ProfileSnapshot snap = new ProfileSnapshot(meta, 0, 0, false, null, sites);

        LoweringResult lowered = IrLowerer.lower(ast, snap, true, s -> TemplateAst.EMPTY);
        IrNode root = assertInstanceOf(LoweringResult.Lowered.class, lowered).root();
        IrNode folded = IrFolder.fold(root);

        IrFrameNode topFrame = assertInstanceOf(IrFrameNode.class, folded);
        IrFrameNode redFrame = assertInstanceOf(IrFrameNode.class, topFrame.children().get(0));
        assertEquals(2, redFrame.children().size());
        IrStaticComp mergedLit = assertInstanceOf(IrStaticComp.class, redFrame.children().get(0));
        assertEquals("Hi there ", ((TextComponent) mergedLit.component()).content());

        GuardPlan guardPlan = GuardAnalyzer.analyze(folded, snap);
        assertTrue(guardPlan.checkPreserveOpenColorTags());
        assertEquals(StandardTagIndex.bit(StandardTag.COLOR), guardPlan.requiredStandardMask());

        // Speculative-const PreProcess frame is constant-folded in IrFolder (not in PreProcessCodeEmitter)
        TemplateAst ppAst = TemplateParser.parse("<theme>hello", 4, TemplateParser::parseColorValue);
        ProfileSnapshot ppSnap = new ProfileSnapshot(
                TemplateAnalyzer.analyze(ppAst), 0, 0, false, null,
                new ProfileSnapshot.SiteSnapshot[]{
                        new ProfileSnapshot.SiteSnapshot(SiteState.preProcessConstStyle("<red>", Style.style(NamedTextColor.RED)), false, false)
                });
        LoweringResult ppLowered = IrLowerer.lower(ppAst, ppSnap, true,
                s -> TemplateParser.parse(s, 4, TemplateParser::parseColorValue));
        IrNode ppFolded = IrFolder.fold(assertInstanceOf(LoweringResult.Lowered.class, ppLowered).root());
        IrPreProcessFrame ppFrame = assertInstanceOf(IrPreProcessFrame.class, ppFolded);
        assertTrue(ppFrame.hasFoldedStatic());
        assertEquals(Component.text("hello", NamedTextColor.RED), ppFrame.foldedStatic());

        // ConstPoolBuilder deduplication
        ConstPoolBuilder pool = new ConstPoolBuilder();
        assertEquals(pool.add("String", "player"), pool.add("String", "player"));
        assertEquals(pool.add("Style", Style.style(NamedTextColor.RED)), pool.add("Style", Style.style(NamedTextColor.RED)));
        assertEquals(pool.add("Component", Component.text("x")), pool.add("Component", Component.text("x")));
        assertEquals(pool.add("String[]", new String[]{"a", "b"}), pool.add("String[]", new String[]{"a", "b"}));
        assertNotEquals(pool.add("String[]", new String[]{"a", "b"}), pool.add("String[]", new String[]{"a", "c"}));
        assertEquals(5, pool.size());

        // Reject reason: CUSTOM_MATCHING_CLOSE
        OpenTagOp customWrap = new OpenTagOp("<wrap>", "wrap", List.of(), false, false, 0, null, null, 0);
        CloseTagOp customWrapClose = new CloseTagOp("</wrap>", "wrap", List.of(), null);
        TemplateAst wrapAst = TemplateAst.of("<wrap>x</wrap>", null, List.of(customWrap, new LiteralOp("x"), customWrapClose), null);
        ProfileSnapshot wrapSnap = new ProfileSnapshot(
                TemplateAnalyzer.analyze(wrapAst), 0, 0, false, null,
                new ProfileSnapshot.SiteSnapshot[]{new ProfileSnapshot.SiteSnapshot(SiteState.INSERTING_CONTAINER, false, false)});
        LoweringResult wrapRes = IrLowerer.lower(wrapAst, wrapSnap, true, s -> TemplateAst.EMPTY);
        assertEquals(JitRejectReason.CUSTOM_MATCHING_CLOSE,
                assertInstanceOf(LoweringResult.Rejected.class, wrapRes).reason());

        // Relocation-safe package & zero literal injection
        try (FlectoneMiniMessage fmm = FlectoneMiniMessage.builder().build()) {
            CompiledTemplate ct = fmm.compile("<red>Hi");
            TemplateProfile prof = new TemplateProfile(ast);
            GeneratedSource dynSrc = DynamicRunnerEmitter.emit("TestDyn$1", folded, guardPlan, JitTier.TIER2_SPECULATIVE, ct, prof);
            assertTrue(dynSrc.source().startsWith("package " + GeneratedTypes.RUNTIME_PACKAGE + ";"));
            assertFalse(dynSrc.source().contains("Hi there "), "Generated source must never embed template text literals");

            GeneratedSource statSrc = StaticRunnerEmitter.emit("TestStat$1", Component.text("Hi", NamedTextColor.RED), ct, prof, snap);
            assertTrue(statSrc.source().startsWith("package " + GeneratedTypes.RUNTIME_PACKAGE + ";"));
            assertTrue(statSrc.source().contains("implements JitRunner"));
        }
    }

    @Test
    void hiddenClassTrackerNeverUnderflowsAndBoundedTopKDrainsAtomically() {
        HiddenClassTracker tracker = new HiddenClassTracker();
        assertEquals(1, tracker.register(DUMMY_TIER1));
        assertEquals(2, tracker.register(DUMMY_TIER2));
        tracker.clear();
        assertEquals(0, tracker.activeCount());
        tracker.drainRetired();
        assertEquals(0, tracker.activeCount());

        BoundedTopKCounter counter = new BoundedTopKCounter(4);
        counter.record("a", 2);
        counter.record("b", 2);
        counter.record("c", 2);
        Map<String, Long> drained = counter.readTopK(2, true);
        assertEquals(1L, drained.get("a"));
        assertEquals(1L, drained.get("b"));
        assertEquals(1L, drained.get(BoundedTopKCounter.OTHER_BUCKET));
        assertTrue(counter.readTopK(2, false).isEmpty());
    }

    @Test
    void jitWorkerPoolAwaitIdleWaitsEvenWhenQueueIsFull() throws Exception {
        JitWorkerPool pool = new JitWorkerPool(1, 5);
        try {
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            AtomicBoolean secondRan = new AtomicBoolean(false);

            assertTrue(pool.submit(new JitWorkerPool.CancellableTask(() -> {
                started.countDown();
                try {
                    release.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, null)));
            assertTrue(started.await(2, TimeUnit.SECONDS));

            // Fill the capacity-1 queue so immediate barrier submit hits RejectedExecutionException
            assertTrue(pool.submit(new JitWorkerPool.CancellableTask(() -> secondRan.set(true), null)));

            Thread releaser = Thread.ofPlatform().daemon(true).start(() -> {
                try {
                    Thread.sleep(30);
                } catch (InterruptedException ignored) {
                }
                release.countDown();
            });
            pool.awaitIdle(2000);
            releaser.join(1000);

            assertTrue(secondRan.get(), "awaitIdle must not return early while queue is full");
        } finally {
            pool.close();
        }
    }

}
