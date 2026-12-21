package net.flectone.minimessage.benchmark;

import net.flectone.minimessage.CompiledTemplate;
import net.flectone.minimessage.FlectoneMiniMessage;
import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.tag.CachingTagResolver;
import net.flectone.minimessage.tag.LazyTagResolver;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Modifying;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.profile.GCProfiler;
import org.openjdk.jmh.results.Result;
import org.openjdk.jmh.results.RunResult;
import org.openjdk.jmh.runner.Runner;
import org.openjdk.jmh.runner.options.Options;
import org.openjdk.jmh.runner.options.OptionsBuilder;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * JMH CPU latency (ns/op) and GC allocation (B/op) benchmark modeling real-world
 * {@code FlectonePulse} production templates (from {@code Flectone/FlectonePulse})
 * plus adversarial JIT trap and deoptimization scenarios.
 *
 * <p>Run via {@code ./gradlew pulseBenchmark}.</p>
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 350, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 4, time = 350, timeUnit = TimeUnit.MILLISECONDS)
@Fork(value = 1, jvmArgs = {"-Xms512m", "-Xmx512m"})
@State(Scope.Benchmark)
public class FlectonePulseWorkloadBenchmark {

    // ---- Real templates taken directly from Flectone/FlectonePulse en_us.yml ----

    static final String PULSE_GLOBAL_CHAT =
            "<delete><display_name> <world>»<fcolor:4> <message><reset><translation>";

    static final String PULSE_DISPLAY_NAME =
            "<click:suggest_command:\"/msg <player> \"><hover:show_text:\"<fcolor:2>Write to <white><player_head_or:''></white><nickname>\">"
                    + "<white><player_head_or:''></white><prefix><stream><fcolor:2><nickname><afk><suffix><reset>";

    static final String PULSE_PLAYERLIST_TAB =
            "<white><player_head_or:''></white><world>▋ <reset><prefix><stream><fcolor:2><nickname><afk><mute><suffix>";

    static final String PULSE_BANLIST_LINE =
            "<hover:show_text:\"<fcolor:1>Click to unban <target>\"><click:run_command:\"<command>\"><color:#ff7171>☒ <target></click></hover> "
                    + "<fcolor:1><hover:show_text:\"<fcolor:1>ID: <id><br>Date: <date><br>Time: <time><br>Moderator: <moderator><br>Reason: <reason>\">[INFO]</hover>";

    static final String PULSE_STATS =
            "<color:#ff7171><hp>♥</color> <color:#3de0d8><armor>🛡 <color:#e33059><attack>🗡 <color:#4eff52><exp>⏺ <color:#f0a01f><food>🍖";

    static final String PULSE_TAB_FOOTER =
            "<fcolor:1>TPS <replacement:tps>, Online <replacement:online>";

