package net.flectone.minimessage.benchmark;

import net.flectone.minimessage.FlectoneMiniMessage;
import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.converter.LegacyColorConverter;
import net.flectone.minimessage.tag.CachingTagResolver;
import net.flectone.minimessage.tag.LazyTagResolver;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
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

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Extreme & chaotic real-world {@code FlectonePulse} config-combination JMH suite discovered
 * from auditing the {@code Flectone/FlectonePulse} repository:
 *
 * <ul>
 *   <li>Production {@code tags(TagResolver.empty())} with {@code StandardTagIndex.bundle(...)} in {@code extraResolver}</li>
 *   <li>Java vs Bedrock/Geyser {@code BEDROCK_GRADIENT_TAG} ownership flips on shared templates</li>
 *   <li>5 per-rank permission tag subsets hitting the same chat macro</li>
 *   <li>8×8 pixel-art greeting (64 unclosed hex tags), {@code /whois} 6× hover+click+sprite row, {@code /poll} 24-deep unclosed stack, {@code /minesweeper} 9×9 grid (~500 ops, 0% cache hit)</li>
 *   <li>Structural {@code <fcolor>} flips (unclosed gradient / simple hex / multi-tag / rainbow / Bedrock / empty)</li>
 *   <li>{@code geolocate} 19× unclosed gradient chain with {@code preserveOpenColorTags} toggling</li>
 *   <li>InteractiveChat {@code <chat=UUID:...>} lexer soup + multi-arg quoted {@code <replacement>} + recursive builds</li>
 *   <li>Random-UUID {@code <delete>} / {@code <translation>} cache thrashing</li>
 *   <li>19-tag modern Adventure kitchen sink ({@code <shadow>}, {@code <font>}, {@code <pride>}, {@code <transition>}, {@code <rainbow>}, {@code <insert>}, {@code <lang>}, {@code <key>})</li>
 *   <li>Worst-case "admin chaos" legacy + hex + broken HTML + stray closers + all 5 {@code RenderOptions} hooks</li>
 *   <li>{@code UniformModule} {@code convertComponent} on deep nested 5-level {@code Component} trees</li>
 * </ul>
 *
 * <p>Run via {@code ./gradlew chaosBenchmark}.</p>
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 350, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 4, time = 350, timeUnit = TimeUnit.MILLISECONDS)
@Fork(value = 1, jvmArgs = {"-Xms512m", "-Xmx512m"})
@State(Scope.Benchmark)
public class FlectonePulseChaosBenchmark {

    // 1. Production PlatformInjector (tags=empty) + default unclosed gradient <fcolor>
    static final String EMPTY_DEFAULT_CHAT =
            "<delete><display_name> <world>»<fcolor:4> <message><reset><translation>";

    // 2. Java vs Bedrock cross-play template
    static final String JAVA_BEDROCK_EVENT =
            "<gradient:#ff0080:#7928ca:#00d4ff><b><hover:show_text:'<gradient:#ffd700:#ff6b6b>Click to msg <player>'>"
                    + "<white><player_head_or:''></white>[EVENT] <player> joined!</hover></b></gradient>";

    // 3. 5-rank permission bundle macro
    static final String FIVE_RANK_MACRO =
            "<gradient:#ff5555:#ffaa00><b>[Shop]</b></gradient> <aqua>Selling <rainbow>Elytra</rainbow> "
                    + "<hover:show_text:'<green>TP to warp'><click:run_command:'/warp shop'><u>[Click]</u></click></hover>";

    // 4. Greeting 8x8 pixel-art (64 unclosed hex tags + 8 <br> + unclosed gradient <fcolor:1>)
    static final String GREETING_8X8 =
            "<br><#3b2818>█<#4a321e>█<#523822>█<#4a321e>█<#3b2818>█<#4a321e>█<#523822>█<#3b2818>█"
                    + "<br><#4a321e>█<#d9a679>█<#e0b084>█<#d9a679>█<#d9a679>█<#e0b084>█<#d9a679>█<#4a321e>█"
                    + "<br><#3b2818>█<#e0b084>█<#ffffff>█<#3b5bdb>█<#3b5bdb>█<#ffffff>█<#e0b084>█<#3b2818>█"
                    + "<br><#4a321e>█<#d9a679>█<#e0b084>█<#c68c5c>█<#c68c5c>█<#e0b084>█<#d9a679>█<#4a321e>█"
                    + "<br><#3b2818>█<#d9a679>█<#c68c5c>█<#7a4b2a>█<#7a4b2a>█<#c68c5c>█<#d9a679>█<#3b2818>█  <fcolor:1>Hello,"
                    + "<br><#4a321e>█<#d9a679>█<#7a4b2a>█<#b87b56>█<#b87b56>█<#7a4b2a>█<#d9a679>█<#4a321e>█  <nickname>"
                    + "<br><#3b2818>█<#523822>█<#7a4b2a>█<#7a4b2a>█<#7a4b2a>█<#7a4b2a>█<#523822>█<#3b2818>█"
                    + "<br><#2b1d11>█<#3b2818>█<#4a321e>█<#523822>█<#523822>█<#4a321e>█<#3b2818>█<#2b1d11>█<br>";

