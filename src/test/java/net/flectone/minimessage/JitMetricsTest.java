package net.flectone.minimessage;

import net.flectone.minimessage.tag.LazyTagResolver;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.Modifying;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JitMetricsTest {

    private static void warmAndAwait(FlectoneMiniMessage fmm, String source, TagResolver resolver, RenderOptions options) {
        CompiledTemplate ct = fmm.compile(source);
        for (int i = 0; i < TemplateJitCompiler.COMPILE_THRESHOLD + 5; i++) {
            fmm.deserialize(ct, resolver, options);
        }
        TemplateJitCompiler.awaitIdle(5000);
        for (int i = 0; i < 5; i++) {
            fmm.deserialize(ct, resolver, options);
        }
    }

    @Test
    void collectsRenderTiersCompilesTrapsDeoptsFallbacksAndSupportsDeltaDrain() {
        FlectoneMiniMessage fmm = FlectoneMiniMessage.builder().tags(TagResolver.empty()).build();
        TagResolver std = TestSupport.ALL_STANDARD_BUNDLE;

        // 1. Plain renders
        for (int i = 0; i < 3; i++) {
            fmm.deserialize("plain hello world", std);
        }

        // 2. Tier 2 static
        warmAndAwait(fmm, "<#A6D8FF>Static banner!", std, RenderOptions.DEFAULT);

        // 3. Tier 2 dynamic -> trap -> deopt to Tier 1 conservative
        String chat = "<fcolor:1>Hi <player>!";
        TagResolver blue = LazyTagResolver.of(new TagResolver[]{
                std,
                TagResolver.resolver("fcolor", (a, c) -> Tag.preProcessParsed("<#A6D8FF>")),
                Placeholder.unparsed("player", "Alex")
        });
        warmAndAwait(fmm, chat, blue, RenderOptions.DEFAULT);

        TagResolver red = LazyTagResolver.of(new TagResolver[]{
                std,
                TagResolver.resolver("fcolor", (a, c) -> Tag.preProcessParsed("<#FF5555>")),
                Placeholder.unparsed("player", "Steve")
        });
        CompiledTemplate chatCt = fmm.compile(chat);
        for (int i = 0; i < 4; i++) {
            fmm.deserialize(chatCt, red, RenderOptions.DEFAULT);
        }
        TemplateJitCompiler.awaitIdle(5000);
        for (int i = 0; i < 6; i++) {
            fmm.deserialize(chatCt, red, RenderOptions.DEFAULT);
        }

        // 4. Legacy + RenderOptions hooks
        RenderOptions hookedOpts = RenderOptions.builder()
                .legacyColors(true)
                .ignoreStraySelfClosingTags(true)
                .removeMissingTags(name -> name.equals("absent"))
                .runCommandClickHandler(cmd -> ClickEvent.runCommand("/wrapped " + cmd))
                .build();
        fmm.deserialize("&aHello <absent>", std, hookedOpts);

        // 5. Reject reason: CUSTOM_MATCHING_CLOSE (<wrap>...</wrap>)
        TagResolver wrapRes = LazyTagResolver.of(new TagResolver[]{
                std,
                TagResolver.resolver("wrap", (a, c) -> Tag.styling(NamedTextColor.GOLD))
        });
        warmAndAwait(fmm, "<wrap>Hello</wrap>", wrapRes, RenderOptions.DEFAULT);

        // 6. FallbackDirect promotion + fallback cause: PREPROCESS_AFTER_UNCLOSED_ANGLE
        TagResolver unclosedRes = LazyTagResolver.of(new TagResolver[]{
                std,
                TagResolver.resolver("msg", (a, c) -> Tag.preProcessParsed("https://example.com/a.png"))
        });
        CompiledTemplate unclosedCt = fmm.compile("<img:\"<msg>>hi");
        for (int i = 0; i < 10; i++) {
            fmm.deserialize(unclosedCt, unclosedRes, RenderOptions.DEFAULT);
        }

        // Peek snapshot before drain must match the drained delta
        JitMetricsSnapshot peek = fmm.metricsSnapshot();
        JitMetricsSnapshot delta1 = fmm.drainMetricsSnapshot();
        assertEquals(peek.renders().plain(), delta1.renders().plain());
        assertEquals(JitMetricsSnapshot.CURRENT_SCHEMA_VERSION, delta1.schemaVersion());
        assertTrue(delta1.emptyDefaultTagsEngine());
        assertEquals(3, delta1.renders().plain());
        assertTrue(delta1.renders().tier2Static() >= 5);
        assertTrue(delta1.renders().tier2Dynamic() >= 5);
        assertTrue(delta1.renders().tier1Conservative() >= 6);
        assertTrue(delta1.renders().fallbackDirect() >= 3);
        assertTrue(delta1.renders().interpreter() > 0);
        assertTrue(delta1.renders().adventureFallback() > 0);
        assertEquals(1, delta1.renders().legacy());

        assertTrue(delta1.jit().activeClasses() >= 2);
        assertTrue(delta1.jit().peakClasses() >= delta1.jit().activeClasses());
        assertTrue(delta1.jit().tier2StaticCompiled() >= 1);
        assertTrue(delta1.jit().tier2DynamicCompiled() >= 1);
        assertTrue(delta1.jit().tier1ConservativeCompiled() >= 1);
        assertEquals(1, delta1.jit().fallbackDirectPromoted());
        assertTrue(delta1.jit().rejects().getOrDefault("CUSTOM_MATCHING_CLOSE", 0L) >= 1);

        assertTrue(delta1.deopt().traps().getOrDefault("PREPROCESS_VALUE_CHANGED", 0L) >= 2);
        assertTrue(delta1.deopt().poisons().getOrDefault("PREPROCESS_VALUE_CHANGED", 0L) >= 1);
        assertTrue(delta1.deopt().tier2ToTier1() >= 1);
        assertTrue(delta1.deopt().toPermanent() >= 1);

        assertTrue(delta1.fallbacks().getOrDefault("PREPROCESS_AFTER_UNCLOSED_ANGLE", 0L) >= 2);
        assertTrue(delta1.siteKinds().getOrDefault("INSERTING_LEAF", 0L) >= 1);
        assertEquals(1, delta1.features().removeMissingTagsRenders());
        assertEquals(1, delta1.features().ignoreStraySelfClosingTagsRenders());
        assertEquals(1, delta1.features().runCommandClickHandlerRenders());
        assertFalse(delta1.topDeoptShapes().isEmpty());
        assertFalse(delta1.topFallbackShapes().isEmpty());

        // Second interval: only 2 plain renders -> delta2 must be cleanly reset!
        fmm.deserialize("plain 1", std);
        fmm.deserialize("plain 2", std);

        JitMetricsSnapshot delta2 = fmm.drainMetricsSnapshot();
        assertEquals(2, delta2.renders().plain());
        assertEquals(0, delta2.renders().tier2Static());
        assertEquals(0, delta2.renders().tier1Conservative());
        assertEquals(0, delta2.jit().tier2StaticCompiled());
        assertTrue(delta2.deopt().traps().isEmpty());
        assertTrue(delta2.fallbacks().isEmpty());

        // Subsequent peek after drain must be empty
        JitMetricsSnapshot afterDrain = fmm.metricsSnapshot();
        assertEquals(0, afterDrain.renders().total());
        assertTrue(afterDrain.topDeoptShapes().isEmpty());
        assertTrue(afterDrain.topFallbackShapes().isEmpty());
    }

    @Test
    void strictlyZeroPiiAndBoundedTopKShapes() {
        Modifying secretMod = (cur, depth) -> cur instanceof TextComponent tc
                ? tc.content(tc.content().toUpperCase(Locale.ROOT))
                : cur;
        FlectoneMiniMessage fmm = FlectoneMiniMessage.builder().tags(TagResolver.empty()).build();

        String secretLiteral = "TOP_SECRET_PASSWORD_987654";
        String secretTagName = "super_private_clan_plugin_tag";
        String secretUrl = "https://internal.corp.local/secret-token";
        String secretArg = "secret_player_uuid_abcdef";

        TagResolver resolver = LazyTagResolver.of(new TagResolver[]{
                TestSupport.ALL_STANDARD_BUNDLE,
                TagResolver.resolver(secretTagName, (a, c) -> secretMod),
                TagResolver.resolver("secret_wrap", (a, c) -> Tag.styling(NamedTextColor.AQUA)),
                TagResolver.resolver("secret_pp", (a, c) -> Tag.preProcessParsed("bad:colon>val"))
        });

        // Trigger Modifying fallback, unquoted unsafe PreProcess fallback, and custom close reject
        fmm.deserialize("<" + secretTagName + ":" + secretArg + ">" + secretLiteral + " " + secretUrl + "</" + secretTagName + ">", resolver);
        fmm.deserialize("<lang:<secret_pp>> " + secretLiteral, resolver);
        warmAndAwait(fmm, "<secret_wrap:" + secretArg + ">" + secretLiteral + "</secret_wrap>", resolver, RenderOptions.DEFAULT);

        // Trigger >20 distinct fallback shapes to verify bounded Top-K cap (max 16 + "(other)")
        for (int i = 0; i < 24; i++) {
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < i; k++) {
                sb.append(k % 2 == 0 ? "<b>" : "<i>");
            }
            sb.append("<").append(secretTagName).append(">x</").append(secretTagName).append(">");
            fmm.deserialize(sb.toString(), resolver);
        }

        JitMetricsSnapshot snap = fmm.drainMetricsSnapshot();
        String serialized = snap.toString();

        assertFalse(serialized.contains(secretLiteral), "Snapshot leaked literal text: " + serialized);
        assertFalse(serialized.contains(secretTagName), "Snapshot leaked custom tag name: " + serialized);
        assertFalse(serialized.contains(secretUrl), "Snapshot leaked URL: " + serialized);
        assertFalse(serialized.contains(secretArg), "Snapshot leaked argument: " + serialized);
        assertFalse(serialized.contains("secret_wrap"), "Snapshot leaked wrapper tag name: " + serialized);
        assertFalse(serialized.contains("secret_pp"), "Snapshot leaked PreProcess tag name: " + serialized);
        assertFalse(serialized.contains("bad:colon"), "Snapshot leaked PreProcess value: " + serialized);

        assertTrue(snap.fallbacks().getOrDefault("CUSTOM_MODIFYING_TAG", 0L) >= 25);
        assertTrue(snap.fallbacks().getOrDefault("UNQUOTED_NESTED_UNSAFE_VALUE", 0L) >= 1);
        assertTrue(snap.topFallbackShapes().size() <= 17, "Expected bounded Top-K <= 16 + (other), got: " + snap.topFallbackShapes().size());
        assertTrue(snap.topFallbackShapes().containsKey("(other)"), "Expected overflow bucket (other) for >16 distinct shapes");
    }

}