    static final String[] PULSE_ANIMATION_FRAMES = {
            "<#a6dbff>F<#9ad3fe>l<#8eccfd>e<#82c4fc>c<#77bdfc>t<#6bb5fb>o<#5faefa>n<#6bb5fb>e<#77bdfc>P<#82c4fc>u<#8eccfd>l<#9ad3fe>s<#a6dbff>e",
            "<#a6dbff>F<#a6dbff>l<#9ad3fe>e<#8eccfd>c<#82c4fc>t<#77bdfc>o<#6bb5fb>n<#5faefa>e<#6bb5fb>P<#77bdfc>u<#82c4fc>l<#8eccfd>s<#9ad3fe>e",
            "<#9ad3fe>F<#a6dbff>l<#a6dbff>e<#9ad3fe>c<#8eccfd>t<#82c4fc>o<#77bdfc>n<#6bb5fb>e<#5faefa>P<#6bb5fb>u<#77bdfc>l<#82c4fc>s<#8eccfd>e",
            "<#8eccfd>F<#9ad3fe>l<#a6dbff>e<#a6dbff>c<#9ad3fe>t<#8eccfd>o<#82c4fc>n<#77bdfc>e<#6bb5fb>P<#5faefa>u<#6bb5fb>l<#77bdfc>s<#82c4fc>e",
            "<#82c4fc>F<#8eccfd>l<#9ad3fe>e<#a6dbff>c<#a6dbff>t<#9ad3fe>o<#8eccfd>n<#82c4fc>e<#77bdfc>P<#6bb5fb>u<#5faefa>l<#6bb5fb>s<#77bdfc>e",
            "<#77bdfc>F<#82c4fc>l<#8eccfd>e<#9ad3fe>c<#a6dbff>t<#a6dbff>o<#9ad3fe>n<#8eccfd>e<#82c4fc>P<#77bdfc>u<#6bb5fb>l<#5faefa>s<#6bb5fb>e",
            "<#6bb5fb>F<#77bdfc>l<#82c4fc>e<#8eccfd>c<#9ad3fe>t<#a6dbff>o<#a6dbff>n<#9ad3fe>e<#8eccfd>P<#82c4fc>u<#77bdfc>l<#6bb5fb>s<#5faefa>e",
            "<#5faefa>F<#6bb5fb>l<#77bdfc>e<#82c4fc>c<#8eccfd>t<#9ad3fe>o<#a6dbff>n<#a6dbff>e<#9ad3fe>P<#8eccfd>u<#82c4fc>l<#77bdfc>s<#6bb5fb>e",
            "<#6bb5fb>F<#5faefa>l<#6bb5fb>e<#77bdfc>c<#82c4fc>t<#8eccfd>o<#9ad3fe>n<#a6dbff>e<#a6dbff>P<#9ad3fe>u<#8eccfd>l<#82c4fc>s<#77bdfc>e",
            "<#77bdfc>F<#6bb5fb>l<#5faefa>e<#6bb5fb>c<#77bdfc>t<#82c4fc>o<#8eccfd>n<#9ad3fe>e<#a6dbff>P<#a6dbff>u<#9ad3fe>l<#8eccfd>s<#82c4fc>e",
            "<#82c4fc>F<#77bdfc>l<#6bb5fb>e<#5faefa>c<#6bb5fb>t<#77bdfc>o<#82c4fc>n<#8eccfd>e<#9ad3fe>P<#a6dbff>u<#a6dbff>l<#9ad3fe>s<#8eccfd>e",
            "<#8eccfd>F<#82c4fc>l<#77bdfc>e<#6bb5fb>c<#5faefa>t<#6bb5fb>o<#77bdfc>n<#82c4fc>e<#8eccfd>P<#9ad3fe>u<#a6dbff>l<#a6dbff>s<#9ad3fe>e",
            "<#9ad3fe>F<#8eccfd>l<#82c4fc>e<#77bdfc>c<#6bb5fb>t<#5faefa>o<#6bb5fb>n<#77bdfc>e<#82c4fc>P<#8eccfd>u<#9ad3fe>l<#a6dbff>s<#a6dbff>e"
    };

    // ---- Trap / Deoptimization workload templates ----

    static final String TRAP_COMPLEX_CHAT =
            "<hover:show_text:'<fcolor:1>Player: <player><br><fcolor:2>Ping: 12ms'>"
                    + "<click:suggest_command:'/msg <player> '><fcolor:1><player></click></hover> "
                    + "<gray>» <fcolor:2><message>";

    static final String TRAP_CLICK_TOGGLE =
            "<click:suggest_command:'/msg <player> '><#A6D8FF><player></click> <gray>» <white><message>";

    static final String TRAP_TAG_FLIP =
            "<#A6D8FF>Server <gray>» <dyn>Hello world!</dyn>";

    static final String TRAP_STYLED_CHAT =
            "<#A6D8FF>Flectone <gray>» <white>Hello everyone on the server!";

    static final String PULSE_DELETE_BUTTON =
            "<color:#ff7171><hover:show_text:\"<color:#ff7171>Click to delete message\"><click:run_command:\"/deletemessage <uuid>\">[x] ";

    private static final Set<String> REPLACEMENT_TAGS = Set.of(
            "delete", "display_name", "world", "fcolor", "message", "translation",
            "player_head_or", "prefix", "stream", "nickname", "afk", "mute", "suffix", "player", "replacement"
    );
    private static final Predicate<String> REMOVE_MISSING_TAGS = REPLACEMENT_TAGS::contains;
    private static final Tag EMPTY_TAG = Tag.selfClosingInserting(Component.empty());

