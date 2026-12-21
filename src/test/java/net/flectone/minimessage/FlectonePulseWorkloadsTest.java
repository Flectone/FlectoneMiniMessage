package net.flectone.minimessage;

import net.flectone.minimessage.benchmark.FlectonePulseWorkloadBenchmark;
import net.flectone.minimessage.internal.jit.TemplateProfile;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class FlectonePulseWorkloadsTest {

    @Test
    void allFlectonePulseAndTrapBenchmarkScenariosMatchAdventureAndReportTiers() throws Exception {
        FlectonePulseWorkloadBenchmark bench = new FlectonePulseWorkloadBenchmark();
        bench.setup();

        Field fmmField = FlectonePulseWorkloadBenchmark.class.getDeclaredField("fmm");
        fmmField.setAccessible(true);
        FlectoneMiniMessage fmm = (FlectoneMiniMessage) fmmField.get(bench);

        // Verify parity across warm-up + post-JIT steady-state + traps
        Map<String, Runnable> parityChecks = new LinkedHashMap<>();
        parityChecks.put("pulseGlobalChat", () -> assertParity("pulseGlobalChat", bench::adventure_pulseGlobalChat, bench::flectone_pulseGlobalChat));
        parityChecks.put("pulseDisplayName", () -> assertParity("pulseDisplayName", bench::adventure_pulseDisplayName, bench::flectone_pulseDisplayName));
        parityChecks.put("pulsePlayerlistTab", () -> assertParity("pulsePlayerlistTab", bench::adventure_pulsePlayerlistTab, bench::flectone_pulsePlayerlistTab));
        parityChecks.put("pulseBanlistCustomClick", () -> assertNotNull(bench.flectone_pulseBanlistCustomClick()));
        parityChecks.put("pulseAnimationFrames", () -> assertParity("pulseAnimationFrames", bench::adventure_pulseAnimationFrames, bench::flectone_pulseAnimationFrames));
        parityChecks.put("pulseStats", () -> assertParity("pulseStats", bench::adventure_pulseStats, bench::flectone_pulseStats));
        parityChecks.put("pulseTabFooter", () -> assertParity("pulseTabFooter", bench::adventure_pulseTabFooter, bench::flectone_pulseTabFooter));
        parityChecks.put("trapFcolorMultiTheme", () -> assertParity("trapFcolorMultiTheme", bench::adventure_trapFcolorMultiTheme, bench::flectone_trapFcolorMultiTheme));
        parityChecks.put("trapPolymorphicPrefix", () -> assertParity("trapPolymorphicPrefix", bench::adventure_trapPolymorphicPrefix, bench::flectone_trapPolymorphicPrefix));
        parityChecks.put("trapMixedClientOptions", () -> assertNotNull(bench.flectone_trapMixedClientOptions()));
        parityChecks.put("trapOccasionalShadow", () -> assertParity("trapOccasionalShadow", bench::adventure_trapOccasionalShadow, bench::flectone_trapOccasionalShadow));
        parityChecks.put("trapClickPreProcessToggle", () -> assertParity("trapClickPreProcessToggle", bench::adventure_trapClickPreProcessToggle, bench::flectone_trapClickPreProcessToggle));
        parityChecks.put("trapMegamorphicTagFlip", () -> assertParity("trapMegamorphicTagFlip", bench::adventure_trapMegamorphicTagFlip, bench::flectone_trapMegamorphicTagFlip));
        parityChecks.put("trapModeratorDelete", () -> assertParity("trapModeratorDelete", bench::adventure_trapModeratorDelete, bench::flectone_trapModeratorDelete));

        for (Map.Entry<String, Runnable> entry : parityChecks.entrySet()) {
            for (int i = 0; i < 250; i++) {
                entry.getValue().run();
            }
            fmm.awaitJitIdle(5000);
            for (int i = 0; i < 50; i++) {
                entry.getValue().run();
            }
        }
        fmm.awaitJitIdle(5000);

        // Diagnostic dump of steady-state tiers & traps across templates
        String[][] templates = {
                {"pulseGlobalChat / trapModeratorDelete", getStaticString("PULSE_GLOBAL_CHAT")},
                {"pulseDisplayName", getStaticString("PULSE_DISPLAY_NAME")},
                {"pulsePlayerlistTab / trapPolymorphicPrefix", getStaticString("PULSE_PLAYERLIST_TAB")},
                {"pulseBanlistCustomClick", getStaticString("PULSE_BANLIST_LINE")},
                {"pulseAnimationFrame[0]", getStaticStrings("PULSE_ANIMATION_FRAMES")[0]},
                {"pulseStats", getStaticString("PULSE_STATS")},
                {"pulseTabFooter", getStaticString("PULSE_TAB_FOOTER")},
                {"trapFcolorMultiTheme", getStaticString("TRAP_COMPLEX_CHAT")},
                {"trapMixedClientOptions", getStaticString("PULSE_DELETE_BUTTON")},
                {"trapOccasionalShadow", getStaticString("TRAP_STYLED_CHAT")},
                {"trapClickPreProcessToggle", getStaticString("TRAP_CLICK_TOGGLE")},
                {"trapMegamorphicTagFlip", getStaticString("TRAP_TAG_FLIP")}
        };
        System.out.println("\n=== JIT Steady-State Tier Diagnostics ===");
        for (String[] pair : templates) {
            CompiledTemplate ct = fmm.compile(pair[1]);
            TemplateProfile p = ct.profile();
            String tier = ct.jitRunner() != null ? ct.jitRunner().tier().name() : (p != null ? p.tier().name() : "COLD");
            int traps = p != null ? p.trapCount() : 0;
            int recompiles = p != null ? p.recompileCount() : 0;
            int poison = p != null ? p.poisonMask() : 0;
            System.out.printf("  %-44s | tier=%-18s | traps=%3d | recompiles=%d | poison=0x%02X%n",
                    pair[0], tier, traps, recompiles, poison);
        }
    }

    private static String getStaticString(String fieldName) throws Exception {
        Field f = FlectonePulseWorkloadBenchmark.class.getDeclaredField(fieldName);
        f.setAccessible(true);
        return (String) f.get(null);
    }

    private static String[] getStaticStrings(String fieldName) throws Exception {
        Field f = FlectonePulseWorkloadBenchmark.class.getDeclaredField(fieldName);
        f.setAccessible(true);
        return (String[]) f.get(null);
    }

    private static void assertParity(String name, Supplier<Component> adv, Supplier<Component> fmm) {
        Component expected = adv.get();
        Component actual = fmm.get();
        assertEquals(TestSupport.flatten(expected), TestSupport.flatten(actual),
                () -> "Parity mismatch in " + name
                        + "\n  actual  : " + TestSupport.GSON.serialize(actual)
                        + "\n  expected: " + TestSupport.GSON.serialize(expected));
    }

}
