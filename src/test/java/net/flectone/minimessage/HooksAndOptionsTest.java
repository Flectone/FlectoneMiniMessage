package net.flectone.minimessage;

import net.flectone.minimessage.tag.LazyTagResolver;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

class HooksAndOptionsTest {

    private static final Key CUSTOM_CMD_KEY = Key.key("flectone", "command");

    private static ClickEvent<?> toCustomClick(String command) {
        String snbt = "{command:\"" + command.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
        return ClickEvent.custom(CUSTOM_CMD_KEY, BinaryTagHolder.binaryTagHolder(snbt));
    }

    @Test
    void runCommandClickHandlerTransformsStaticDynamicAndNestedHoverClicks() {
        FlectoneMiniMessage mm = FlectoneMiniMessage.flectoneMiniMessage();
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
    void removeMissingTagsOption() {
        FlectoneMiniMessage mm = FlectoneMiniMessage.flectoneMiniMessage();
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
        FlectoneMiniMessage mm = FlectoneMiniMessage.flectoneMiniMessage();
        TagResolver head = TagResolver.resolver("player_head", Tag.selfClosingInserting(Component.text("[H]")));

        Component strictStray = mm.deserialize("a<br></br>b<player_head></player_head>c", head, RenderOptions.DEFAULT);
        assertEquals("a\n</br>b[H]</player_head>c", PLAIN.serialize(strictStray));

        RenderOptions ignoreOpts = RenderOptions.builder().ignoreStraySelfClosingTags(true).build();
        Component ignoredStray = mm.deserialize("a<br></br>b<player_head></player_head>c", head, ignoreOpts);
        assertEquals("a\nb[H]c", PLAIN.serialize(ignoredStray));
    }

    @Test
    void preserveOpenColorTagsRoundTrip() {
        FlectoneMiniMessage mm = FlectoneMiniMessage.flectoneMiniMessage();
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
        FlectoneMiniMessage mm = FlectoneMiniMessage.flectoneMiniMessage();
        CompiledTemplate plain = mm.compile("Just a plain string without tags");
        assertTrue(plain.isPlain());
        assertTrue(plain.presentTags().isEmpty());
        assertEquals("Just a plain string without tags", PLAIN.serialize(mm.deserialize(plain, TagResolver.empty(), RenderOptions.DEFAULT)));
    }

    @Test
    void defaultSerializeWorksWithStandardTags() {
        FlectoneMiniMessage mm = FlectoneMiniMessage.flectoneMiniMessage();
        Component comp = Component.text("Hello", NamedTextColor.RED);
        assertEquals("<red>Hello", mm.serialize(comp));
    }

}