    private static final Key CLICK_KEY = Key.key("flectonepulse", "command");
    private static final Function<String, ClickEvent<?>> CUSTOM_CLICK_HANDLER = command -> ClickEvent.custom(
            CLICK_KEY,
            BinaryTagHolder.binaryTagHolder("{command:\"" + command.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}")
    );

    private MiniMessage adventure;
    private FlectoneMiniMessage fmm;

    private RenderOptions removeDisabledOpts;
    private RenderOptions customClickRemoveDisabledOpts;
    private RenderOptions preserveOpenOpts;

    // Group 1 resolvers (FlectonePulse)
    private TagResolver globalChatResolver;
    private TagResolver globalChatAdvResolver;
    private TagResolver displayNameResolver;
    private TagResolver displayNameAdvResolver;
    private TagResolver playerlistResolver;
    private TagResolver playerlistAdvResolver;
    private TagResolver banlistResolver;
    private TagResolver banlistAdvResolver;
    private TagResolver[] statsResolvers;
    private TagResolver tabFooterResolver;

    // Group 2 resolvers (Traps & Deoptimizations)
    private TagResolver[] fcolorThemeResolvers;
    private TagResolver[] polymorphicPrefixResolvers;
    private TagResolver[] polymorphicPrefixAdvResolvers;
    private TagResolver deleteButtonResolver;
    private RenderOptions[] mixedClientOptions;
    private TagResolver shadowGrayResolver;
    private TagResolver[] clickToggleResolvers;
    private TagResolver[] tagKindFlipResolvers;
    private TagResolver[] moderatorDeleteResolvers;
    private TagResolver[] moderatorDeleteAdvResolvers;

    private int animIdxAdv, animIdxFmm;
    private int statsIdxAdv, statsIdxFmm;
    private int themeIdxAdv, themeIdxFmm;
    private int prefixIdxAdv, prefixIdxFmm;
    private int clientOptIdxAdv, clientOptIdxFmm;
    private int shadowIdxAdv, shadowIdxFmm;
    private int clickIdxAdv, clickIdxFmm;
    private int flipIdxAdv, flipIdxFmm;
    private int modIdxAdv, modIdxFmm;