    // 5. /whois mega interactive action row (6x hover+click+color+sprite_or + nested PreProcess <online>)
    static final String WHOIS_ACTION_ROW =
            "<fcolor:1><online>"
                    + "<hover:show_text:\"<color:#9955FF>View playtime\"><click:run_command:\"/online total Griefer42\"><color:#9955FF><sprite_or:\"[PLAYTIME]\":gui:container/crafter/disabled_slot></color></click></hover>"
                    + "<hover:show_text:\"<color:#00FFCC>View geolocation\"><click:run_command:\"/geolocate 1.2.3.4\"><color:#00FFCC><sprite_or:\"[GEOLOCATION]\":gui:container/crafter/disabled_slot></color></click></hover>"
                    + "<hover:show_text:\"<color:#00FF00>View whitelist\"><click:run_command:\"/whitelist list Griefer42\"><color:#00FF00><sprite_or:\"[WHITELIST]\":gui:container/crafter/disabled_slot></color></click></hover>"
                    + "<hover:show_text:\"<color:#FFEE00>View warnings\"><click:run_command:\"/warnlist Griefer42\"><color:#FFEE00><sprite_or:\"[WARNINGS]\":gui:container/crafter/disabled_slot></color></click></hover>"
                    + "<hover:show_text:\"<color:#FF8800>View mutes\"><click:run_command:\"/mutelist Griefer42\"><color:#FF8800><sprite_or:\"[MUTES]\":gui:container/crafter/disabled_slot></color></click></hover>"
                    + "<hover:show_text:\"<color:#FF0000>View bans\"><click:run_command:\"/banlist Griefer42\"><color:#FF0000><sprite_or:\"[BANS]\":gui:container/crafter/disabled_slot></color></click></hover>"
                    + "<target_0>";

    // 6. /poll 8-option broadcast with UNCLOSED <hover>/<click>/<color> stack (depth 24+)
    static final String POLL_UNCLOSED_8 = buildPollTemplate(8);

    // 8. Chatcolor structural <fcolor> flip (6 structural profiles)
    static final String CHATCOLOR_PREVIEW =
            "<br><color:#98FB98>│ Your colors: <br><color:#98FB98>│ <fcolor:1>(local) <fcolor:2><nickname><fcolor:3>: hello world! "
                    + "<br><color:#98FB98>│ <fcolor:1>(global) <fcolor:2><nickname><fcolor:4>: hello world! <br>";

    // 9. Geolocate 19 unclosed <gradient>/<fcolor> swaps + preserveOpenColorTags toggle
    static final String GEOLOCATE_19_GRADIENTS =
            "<gradient:#70C7EF:#37B1F2>Geolocation for <target>"
                    + "<br><fcolor:1>Country: <fcolor:2><country>"
                    + "<br><fcolor:1>Region: <fcolor:2><region_name>"
                    + "<br><fcolor:1>City: <fcolor:2><city>"
                    + "<br><fcolor:1>Timezone: <fcolor:2><timezone>"
                    + "<br><fcolor:1>Current time (UTC): <fcolor:2><current_time>"
                    + "<br><fcolor:1>Mobile connection: <fcolor:2><mobile>"
                    + "<br><fcolor:1>VPN: <fcolor:2><proxy>"
                    + "<br><fcolor:1>Hosting: <fcolor:2><hosting>"
                    + "<br><fcolor:1>IP: <fcolor:2><query> ";

    // 12. 19-tag modern Adventure kitchen sink
    static final String KITCHEN_SINK_19 =
            "<shadow:#00000080><font:minecraft:uniform><pride:trans>★</pride> "
                    + "<transition:#ff5555:#55ff55:#5555ff:0.35><b>SEASON 9</b></transition> "
                    + "<rainbow:!2>EVENT</rainbow> <insert:\"/warp event\">"
                    + "<click:open_url:\"https://flectone.net/pulse/\">"
                    + "<hover:show_text:\"<shadow:#220044ff><lang:key.jump> <key:key.inventory><br><fcolor:2><replacement:online> online\">"
                    + "<fcolor:1>Press [<key:key.use>] to join!</hover></click></insert></font></shadow>";

    // 13. Worst-case "admin chaos" legacy + hex + broken HTML + stray closers + all 5 hooks
    static final String ADMIN_IDIOT_CHAOS =
            "<delete><white><player_head_or:''></white><gradient:#ff0000:#ffaa00:#00ff00:#00aaff>"
                    + "<rainbow:2>&l&o<prefix></rainbow>"
                    + "<hover:show_text:\"&x&F&F&0&0&8&8&l★ <fcolor:1>%vault_rank% <nickname><br>&#33FFAAHP: &c20♥ "
                    + "<lang:'entity.minecraft.player'><br><color:#ff0000>Click to PM!</color:#ff0000></br>\">"
                    + "<click:run_command:\"/msg <player> hello\">"
                    + "<#ff1111><#ff6600><#ffff00><#00ff00><#00ccff><fcolor:2><stream><afk><mute><nickname><suffix>"
                    + "</click></hover></gradient> <world>» <color is=\"#be1717\"><fcolor:4>&r&7<message>"
                    + "</reset></br></fcolor></click></hover><translation>";

    private static final Set<String> REPLACEMENT_TAGS = Set.of(
            "delete", "display_name", "world", "fcolor", "message", "translation",
            "player_head_or", "sprite_or", "prefix", "stream", "nickname", "afk", "mute",
            "suffix", "player", "replacement", "online", "padding", "swear", "question"
    );
    private static final Predicate<String> REMOVE_MISSING_TAGS = REPLACEMENT_TAGS::contains;
    private static final Tag EMPTY_TAG = Tag.selfClosingInserting(Component.empty());

    private static final Key CLICK_KEY = Key.key("flectonepulse", "command");
    private static final Function<String, ClickEvent<?>> CUSTOM_CLICK_HANDLER = command -> ClickEvent.custom(
            CLICK_KEY,
            BinaryTagHolder.binaryTagHolder("{command:\"" + command.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}")
    );

    private static final TagResolver BEDROCK_GRADIENT_TAG = TagResolver.resolver("gradient", (args, ctx) -> {
        Tag.Argument first = args.peek();
        if (first == null) return EMPTY_TAG;
        TextColor color = TextColor.fromHexString(first.value());
        return color != null ? Tag.styling(color) : EMPTY_TAG;
    });

