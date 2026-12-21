package net.flectone.minimessage;

import net.flectone.minimessage.internal.jit.JitTier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlectoneMiniMessagePropertiesTest {

    @Test
    void systemPropertiesAndEnvOverridesWithPrecedenceAndDefensiveParsing() {
        assertFalse(FlectoneMiniMessageProperties.PROPERTY_PREFIX.startsWith("net."),
                "Property prefix must omit 'net.' to remain ShadowJar relocation-safe");
        assertEquals("FLECTONE_MINIMESSAGE_JIT_ENABLED",
                FlectoneMiniMessageProperties.toEnvKey(FlectoneMiniMessageProperties.PROP_JIT_ENABLED));
        assertEquals("FLECTONE_MINIMESSAGE_JIT_COMPILE_THRESHOLD",
                FlectoneMiniMessageProperties.toEnvKey(FlectoneMiniMessageProperties.PROP_JIT_COMPILE_THRESHOLD));

        Map<String, String> env = Map.of(
                "FLECTONE_MINIMESSAGE_JIT_ENABLED", "false",
                "FLECTONE_MINIMESSAGE_METRICS_ENABLED", "0",
                "FLECTONE_MINIMESSAGE_JIT_COMPILE_THRESHOLD", "12",
                "FLECTONE_MINIMESSAGE_CACHE_LEGACY_SIZE", "0",
                "FLECTONE_MINIMESSAGE_JIT_MAX_OPS", "not-a-number",
                "FLECTONE_MINIMESSAGE_JIT_MAX_CLASSFILE_BYTES", "50" // below min 1024 -> fallback
        );
        Map<String, String> sysProps = Map.of(
                FlectoneMiniMessageProperties.PROP_JIT_ENABLED, "true", // overrides env=false
                FlectoneMiniMessageProperties.PROP_JIT_SPECULATIVE, "false",
                FlectoneMiniMessageProperties.PROP_JIT_WORKER_IDLE_TIMEOUT_SECONDS, "15"
        );

        FlectoneMiniMessageProperties resolved = FlectoneMiniMessageProperties.DEFAULTS
                .withOverrides(sysProps::get, env::get);

        assertTrue(resolved.jitEnabled(), "System property should override env var");
        assertFalse(resolved.jitSpeculative());
        assertFalse(resolved.metricsEnabled(), "Env var '0' should disable metrics");
        assertEquals(12, resolved.jitCompileThreshold());
        assertEquals(0, resolved.legacyCacheSize());
        assertEquals(15L, resolved.jitWorkerIdleTimeoutSeconds());
        assertEquals(FlectoneMiniMessageProperties.DEFAULTS.jitMaxOps(), resolved.jitMaxOps(), "Invalid int must fall back");
        assertEquals(FlectoneMiniMessageProperties.DEFAULTS.jitMaxClassfileBytes(), resolved.jitMaxClassfileBytes(), "Below-min must fall back");
    }

    @Test
    void jitDisabledPreventsProfilingCompilationAndWorkerCreation() {
        FlectoneMiniMessageProperties noJit = FlectoneMiniMessageProperties.builder()
                .jitEnabled(false)
                .build();
        MiniMessage adv = MiniMessage.miniMessage();

        try (FlectoneMiniMessage fmm = FlectoneMiniMessage.builder().properties(noJit).build()) {
            String src = "<#A6D8FF>Hello <player>!";
            TagResolver res = Placeholder.unparsed("player", "Alex");
            CompiledTemplate ct = fmm.compile(src);
            for (int i = 0; i < 100; i++) {
                Component actual = fmm.deserialize(ct, res, RenderOptions.DEFAULT);
                assertEquals(TestSupport.flatten(adv.deserialize(src, res)), TestSupport.flatten(actual));
            }
            fmm.awaitJitIdle(5000);

            assertNull(ct.profile(), "No TemplateProfile should be created when jitEnabled=false");
            assertNull(ct.jitRunner(), "No JitRunner should be installed when jitEnabled=false");
            assertFalse(fmm.isJitWorkerAlive(), "No worker thread should ever spawn when jitEnabled=false");
            JitMetricsSnapshot snap = fmm.drainMetricsSnapshot();
            assertEquals(100, snap.renders().interpreter());
            assertEquals(0, snap.renders().tier2Dynamic());
            assertEquals(0, snap.jit().tier2DynamicCompiled());
        }
    }

    @Test
    void speculativeDisabledCompilesDirectlyToConservativeTier1() {
        FlectoneMiniMessageProperties conservativeOnly = FlectoneMiniMessageProperties.builder()
                .jitSpeculative(false)
                .jitProfileStartThreshold(1)
                .jitCompileThreshold(4)
                .build();

        try (FlectoneMiniMessage fmm = FlectoneMiniMessage.builder().properties(conservativeOnly).build()) {
            String src = "<fcolor:1>Hello <player>";
            TagResolver res = TagResolver.builder()
                    .resolver(TagResolver.resolver("fcolor", (a, c) -> Tag.preProcessParsed("<#A6D8FF>")))
                    .resolver(Placeholder.unparsed("player", "Steve"))
                    .build();
            CompiledTemplate ct = fmm.compile(src);
            for (int i = 0; i < 8; i++) {
                fmm.deserialize(ct, res, RenderOptions.DEFAULT);
            }
            fmm.awaitJitIdle(5000);

            assertNotNull(ct.jitRunner());
            assertEquals(JitTier.TIER1_CONSERVATIVE, ct.jitRunner().tier());
        }
    }

    @Test
    void metricsDisabledRecordsZeroCounters() {
        FlectoneMiniMessageProperties noMetrics = FlectoneMiniMessageProperties.builder()
                .metricsEnabled(false)
                .jitProfileStartThreshold(1)
                .jitCompileThreshold(3)
                .build();

        try (FlectoneMiniMessage fmm = FlectoneMiniMessage.builder().properties(noMetrics).build()) {
            fmm.deserialize("plain text");
            CompiledTemplate ct = fmm.compile("<#00FF88>Styled!");
            for (int i = 0; i < 10; i++) {
                fmm.deserialize(ct, TagResolver.empty(), RenderOptions.DEFAULT);
            }
            fmm.awaitJitIdle(5000);
            for (int i = 0; i < 5; i++) {
                fmm.deserialize(ct, TagResolver.empty(), RenderOptions.DEFAULT);
            }

            assertNotNull(ct.jitRunner());
            JitMetricsSnapshot snap = fmm.drainMetricsSnapshot();
            assertEquals(0, snap.renders().total());
            assertEquals(0, snap.cache().astCompiles());
            assertEquals(0, snap.jit().tier2StaticCompiled());
        }
    }

    @Test
    void iocReloadPatternClosesOldInstanceAndBuildsFreshReplacement() {
        FlectoneMiniMessageProperties v1Props = FlectoneMiniMessageProperties.builder()
                .jitProfileStartThreshold(1)
                .jitCompileThreshold(3)
                .build();
        FlectoneMiniMessage v1 = FlectoneMiniMessage.builder().properties(v1Props).build();
        CompiledTemplate ct1 = v1.compile("<#FFAA00>V1!");
        for (int i = 0; i < 5; i++) {
            v1.deserialize(ct1, TagResolver.empty(), RenderOptions.DEFAULT);
        }
        v1.awaitJitIdle(5000);
        assertNotNull(ct1.jitRunner());
        assertTrue(v1.isJitWorkerAlive());
        assertEquals(1, v1.metricsSnapshot().jit().activeClasses());

        // Simulate plugin reload: close old instance, construct fresh instance with new properties
        v1.close();
        assertTrue(v1.isClosed());
        assertFalse(v1.isJitWorkerAlive());
        assertEquals(0, v1.metricsSnapshot().jit().activeClasses());

        FlectoneMiniMessageProperties v2Props = v1Props.toBuilder()
                .jitEnabled(false)
                .metricsEnabled(false)
                .build();
        try (FlectoneMiniMessage v2 = FlectoneMiniMessage.builder().properties(v2Props).build()) {
            CompiledTemplate ct2 = v2.compile("<#FFAA00>V2!");
            for (int i = 0; i < 10; i++) {
                v2.deserialize(ct2, TagResolver.empty(), RenderOptions.DEFAULT);
            }
            assertNull(ct2.jitRunner());
            assertFalse(v2.isJitWorkerAlive());
            assertEquals(0, v2.drainMetricsSnapshot().renders().total());
        }
    }

}