    @Setup
    public void setup() {
        adventure = MiniMessage.miniMessage();
        fmm = FlectoneMiniMessage.builder().build();

        removeDisabledOpts = RenderOptions.builder()
                .ignoreStraySelfClosingTags(true)
                .removeMissingTags(REMOVE_MISSING_TAGS)
                .build();
        customClickRemoveDisabledOpts = RenderOptions.builder()
                .ignoreStraySelfClosingTags(true)
                .removeMissingTags(REMOVE_MISSING_TAGS)
                .runCommandClickHandler(CUSTOM_CLICK_HANDLER)
                .build();
        preserveOpenOpts = RenderOptions.builder()
                .preserveOpenColorTags(true)
                .build();

        TagResolver advStripMissing = new TagResolver() {
            @Override
            public @Nullable Tag resolve(@NonNull String name, @NonNull ArgumentQueue arguments, @NonNull Context ctx) {
                return REMOVE_MISSING_TAGS.test(name) ? EMPTY_TAG : null;
            }

            @Override
            public boolean has(@NonNull String name) {
                return REMOVE_MISSING_TAGS.test(name);
            }
        };

        // 1. Global Chat (WorldModule empty-styled Tag.inserting + messageTag Tag.inserting + fcolor PreProcess + stripped <delete>/<translation>)
        Component displayNameComp = Component.text("Flectone", TextColor.color(0xA6D8FF));
        Component worldStyleComp = Component.text("", TextColor.color(0x00A86B));
        Component chatMsgComp = Component.text("Hello everyone on FlectonePulse!");
        globalChatResolver = LazyTagResolver.of(new TagResolver[]{
                new CachingTagResolver("display_name", (a, c) -> Tag.selfClosingInserting(displayNameComp)),
                new CachingTagResolver("world", (a, c) -> Tag.inserting(worldStyleComp)),
                new CachingTagResolver("fcolor", (a, c) -> Tag.preProcessParsed("<#E6F2FF>")),
                new CachingTagResolver("message", (a, c) -> Tag.inserting(chatMsgComp))
        });
        globalChatAdvResolver = LazyTagResolver.append(advStripMissing, globalChatResolver);

        // 2. Display Name (<player>/<nickname> as PreProcess text -> dynamic <click>, <fcolor:2>, stripped <stream>/<afk>/<suffix>)
        displayNameResolver = LazyTagResolver.of(new TagResolver[]{
                new CachingTagResolver("player_head_or", (a, c) -> EMPTY_TAG),
                new CachingTagResolver("prefix", (a, c) -> Tag.preProcessParsed("<#FFD700>[VIP] ")),
                new CachingTagResolver("fcolor", (a, c) -> Tag.preProcessParsed("<#A6D8FF>")),
                new CachingTagResolver(Set.of("player", "nickname"), (a, c) -> Tag.preProcessParsed("Flectone"))
        });
        displayNameAdvResolver = LazyTagResolver.append(advStripMissing, displayNameResolver);

        // 3. Playerlist / Tab
        playerlistResolver = LazyTagResolver.of(new TagResolver[]{
                new CachingTagResolver("player_head_or", (a, c) -> EMPTY_TAG),
                new CachingTagResolver("world", (a, c) -> Tag.inserting(worldStyleComp)),
                new CachingTagResolver("prefix", (a, c) -> EMPTY_TAG),
                new CachingTagResolver("fcolor", (a, c) -> Tag.preProcessParsed("<#A6D8FF>")),
                new CachingTagResolver("nickname", (a, c) -> Tag.preProcessParsed("Flectone"))
        });
        playerlistAdvResolver = LazyTagResolver.append(advStripMissing, playerlistResolver);

        // 4. Banlist line with custom click handler
        banlistResolver = LazyTagResolver.of(new TagResolver[]{
                new CachingTagResolver("fcolor", (a, c) -> Tag.preProcessParsed("<#A6D8FF>")),
                new CachingTagResolver("target", (a, c) -> Tag.selfClosingInserting(Component.text("Griefer42"))),
                new CachingTagResolver("command", (a, c) -> Tag.preProcessParsed("/unban Griefer42")),
                new CachingTagResolver("id", (a, c) -> Tag.selfClosingInserting(Component.text("1042"))),
                new CachingTagResolver("date", (a, c) -> Tag.selfClosingInserting(Component.text("2026.12.18"))),
                new CachingTagResolver("time", (a, c) -> Tag.selfClosingInserting(Component.text("7d"))),
                new CachingTagResolver("moderator", (a, c) -> Tag.selfClosingInserting(Component.text("Admin"))),
                new CachingTagResolver("reason", (a, c) -> Tag.selfClosingInserting(Component.text("Griefing spawn")))
        });
        banlistAdvResolver = LazyTagResolver.append(advStripMissing, banlistResolver);

        // 6. Stats replacement (rotating 8 snapshots)
        statsResolvers = new TagResolver[8];
        for (int i = 0; i < statsResolvers.length; i++) {
            int hp = 12 + i;
            int armor = 8 + (i % 5);
            int atk = 5 + (i % 4);
            int exp = 20 + i * 3;
            int food = 14 + (i % 6);
            statsResolvers[i] = TagResolver.builder()
                    .resolver(Placeholder.unparsed("hp", String.valueOf(hp)))
                    .resolver(Placeholder.unparsed("armor", String.valueOf(armor)))
                    .resolver(Placeholder.unparsed("attack", String.valueOf(atk)))
                    .resolver(Placeholder.unparsed("exp", String.valueOf(exp)))
                    .resolver(Placeholder.unparsed("food", String.valueOf(food)))
                    .build();
        }

        // 7. Tab footer / Sidebar
        tabFooterResolver = LazyTagResolver.of(new TagResolver[]{
                new CachingTagResolver("fcolor", (a, c) -> Tag.preProcessParsed("<#A6D8FF>")),
                new CachingTagResolver("replacement", (a, c) -> {
                    String key = a.hasNext() ? a.pop().value() : "";
                    return Tag.selfClosingInserting(Component.text(key.equals("tps") ? "20.0" : "128", TextColor.color(0xE6F2FF)));
                })
        });

        // 8. Trap: Multi-theme /chatcolor (6 themes -> Tier 2 PREPROCESS_VALUE_CHANGED -> Tier 1 Conservative)
        String[][] themes = {
                {"<#A6D8FF>", "<#E6F2FF>"},
                {"<#FF5555>", "<#FFAAAA>"},
                {"<#00FF88>", "<#CCFFEE>"},
                {"<#FFD700>", "<#FFF3B0>"},
                {"<#C084FC>", "<#E9D5FF>"},
                {"<#FB923C>", "<#FED7AA>"}
        };
        fcolorThemeResolvers = new TagResolver[themes.length];
        for (int i = 0; i < themes.length; i++) {
            String c1 = themes[i][0];
            String c2 = themes[i][1];
            fcolorThemeResolvers[i] = TagResolver.builder()
                    .resolver(TagResolver.resolver("fcolor", (a, c) -> Tag.preProcessParsed(a.hasNext() && a.pop().value().equals("1") ? c1 : c2)))
                    .resolver(Placeholder.unparsed("player", "Player" + i))
                    .resolver(Placeholder.unparsed("message", "Multi-theme chat message!"))
                    .build();
        }

        // 9. Trap: Polymorphic <prefix> (70% empty Inserting, 20% PreProcess color, 10% Component Inserting)
        polymorphicPrefixResolvers = new TagResolver[10];
        polymorphicPrefixAdvResolvers = new TagResolver[10];
        Component headVipComp = Component.text("[HEAD-VIP] ", TextColor.color(0xFFD700));
        for (int i = 0; i < 10; i++) {
            TagResolver prefixRes;
            if (i < 7) {
                prefixRes = new CachingTagResolver("prefix", (a, c) -> EMPTY_TAG);
            } else if (i < 9) {
                prefixRes = new CachingTagResolver("prefix", (a, c) -> Tag.preProcessParsed("<#FFD700>[VIP] "));
            } else {
                prefixRes = new CachingTagResolver("prefix", (a, c) -> Tag.selfClosingInserting(headVipComp));
            }
            String userName = "User" + i;
            polymorphicPrefixResolvers[i] = LazyTagResolver.of(new TagResolver[]{
                    new CachingTagResolver("player_head_or", (a, c) -> EMPTY_TAG),
                    new CachingTagResolver("world", (a, c) -> Tag.inserting(worldStyleComp)),
                    prefixRes,
                    new CachingTagResolver("fcolor", (a, c) -> Tag.preProcessParsed("<#A6D8FF>")),
                    new CachingTagResolver("nickname", (a, c) -> Tag.preProcessParsed(userName))
            });
            polymorphicPrefixAdvResolvers[i] = LazyTagResolver.append(advStripMissing, polymorphicPrefixResolvers[i]);
        }

        // 10. Trap: Mixed client versions (1.21.6+ customClick=true vs older customClick=false)
        deleteButtonResolver = new CachingTagResolver("uuid", (a, c) -> Tag.preProcessParsed("550e8400-e29b-41d4-a716-446655440000"));
        mixedClientOptions = new RenderOptions[]{customClickRemoveDisabledOpts, removeDisabledOpts};

        // 11. Trap: 1% occasional standard-tag shadow or preserveOpenColorTags (99% clean fast-path, 1% outlier)
        shadowGrayResolver = TagResolver.resolver("gray", (a, c) -> Tag.styling(NamedTextColor.YELLOW));

        // 12. Trap: <click> arg toggling between Inserting (<player>) and PreProcess (<player>)
        clickToggleResolvers = new TagResolver[]{
                TagResolver.builder()
                        .resolver(Placeholder.unparsed("player", "Alex"))
                        .resolver(Placeholder.unparsed("message", "Hi!"))
                        .build(),
                TagResolver.builder()
                        .resolver(TagResolver.resolver("player", (a, c) -> Tag.preProcessParsed("Steve")))
                        .resolver(Placeholder.unparsed("message", "Yo!"))
                        .build()
        };

        // 13. Trap: Extreme megamorphic tag kind flip (Inserting leaf / Styling container / PreProcess / Modifying)
        Modifying upperTag = (cur, depth) -> cur instanceof TextComponent tc ? tc.content(tc.content().toUpperCase(Locale.ROOT)) : cur;
        tagKindFlipResolvers = new TagResolver[]{
                Placeholder.unparsed("dyn", "[LEAF] "),
                TagResolver.resolver("dyn", (a, c) -> Tag.styling(NamedTextColor.GOLD)),
                TagResolver.resolver("dyn", (a, c) -> Tag.preProcessParsed("<red><b>")),
                TagResolver.resolver("dyn", (a, c) -> upperTag)
        };

        // 14. Trap: Moderator <delete> present (10%) vs regular player <delete> missing/stripped (90%)
        Component modDeleteComp = Component.text("[x] ", TextColor.color(0xFF7171));
        moderatorDeleteResolvers = new TagResolver[10];
        moderatorDeleteAdvResolvers = new TagResolver[10];
        for (int i = 0; i < 10; i++) {
            TagResolver base = LazyTagResolver.of(new TagResolver[]{
                    new CachingTagResolver("display_name", (a, c) -> Tag.selfClosingInserting(displayNameComp)),
                    new CachingTagResolver("world", (a, c) -> Tag.inserting(worldStyleComp)),
                    new CachingTagResolver("fcolor", (a, c) -> Tag.preProcessParsed("<#E6F2FF>")),
                    new CachingTagResolver("message", (a, c) -> Tag.inserting(chatMsgComp))
            });
            if (i == 0) {
                base = LazyTagResolver.append(base, new CachingTagResolver("delete", (a, c) -> Tag.selfClosingInserting(modDeleteComp)));
            }
            moderatorDeleteResolvers[i] = base;
            moderatorDeleteAdvResolvers[i] = LazyTagResolver.append(advStripMissing, base);
        }
    }