    // Engines (matching real FlectonePulse PlatformInjector: tags = TagResolver.empty()!)
    private MiniMessage advEmpty;
    private FlectoneMiniMessage fmmPulse;
    private FlectoneMiniMessage fmmDefault;

    private TagResolver javaStandardBundle;
    private TagResolver bedrockStandardBundle;
    private TagResolver advStripMissing;

    private RenderOptions removeDisabledOpts;
    private RenderOptions customClickRemoveDisabledOpts;
    private RenderOptions preserveOpenRemoveDisabledOpts;
    private RenderOptions customClickOnlyOpts;
    private RenderOptions allHooksLegacyOpts;
    private RenderOptions legacyOnlyOpts;

    // Per-scenario resolvers & rotating inputs
    private TagResolver emptyDefaultChatRes, emptyDefaultChatAdv;
    private TagResolver[] javaBedrockRes, javaBedrockAdv;
    private TagResolver[] fiveRankRes;
    private RenderOptions[] fiveRankOpts;
    private TagResolver greetingRes, greetingAdv;
    private TagResolver whoisRes, whoisAdv;
    private TagResolver pollRes, pollAdv;
    private String[] minesweeperBoards;
    private TagResolver minesweeperRes, minesweeperAdv;
    private TagResolver[] fcolorFlipRes, fcolorFlipAdv;
    private TagResolver geolocateRes, geolocateAdv;
    private RenderOptions[] geolocateOpts;
    private String[] interactiveChatMsgs;
    private TagResolver interactiveChatRes, interactiveChatAdv;
    private String[] randomUuidDeletes;
    private TagResolver randomUuidRes, randomUuidAdv;
    private TagResolver kitchenSinkRes, kitchenSinkAdv;
    private TagResolver adminChaosRes, adminChaosAdv;
    private Component deepNestedTree;
    private TagResolver uniformRes;

    private int jbAdv, jbFmm;
    private int rankAdv, rankFmm;
    private int msAdv, msFmm;
    private int flipAdv, flipFmm;
    private int geoAdv, geoFmm;
    private int icAdv, icFmm;
    private int uuidAdv, uuidFmm;

