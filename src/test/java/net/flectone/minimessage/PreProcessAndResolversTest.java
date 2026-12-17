package net.flectone.minimessage;

import net.flectone.minimessage.tag.CachingTagResolver;
import net.flectone.minimessage.tag.LazyTagResolver;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.Modifying;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static net.flectone.minimessage.TestSupport.ALL_STANDARD_BUNDLE;
import static net.flectone.minimessage.TestSupport.ENGINE;
import static net.flectone.minimessage.TestSupport.PLAIN;
import static net.flectone.minimessage.TestSupport.assertMatchesAdventure;
import static net.flectone.minimessage.TestSupport.flatten;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreProcessAndResolversTest {

    @Test
    void preProcessResetScopedToPreProcessValue() {
        TagResolver resolver = LazyTagResolver.of(new TagResolver[]{
                ALL_STANDARD_BUNDLE,
                TagResolver.resolver("fcolor", (args, ctx) -> Tag.preProcessParsed("<reset><#A6D8FF>")),
                Placeholder.unparsed("player", "Flectone")
        });

        String input = "<hover:show_text:'keep me'><click:suggest_command:'/msg <player> '><fcolor:1>Hello <player></click></hover>";
        Component result = ENGINE.deserialize(input, resolver, RenderOptions.DEFAULT);

        List<TestSupport.FlatSpan> spans = flatten(result);
        assertEquals(1, spans.size());
        assertEquals("Hello Flectone", spans.getFirst().content());
        assertEquals(TextColor.fromHexString("#A6D8FF"), spans.getFirst().style().color());
        assertNotNull(spans.getFirst().style().hoverEvent());
        assertNotNull(spans.getFirst().style().clickEvent());
    }

    @Test
    void preProcessInsideTagArgumentsAndChains() {
        TagResolver resolver = LazyTagResolver.of(new TagResolver[]{
                ALL_STANDARD_BUNDLE,
                TagResolver.resolver("a", Tag.preProcessParsed("<b>")),
                TagResolver.resolver("b_tag", Tag.preProcessParsed("<c_tag>")),
                TagResolver.resolver("c_tag", Tag.preProcessParsed("final_val")),
                TagResolver.resolver("uuid", Tag.preProcessParsed("1234-5678")),
                TagResolver.resolver("my_color", Tag.preProcessParsed("#ff5500"))
        });

        // PreProcess chain inside click argument
        Component clickComp = ENGINE.deserialize("<click:run_command:'/del <uuid> <b_tag>'>X</click>", resolver, RenderOptions.DEFAULT);
        ClickEvent<?> clickEvent = flatten(clickComp).getFirst().style().clickEvent();
        assertNotNull(clickEvent);
        assertEquals(ClickEvent.Action.RUN_COMMAND, clickEvent.action());
        assertEquals("/del 1234-5678 final_val", ((ClickEvent.Payload.Text) clickEvent.payload()).value());

        // Dynamic color argument from PreProcess (both unquoted and quoted)
        Component unquotedColor = ENGINE.deserialize("<color:<my_color>>colored</color>", resolver, RenderOptions.DEFAULT);
        assertEquals(TextColor.fromHexString("#ff5500"), flatten(unquotedColor).getFirst().style().color());

        Component quotedColor = ENGINE.deserialize("<color:'<my_color>'>colored</color>", resolver, RenderOptions.DEFAULT);
        assertEquals(TextColor.fromHexString("#ff5500"), flatten(quotedColor).getFirst().style().color());
    }

    @Test
    void preProcessInfiniteRecursionGuarded() {
        TagResolver selfLoop = LazyTagResolver.of(new TagResolver[]{
                ALL_STANDARD_BUNDLE,
                TagResolver.resolver("loop", Tag.preProcessParsed("<loop>"))
        });
        Component res1 = ENGINE.deserialize("before <loop> after", selfLoop, RenderOptions.DEFAULT);
        assertNotNull(res1);
        assertTrue(PLAIN.serialize(res1).startsWith("before "));
        assertTrue(PLAIN.serialize(res1).endsWith(" after"));

        TagResolver mutualLoop = LazyTagResolver.of(new TagResolver[]{
                ALL_STANDARD_BUNDLE,
                TagResolver.resolver("ping_loop", Tag.preProcessParsed("<pong_loop>")),
                TagResolver.resolver("pong_loop", Tag.preProcessParsed("<ping_loop>"))
        });
        Component res2 = ENGINE.deserialize("<ping_loop>", mutualLoop, RenderOptions.DEFAULT);
        assertNotNull(res2);

        // Also infinite loop inside a tag argument
        Component res3 = ENGINE.deserialize("<click:run_command:'<loop>'>click</click>", selfLoop, RenderOptions.DEFAULT);
        assertNotNull(res3);
    }

    @Test
    void partialPermissionsAndStandardTagBundle() {
        TagResolver onlyBold = StandardTagIndex.bundle(StandardTags.decorations());
        TagResolver noGradient = StandardTagIndex.bundle(StandardTags.color(), StandardTags.decorations(), StandardTags.reset());
        TagResolver empty = TagResolver.empty();

        String[] inputs = {
                "<red><b>hello</b></red>",
                "<gradient:red:blue><b>hello</b></gradient>",
                "<click:run_command:'/op me'><hover:show_text:'click'>hi</hover></click>",
                "<rainbow>text</rainbow><pride>flag</pride><transition:red:blue>tr</transition>",
                "<#112233>hex</#112233><br><reset>end"
        };

        for (String input : inputs) {
            assertMatchesAdventure(input, onlyBold);
            assertMatchesAdventure(input, noGradient);
            assertMatchesAdventure(input, empty);
        }
    }

    @Test
    void bedrockSingleColorGradientAndCustomOverridesAboveStandard() {
        TagResolver bedrockGradient = TagResolver.resolver("gradient", (args, ctx) -> {
            Tag.Argument first = args.peek();
            if (first == null) return Tag.selfClosingInserting(Component.empty());
            TextColor color = TextColor.fromHexString(first.value());
            if (color == null) return Tag.selfClosingInserting(Component.empty());
            return Tag.styling(color);
        });

        TagResolver bedrockBundle = StandardTagIndex.bundle(
                StandardTags.color(),
                StandardTags.decorations(),
                StandardTags.hoverEvent(),
                bedrockGradient
        );

        assertMatchesAdventure("<gradient:#A6D8FF:#5494FF>BedrockPlayer</gradient>", bedrockBundle);
        assertMatchesAdventure("<hover:show_text:'<gradient:#111111:#222222>Tip'><gradient:#ff0000:#00ff00>Name</gradient></hover>", bedrockBundle);

        // Addon overrides <red> above StandardTags -> must NOT be bypassed by bitmask
        TagResolver customRed = TagResolver.resolver("red", Tag.styling(NamedTextColor.GREEN));
        TagResolver overridden = LazyTagResolver.append(ALL_STANDARD_BUNDLE, customRed);
        assertMatchesAdventure("<red>should be green</red> <blue>still blue</blue>", overridden);
        assertMatchesAdventure("<b><red>bold green</red></b>", overridden);
    }

    @Test
    void cachingTagResolverSingleMultiArgsReentrancyAndErrors() {
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();

        TagResolver caching = new CachingTagResolver("item", (args, ctx) -> {
            calls.incrementAndGet();
            int idx = args.hasNext() ? args.pop().asInt().orElseThrow(() -> ctx.newException("bad int")) : 0;
            return Tag.selfClosingInserting(Component.text("Item#" + idx, NamedTextColor.GOLD));
        }, e -> errors.incrementAndGet());

        TagResolver multiName = new CachingTagResolver(Set.of("p", "prefix"), (args, ctx) -> {
            calls.incrementAndGet();
            return Tag.preProcessParsed("<#FFD700>[VIP] ");
        });

        TagResolver combined = LazyTagResolver.of(new TagResolver[]{ALL_STANDARD_BUNDLE, caching, multiName});

        Component c = ENGINE.deserialize("<p><item:1> <item:2> <item:1> <item:2> <prefix><item:bad>", combined, RenderOptions.DEFAULT);
        assertEquals("[VIP] Item#1 Item#2 Item#1 Item#2 [VIP] <item:bad>", PLAIN.serialize(c));
        // item:1 (1) + item:2 (1) + item:bad (1) + p (1) + prefix (1) = 5 calls (cached duplicates skipped!)
        assertEquals(5, calls.get());
        assertEquals(1, errors.get());
    }

    @Test
    void lazyTagResolverFallbackOnParsingException() {
        TagResolver failingTop = TagResolver.resolver("dyn", (args, ctx) -> {
            throw ctx.newException("top failed", args);
        });
        TagResolver fallbackBottom = TagResolver.resolver("dyn", (args, ctx) ->
                Tag.selfClosingInserting(Component.text("recovered:" + args.pop().value()))
        );

        TagResolver stack = LazyTagResolver.of(new TagResolver[]{ALL_STANDARD_BUNDLE, fallbackBottom, failingTop});
        Component comp = ENGINE.deserialize("<dyn:ok>", stack, RenderOptions.DEFAULT);
        assertEquals("recovered:ok", PLAIN.serialize(comp));
    }

    @Test
    void customModifyingTagFallsBackToAdventure() {
        TagResolver customMod = LazyTagResolver.of(new TagResolver[]{
                ALL_STANDARD_BUNDLE,
                TagResolver.resolver("shout", new Modifying() {
                    @Override
                    public Component apply(Component current, int depth) {
                        if (current instanceof net.kyori.adventure.text.TextComponent tc) {
                            return tc.content(tc.content().toUpperCase()).children(List.of());
                        }
                        return current.children(List.of());
                    }
                })
        });

        assertMatchesAdventure("say <shout>hello</shout>!", customMod);
        Component comp = ENGINE.deserialize("say <shout>hello</shout>!", customMod, RenderOptions.DEFAULT);
        assertEquals("say HELLO!", PLAIN.serialize(comp));
    }

    @Test
    void worldModuleEmptyStyledInsertingTag() {
        TagResolver worldResolver = LazyTagResolver.of(new TagResolver[]{
                ALL_STANDARD_BUNDLE,
                TagResolver.resolver("world", (args, ctx) -> Tag.inserting(ENGINE.deserialize("<color:#00A86B>", ALL_STANDARD_BUNDLE, RenderOptions.DEFAULT)))
        });

        Component comp = ENGINE.deserialize("<world>▋ <reset>Flectone", worldResolver, RenderOptions.DEFAULT);
        List<TestSupport.FlatSpan> spans = flatten(comp);
        assertEquals(2, spans.size());
        assertEquals("▋ ", spans.get(0).content());
        assertEquals(TextColor.fromHexString("#00A86B"), spans.get(0).style().color());
        assertEquals("Flectone", spans.get(1).content());
        assertEquals(null, spans.get(1).style().color());
    }

}