    // ==================== GROUP 1: FLECTONEPULSE WORKLOADS ====================

    @Benchmark
    public Component adventure_pulseGlobalChat() {
        return adventure.deserialize(PULSE_GLOBAL_CHAT, globalChatAdvResolver);
    }

    @Benchmark
    public Component flectone_pulseGlobalChat() {
        return fmm.deserialize(PULSE_GLOBAL_CHAT, globalChatResolver, removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_pulseDisplayName() {
        return adventure.deserialize(PULSE_DISPLAY_NAME, displayNameAdvResolver);
    }

    @Benchmark
    public Component flectone_pulseDisplayName() {
        return fmm.deserialize(PULSE_DISPLAY_NAME, displayNameResolver, removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_pulsePlayerlistTab() {
        return adventure.deserialize(PULSE_PLAYERLIST_TAB, playerlistAdvResolver);
    }

    @Benchmark
    public Component flectone_pulsePlayerlistTab() {
        return fmm.deserialize(PULSE_PLAYERLIST_TAB, playerlistResolver, removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_pulseBanlistCustomClick() {
        return adventure.deserialize(PULSE_BANLIST_LINE, banlistAdvResolver);
    }

    @Benchmark
    public Component flectone_pulseBanlistCustomClick() {
        return fmm.deserialize(PULSE_BANLIST_LINE, banlistResolver, customClickRemoveDisabledOpts);
    }

    @Benchmark
    public Component adventure_pulseAnimationFrames() {
        return adventure.deserialize(PULSE_ANIMATION_FRAMES[animIdxAdv++ % PULSE_ANIMATION_FRAMES.length]);
    }

    @Benchmark
    public Component flectone_pulseAnimationFrames() {
        return fmm.deserialize(PULSE_ANIMATION_FRAMES[animIdxFmm++ % PULSE_ANIMATION_FRAMES.length]);
    }

    @Benchmark
    public Component adventure_pulseStats() {
        return adventure.deserialize(PULSE_STATS, statsResolvers[statsIdxAdv++ % statsResolvers.length]);
    }

    @Benchmark
    public Component flectone_pulseStats() {
        return fmm.deserialize(PULSE_STATS, statsResolvers[statsIdxFmm++ % statsResolvers.length]);
    }

    @Benchmark
    public Component adventure_pulseTabFooter() {
        return adventure.deserialize(PULSE_TAB_FOOTER, tabFooterResolver);
    }

    @Benchmark
    public Component flectone_pulseTabFooter() {
        return fmm.deserialize(PULSE_TAB_FOOTER, tabFooterResolver, removeDisabledOpts);
    }

    // ==================== GROUP 2: TRAPS & DEOPTIMIZATIONS ====================

    @Benchmark
    public Component adventure_trapFcolorMultiTheme() {
        return adventure.deserialize(TRAP_COMPLEX_CHAT, fcolorThemeResolvers[themeIdxAdv++ % fcolorThemeResolvers.length]);
    }

    @Benchmark
    public Component flectone_trapFcolorMultiTheme() {
        return fmm.deserialize(TRAP_COMPLEX_CHAT, fcolorThemeResolvers[themeIdxFmm++ % fcolorThemeResolvers.length]);
    }

    @Benchmark
    public Component adventure_trapPolymorphicPrefix() {
        return adventure.deserialize(PULSE_PLAYERLIST_TAB, polymorphicPrefixAdvResolvers[prefixIdxAdv++ % polymorphicPrefixAdvResolvers.length]);
    }

    @Benchmark
    public Component flectone_trapPolymorphicPrefix() {
        return fmm.deserialize(PULSE_PLAYERLIST_TAB, polymorphicPrefixResolvers[prefixIdxFmm++ % polymorphicPrefixResolvers.length], removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_trapMixedClientOptions() {
        return adventure.deserialize(PULSE_DELETE_BUTTON, deleteButtonResolver);
    }

    @Benchmark
    public Component flectone_trapMixedClientOptions() {
        return fmm.deserialize(PULSE_DELETE_BUTTON, deleteButtonResolver, mixedClientOptions[clientOptIdxFmm++ & 1]);
    }

    @Benchmark
    public Component adventure_trapOccasionalShadow() {
        int i = shadowIdxAdv++;
        return (i % 100) == 0
                ? adventure.deserialize(TRAP_STYLED_CHAT, shadowGrayResolver)
                : adventure.deserialize(TRAP_STYLED_CHAT);
    }

    @Benchmark
    public Component flectone_trapOccasionalShadow() {
        int i = shadowIdxFmm++;
        return (i % 100) == 0
                ? fmm.deserialize(TRAP_STYLED_CHAT, shadowGrayResolver)
                : fmm.deserialize(TRAP_STYLED_CHAT);
    }

    @Benchmark
    public Component adventure_trapClickPreProcessToggle() {
        return adventure.deserialize(TRAP_CLICK_TOGGLE, clickToggleResolvers[clickIdxAdv++ & 1]);
    }

    @Benchmark
    public Component flectone_trapClickPreProcessToggle() {
        return fmm.deserialize(TRAP_CLICK_TOGGLE, clickToggleResolvers[clickIdxFmm++ & 1]);
    }

    @Benchmark
    public Component adventure_trapMegamorphicTagFlip() {
        return adventure.deserialize(TRAP_TAG_FLIP, tagKindFlipResolvers[flipIdxAdv++ & 3]);
    }

    @Benchmark
    public Component flectone_trapMegamorphicTagFlip() {
        return fmm.deserialize(TRAP_TAG_FLIP, tagKindFlipResolvers[flipIdxFmm++ & 3]);
    }

    @Benchmark
    public Component adventure_trapModeratorDelete() {
        return adventure.deserialize(PULSE_GLOBAL_CHAT, moderatorDeleteAdvResolvers[modIdxAdv++ % moderatorDeleteAdvResolvers.length]);
    }

    @Benchmark
    public Component flectone_trapModeratorDelete() {
        return fmm.deserialize(PULSE_GLOBAL_CHAT, moderatorDeleteResolvers[modIdxFmm++ % moderatorDeleteResolvers.length], removeDisabledOpts);
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.US);

        Options options = new OptionsBuilder()
                .include(FlectonePulseWorkloadBenchmark.class.getSimpleName())
                .addProfiler(GCProfiler.class)
                .build();

        Collection<RunResult> results = new Runner(options).run();
        printSummaryTable(results);
    }

    private static void printSummaryTable(Collection<RunResult> results) {
        Map<String, String> scenarios = new LinkedHashMap<>();
        scenarios.put("pulseGlobalChat", "Pulse: global chat (removeDisabled)");
        scenarios.put("pulseDisplayName", "Pulse: display_name (hover+click+pp)");
        scenarios.put("pulsePlayerlistTab", "Pulse: tab playerlist (world+fcolor)");
        scenarios.put("pulseBanlistCustomClick", "Pulse: banlist (customClick+2xHover)");
        scenarios.put("pulseAnimationFrames", "Pulse: animation (13 hex frames)");
        scenarios.put("pulseStats", "Pulse: stats (5 dynamic placeholders)");
        scenarios.put("pulseTabFooter", "Pulse: tab footer (replacement:tps)");
        scenarios.put("trapFcolorMultiTheme", "Trap: 6x fcolor themes (T2->T1)");
        scenarios.put("trapPolymorphicPrefix", "Trap: polymorphic <prefix> (70/20/10)");
        scenarios.put("trapMixedClientOptions", "Trap: mixed customClick on/off (50/50)");
        scenarios.put("trapOccasionalShadow", "Trap: 1% shadowed <gray> outlier");
        scenarios.put("trapClickPreProcessToggle", "Trap: <click> arg Ins/PreProcess 50/50");
        scenarios.put("trapMegamorphicTagFlip", "Trap: megamorphic 4-way tag flip");
        scenarios.put("trapModeratorDelete", "Trap: moderator <delete> 10%/90%");

        Map<String, Double> nsScores = new LinkedHashMap<>();
        Map<String, Double> allocScores = new LinkedHashMap<>();

        for (RunResult runResult : results) {
            String fullName = runResult.getParams().getBenchmark();
            String methodName = fullName.substring(fullName.lastIndexOf('.') + 1);
            nsScores.put(methodName, runResult.getPrimaryResult().getScore());

            Result<?> alloc = runResult.getSecondaryResults().get("gc.alloc.rate.norm");
            allocScores.put(methodName, alloc != null ? alloc.getScore() : 0.0);
        }

        System.out.printf("%nFlectonePulse & Trap JMH Summary | Java %s (%s) | %s (%d cores)%n%n",
                System.getProperty("java.version"),
                System.getProperty("java.vm.name"),
                System.getProperty("os.name"),
                Runtime.getRuntime().availableProcessors());

        String header = String.format("| %-40s | %17s | %18s | %9s | %16s | %17s | %11s |",
                "Scenario", "Adventure (ns/op)", "FlectoneMM (ns/op)", "CPU Diff", "Adventure (B/op)", "FlectoneMM (B/op)", "Memory Diff");
        String divider = String.format("| %-40s | %17s | %18s | %9s | %16s | %17s | %11s |",
                "-".repeat(40), "-".repeat(16) + ":", "-".repeat(17) + ":", "-".repeat(8) + ":",
                "-".repeat(15) + ":", "-".repeat(16) + ":", "-".repeat(10) + ":");
        System.out.println(header);
        System.out.println(divider);

        for (Map.Entry<String, String> entry : scenarios.entrySet()) {
            String key = entry.getKey();
            String label = entry.getValue();

            double advNs = nsScores.getOrDefault("adventure_" + key, 0.0);
            double fmmNs = nsScores.getOrDefault("flectone_" + key, 0.0);
            double advB = allocScores.getOrDefault("adventure_" + key, 0.0);
            double fmmB = allocScores.getOrDefault("flectone_" + key, 0.0);

            double cpuPct = advNs > 0 ? ((fmmNs - advNs) / advNs) * 100.0 : 0.0;
            double memPct = advB > 0 ? ((fmmB - advB) / advB) * 100.0 : 0.0;

            System.out.printf("| %-40s | %17s | %18s | %9s | %16s | %17s | %11s |%n",
                    label,
                    String.format("%,.0f ns", advNs),
                    String.format("%,.0f ns", fmmNs),
                    String.format("%+.1f%%", cpuPct),
                    String.format("%,.0f B", advB),
                    String.format("%,.0f B", fmmB),
                    String.format("%+.1f%%", memPct));
        }
    }

}
