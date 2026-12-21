package net.flectone.minimessage;

import net.flectone.minimessage.benchmark.FlectonePulseChaosBenchmark;
import net.flectone.minimessage.internal.jit.TemplateProfile;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class FlectonePulseChaosTest {

    @Test
    void all14ChaosWorkloadsRenderCorrectlyAndReportTiers() throws Exception {
        FlectonePulseChaosBenchmark bench = new FlectonePulseChaosBenchmark();
        bench.setup();

        Field fmmField = FlectonePulseChaosBenchmark.class.getDeclaredField("fmmPulse");
        fmmField.setAccessible(true);
        FlectoneMiniMessage fmmPulse = (FlectoneMiniMessage) fmmField.get(bench);

        Map<String, Runnable> checks = new LinkedHashMap<>();
        checks.put("emptyDefaultChat", () -> assertParity("emptyDefaultChat", bench::adventure_emptyDefaultChat, bench::flectone_emptyDefaultChat));
        checks.put("javaBedrockGradient", () -> assertParity("javaBedrockGradient", bench::adventure_javaBedrockGradient, bench::flectone_javaBedrockGradient));
        checks.put("fiveRankBundles", () -> assertPlainParity("fiveRankBundles", bench::adventure_fiveRankBundles, bench::flectone_fiveRankBundles));
        checks.put("greeting8x8", () -> assertParity("greeting8x8", bench::adventure_greeting8x8, bench::flectone_greeting8x8));
        checks.put("whois6xHover", () -> assertPlainParity("whois6xHover", bench::adventure_whois6xHover, bench::flectone_whois6xHover));
        checks.put("pollUnclosedStack", () -> assertPlainParity("pollUnclosedStack", bench::adventure_pollUnclosedStack, bench::flectone_pollUnclosedStack));
        checks.put("minesweeper9x9Cold", () -> assertPlainParity("minesweeper9x9Cold", bench::adventure_minesweeper9x9Cold, bench::flectone_minesweeper9x9Cold));
        checks.put("fcolorStructureFlip", () -> assertParity("fcolorStructureFlip", bench::adventure_fcolorStructureFlip, bench::flectone_fcolorStructureFlip));
        checks.put("geolocatePreserveOpen", () -> assertPlainParity("geolocatePreserveOpen", bench::adventure_geolocatePreserveOpen, bench::flectone_geolocatePreserveOpen));
        checks.put("interactiveChatSoup", () -> assertParity("interactiveChatSoup", bench::adventure_interactiveChatSoup, bench::flectone_interactiveChatSoup));
        checks.put("randomUuidTrash", () -> assertPlainParity("randomUuidTrash", bench::adventure_randomUuidTrash, bench::flectone_randomUuidTrash));
        checks.put("kitchenSink19", () -> assertParity("kitchenSink19", bench::adventure_kitchenSink19, bench::flectone_kitchenSink19));
        checks.put("adminIdiotChaos", () -> assertNonEmpty("adminIdiotChaos", bench::flectone_adminIdiotChaos));
        checks.put("uniformConvertTree", () -> assertNonEmpty("uniformConvertTree", bench::flectone_uniformConvertTree));

        for (Map.Entry<String, Runnable> entry : checks.entrySet()) {
            for (int i = 0; i < 120; i++) {
                entry.getValue().run();
            }
            fmmPulse.awaitJitIdle(5000);
            for (int i = 0; i < 20; i++) {
                entry.getValue().run();
            }
        }
        fmmPulse.awaitJitIdle(5000);

        String[][] templates = {
                {"Chaos 01: emptyDefaultChat", getStaticString("EMPTY_DEFAULT_CHAT")},
                {"Chaos 02: javaBedrockGradient", getStaticString("JAVA_BEDROCK_EVENT")},
                {"Chaos 03: fiveRankBundles", getStaticString("FIVE_RANK_MACRO")},
                {"Chaos 04: greeting8x8", getStaticString("GREETING_8X8")},
                {"Chaos 05: whois6xHover", getStaticString("WHOIS_ACTION_ROW")},
                {"Chaos 06: pollUnclosedStack", getStaticString("POLL_UNCLOSED_8")},
                {"Chaos 08: fcolorStructureFlip", getStaticString("CHATCOLOR_PREVIEW")},
                {"Chaos 09: geolocatePreserveOpen", getStaticString("GEOLOCATE_19_GRADIENTS")},
                {"Chaos 12: kitchenSink19", getStaticString("KITCHEN_SINK_19")}
        };

        System.out.println("\n=== Chaos Suite JIT Steady-State Tier Diagnostics ===");
        for (String[] pair : templates) {
            CompiledTemplate ct = fmmPulse.compile(pair[1]);
            TemplateProfile p = ct.profile();
            String tier = ct.jitRunner() != null ? ct.jitRunner().tier().name() : (p != null ? p.tier().name() : "COLD");
            int ops = p != null ? p.totalOpCount() : ct.ast().ops().size();
            int traps = p != null ? p.trapCount() : 0;
            int recompiles = p != null ? p.recompileCount() : 0;
            int poison = p != null ? p.poisonMask() : 0;
            String reason = p != null && p.lastCompileError() != null ? p.lastCompileError().toString()
                    : (p != null && p.lastRejectReason() != null ? p.lastRejectReason() : "");
            System.out.printf("  %-36s | ops=%3d | tier=%-18s | traps=%3d | recompiles=%d | poison=0x%02X | %s%n",
                    pair[0], ops, tier, traps, recompiles, poison, reason);
        }
    }

    private static String getStaticString(String fieldName) throws Exception {
        Field f = FlectonePulseChaosBenchmark.class.getDeclaredField(fieldName);
        f.setAccessible(true);
        return (String) f.get(null);
    }

    private static void assertParity(String name, Supplier<Component> adv, Supplier<Component> fmm) {
        Component expected = adv.get();
        Component actual = fmm.get();
        assertEquals(TestSupport.flatten(expected), TestSupport.flatten(actual),
                () -> "Parity mismatch in " + name
                        + "\n  actual  : " + TestSupport.GSON.serialize(actual)
                        + "\n  expected: " + TestSupport.GSON.serialize(expected));
    }

    private static void assertPlainParity(String name, Supplier<Component> adv, Supplier<Component> fmm) {
        Component expected = adv.get();
        Component actual = fmm.get();
        assertEquals(TestSupport.PLAIN.serialize(expected), TestSupport.PLAIN.serialize(actual),
                () -> "Plain text mismatch in " + name
                        + "\n  actual  : " + TestSupport.GSON.serialize(actual)
                        + "\n  expected: " + TestSupport.GSON.serialize(expected));
    }

    private static void assertNonEmpty(String name, Supplier<Component> fmm) {
        Component actual = fmm.get();
        assertNotNull(actual, name + " returned null");
        assertFalse(TestSupport.PLAIN.serialize(actual).isEmpty(), name + " rendered empty text");
    }

}
