package net.flectone.minimessage;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Modifying;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TemplateJitTest {

    private static final String STYLED_CHAT = "<#A6D8FF>Flectone <gray>» <white>Hello everyone on the server!";
    private static final String COMPLEX_CHAT = "<hover:show_text:'<fcolor:1>Player: <player><br><fcolor:2>Ping: 12ms'>"
            + "<click:suggest_command:'/msg <player> '><fcolor:1><player></click></hover> "
            + "<gray>» <fcolor:2><message>";
    private static final String GRADIENT_EMOJI = "<gradient:#A6D8FF:#5494FF:#FF55AA><b>Hello Flectone \uD83D\uDE80 world!</b></gradient>";
    private static final String MIXED_LEGACY = "&a&l[VIP] &x&F&F&5&5&0&0Player &7» &fHello &#00ff88world <gradient:#00ffff:#ff00ff>fast</gradient>";

    private static void assertExactAdventure(MiniMessage adv, Component actual, String source, TagResolver resolver) {
        Component expected = adv.deserialize(source, resolver);
        assertEquals(TestSupport.flatten(expected), TestSupport.flatten(actual),
                () -> "Mismatch for: " + source
                        + "\n  actual  : " + TestSupport.GSON.serialize(actual)
                        + "\n  expected: " + TestSupport.GSON.serialize(expected));
    }

    private static void warmUp(FlectoneMiniMessage fmm, CompiledTemplate template, TagResolver resolver, RenderOptions options) {
        for (int i = 0; i < TemplateJitCompiler.COMPILE_THRESHOLD + 5; i++) {
            fmm.deserialize(template, resolver, options);
        }
        fmm.awaitJitIdle(5000);
    }

    @Test
    void staticTemplatesPromoteToTier2AndTrapOnShadowOrHooks() {
        FlectoneMiniMessage fmm = FlectoneMiniMessage.builder().build();
        MiniMessage adv = MiniMessage.miniMessage();

        CompiledTemplate styled = fmm.compile(STYLED_CHAT);
        warmUp(fmm, styled, TagResolver.empty(), RenderOptions.DEFAULT);

        assertNotNull(styled.jitRunner(), "Expected static template to be JIT compiled");
        assertEquals(JitTier.TIER2_SPECULATIVE, styled.jitRunner().tier());
        assertExactAdventure(adv, fmm.deserialize(styled, TagResolver.empty(), RenderOptions.DEFAULT), STYLED_CHAT, TagResolver.empty());

        // Trap 1: extra resolver shadows <gray>
        TagResolver shadowGray = TagResolver.resolver("gray", (a, c) -> Tag.styling(NamedTextColor.RED));
        Component shadowed = fmm.deserialize(styled, shadowGray, RenderOptions.DEFAULT);
        assertExactAdventure(adv, shadowed, STYLED_CHAT, shadowGray);

        // Trap 2: RenderOptions hook present
        RenderOptions hooked = RenderOptions.builder().preserveOpenColorTags(true).build();
        Component withHook = fmm.deserialize(styled, TagResolver.empty(), hooked);
        assertExactAdventure(adv, withHook, STYLED_CHAT, TagResolver.empty());

        // Gradient + emoji static folding
        CompiledTemplate grad = fmm.compile(GRADIENT_EMOJI);
        warmUp(fmm, grad, TagResolver.empty(), RenderOptions.DEFAULT);
        assertNotNull(grad.jitRunner());
        assertEquals(JitTier.TIER2_SPECULATIVE, grad.jitRunner().tier());
        assertExactAdventure(adv, fmm.deserialize(grad, TagResolver.empty(), RenderOptions.DEFAULT), GRADIENT_EMOJI, TagResolver.empty());

        // Legacy pipeline cached + JIT
        RenderOptions legacyOpts = RenderOptions.builder().legacyColors(true).build();
        for (int i = 0; i < TemplateJitCompiler.COMPILE_THRESHOLD + 5; i++) {
            fmm.deserialize(MIXED_LEGACY, legacyOpts);
        }
        fmm.awaitJitIdle(5000);
        Component legacyActual = fmm.deserialize(MIXED_LEGACY, legacyOpts);
        assertExactAdventure(adv, legacyActual, fmm.convertLegacy(MIXED_LEGACY), TagResolver.empty());
    }

    @Test
    void dynamicChatTemplateCompilesToTier2AndDeoptimizesToTier1OnThemeShift() {
        FlectoneMiniMessage fmm = FlectoneMiniMessage.builder().build();
        MiniMessage adv = MiniMessage.miniMessage();

        TagResolver blueTheme = TagResolver.builder()
                .resolver(TagResolver.resolver("fcolor", (a, c) -> Tag.preProcessParsed(a.hasNext() && a.pop().value().equals("1") ? "<#A6D8FF>" : "<#E6F2FF>")))
                .resolver(Placeholder.unparsed("player", "Flectone"))
                .resolver(Placeholder.unparsed("message", "Hello everyone!"))
                .build();

        CompiledTemplate template = fmm.compile(COMPLEX_CHAT);
        warmUp(fmm, template, blueTheme, RenderOptions.DEFAULT);

        assertNotNull(template.jitRunner(), "Expected dynamic chat template to be JIT compiled");
        assertEquals(JitTier.TIER2_SPECULATIVE, template.jitRunner().tier());
        assertExactAdventure(adv, fmm.deserialize(template, blueTheme, RenderOptions.DEFAULT), COMPLEX_CHAT, blueTheme);

        // Varying player/message values stay on Tier 2 with zero traps
        TagResolver otherPlayer = TagResolver.builder()
                .resolver(TagResolver.resolver("fcolor", (a, c) -> Tag.preProcessParsed(a.hasNext() && a.pop().value().equals("1") ? "<#A6D8FF>" : "<#E6F2FF>")))
                .resolver(Placeholder.unparsed("player", "Steve"))
                .resolver(Placeholder.unparsed("message", ""))
                .build();
        assertExactAdventure(adv, fmm.deserialize(template, otherPlayer, RenderOptions.DEFAULT), COMPLEX_CHAT, otherPlayer);
        assertEquals(JitTier.TIER2_SPECULATIVE, template.jitRunner().tier());
        assertEquals(0, template.profile().trapCount());

        // Sustained theme change triggers PREPROCESS_VALUE_CHANGED traps -> recompiles to TIER1_CONSERVATIVE
        TagResolver redTheme = TagResolver.builder()
                .resolver(TagResolver.resolver("fcolor", (a, c) -> Tag.preProcessParsed(a.hasNext() && a.pop().value().equals("1") ? "<#FF5555>" : "<#FFAAAA>")))
                .resolver(Placeholder.unparsed("player", "Alex"))
                .resolver(Placeholder.unparsed("message", "Theme changed!"))
                .build();

        for (int i = 0; i < 4; i++) {
            assertExactAdventure(adv, fmm.deserialize(template, redTheme, RenderOptions.DEFAULT), COMPLEX_CHAT, redTheme);
        }
        fmm.awaitJitIdle(5000);

        assertNotNull(template.jitRunner(), "Expected conservative Tier 1 runner after deopt");
        assertEquals(JitTier.TIER1_CONSERVATIVE, template.jitRunner().tier());

        // Tier 1 handles arbitrary new theme colors without trapping
        int trapsBefore = template.profile().trapCount();
        TagResolver greenTheme = TagResolver.builder()
                .resolver(TagResolver.resolver("fcolor", (a, c) -> Tag.preProcessParsed(a.hasNext() && a.pop().value().equals("1") ? "<#00FF88>" : "<bold>")))
                .resolver(Placeholder.unparsed("player", "Notch"))
                .resolver(Placeholder.unparsed("message", "Dynamic style in Tier 1!"))
                .build();
        assertExactAdventure(adv, fmm.deserialize(template, greenTheme, RenderOptions.DEFAULT), COMPLEX_CHAT, greenTheme);
        assertEquals(trapsBefore, template.profile().trapCount(), "Tier 1 should not trap on dynamic single-style PreProcess");

        // Multi-tag style (<red><b>) is now handled natively in Tier 1 without trapping!
        TagResolver multiStyleTheme = TagResolver.builder()
                .resolver(TagResolver.resolver("fcolor", (a, c) -> Tag.preProcessParsed("<red><b>")))
                .resolver(Placeholder.unparsed("player", "Notch"))
                .resolver(Placeholder.unparsed("message", "Multi-style in Tier 1!"))
                .build();
        assertExactAdventure(adv, fmm.deserialize(template, multiStyleTheme, RenderOptions.DEFAULT), COMPLEX_CHAT, multiStyleTheme);
        assertEquals(trapsBefore, template.profile().trapCount(), "Tier 1 should handle multi-style PreProcess without trapping");

        // Now break frame-only structure with text + style ("<red>PREFIX ") -> traps to interpreter safely
        TagResolver textAndStyleTheme = TagResolver.builder()
                .resolver(TagResolver.resolver("fcolor", (a, c) -> Tag.preProcessParsed("<red>PREFIX ")))
                .resolver(Placeholder.unparsed("player", "Herobrine"))
                .resolver(Placeholder.unparsed("message", "Structural trap!"))
                .build();
        for (int i = 0; i < 4; i++) {
            assertExactAdventure(adv, fmm.deserialize(template, textAndStyleTheme, RenderOptions.DEFAULT), COMPLEX_CHAT, textAndStyleTheme);
        }
        fmm.awaitJitIdle(5000);
        assertTrue(template.profile().trapCount() > trapsBefore);
        assertTrue(template.profile().isPoisoned(TemplateProfile.POISON_PREPROCESS_STYLE));
    }

    @Test
    void clickArgSpeculationTrapsWhenTagBecomesPreProcess() {
        FlectoneMiniMessage fmm = FlectoneMiniMessage.builder().build();
        MiniMessage adv = MiniMessage.miniMessage();
        String src = "<click:suggest_command:'/msg <player> '><#A6D8FF><player></click>";

        TagResolver insertingPlayer = Placeholder.unparsed("player", "Alex");
        CompiledTemplate template = fmm.compile(src);
        warmUp(fmm, template, insertingPlayer, RenderOptions.DEFAULT);

        assertNotNull(template.jitRunner());
        assertEquals(JitTier.TIER2_SPECULATIVE, template.jitRunner().tier());
        assertExactAdventure(adv, fmm.deserialize(template, insertingPlayer, RenderOptions.DEFAULT), src, insertingPlayer);

        // Now <player> becomes a PreProcess tag -> must substitute inside click command!
        TagResolver preProcessPlayer = TagResolver.resolver("player", (a, c) -> Tag.preProcessParsed("Steve"));
        for (int i = 0; i < 4; i++) {
            Component actual = fmm.deserialize(template, preProcessPlayer, RenderOptions.DEFAULT);
            assertExactAdventure(adv, actual, src, preProcessPlayer);
        }
        fmm.awaitJitIdle(5000);
        assertTrue(template.profile().isPoisoned(TemplateProfile.POISON_STATIC_CLICK_ARG));
    }

    @Test
    void tagKindMismatchTrapsCleanlyForStyleAndModifyingTags() {
        FlectoneMiniMessage fmm = FlectoneMiniMessage.builder().build();
        MiniMessage adv = MiniMessage.miniMessage();
        String src = "<gray>Hello <user> world!";

        TagResolver leaf = Placeholder.unparsed("user", "Bob");
        CompiledTemplate template = fmm.compile(src);
        warmUp(fmm, template, leaf, RenderOptions.DEFAULT);

        assertNotNull(template.jitRunner());
        assertEquals(JitTier.TIER2_SPECULATIVE, template.jitRunner().tier());

        // Switch <user> to a styling tag (allowsChildren == true)
        TagResolver stylingUser = TagResolver.resolver("user", (a, c) -> Tag.styling(NamedTextColor.GOLD));
        assertExactAdventure(adv, fmm.deserialize(template, stylingUser, RenderOptions.DEFAULT), src, stylingUser);

        // Switch <user> to a Modifying tag (requires Adventure fallback)
        Modifying upper = (cur, depth) -> cur instanceof TextComponent tc ? tc.content(tc.content().toUpperCase(Locale.ROOT)) : cur;
        TagResolver modUser = TagResolver.resolver("user", (a, c) -> upper);
        assertExactAdventure(adv, fmm.deserialize(template, modUser, RenderOptions.DEFAULT), src, modUser);
    }

    @Test
    void fallbackDirectSpecializationAndUncachedFastBail() {
        Modifying upperTag = (current, depth) -> current instanceof TextComponent tc
                ? tc.content(tc.content().toUpperCase(Locale.ROOT))
                : current;
        TagResolver modTags = TagResolver.builder()
                .resolver(StandardTags.defaults())
                .resolver(TagResolver.resolver("upper", (a, c) -> upperTag))
                .build();
        MiniMessage adv = MiniMessage.builder().tags(modTags).build();
        FlectoneMiniMessage fmm = FlectoneMiniMessage.builder().tags(modTags).build();

        String src = "<#A6D8FF>Flectone <gray>» <upper>Hello world!</upper>";
        CompiledTemplate template = fmm.compile(src);
        for (int i = 0; i < 10; i++) {
            assertExactAdventure(adv, fmm.deserialize(template, TagResolver.empty(), RenderOptions.DEFAULT), src, TagResolver.empty());
        }

        assertNotNull(template.jitRunner());
        assertEquals(JitTier.FALLBACK_DIRECT, template.jitRunner().tier());

        // Override <upper> via extraResolver -> must trap out of FALLBACK_DIRECT!
        TagResolver overrideUpper = Placeholder.unparsed("upper", "PLAIN");
        assertExactAdventure(adv, fmm.deserialize(template, overrideUpper, RenderOptions.DEFAULT), src, overrideUpper);

        // Uncached strings with <upper> (and escaped \<upper>) must match Adventure
        String uncached = "<#A6D8FF>Bot42 <gray>» <upper>Dynamic message!</upper>";
        assertExactAdventure(adv, fmm.deserialize(uncached), uncached, TagResolver.empty());

        String escaped = "<#A6D8FF>Bot42 <gray>» \\<upper>Escaped!</upper>";
        assertExactAdventure(adv, fmm.deserialize(escaped), escaped, TagResolver.empty());
    }

    @Test
    void injectionResistantCodeGenerationWithAdversarialPayloads() {
        FlectoneMiniMessage fmm = FlectoneMiniMessage.builder().build();
        MiniMessage adv = MiniMessage.miniMessage();

        String[] payloads = {
                "\"; System.exit(1); // <gray>safe <user>",
                "\\u000a\\u0022; throw new RuntimeException(); // <red><user>",
                "*/ } static { throw new AssertionError(); } /* <gold><user>"
        };
        TagResolver resolver = Placeholder.unparsed("user", "\"; Runtime.getRuntime().exec(\"id\"); //");

        for (String payload : payloads) {
            CompiledTemplate template = fmm.compile(payload);
            warmUp(fmm, template, resolver, RenderOptions.DEFAULT);
            assertNotNull(template.jitRunner(), "Payload should compile safely without injection: " + payload);
            assertExactAdventure(adv, fmm.deserialize(template, resolver, RenderOptions.DEFAULT), payload, resolver);
        }
    }

    @Test
    void reentrantContextDeserializeWorksUnderJit() {
        FlectoneMiniMessage fmm = FlectoneMiniMessage.builder().build();
        MiniMessage adv = MiniMessage.miniMessage();
        String src = "<gray>Prefix: <outer>";

        TagResolver resolver = TagResolver.builder()
                .resolver(Placeholder.unparsed("inner", "NestedOK"))
                .resolver(TagResolver.resolver("outer", (a, ctx) -> Tag.selfClosingInserting(ctx.deserialize("<#00FF88><inner>"))))
                .build();

        CompiledTemplate template = fmm.compile(src);
        warmUp(fmm, template, resolver, RenderOptions.DEFAULT);

        assertNotNull(template.jitRunner());
        assertEquals(JitTier.TIER2_SPECULATIVE, template.jitRunner().tier());
        assertExactAdventure(adv, fmm.deserialize(template, resolver, RenderOptions.DEFAULT), src, resolver);
    }

    @Test
    void sharedCompiledTemplateTrapsAcrossEnginesWithDifferentDefaultTags() {
        FlectoneMiniMessage standardEngine = FlectoneMiniMessage.builder().build();
        FlectoneMiniMessage emptyEngine = FlectoneMiniMessage.builder().tags(TagResolver.empty()).build();
        MiniMessage advEmpty = MiniMessage.builder().tags(TagResolver.empty()).build();

        CompiledTemplate template = standardEngine.compile(STYLED_CHAT);
        warmUp(standardEngine, template, TagResolver.empty(), RenderOptions.DEFAULT);
        assertEquals(JitTier.TIER2_SPECULATIVE, template.jitRunner().tier());

        // Passing the same compiled template to an engine with empty defaultTags MUST trap and NOT return styled result!
        Component emptyResult = emptyEngine.deserialize(template, TagResolver.empty(), RenderOptions.DEFAULT);
        assertExactAdventure(advEmpty, emptyResult, STYLED_CHAT, TagResolver.empty());
    }

    @Test
    void concurrentMultiThreadedProfilingCompilationAndTrappingIsSafe() throws Exception {
        FlectoneMiniMessage fmm = FlectoneMiniMessage.builder().build();
        MiniMessage adv = MiniMessage.miniMessage();
        CompiledTemplate template = fmm.compile(COMPLEX_CHAT);

        TagResolver[] resolvers = {
                TagResolver.builder()
                        .resolver(TagResolver.resolver("fcolor", (a, c) -> Tag.preProcessParsed(a.hasNext() && a.pop().value().equals("1") ? "<#A6D8FF>" : "<#E6F2FF>")))
                        .resolver(Placeholder.unparsed("player", "Alex"))
                        .resolver(Placeholder.unparsed("message", "Hello thread 1"))
                        .build(),
                TagResolver.builder()
                        .resolver(TagResolver.resolver("fcolor", (a, c) -> Tag.preProcessParsed(a.hasNext() && a.pop().value().equals("1") ? "<#FF5555>" : "<#FFAAAA>")))
                        .resolver(Placeholder.unparsed("player", "Steve"))
                        .resolver(Placeholder.unparsed("message", "Hello thread 2"))
                        .build(),
                TagResolver.builder()
                        .resolver(TagResolver.resolver("fcolor", (a, c) -> Tag.preProcessParsed("<gradient:#00FF88:#0088FF>")))
                        .resolver(Placeholder.unparsed("player", "Notch"))
                        .resolver(Placeholder.unparsed("message", "Gradient theme"))
                        .build()
        };

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<Void>> tasks = new ArrayList<>(threads);
            for (int t = 0; t < threads; t++) {
                int tid = t;
                tasks.add(() -> {
                    for (int i = 0; i < 150; i++) {
                        TagResolver res = resolvers[(tid + i) % resolvers.length];
                        Component actual = fmm.deserialize(template, res, RenderOptions.DEFAULT);
                        assertExactAdventure(adv, actual, COMPLEX_CHAT, res);
                    }
                    return null;
                });
            }
            for (Future<Void> f : pool.invokeAll(tasks)) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }

        fmm.awaitJitIdle(5000);
        assertNotNull(template.jitRunner(), "Concurrent hot template should promote cleanly without skipping threshold");
    }

    @Test
    void closeStopsWorkerCleanlyNeverResurrectsAndIsolatesNewInstances() {
        MiniMessage adv = MiniMessage.miniMessage();
        TagResolver res = Placeholder.unparsed("player", "Tester");

        FlectoneMiniMessage oldEngine = FlectoneMiniMessage.builder().build();
        String src1 = "<#11AAFF>ReloadTest1 <player>";
        CompiledTemplate t1 = oldEngine.compile(src1);
        warmUp(oldEngine, t1, res, RenderOptions.DEFAULT);
        assertNotNull(t1.jitRunner());
        assertTrue(oldEngine.isJitWorkerAlive());

        // Close old instance -> worker thread stops, closed flag set
        oldEngine.close();
        assertTrue(oldEngine.isClosed());
        assertFalse(oldEngine.isJitWorkerAlive(), "Worker thread must stop cleanly on close()");

        // Late in-flight renders on closed instance still return exact output without resurrecting the worker!
        String lateSrc = "<#33CCFF>LateRender <player>";
        for (int i = 0; i < TemplateJitCompiler.COMPILE_THRESHOLD + 10; i++) {
            assertExactAdventure(adv, oldEngine.deserialize(lateSrc, res), lateSrc, res);
        }
        assertFalse(oldEngine.isJitWorkerAlive(), "Closed engine must never resurrect its worker thread");

        // Fresh replacement instance (IoC reload) works independently with its own worker & caches
        try (FlectoneMiniMessage newEngine = FlectoneMiniMessage.builder().build()) {
            String src2 = "<#22BBFF>ReloadTest2 <player>";
            CompiledTemplate t2 = newEngine.compile(src2);
            warmUp(newEngine, t2, res, RenderOptions.DEFAULT);
            assertNotNull(t2.jitRunner());
            assertEquals(JitTier.TIER2_SPECULATIVE, t2.jitRunner().tier());
            assertTrue(newEngine.isJitWorkerAlive());
            assertExactAdventure(adv, newEngine.deserialize(t2, res, RenderOptions.DEFAULT), src2, res);
        }
    }

    @Test
    void concurrentCloseVsEnqueueAndAwaitIdleNeverLeaksWorkerOrHangs() throws Exception {
        TagResolver res = Placeholder.unparsed("player", "Stress");
        FlectoneMiniMessageProperties fastProps = FlectoneMiniMessageProperties.builder()
                .jitProfileStartThreshold(1)
                .jitCompileThreshold(2)
                .build();

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            for (int round = 0; round < 20; round++) {
                FlectoneMiniMessage engine = FlectoneMiniMessage.builder().properties(fastProps).build();
                String src = "<#55CCFF>StressRound" + round + " <player>";
                CompiledTemplate template = engine.compile(src);

                List<Callable<Void>> tasks = List.of(
                        () -> {
                            for (int i = 0; i < 30; i++) {
                                engine.deserialize(template, res, RenderOptions.DEFAULT);
                            }
                            return null;
                        },
                        () -> {
                            for (int i = 0; i < 30; i++) {
                                engine.deserialize(template, res, RenderOptions.DEFAULT);
                            }
                            return null;
                        },
                        () -> {
                            engine.awaitJitIdle(2000);
                            return null;
                        },
                        () -> {
                            engine.close();
                            return null;
                        }
                );

                for (Future<Void> f : pool.invokeAll(tasks)) {
                    f.get();
                }

                assertTrue(engine.isClosed());
                assertFalse(engine.isJitWorkerAlive(), "No zombie JIT worker may survive concurrent close (round " + round + ")");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void staleEpochCompileNeverOverwritesFallbackDirect() {
        FlectoneMiniMessage engine = FlectoneMiniMessage.builder().build();
        try {
            CompiledTemplate ct = engine.compile("<#FFAA00>Hello <player>");
            TemplateProfile profile = new TemplateProfile(ct);
            TemplateProfile.CompileRequest req = profile.tryClaimCompile(3, true);
            assertNotNull(req);

            JitRunner fallback = TemplateJitCompiler.createFallbackDirectRunner(
                    ct, engine.defaultFastMask(), true, null, TemplateRenderer.FALLBACK_NONE);
            assertTrue(profile.installFallbackDirect(fallback));
            assertEquals(JitTier.FALLBACK_DIRECT, profile.tier());

            JitRunner staleTier2 = new JitRunner() {
                @Override
                public Component render(FlectoneMiniMessage e, TagResolver r, RenderOptions o) {
                    return Component.empty();
                }

                @Override
                public JitTier tier() {
                    return JitTier.TIER2_SPECULATIVE;
                }
            };
            assertFalse(profile.tryInstall(req.epoch(), staleTier2, JitTier.TIER2_SPECULATIVE),
                    "Stale epoch compile must not overwrite FALLBACK_DIRECT");
            assertSame(fallback, profile.runner());
            assertEquals(JitTier.FALLBACK_DIRECT, profile.tier());
        } finally {
            engine.close();
        }
    }

    @Test
    void sharedCompiledTemplateIsIsolatedAcrossEnginesAndReloads() {
        MiniMessage adv = MiniMessage.miniMessage();
        TagResolver res = Placeholder.unparsed("player", "Alex");
        String src = "<#A6D8FF>Hello <player>";

        FlectoneMiniMessageProperties fastProps = FlectoneMiniMessageProperties.builder()
                .jitProfileStartThreshold(1)
                .jitCompileThreshold(4)
                .build();

        FlectoneMiniMessage engine1 = FlectoneMiniMessage.builder().properties(fastProps).build();
        CompiledTemplate shared = engine1.compile(src);
        for (int i = 0; i < 8; i++) {
            assertExactAdventure(adv, engine1.deserialize(shared, res, RenderOptions.DEFAULT), src, res);
        }
        engine1.awaitJitIdle(5000);
        TemplateProfile p1 = engine1.profileOf(shared);
        assertNotNull(p1);
        assertNotNull(engine1.jitRunnerOf(shared));

        // Simulate reload: close engine1, pass the exact same CompiledTemplate to fresh engine2
        engine1.close();
        try (FlectoneMiniMessage engine2 = FlectoneMiniMessage.builder().properties(fastProps).build()) {
            assertNull(engine2.profileOf(shared), "New engine must not inherit old engine's TemplateProfile");
            assertNull(engine2.jitRunnerOf(shared), "New engine must not inherit old engine's JitRunner");

            for (int i = 0; i < 8; i++) {
                assertExactAdventure(adv, engine2.deserialize(shared, res, RenderOptions.DEFAULT), src, res);
            }
            engine2.awaitJitIdle(5000);
            TemplateProfile p2 = engine2.profileOf(shared);
            assertNotNull(p2);
            assertNotSame(p1, p2, "Each engine must own its own TemplateProfile instance");
            assertNotNull(engine2.jitRunnerOf(shared));
        }
    }

}
