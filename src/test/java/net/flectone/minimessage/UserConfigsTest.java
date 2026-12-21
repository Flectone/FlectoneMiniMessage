package net.flectone.minimessage;

import net.flectone.minimessage.benchmark.UserConfigsBenchmark;
import net.flectone.minimessage.internal.jit.JitTier;
import net.flectone.minimessage.internal.jit.TemplateProfile;
import net.flectone.minimessage.tag.LazyTagResolver;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UserConfigsTest {

    @Test
    void all10RealUserConfigTemplatesMatchAdventureAndReportJitTiers() throws Exception {
        UserConfigsBenchmark bench = new UserConfigsBenchmark();
        bench.setup();

        Field fmmField = UserConfigsBenchmark.class.getDeclaredField("fmmPulse");
        fmmField.setAccessible(true);
        FlectoneMiniMessage fmmPulse = (FlectoneMiniMessage) fmmField.get(bench);

        Map<String, Runnable> checks = new LinkedHashMap<>();
        checks.put("doubleAngleChat", () -> assertParity("doubleAngleChat", bench::adventure_doubleAngleChat, bench::flectone_doubleAngleChat));
        checks.put("unclosedEofPapi", () -> assertParity("unclosedEofPapi", bench::adventure_unclosedEofPapi, bench::flectone_unclosedEofPapi));
        checks.put("negatedShadowTab", () -> assertParity("negatedShadowTab", bench::adventure_negatedShadowTab, bench::flectone_negatedShadowTab));
        checks.put("brokenClickAction", () -> assertParity("brokenClickAction", bench::adventure_brokenClickAction, bench::flectone_brokenClickAction));
        checks.put("nestedSpriteCopy", () -> assertParity("nestedSpriteCopy", bench::adventure_nestedSpriteCopy, bench::flectone_nestedSpriteCopy));
        checks.put("nestedLangEntity", () -> assertParity("nestedLangEntity", bench::adventure_nestedLangEntity, bench::flectone_nestedLangEntity));
        checks.put("seedUnclosedHover", () -> assertParity("seedUnclosedHover", bench::adventure_seedUnclosedHover, bench::flectone_seedUnclosedHover));
        checks.put("customUrlUnclosedQuote", () -> assertParity("customUrlUnclosedQuote", bench::adventure_customUrlUnclosedQuote, bench::flectone_customUrlUnclosedQuote));
        checks.put("spawnpoint14Fcolor", () -> assertParity("spawnpoint14Fcolor", bench::adventure_spawnpoint14Fcolor, bench::flectone_spawnpoint14Fcolor));
        checks.put("chatsetting17Themes", () -> assertParity("chatsetting17Themes", bench::adventure_chatsetting17Themes, bench::flectone_chatsetting17Themes));

        for (Map.Entry<String, Runnable> entry : checks.entrySet()) {
            int warm = entry.getKey().equals("chatsetting17Themes") ? 17 * 75 : 100;
            for (int i = 0; i < warm; i++) {
                entry.getValue().run();
            }
            fmmPulse.awaitJitIdle(5000);
            for (int i = 0; i < 20; i++) {
                entry.getValue().run();
            }
        }
        fmmPulse.awaitJitIdle(5000);

        String[][] templates = {
                {"User 01: doubleAngleChat", getStaticString("USER_DOUBLE_ANGLE_CHAT")},
                {"User 02: unclosedEofPapi", fmmPulse.convertLegacy(getStaticString("USER_UNCLOSED_EOF_PAPI"))},
                {"User 03: negatedShadowTab", getStaticString("USER_NEGATED_SHADOW_TAB")},
                {"User 04: brokenClickAction", getStaticString("USER_BROKEN_CLICK_ACTION")},
                {"User 05: nestedSpriteCopy", getStaticString("USER_NESTED_SPRITE_COPY")},
                {"User 06: nestedLangEntity", getStaticString("USER_NESTED_LANG_ENTITY")},
                {"User 07: seedUnclosedHover", getStaticString("USER_SEED_UNCLOSED_HOVER")},
                {"User 08: customUrlUnclosedQuote", getStaticString("USER_CUSTOM_URL_UNCLOSED_QUOTE")},
                {"User 09: spawnpoint14Fcolor", getStaticString("USER_SPAWNPOINT_14_FCOLOR")},
                {"User 10: chatsetting17Themes[0]", getStaticStrings("USER_CHATSETTING_17_THEMES")[0]}
        };

        System.out.println("\n=== Real User Configs JIT Steady-State Tier Diagnostics ===");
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

        // Verify User 05, 06, 07 compile to JIT (no Adventure fallback!) and User 08 promotes to FALLBACK_DIRECT
        CompiledTemplate ct5 = fmmPulse.compile(getStaticString("USER_NESTED_SPRITE_COPY"));
        CompiledTemplate ct6 = fmmPulse.compile(getStaticString("USER_NESTED_LANG_ENTITY"));
        CompiledTemplate ct7 = fmmPulse.compile(getStaticString("USER_SEED_UNCLOSED_HOVER"));
        CompiledTemplate ct8 = fmmPulse.compile(getStaticString("USER_CUSTOM_URL_UNCLOSED_QUOTE"));
        assertNotNull(ct5.jitRunner(), "User 05 should be JIT compiled");
        assertTrue(ct5.jitRunner().tier() == JitTier.TIER2_SPECULATIVE || ct5.jitRunner().tier() == JitTier.TIER1_CONSERVATIVE);
        assertNotNull(ct6.jitRunner(), "User 06 should be JIT compiled");
        assertTrue(ct6.jitRunner().tier() == JitTier.TIER2_SPECULATIVE || ct6.jitRunner().tier() == JitTier.TIER1_CONSERVATIVE);
        assertNotNull(ct7.jitRunner(), "User 07 should be JIT compiled");
        assertTrue(ct7.jitRunner().tier() == JitTier.TIER2_SPECULATIVE || ct7.jitRunner().tier() == JitTier.TIER1_CONSERVATIVE);
        assertNotNull(ct8.jitRunner(), "User 08 should promote to FALLBACK_DIRECT");
        assertEquals(JitTier.FALLBACK_DIRECT, ct8.jitRunner().tier());
    }

    @Test
    void unquotedNestedPreProcessEdgeCasesAndFallbackDirectTrapping() {
        FlectoneMiniMessage fmm = FlectoneMiniMessage.builder().tags(TagResolver.empty()).build();
        MiniMessage adv = MiniMessage.builder().tags(TagResolver.empty()).build();

        TagResolver base = TestSupport.ALL_STANDARD_BUNDLE;

        // 1. Inner tag is NOT PreProcess (e.g. standard <red> or Inserting <user>) -> must match Adventure!
        TagResolver nonPreProcess = LazyTagResolver.of(new TagResolver[]{
                base,
                Placeholder.unparsed("user", "Alex"),
                TagResolver.resolver("custom", (a, c) -> Tag.selfClosingInserting(Component.text("[" + (a.hasNext() ? a.pop().value() : "") + "]")))
        });
        String[] edgeInputs = {
                "<color:<red>>hello</color>",
                "<color:<user>>hello</color>",
                "<lang:<user>>",
                "<click:copy_to_clipboard:<user>>click</click>",
                "<unknown:<user>>",
                "<fake:abc <red>hello</red>",
                "<fake:abc <red>hello</red>>",
                "<custom:<user>>"
        };
        for (String input : edgeInputs) {
            assertParity(input, () -> adv.deserialize(input, nonPreProcess), () -> fmm.deserialize(input, nonPreProcess, RenderOptions.DEFAULT));
        }

        // 2. PreProcess value containing syntax-breaking chars (>, :, ', ", \, trailing /) -> must match Adventure!
        String[] weirdVals = {"a>b", "a:b", "a'b", "a\"b", "a\\b", "foo/", "<nested_pp>"};
        for (String val : weirdVals) {
            TagResolver weirdRes = LazyTagResolver.of(new TagResolver[]{
                    base,
                    TagResolver.resolver("val", (a, c) -> Tag.preProcessParsed(val)),
                    TagResolver.resolver("nested_pp", (a, c) -> Tag.preProcessParsed("entity.minecraft.pig")),
                    TagResolver.resolver("custom", (a, c) -> Tag.selfClosingInserting(Component.text("ARG:" + (a.hasNext() ? a.pop().value() : ""))))
            });
            for (String tmpl : new String[]{"<lang:<val>>", "<click:copy_to_clipboard:<val>>copy</click>", "<custom:<val>>"}) {
                assertParity(tmpl + " [" + val + "]",
                        () -> adv.deserialize(tmpl, weirdRes),
                        () -> fmm.deserialize(tmpl, weirdRes, RenderOptions.DEFAULT));
            }
        }

        // 3. Hot JIT template with <lang:<name>> traps cleanly when <name> stops being PreProcess!
        TagResolver ppName = LazyTagResolver.of(new TagResolver[]{
                base,
                TagResolver.resolver("name", (a, c) -> Tag.preProcessParsed("entity.minecraft.zombie"))
        });
        String langTmpl = "<hover:show_text:'<lang:<name>>'><lang:<name>></hover>";
        CompiledTemplate ctLang = fmm.compile(langTmpl);
        for (int i = 0; i < FlectoneMiniMessageProperties.DEFAULTS.jitCompileThreshold() + 5; i++) {
            assertParity("lang hot", () -> adv.deserialize(langTmpl, ppName), () -> fmm.deserialize(ctLang, ppName, RenderOptions.DEFAULT));
        }
        fmm.awaitJitIdle(5000);
        assertNotNull(ctLang.jitRunner(), "<lang:<name>> should be JIT compiled");

        TagResolver insName = LazyTagResolver.of(new TagResolver[]{
                base,
                Placeholder.unparsed("name", "NotPreProcess")
        });
        assertParity("lang trap to inserting", () -> adv.deserialize(langTmpl, insName), () -> fmm.deserialize(ctLang, insName, RenderOptions.DEFAULT));

        // 4. FALLBACK_DIRECT with extraResolver traps cleanly when <message> changes from PreProcess to Inserting
        String unclosedQuote = "<image:\"<message>><u>Skin</u></image>";
        TagResolver ppMsg = LazyTagResolver.of(new TagResolver[]{
                base,
                TagResolver.resolver("image", (a, c) -> Tag.styling(net.kyori.adventure.text.format.NamedTextColor.AQUA)),
                TagResolver.resolver("message", (a, c) -> Tag.preProcessParsed("https://img.example/a.png"))
        });
        CompiledTemplate ctUnclosed = fmm.compile(unclosedQuote);
        for (int i = 0; i < 10; i++) {
            assertParity("unclosed pp", () -> adv.deserialize(unclosedQuote, ppMsg), () -> fmm.deserialize(ctUnclosed, ppMsg, RenderOptions.DEFAULT));
        }
        assertNotNull(ctUnclosed.jitRunner());
        assertEquals(JitTier.FALLBACK_DIRECT, ctUnclosed.jitRunner().tier());

        TagResolver insMsg = LazyTagResolver.of(new TagResolver[]{
                base,
                TagResolver.resolver("image", (a, c) -> Tag.styling(net.kyori.adventure.text.format.NamedTextColor.AQUA)),
                Placeholder.unparsed("message", "PLAIN_INSERT")
        });
        assertParity("unclosed trap to inserting", () -> adv.deserialize(unclosedQuote, insMsg), () -> fmm.deserialize(ctUnclosed, insMsg, RenderOptions.DEFAULT));
        assertParity("unclosed trap to empty", () -> adv.deserialize(unclosedQuote, base), () -> fmm.deserialize(ctUnclosed, base, RenderOptions.DEFAULT));
    }

    private static String getStaticString(String fieldName) throws Exception {
        Field f = UserConfigsBenchmark.class.getDeclaredField(fieldName);
        f.setAccessible(true);
        return (String) f.get(null);
    }

    private static String[] getStaticStrings(String fieldName) throws Exception {
        Field f = UserConfigsBenchmark.class.getDeclaredField(fieldName);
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