    @Setup
    public void setup() {
        advEmpty = MiniMessage.builder().tags(TagResolver.empty()).build();
        fmmPulse = FlectoneMiniMessage.builder().tags(TagResolver.empty()).build();
        fmmDefault = FlectoneMiniMessage.builder().build();

        javaStandardBundle = StandardTagIndex.bundle(
                StandardTags.hoverEvent(), StandardTags.clickEvent(), StandardTags.color(),
                StandardTags.keybind(), StandardTags.translatable(), StandardTags.translatableFallback(),
                StandardTags.insertion(), StandardTags.font(), StandardTags.decorations(),
                StandardTags.gradient(), StandardTags.rainbow(), StandardTags.reset(),
                StandardTags.newline(), StandardTags.transition(), StandardTags.selector(),
                StandardTags.score(), StandardTags.nbt(), StandardTags.pride(), StandardTags.shadowColor()
        );
        bedrockStandardBundle = StandardTagIndex.bundle(
                StandardTags.hoverEvent(), StandardTags.clickEvent(), StandardTags.color(),
                StandardTags.keybind(), StandardTags.translatable(), StandardTags.translatableFallback(),
                StandardTags.insertion(), StandardTags.font(), StandardTags.decorations(),
                BEDROCK_GRADIENT_TAG, StandardTags.rainbow(), StandardTags.reset(),
                StandardTags.newline(), StandardTags.transition(), StandardTags.selector(),
                StandardTags.score(), StandardTags.nbt(), StandardTags.pride(), StandardTags.shadowColor()
        );

        advStripMissing = new TagResolver() {
            @Override
            public @Nullable Tag resolve(@NonNull String name, @NonNull ArgumentQueue arguments, @NonNull Context ctx) {
                return REMOVE_MISSING_TAGS.test(name) ? EMPTY_TAG : null;
            }

            @Override
            public boolean has(@NonNull String name) {
                return REMOVE_MISSING_TAGS.test(name);
            }
        };

        removeDisabledOpts = RenderOptions.builder()
                .ignoreStraySelfClosingTags(true)
                .removeMissingTags(REMOVE_MISSING_TAGS)
                .build();
        customClickRemoveDisabledOpts = RenderOptions.builder()
                .ignoreStraySelfClosingTags(true)
                .removeMissingTags(REMOVE_MISSING_TAGS)
                .runCommandClickHandler(CUSTOM_CLICK_HANDLER)
                .build();
        preserveOpenRemoveDisabledOpts = RenderOptions.builder()
                .preserveOpenColorTags(true)
                .ignoreStraySelfClosingTags(true)
                .removeMissingTags(REMOVE_MISSING_TAGS)
                .build();
        customClickOnlyOpts = RenderOptions.builder()
                .runCommandClickHandler(CUSTOM_CLICK_HANDLER)
                .build();
        allHooksLegacyOpts = RenderOptions.builder()
                .legacyColors(true)
                .preserveOpenColorTags(true)
                .ignoreStraySelfClosingTags(true)
                .removeMissingTags(REMOVE_MISSING_TAGS)
                .runCommandClickHandler(CUSTOM_CLICK_HANDLER)
                .build();
        legacyOnlyOpts = RenderOptions.builder()
                .legacyColors(true)
                .build();

        // 1. Production empty-defaultTags chat
        Component dispComp = Component.text("Flectone", TextColor.color(0x6BB6FF));
        Component worldStyle = Component.text("", TextColor.color(0x00A86B));
        Component chatMsg = Component.text("Hello real FlectonePulse production!");
        TagResolver defaultGradientFcolor = new CachingTagResolver("fcolor", (a, c) -> {
            String idx = a.hasNext() ? a.pop().value() : "1";
            return switch (idx) {
                case "1" -> Tag.preProcessParsed("<gradient:#A6D8FF:#8CC8FF>");
                case "2" -> Tag.preProcessParsed("<gradient:#6BB6FF:#4DA6FF>");
                case "3" -> Tag.preProcessParsed("<#A9A9A9>");
                default -> Tag.preProcessParsed("<#FFFAFA>");
            };
        });
        emptyDefaultChatRes = LazyTagResolver.of(new TagResolver[]{
                javaStandardBundle,
                new CachingTagResolver("display_name", (a, c) -> Tag.selfClosingInserting(dispComp)),
                new CachingTagResolver("world", (a, c) -> Tag.inserting(worldStyle)),
                defaultGradientFcolor,
                new CachingTagResolver("message", (a, c) -> Tag.inserting(chatMsg))
        });
        emptyDefaultChatAdv = LazyTagResolver.append(advStripMissing, emptyDefaultChatRes);

        // 2. Java (70%) vs Bedrock (30%) gradient flip
        TagResolver javaEventRes = LazyTagResolver.of(new TagResolver[]{
                javaStandardBundle,
                new CachingTagResolver("player_head_or", (a, c) -> Tag.inserting(Component.text("[HEAD] "))),
                new CachingTagResolver("player", (a, c) -> Tag.preProcessParsed("Alex"))
        });
        TagResolver bedrockEventRes = LazyTagResolver.of(new TagResolver[]{
                bedrockStandardBundle,
                new CachingTagResolver("player_head_or", (a, c) -> EMPTY_TAG),
                new CachingTagResolver("player", (a, c) -> Tag.preProcessParsed("Alex"))
        });
        javaBedrockRes = new TagResolver[10];
        javaBedrockAdv = new TagResolver[10];
        for (int i = 0; i < 10; i++) {
            javaBedrockRes[i] = i < 7 ? javaEventRes : bedrockEventRes;
            javaBedrockAdv[i] = LazyTagResolver.append(advStripMissing, javaBedrockRes[i]);
        }

        // 3. 5-rank permission bundles
        fiveRankRes = new TagResolver[]{
                StandardTagIndex.bundle(StandardTags.decorations()),
                StandardTagIndex.bundle(StandardTags.decorations(), StandardTags.color(), StandardTags.reset()),
                StandardTagIndex.bundle(StandardTags.decorations(), StandardTags.color(), StandardTags.reset(), StandardTags.gradient(), StandardTags.rainbow()),
                StandardTagIndex.bundle(StandardTags.decorations(), StandardTags.color(), StandardTags.reset(), BEDROCK_GRADIENT_TAG, StandardTags.rainbow()),
                javaStandardBundle
        };
        fiveRankOpts = new RenderOptions[]{RenderOptions.DEFAULT, customClickOnlyOpts};

        // 4. Greeting 8x8 pixel-art
        greetingRes = LazyTagResolver.of(new TagResolver[]{
                javaStandardBundle,
                defaultGradientFcolor,
                new CachingTagResolver("nickname", (a, c) -> Tag.preProcessParsed("TheFaser"))
        });
        greetingAdv = LazyTagResolver.append(advStripMissing, greetingRes);

        // 5. /whois mega action row (6x hover+click+sprite_or + nested PreProcess online)
        whoisRes = LazyTagResolver.of(new TagResolver[]{
                javaStandardBundle,
                defaultGradientFcolor,
                new CachingTagResolver("online", (a, c) -> Tag.preProcessParsed("<hover:show_text:\"<color:#98FB98>Online\"><white><sprite_or:\"☑\":gui:icon/ping_5></white></hover>")),
                new CachingTagResolver("sprite_or", (a, c) -> {
                    String fb = a.hasNext() ? a.pop().value() : "";
                    return fb.isEmpty() ? EMPTY_TAG : Tag.inserting(Component.text(fb + " "));
                }),
                new CachingTagResolver("target_0", (a, c) -> Tag.selfClosingInserting(Component.text("Griefer42", TextColor.color(0x6BB6FF))))
        });
        whoisAdv = LazyTagResolver.append(advStripMissing, whoisRes);

        // 6. /poll unclosed stack
        List<TagResolver> pollResolvers = new ArrayList<>();
        pollResolvers.add(javaStandardBundle);
        pollResolvers.add(new CachingTagResolver("message", (a, c) -> Tag.inserting(Component.text("Which boss should we add next?"))));
        for (int i = 0; i < 8; i++) {
            Component ans = Component.text("Option #" + (i + 1));
            pollResolvers.add(new CachingTagResolver("answer_" + i, (a, c) -> Tag.inserting(ans)));
        }
        pollRes = LazyTagResolver.of(pollResolvers.toArray(new TagResolver[0]));
        pollAdv = LazyTagResolver.append(advStripMissing, pollRes);

        // 7. /minesweeper 9x9 cold boards (~500 ops each, 0% cache hit)
        minesweeperBoards = new String[2048];
        for (int i = 0; i < minesweeperBoards.length; i++) {
            minesweeperBoards[i] = buildMinesweeperBoard(i);
        }
        minesweeperRes = LazyTagResolver.of(new TagResolver[]{
                javaStandardBundle,
                defaultGradientFcolor,
                new CachingTagResolver("padding", (a, c) -> {
                    int count = a.hasNext() ? a.pop().asInt().orElse(1) : 1;
                    return Tag.inserting(Component.text(" ".repeat(Math.min(count, 8))));
                })
        });
        minesweeperAdv = LazyTagResolver.append(advStripMissing, minesweeperRes);

        // 8. Structural <fcolor> flip (6 profiles)
        String[][] fcolorProfiles = {
                {"<gradient:#A6D8FF:#8CC8FF>", "<gradient:#6BB6FF:#4DA6FF>", "<#A9A9A9>", "<#FFFAFA>"},
                {"<#FF5555>", "<gold>", "<gray>", "<white>"},
                {"<bold><gold>", "<italic><aqua>", "<#CCCCCC>", "<#FFFFFF>"},
                {"<rainbow>", "<gradient:#ff00ff:#00ffff:#ffff00>", "<#A9A9A9>", "<white>"},
                {"<gradient:#A6D8FF:#8CC8FF>", "<gradient:#6BB6FF:#4DA6FF>", "<#A9A9A9>", "<#FFFAFA>"}, // Bedrock bundle!
                {"", "<#55FF55>", "", "<white>"}
        };
        fcolorFlipRes = new TagResolver[fcolorProfiles.length];
        fcolorFlipAdv = new TagResolver[fcolorProfiles.length];
        for (int i = 0; i < fcolorProfiles.length; i++) {
            String[] p = fcolorProfiles[i];
            TagResolver std = (i == 4) ? bedrockStandardBundle : javaStandardBundle;
            fcolorFlipRes[i] = LazyTagResolver.of(new TagResolver[]{
                    std,
                    new CachingTagResolver("fcolor", (a, c) -> {
                        int idx = a.hasNext() ? a.pop().asInt().orElse(1) : 1;
                        return Tag.preProcessParsed(p[Math.max(0, Math.min(3, idx - 1))]);
                    }),
                    new CachingTagResolver("nickname", (a, c) -> Tag.preProcessParsed("Player"))
            });
            fcolorFlipAdv[i] = LazyTagResolver.append(advStripMissing, fcolorFlipRes[i]);
        }

        // 9. Geolocate 19 unclosed gradients + preserveOpenColorTags toggle
        geolocateRes = LazyTagResolver.of(new TagResolver[]{
                javaStandardBundle,
                defaultGradientFcolor,
                new CachingTagResolver("target", (a, c) -> Tag.selfClosingInserting(Component.text("Player42"))),
                Placeholder.unparsed("country", "Germany"),
                Placeholder.unparsed("region_name", "Bavaria"),
                Placeholder.unparsed("city", "Munich"),
                Placeholder.unparsed("timezone", "Europe/Berlin"),
                Placeholder.unparsed("current_time", "12:34:56"),
                Placeholder.unparsed("mobile", "No"),
                Placeholder.unparsed("proxy", "No"),
                Placeholder.unparsed("hosting", "Yes"),
                Placeholder.unparsed("query", "198.51.100.42")
        });
        geolocateAdv = LazyTagResolver.append(advStripMissing, geolocateRes);
        geolocateOpts = new RenderOptions[]{removeDisabledOpts, preserveOpenRemoveDisabledOpts};

        // 10. InteractiveChat <chat=UUID:...> lexer soup + swear + multi-arg quoted replacement
        interactiveChatMsgs = new String[2048];
        for (int i = 0; i < interactiveChatMsgs.length; i++) {
            String u = new UUID(0x1122334455667788L, i).toString();
            interactiveChatMsgs[i] = "<chat=" + u + ":Hey> <chat=" + u + ":<mention:Admin>> <chat=" + u + ":look> "
                    + "<chat=" + u + ":at> <replacement:\"spoiler\":\"my \\\"secret\\\" <red>item #" + i + "</red>\":\"||secret||\"> "
                    + "<replacement:\"url\":\"https://flectone.net/p/" + i + "\":\"https://flectone.net/p/" + i + "\"> "
                    + "<swear:'badword" + (i & 7) + "'> <chat=" + u + ":gg!>";
        }
        interactiveChatRes = LazyTagResolver.of(new TagResolver[]{
                javaStandardBundle,
                new CachingTagResolver("mention", (a, c) -> {
                    String who = a.hasNext() ? a.pop().value() : "";
                    return who.equals("Admin")
                            ? Tag.selfClosingInserting(Component.text("@Admin", TextColor.color(0x6BB6FF)))
                            : Tag.preProcessParsed("@" + who);
                }),
                new CachingTagResolver("replacement", (a, c) -> {
                    String type = a.hasNext() ? a.pop().value() : "";
                    String val = a.hasNext() ? a.pop().value() : "";
                    if (type.equals("spoiler")) {
                        Component hidden = fmmPulse.deserialize(val, javaStandardBundle, RenderOptions.DEFAULT);
                        return Tag.selfClosingInserting(fmmPulse.deserialize("<hover:show_text:'<fcolor:2><val>'><fcolor:2>██████</hover>",
                                LazyTagResolver.of(new TagResolver[]{javaStandardBundle, defaultGradientFcolor, Placeholder.component("val", hidden)}),
                                removeDisabledOpts));
                    }
                    return Tag.selfClosingInserting(Component.text("[URL]", TextColor.color(0x6BB6FF)));
                }),
                new CachingTagResolver("swear", (a, c) -> {
                    String word = a.hasNext() ? a.pop().value() : "";
                    return Tag.selfClosingInserting(fmmPulse.deserialize("<hover:show_text:'<w>'>❤❤❤❤</hover>",
                            LazyTagResolver.of(new TagResolver[]{javaStandardBundle, Placeholder.unparsed("w", word)}),
                            removeDisabledOpts));
                })
        });
        interactiveChatAdv = LazyTagResolver.of(new TagResolver[]{
                javaStandardBundle,
                new CachingTagResolver("mention", (a, c) -> {
                    String who = a.hasNext() ? a.pop().value() : "";
                    return who.equals("Admin")
                            ? Tag.selfClosingInserting(Component.text("@Admin", TextColor.color(0x6BB6FF)))
                            : Tag.preProcessParsed("@" + who);
                }),
                new CachingTagResolver("replacement", (a, c) -> {
                    String type = a.hasNext() ? a.pop().value() : "";
                    String val = a.hasNext() ? a.pop().value() : "";
                    if (type.equals("spoiler")) {
                        Component hidden = advEmpty.deserialize(val, javaStandardBundle);
                        return Tag.selfClosingInserting(advEmpty.deserialize("<hover:show_text:'<fcolor:2><val>'><fcolor:2>██████</hover>",
                                LazyTagResolver.of(new TagResolver[]{javaStandardBundle, defaultGradientFcolor, Placeholder.component("val", hidden)})));
                    }
                    return Tag.selfClosingInserting(Component.text("[URL]", TextColor.color(0x6BB6FF)));
                }),
                new CachingTagResolver("swear", (a, c) -> {
                    String word = a.hasNext() ? a.pop().value() : "";
                    return Tag.selfClosingInserting(advEmpty.deserialize("<hover:show_text:'<w>'>❤❤❤❤</hover>",
                            LazyTagResolver.of(new TagResolver[]{javaStandardBundle, Placeholder.unparsed("w", word)})));
                })
        });

        // 11. Random-UUID <delete> & <translation> cache thrashing
        randomUuidDeletes = new String[4096];
        for (int i = 0; i < randomUuidDeletes.length; i++) {
            String u = new UUID(0xAABBCCDD11223344L, i).toString();
            if ((i & 1) == 0) {
                randomUuidDeletes[i] = "<color:#ff7171><hover:show_text:\"<color:#ff7171>Click to delete message\">"
                        + "<click:run_command:\"/deletemessage " + u + "\">[x] ";
            } else {
                randomUuidDeletes[i] = " <click:run_command:\"/translateto auto en_us " + u + "\">"
                        + "<hover:show_text:\"<fcolor:2>Translate message\"><fcolor:1><sprite_or:⇄:gui:icon/language>";
            }
        }
        randomUuidRes = LazyTagResolver.of(new TagResolver[]{
                javaStandardBundle,
                defaultGradientFcolor,
                new CachingTagResolver("sprite_or", (a, c) -> Tag.inserting(Component.text("⇄ ")))
        });
        randomUuidAdv = LazyTagResolver.append(advStripMissing, randomUuidRes);

        // 12. 19-tag kitchen sink
        kitchenSinkRes = LazyTagResolver.of(new TagResolver[]{
                javaStandardBundle,
                defaultGradientFcolor,
                new CachingTagResolver("replacement", (a, c) -> Tag.selfClosingInserting(Component.text("342", TextColor.color(0x6BB6FF))))
        });
        kitchenSinkAdv = LazyTagResolver.append(advStripMissing, kitchenSinkRes);

        // 13. Admin idiot chaos soup
        adminChaosRes = LazyTagResolver.of(new TagResolver[]{
                javaStandardBundle,
                new CachingTagResolver("player_head_or", (a, c) -> EMPTY_TAG),
                new CachingTagResolver("prefix", (a, c) -> Tag.preProcessParsed(
                        LegacyColorConverter.toMiniMessage("&#FFD700&l[GOD] <gradient:#ff00ff:#00ffff>VIP "))),
                defaultGradientFcolor,
                new CachingTagResolver(Set.of("nickname", "player"), (a, c) -> Tag.preProcessParsed("xX_Nagibator_2012_Xx")),
                new CachingTagResolver("world", (a, c) -> Tag.inserting(Component.text("", TextColor.color(0x98FB98)))),
                new CachingTagResolver("message", (a, c) -> Tag.inserting(Component.text("pls op me bro :3")))
        });
        adminChaosAdv = LazyTagResolver.append(advStripMissing, adminChaosRes);

        // 14. UniformModule convertComponent deep nested tree
        uniformRes = LazyTagResolver.of(new TagResolver[]{javaStandardBundle, defaultGradientFcolor});
        List<Component> deepSiblings = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            deepSiblings.add(Component.text("Clean sibling #" + i, NamedTextColor.GRAY));
        }
        deepSiblings.add(Component.text("§7[<#55FF55>Dragon Slayer§7]"));
        deepSiblings.add(Component.text("<fcolor:1>Score: &6&l9999"));
        Component deepBranch = Component.text("Root", NamedTextColor.WHITE)
                .append(Component.text("L1").append(Component.text("L2").children(deepSiblings)));
        Component playerArg = Component.text("", NamedTextColor.GOLD)
                .append(Component.text("Player"))
                .append(Component.text("&l&#FF5555[Owner] <gradient:#ff0000:#ffff00>Alex</gradient>"))
                .append(Component.translatable("chat.square_brackets", Component.text("§x§a§6§d§8§f§f&oLevel 99")));
        deepNestedTree = Component.translatable("chat.type.advancement.challenge", playerArg, deepBranch);
    }

    private static String buildPollTemplate(int options) {
        StringBuilder sb = new StringBuilder();
        sb.append("<br><color:#fce303>│ Poll #<b>14</b> is in progress <br>│ <message><reset> <color:#fce303><br>├─────────────<br>");
        for (int i = 0; i < options; i++) {
            sb.append("<color:#fce303>│ ").append(i + 1)
                    .append(" → <color:#4eff52><hover:show_text:\"<color:#4eff52>Vote for <bold><answer_").append(i)
                    .append(">\"><click:run_command:\"/poll vote 14 ").append(i).append("\"><answer_").append(i)
                    .append("> [👍]<br>");
        }
        return sb.toString();
    }

    private static String buildMinesweeperBoard(int seed) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("<br><padding:2><hover:show_text:\"<fcolor:1>Last move → ").append(seed % 9).append(' ').append((seed / 9) % 9)
                .append("<br>Click to copy seed\"><click:copy_to_clipboard:'").append(100000 + seed)
                .append("'><fcolor:2>🔑</click></hover> <fcolor:2>Minesweeper</fcolor> <color:#ff7171>💣 10</color> ")
                .append("<hover:show_text:\"<color:#ffb74d>Click to place flags\"><click:run_command:\"/ms flag\"><color:#ffb74d>⚑</color:#ffb74d></click></hover><br><br>");
        String[] nums = {"<color:#5b9bd5>①", "<color:#6aab73>②", "<color:#3cc4b0>③", "<color:#7b6fbe>④"};
        for (int r = 0; r < 9; r++) {
            sb.append("<padding:3><fcolor:1>| ");
            for (int c = 0; c < 9; c++) {
                int h = (r * 31 + c * 17 + seed) & 7;
                if (h < 3) {
                    sb.append(nums[h & 3]);
                } else {
                    sb.append("<fcolor:1><hover:show_text:\"<fcolor:1>Move ").append(r).append(' ').append(c)
                            .append("\"><click:run_command:\"/ms move ").append(r).append(' ').append(c)
                            .append("\">⓪</click></hover>");
                }
            }
            sb.append(" <fcolor:1>|<br>");
        }
        return sb.toString();
    }

    // Helper for Adventure baseline of convertComponent (recursive tree walk)
    private Component adventureConvertComponent(Component component, TagResolver resolver) {
        if (component instanceof TextComponent tc) {
            String content = tc.content();
            boolean dirty = content.indexOf('&') >= 0 || content.indexOf('§') >= 0 || content.indexOf('<') >= 0;
            Component base = dirty ? advEmpty.deserialize(LegacyColorConverter.toMiniMessage(content), resolver).applyFallbackStyle(tc.style()) : tc.children(List.of());
            List<Component> children = tc.children();
            if (children.isEmpty()) return base;
            List<Component> converted = new ArrayList<>(children.size());
            for (Component child : children) {
                converted.add(adventureConvertComponent(child, resolver));
            }
            return base.children(converted);
        }
        if (component instanceof TranslatableComponent tr) {
            List<net.kyori.adventure.text.TranslationArgument> args = tr.arguments();
            List<net.kyori.adventure.text.TranslationArgument> newArgs = new ArrayList<>(args.size());
            for (net.kyori.adventure.text.TranslationArgument arg : args) {
                if (arg.value() instanceof Component c) {
                    newArgs.add(net.kyori.adventure.text.TranslationArgument.component(adventureConvertComponent(c, resolver)));
                } else {
                    newArgs.add(arg);
                }
            }
            return tr.arguments(newArgs);
        }
        return component;
    }

    // ==================== 14 CHAOS BENCHMARKS ====================

    @Benchmark
    public Component adventure_emptyDefaultChat() {
        return advEmpty.deserialize(EMPTY_DEFAULT_CHAT, emptyDefaultChatAdv);
    }

    @Benchmark
    public Component flectone_emptyDefaultChat() {
        return fmmPulse.deserialize(EMPTY_DEFAULT_CHAT, emptyDefaultChatRes, removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_javaBedrockGradient() {
        return advEmpty.deserialize(JAVA_BEDROCK_EVENT, javaBedrockAdv[jbAdv++ % javaBedrockAdv.length]);
    }

    @Benchmark
    public Component flectone_javaBedrockGradient() {
        return fmmPulse.deserialize(JAVA_BEDROCK_EVENT, javaBedrockRes[jbFmm++ % javaBedrockRes.length], removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_fiveRankBundles() {
        return advEmpty.deserialize(FIVE_RANK_MACRO, fiveRankRes[rankAdv++ % fiveRankRes.length]);
    }

    @Benchmark
    public Component flectone_fiveRankBundles() {
        int i = rankFmm++;
        return fmmPulse.deserialize(FIVE_RANK_MACRO, fiveRankRes[i % fiveRankRes.length], fiveRankOpts[i & 1]);
    }

    @Benchmark
    public Component adventure_greeting8x8() {
        return advEmpty.deserialize(GREETING_8X8, greetingAdv);
    }

    @Benchmark
    public Component flectone_greeting8x8() {
        return fmmPulse.deserialize(GREETING_8X8, greetingRes, removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_whois6xHover() {
        return advEmpty.deserialize(WHOIS_ACTION_ROW, whoisAdv);
    }

    @Benchmark
    public Component flectone_whois6xHover() {
        return fmmPulse.deserialize(WHOIS_ACTION_ROW, whoisRes, customClickRemoveDisabledOpts);
    }

    @Benchmark
    public Component adventure_pollUnclosedStack() {
        return advEmpty.deserialize(POLL_UNCLOSED_8, pollAdv);
    }

    @Benchmark
    public Component flectone_pollUnclosedStack() {
        return fmmPulse.deserialize(POLL_UNCLOSED_8, pollRes, customClickRemoveDisabledOpts);
    }

    @Benchmark
    public Component adventure_minesweeper9x9Cold() {
        return advEmpty.deserialize(minesweeperBoards[msAdv++ % minesweeperBoards.length], minesweeperAdv);
    }

    @Benchmark
    public Component flectone_minesweeper9x9Cold() {
        return fmmPulse.deserialize(minesweeperBoards[msFmm++ % minesweeperBoards.length], minesweeperRes, customClickRemoveDisabledOpts);
    }

    @Benchmark
    public Component adventure_fcolorStructureFlip() {
        return advEmpty.deserialize(CHATCOLOR_PREVIEW, fcolorFlipAdv[flipAdv++ % fcolorFlipAdv.length]);
    }

    @Benchmark
    public Component flectone_fcolorStructureFlip() {
        return fmmPulse.deserialize(CHATCOLOR_PREVIEW, fcolorFlipRes[flipFmm++ % fcolorFlipRes.length], removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_geolocatePreserveOpen() {
        return advEmpty.deserialize(GEOLOCATE_19_GRADIENTS, geolocateAdv);
    }

    @Benchmark
    public Component flectone_geolocatePreserveOpen() {
        return fmmPulse.deserialize(GEOLOCATE_19_GRADIENTS, geolocateRes, geolocateOpts[geoFmm++ & 1]);
    }

    @Benchmark
    public Component adventure_interactiveChatSoup() {
        return advEmpty.deserialize(interactiveChatMsgs[icAdv++ % interactiveChatMsgs.length], interactiveChatAdv);
    }

    @Benchmark
    public Component flectone_interactiveChatSoup() {
        return fmmPulse.deserialize(interactiveChatMsgs[icFmm++ % interactiveChatMsgs.length], interactiveChatRes, RenderOptions.DEFAULT);
    }

    @Benchmark
    public Component adventure_randomUuidTrash() {
        return advEmpty.deserialize(randomUuidDeletes[uuidAdv++ % randomUuidDeletes.length], randomUuidAdv);
    }

    @Benchmark
    public Component flectone_randomUuidTrash() {
        return fmmPulse.deserialize(randomUuidDeletes[uuidFmm++ % randomUuidDeletes.length], randomUuidRes, customClickRemoveDisabledOpts);
    }

    @Benchmark
    public Component adventure_kitchenSink19() {
        return advEmpty.deserialize(KITCHEN_SINK_19, kitchenSinkAdv);
    }

    @Benchmark
    public Component flectone_kitchenSink19() {
        return fmmPulse.deserialize(KITCHEN_SINK_19, kitchenSinkRes, removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_adminIdiotChaos() {
        return advEmpty.deserialize(LegacyColorConverter.toMiniMessage(ADMIN_IDIOT_CHAOS), adminChaosAdv);
    }

    @Benchmark
    public Component flectone_adminIdiotChaos() {
        return fmmPulse.deserialize(ADMIN_IDIOT_CHAOS, adminChaosRes, allHooksLegacyOpts);
    }

    @Benchmark
    public Component adventure_uniformConvertTree() {
        return adventureConvertComponent(deepNestedTree, uniformRes);
    }

    @Benchmark
    public Component flectone_uniformConvertTree() {
        return fmmPulse.convertComponent(deepNestedTree, uniformRes, legacyOnlyOpts);
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.US);

        Options options = new OptionsBuilder()
                .include(FlectonePulseChaosBenchmark.class.getSimpleName())
                .addProfiler(GCProfiler.class)
                .build();

        Collection<RunResult> results = new Runner(options).run();
        printSummaryTable(results);
    }

    private static void printSummaryTable(Collection<RunResult> results) {
        Map<String, String> scenarios = new LinkedHashMap<>();
        scenarios.put("emptyDefaultChat", "Chaos 01: tags(empty) + gradient fcolor");
        scenarios.put("javaBedrockGradient", "Chaos 02: Java/Bedrock gradient flip");
        scenarios.put("fiveRankBundles", "Chaos 03: 5 rank permission bundles");
        scenarios.put("greeting8x8", "Chaos 04: 8x8 pixel-art (64 hex tags)");
        scenarios.put("whois6xHover", "Chaos 05: /whois 6x hover+click+sprite");
        scenarios.put("pollUnclosedStack", "Chaos 06: /poll 24-deep unclosed stack");
        scenarios.put("minesweeper9x9Cold", "Chaos 07: /minesweeper 9x9 (~500 ops)");
        scenarios.put("fcolorStructureFlip", "Chaos 08: 6-way <fcolor> structure flip");
        scenarios.put("geolocatePreserveOpen", "Chaos 09: 19x gradient + preserveOpen");
        scenarios.put("interactiveChatSoup", "Chaos 10: InteractiveChat+swear+spoiler");
        scenarios.put("randomUuidTrash", "Chaos 11: random-UUID delete/translate");
        scenarios.put("kitchenSink19", "Chaos 12: 19-tag Adventure kitchen sink");
        scenarios.put("adminIdiotChaos", "Chaos 13: admin legacy+brokenHTML+5hooks");
        scenarios.put("uniformConvertTree", "Chaos 14: Uniform convertComponent tree");

        Map<String, Double> nsScores = new LinkedHashMap<>();
        Map<String, Double> allocScores = new LinkedHashMap<>();

        for (RunResult runResult : results) {
            String fullName = runResult.getParams().getBenchmark();
            String methodName = fullName.substring(fullName.lastIndexOf('.') + 1);
            nsScores.put(methodName, runResult.getPrimaryResult().getScore());

            Result<?> alloc = runResult.getSecondaryResults().get("gc.alloc.rate.norm");
            allocScores.put(methodName, alloc != null ? alloc.getScore() : 0.0);
        }

        System.out.printf("%nFlectonePulse Chaos JMH Summary | Java %s (%s) | %s (%d cores)%n%n",
                System.getProperty("java.version"),
                System.getProperty("java.vm.name"),
                System.getProperty("os.name"),
                Runtime.getRuntime().availableProcessors());

        String header = String.format("| %-41s | %17s | %18s | %9s | %16s | %17s | %11s |",
                "Scenario", "Adventure (ns/op)", "FlectoneMM (ns/op)", "CPU Diff", "Adventure (B/op)", "FlectoneMM (B/op)", "Memory Diff");
        String divider = String.format("| %-41s | %17s | %18s | %9s | %16s | %17s | %11s |",
                "-".repeat(41), "-".repeat(16) + ":", "-".repeat(17) + ":", "-".repeat(8) + ":",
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

            System.out.printf("| %-41s | %17s | %18s | %9s | %16s | %17s | %11s |%n",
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
