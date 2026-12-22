package net.flectone.minimessage;

import net.flectone.minimessage.tag.LazyTagResolver;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Modifying;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static net.flectone.minimessage.TestSupport.ALL_STANDARD_BUNDLE;
import static net.flectone.minimessage.TestSupport.PLAIN;
import static net.flectone.minimessage.TestSupport.flatten;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HooksAndOptionsTest {

    private static final Key CUSTOM_CMD_KEY = Key.key("flectone", "command");

    private static ClickEvent<?> toCustomClick(String command) {
        String snbt = "{command:\"" + command.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
        return ClickEvent.custom(CUSTOM_CMD_KEY, BinaryTagHolder.binaryTagHolder(snbt));
    }

    @Test
    void runCommandClickHandlerTransformsStaticDynamicAndNestedHoverClicks() {
        FlectoneMiniMessage mm = FlectoneMiniMessage.builder().build();
        RenderOptions opts = RenderOptions.builder()
                .runCommandClickHandler(HooksAndOptionsTest::toCustomClick)
                .build();

        // Static with quotes & backslashes
        Component c1 = mm.deserialize("<click:run_command:'/say \"hi\" \\test'>Go</click>", TagResolver.empty(), opts);
        ClickEvent<?> e1 = flatten(c1).getFirst().style().clickEvent();
        assertNotNull(e1);
        assertEquals(ClickEvent.Action.CUSTOM, e1.action());
        assertEquals("{command:\"/say \\\"hi\\\" \\\\test\"}", ((ClickEvent.Payload.Custom) e1.payload()).nbt().string());

        // Dynamic PreProcess inside command
        TagResolver dyn = TagResolver.resolver("uuid", Tag.preProcessParsed("abc-123"));
        Component c2 = mm.deserialize("<click:run_command:'/del <uuid>'>Del</click>", dyn, opts);
        ClickEvent<?> e2 = flatten(c2).getFirst().style().clickEvent();
        assertNotNull(e2);
        assertEquals("{command:\"/del abc-123\"}", ((ClickEvent.Payload.Custom) e2.payload()).nbt().string());

        // Inside hover:show_text
        Component c3 = mm.deserialize("<hover:show_text:'<click:run_command:\"/help\">inner</click>'>outer</hover>", TagResolver.empty(), opts);
        HoverEvent<?> hover = c3.style().hoverEvent();
        assertNotNull(hover);
        Component hoverComp = (Component) hover.value();
        ClickEvent<?> innerClick = hoverComp.style().clickEvent();
        assertNotNull(innerClick);
        assertEquals(ClickEvent.Action.CUSTOM, innerClick.action());
        assertEquals("{command:\"/help\"}", ((ClickEvent.Payload.Custom) innerClick.payload()).nbt().string());
    }

    @Test
    void runCommandClickHandlerAppliesOnAdventureFallbackWithoutBypassingPermissions() {
        TagResolver modifyingTag = TagResolver.resolver("mod", (args, ctx) ->
                (Modifying) (current, depth) -> depth == 0 ? current.color(NamedTextColor.GOLD) : current);
        RenderOptions opts = RenderOptions.builder()
                .runCommandClickHandler(HooksAndOptionsTest::toCustomClick)
                .removeMissingTags(Set.of("disabled")::contains)
                .ignoreStraySelfClosingTags(true)
                .build();

        try (FlectoneMiniMessage mm = FlectoneMiniMessage.builder()
                .miniMessage(MiniMessage.builder().tags(TagResolver.empty()).build())
                .tags(TagResolver.empty())
                .build()) {
            TagResolver allowed = StandardTagIndex.bundle(
                    StandardTags.color(), StandardTags.hoverEvent(), StandardTags.clickEvent(), modifyingTag);
            TagResolver restricted = StandardTagIndex.bundle(
                    StandardTags.color(), StandardTags.hoverEvent(), modifyingTag);

            // Tag.modifying forces Adventure fallback: run_command must use handler, other click actions stay intact
            Component fromModifying = mm.deserialize(
                    "<mod><disabled><click:run_command:'/help'>Run</click> <click:suggest_command:'/hi'>Sug</click></mod>",
                    allowed, opts);
            assertFalse(PLAIN.serialize(fromModifying).contains("<disabled>"));
            List<ClickEvent<?>> modClicks = flatten(fromModifying).stream()
                    .<ClickEvent<?>>map(c -> c.style().clickEvent())
                    .filter(e -> e != null)
                    .toList();
            assertTrue(modClicks.stream().anyMatch(e -> e.action() == ClickEvent.Action.CUSTOM
                    && "{command:\"/help\"}".equals(((ClickEvent.Payload.Custom) e.payload()).nbt().string())));
            assertTrue(modClicks.stream().anyMatch(e -> e.action() == ClickEvent.Action.SUGGEST_COMMAND));
            assertTrue(modClicks.stream().noneMatch(e -> e.action() == ClickEvent.Action.RUN_COMMAND));

            // Malformed <hover:show_text> forces Adventure fallback
            Component fromMalformedHover = mm.deserialize(
                    "<hover:show_text> <click:run_command:'/help'>Btn</click>", allowed, opts);
            List<ClickEvent<?>> hoverClicks = flatten(fromMalformedHover).stream()
                    .<ClickEvent<?>>map(c -> c.style().clickEvent())
                    .filter(e -> e != null)
                    .toList();
            assertEquals(1, hoverClicks.size());
            assertEquals(ClickEvent.Action.CUSTOM, hoverClicks.getFirst().action());

            // Without StandardTags.clickEvent() in resolver, fallback must NOT grant <click>
            Component blocked = mm.deserialize("<mod><click:run_command:'/op Bob'>Hack</click></mod>", restricted, opts);
            assertTrue(flatten(blocked).stream().allMatch(c -> c.style().clickEvent() == null));

            // Custom shadowed <click> tag must remain untouched
            TagResolver shadowed = StandardTagIndex.bundle(
                    StandardTags.clickEvent(),
                    modifyingTag,
                    TagResolver.resolver("click", (a, c) -> Tag.selfClosingInserting(Component.text("[CUSTOM]"))));
            Component customClick = mm.deserialize("<mod><click:run_command:'/help'></mod>", shadowed, opts);
            assertTrue(PLAIN.serialize(customClick).contains("[CUSTOM]"));

            // Handler returning null must NOT leak raw RUN_COMMAND
            RenderOptions nullHandlerOpts = RenderOptions.builder()
                    .runCommandClickHandler(cmd -> null)
                    .build();
            Component rejected = mm.deserialize("<mod><click:run_command:'/secret'>X</click></mod>", allowed, nullHandlerOpts);
            assertTrue(flatten(rejected).stream().allMatch(c -> c.style().clickEvent() == null));

            // Single throwing resolver wrapped by FallbackTagResolver must still wrap into ParsingException
            TagResolver singleThrowing = new TagResolver() {
                @Override
                public Tag resolve(String name, ArgumentQueue arguments, Context ctx) {
                    if ("boom".equals(name)) throw new IllegalStateException("boom");
                    return modifyingTag.resolve(name, arguments, ctx);
                }

                @Override
                public boolean has(String name) {
                    return "boom".equals(name) || modifyingTag.has(name);
                }
            };
            Component safe = mm.deserialize("<mod><boom>ok</mod>", singleThrowing, opts);
            assertTrue(PLAIN.serialize(safe).contains("ok"));
        }

        // Custom fallback MiniMessage with non-empty tags (StandardTags.defaults())
        try (FlectoneMiniMessage mmCustom = FlectoneMiniMessage.builder()
                .miniMessage(MiniMessage.miniMessage())
                .build()) {
            Component c = mmCustom.deserialize("<mod><click:run_command:'/help'>Btn</click></mod>", modifyingTag, opts);
            ClickEvent<?> ev = flatten(c).stream()
                    .map(x -> x.style().clickEvent())
                    .filter(e -> e != null)
                    .findFirst()
                    .orElse(null);
            assertNotNull(ev);
            assertEquals(ClickEvent.Action.CUSTOM, ev.action());
            assertNull(flatten(c).stream()
                    .map(x -> x.style().clickEvent())
                    .filter(e -> e != null && e.action() == ClickEvent.Action.RUN_COMMAND)
                    .findFirst()
                    .orElse(null));
        }
    }

    @Test
    void removeMissingTagsOption() {
        FlectoneMiniMessage mm = FlectoneMiniMessage.builder().build();
        Set<String> disabled = Set.of("afk", "stream", "player_head");

        RenderOptions removeOpts = RenderOptions.builder()
                .removeMissingTags(disabled::contains)
                .ignoreStraySelfClosingTags(true)
                .build();

        Component removed = mm.deserialize("<afk>Hello <stream></stream><player_head><unknown>!", TagResolver.empty(), removeOpts);
        assertEquals("Hello <unknown>!", PLAIN.serialize(removed));

        // If a tag IS provided by resolver, missingTagPredicate must NOT overwrite it
        Component present = mm.deserialize("<afk>Hello", TagResolver.resolver("afk", Tag.selfClosingInserting(Component.text("[AFK] "))), removeOpts);
        assertEquals("[AFK] Hello", PLAIN.serialize(present));
    }

    @Test
    void ignoreStraySelfClosingTagsToggle() {
        FlectoneMiniMessage mm = FlectoneMiniMessage.builder().build();
        TagResolver head = TagResolver.resolver("player_head", Tag.selfClosingInserting(Component.text("[H]")));

        Component strictStray = mm.deserialize("a<br></br>b<player_head></player_head>c", head, RenderOptions.DEFAULT);
        assertEquals("a\n</br>b[H]</player_head>c", PLAIN.serialize(strictStray));

        RenderOptions ignoreOpts = RenderOptions.builder().ignoreStraySelfClosingTags(true).build();
        Component ignoredStray = mm.deserialize("a<br></br>b<player_head></player_head>c", head, ignoreOpts);
        assertEquals("a\nb[H]c", PLAIN.serialize(ignoredStray));
    }

    @Test
    void preserveOpenColorTagsRoundTrip() {
        FlectoneMiniMessage mm = FlectoneMiniMessage.builder().build();
        RenderOptions preserveOpts = RenderOptions.builder().preserveOpenColorTags(true).build();

        String[] openTemplates = {
                "<gradient:#111111:#222222> ",
                "<gradient:#A6D8FF:#5494FF>Hello ",
                "<rainbow>Test ",
                "<pride:trans>Flag "
        };

        for (String tpl : openTemplates) {
            Component comp = mm.deserialize(tpl, TagResolver.empty(), preserveOpts);
            String serialized = mm.serialize(comp);
            assertTrue(serialized.contains("gradient") || serialized.contains("rainbow") || serialized.contains("pride"),
                    () -> "Expected open color tag preserved in serialized output for " + tpl + ", got: " + serialized);
        }
    }

    @Test
    void precompiledTemplateReusePresentTagsAndCustomCache() {
        AtomicInteger cacheHits = new AtomicInteger();
        AtomicInteger cachePuts = new AtomicInteger();
        TemplateCache backing = TemplateCache.bounded(64);
        TemplateCache spyCache = new TemplateCache() {
            @Override
            public CompiledTemplate getIfPresent(String key) {
                CompiledTemplate t = backing.getIfPresent(key);
                if (t != null) cacheHits.incrementAndGet();
                return t;
            }

            @Override
            public void put(String key, CompiledTemplate value) {
                cachePuts.incrementAndGet();
                backing.put(key, value);
            }

            @Override
            public void invalidateAll() {
                backing.invalidateAll();
            }
        };

        FlectoneMiniMessage mm = FlectoneMiniMessage.builder()
                .templateCache(spyCache)
                .build();

        String tplStr = "<hover:show_text:'<player>'><#A6D8FF>Hello <player>!";
        CompiledTemplate compiled = mm.compile(tplStr);
        assertFalse(compiled.isPlain());
        assertTrue(mm.presentTags(tplStr).contains("player"));
        assertTrue(mm.presentTags(tplStr).contains("hover"));
        assertEquals(1, cachePuts.get());
        assertEquals(2, cacheHits.get());

        Component forAlice = mm.deserialize(compiled, Placeholder.unparsed("player", "Alice"), RenderOptions.DEFAULT);
        Component forBob = mm.deserialize(compiled, Placeholder.unparsed("player", "Bob"), RenderOptions.DEFAULT);
        assertEquals("Hello Alice!", PLAIN.serialize(forAlice));
        assertEquals("Hello Bob!", PLAIN.serialize(forBob));

        mm.invalidateCache();
        mm.compile(tplStr);
        assertEquals(2, cachePuts.get());
    }

    @Test
    void concurrentRenderingAcrossThreadsIsThreadSafe() throws Exception {
        FlectoneMiniMessage mm = FlectoneMiniMessage.builder()
                .tags(ALL_STANDARD_BUNDLE)
                .templateCache(TemplateCache.bounded(128))
                .build();

        int threads = 8;
        int iterationsPerThread = 200;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int tid = t;
                tasks.add(() -> {
                    TagResolver res = LazyTagResolver.of(new TagResolver[]{
                            Placeholder.unparsed("who", "Bot" + tid),
                            TagResolver.resolver("fc", Tag.preProcessParsed(tid % 2 == 0 ? "<gradient:#ff0000:#0000ff>" : "<#00ff88>"))
                    });
                    for (int i = 0; i < iterationsPerThread; i++) {
                        String msg = "<hover:show_text:'<fc><who>'><fc>Hello <who> #" + (i % 15);
                        Component c = mm.deserialize(msg, res);
                        assertEquals("Hello Bot" + tid + " #" + (i % 15), PLAIN.serialize(c));
                    }
                    return null;
                });
            }

            List<Future<Void>> futures = pool.invokeAll(tasks);
            for (Future<Void> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void plainTextCompiledTemplateReturnsCachedPlainComponent() {
        FlectoneMiniMessage mm = FlectoneMiniMessage.builder().build();
        CompiledTemplate plain = mm.compile("Just a plain string without tags");
        assertTrue(plain.isPlain());
        assertTrue(plain.presentTags().isEmpty());
        assertEquals("Just a plain string without tags", PLAIN.serialize(mm.deserialize(plain, TagResolver.empty(), RenderOptions.DEFAULT)));
    }

    @Test
    void defaultSerializeWorksWithStandardTags() {
        FlectoneMiniMessage mm = FlectoneMiniMessage.builder().build();
        Component comp = Component.text("Hello", NamedTextColor.RED);
        assertEquals("<red>Hello", mm.serialize(comp));
    }

}
