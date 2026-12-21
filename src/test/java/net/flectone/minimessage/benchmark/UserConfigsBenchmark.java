package net.flectone.minimessage.benchmark;

import net.flectone.minimessage.FlectoneMiniMessage;
import net.flectone.minimessage.RenderOptions;
import net.flectone.minimessage.converter.LegacyColorConverter;
import net.flectone.minimessage.tag.CachingTagResolver;
import net.flectone.minimessage.tag.LazyTagResolver;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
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

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * JMH benchmark built verbatim from 10 previously untested real user templates extracted from
 * community {@code configs.zip} FlectonePulse YAML files (2024-2026).
 *
 * <p>Run via {@code ./gradlew userConfigsBenchmark}.</p>
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 350, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 4, time = 350, timeUnit = TimeUnit.MILLISECONDS)
@Fork(value = 1, jvmArgs = {"-Xms512m", "-Xmx512m"})
@State(Scope.Benchmark)
public class UserConfigsBenchmark {

    // 1. 2024-09-06 RU_RU.yml:47 — vanilla double angle brackets <<display_name>>
    static final String USER_DOUBLE_ANGLE_CHAT =
            "<world_prefix><<display_name>><fcolor:3> <message>";

    // 2. 2025-03-21 message.yml:598 — user typo unclosed <message at EOF + expanded PAPI legacy prefix
    static final String USER_UNCLOSED_EOF_PAPI =
            "&x&F&F&5&5&0&0&l[VIP] &7Alex<fcolor:3>: <message";

    // 3. 2025-11-09 ru_ru.yml:635 — negated <!shadow>...</!shadow> tab playerlist
    static final String USER_NEGATED_SHADOW_TAB =
            "<!shadow><player_head></!shadow><world_prefix>▋ <reset><vault_prefix><stream_prefix><fcolor:2><player><afk_suffix><vault_suffix>";

    // 4. 2026-06-27 en_us.yml:308 — broken find-and-replace click:run_localization.command + dotted tag name
    static final String USER_BROKEN_CLICK_ACTION =
            "<hover:show_text:\"<fcolor:1>Click to unmute <target>\"><click:run_localization.command:\"<localization.command>\"><color:#ff7171>☒ <target></click></hover> "
                    + "<fcolor:1><hover:show_text:\"<fcolor:1>ID: <id><br>Date: <date><br>Time: <time><br>Moderator: <moderator><br>Reason: <reason>\">[INFO]</hover>";

    // 5. 2026-06-27 en_us.yml:384 / 2026-12-20 ru_ru_4.yml:421 — nested tag-inside-tag-arg <sprite:<atlas>:<sprite>> + copy_to_clipboard
    static final String USER_NESTED_SPRITE_COPY =
            "<white><hover:show_text:\"<fcolor:1>Скопировать <fcolor:2><sprite>\">"
                    + "<click:copy_to_clipboard:'<sprite:<atlas>:<sprite>>'><sprite:<atlas>:<sprite>> ";

    // 6. 2025-03-21 message.yml:737 — nested dynamic <lang:<name>> & <lang:<type>> + deprecated </fcolor:2>
    static final String USER_NESTED_LANG_ENTITY =
            "<fcolor:2><hover:show_text:\"<fcolor:2><lang:<name>> <br><fcolor:1>Тип <fcolor:2><lang:<type>> <br><fcolor:1>Айди <fcolor:2><uuid>\"><lang:<name>></hover></fcolor:2>";

    // 7. 2025-03-21 message.yml:794 — unclosed <hover> wrapping closed <click:copy_to_clipboard:<seed>> + stray </fcolor:2>
    static final String USER_SEED_UNCLOSED_HOVER =
            "<fcolor:1>🌐 Ключ генератора: [<fcolor:2><hover:show_text:'<fcolor:2>Нажми, чтобы скопировать в буфер обмена'><click:copy_to_clipboard:<seed>><seed></click></fcolor:2>]";

    // 8. 2024-09-06 RU_RU.yml:56,90 — custom wrapper tag <url:...>...</url> + unclosed quote typo <image:"<message>>
    static final String USER_CUSTOM_URL_UNCLOSED_QUOTE =
            "<fcolor:1>◇ Сервер використовує <url:https://pulse.flectone.net><fcolor:2>FlectonePulse</url> :) <image:\"<message>><u>👨 Скін</u></image>";

    // 9. 2026-06-27 en_us.yml:980 / 2026-12-20 ru_ru_4.yml:1078 — 14 unclosed <fcolor> swaps + 6 indexed <argument:N>
    static final String USER_SPAWNPOINT_14_FCOLOR =
            "<fcolor:1>🛌 Установлена точка возрождения <fcolor:2><argument:0><fcolor:1>, <fcolor:2><argument:1><fcolor:1>, "
                    + "<fcolor:2><argument:2><fcolor:1> [<fcolor:2><argument:3><fcolor:1>, <fcolor:2><argument:4><fcolor:1>] "
                    + "для <fcolor:2><argument:5><fcolor:1> игроков";

    // 10. 2025-10-04 ru_ru.yml:149-165 — all 17 /chatsetting gradient color preview items cycling
    static final String[] USER_CHATSETTING_17_THEMES = {
            "<gradient:#70C7EF:#37B1F2>Стандартные цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!",
            "<gradient:#D4E4FF:#B8D2FF>Белые цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!",
            "<gradient:#B5B9BD:#9DA2A6>Светло-серые цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!",
            "<gradient:#4A5054:#3A3F42>Серые цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!",
            "<gradient:#17191A:#0D0E0F>Черные цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!",
            "<gradient:#7A5A40:#634A34>Коричневые цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!",
            "<gradient:#D63E3E:#C12B2B>Красные цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!",
            "<gradient:#FF8C00:#E67E00>Оранжевые цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!",
            "<gradient:#FFE83D:#FFD900>Желтые цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!",
            "<gradient:#8EE53F:#7ACC29>Лаймовые цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!",
            "<gradient:#4BB54B:#3AA33A>Зеленые цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!",
            "<gradient:#3ECFDF:#2AB7C9>Бирюзовые цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!",
            "<gradient:#6BB6FF:#4DA6FF>Голубые цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!",
            "<gradient:#3A75FF:#1F5AFF>Синие цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!",
            "<gradient:#A368C7:#8A4DBF>Фиолетовые цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!",
            "<gradient:#FF5CD9:#FF3DCF>Пурпурные цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!",
            "<gradient:#FF80B7:#FF66A6>Розовые цвета<br><fcolor:1>(local) <fcolor:2><player><fcolor:3>: привет мир! <br><fcolor:1>(global) <fcolor:2><player><fcolor:4>: привет мир!"
    };

    private static final Set<String> REPLACEMENT_TAGS = Set.of(
            "world_prefix", "display_name", "fcolor", "message", "player_head",
            "vault_prefix", "stream_prefix", "afk_suffix", "vault_suffix", "player", "sprite"
    );
    private static final Predicate<String> REMOVE_MISSING = REPLACEMENT_TAGS::contains;
    private static final Tag EMPTY_TAG = Tag.selfClosingInserting(Component.empty());

    private MiniMessage advEmpty;
    private FlectoneMiniMessage fmmPulse;

    private RenderOptions removeDisabledOpts;
    private RenderOptions legacyRemoveDisabledOpts;

    private TagResolver doubleAngleRes, doubleAngleAdv;
    private TagResolver unclosedEofRes, unclosedEofAdv;
    private TagResolver negatedShadowRes, negatedShadowAdv;
    private TagResolver brokenClickRes, brokenClickAdv;
    private TagResolver nestedSpriteRes, nestedSpriteAdv;
    private TagResolver nestedLangRes, nestedLangAdv;
    private TagResolver seedRes, seedAdv;
    private TagResolver customUrlRes, customUrlAdv;
    private TagResolver spawnpointRes, spawnpointAdv;
    private TagResolver chatsettingRes, chatsettingAdv;

    private int themeAdvIdx, themeFmmIdx;

    @Setup
    public void setup() {
        advEmpty = MiniMessage.builder().tags(TagResolver.empty()).build();
        fmmPulse = FlectoneMiniMessage.builder().tags(TagResolver.empty()).build();

        TagResolver javaStandard = StandardTagIndex.bundle(
                StandardTags.hoverEvent(), StandardTags.clickEvent(), StandardTags.color(),
                StandardTags.keybind(), StandardTags.translatable(), StandardTags.translatableFallback(),
                StandardTags.insertion(), StandardTags.font(), StandardTags.decorations(),
                StandardTags.gradient(), StandardTags.rainbow(), StandardTags.reset(),
                StandardTags.newline(), StandardTags.transition(), StandardTags.selector(),
                StandardTags.score(), StandardTags.nbt(), StandardTags.pride(), StandardTags.shadowColor()
        );

        TagResolver advStripMissing = new TagResolver() {
            @Override
            public @Nullable Tag resolve(@NonNull String name, @NonNull ArgumentQueue arguments, @NonNull Context ctx) {
                return REMOVE_MISSING.test(name) ? EMPTY_TAG : null;
            }

            @Override
            public boolean has(@NonNull String name) {
                return REMOVE_MISSING.test(name);
            }
        };

        removeDisabledOpts = RenderOptions.builder()
                .ignoreStraySelfClosingTags(true)
                .removeMissingTags(REMOVE_MISSING)
                .build();
        legacyRemoveDisabledOpts = RenderOptions.builder()
                .legacyColors(true)
                .ignoreStraySelfClosingTags(true)
                .removeMissingTags(REMOVE_MISSING)
                .build();

        TagResolver fcolorHex = new CachingTagResolver("fcolor", (a, c) -> {
            String idx = a.hasNext() ? a.pop().value() : "1";
            return switch (idx) {
                case "1" -> Tag.preProcessParsed("<#A6D8FF>");
                case "2" -> Tag.preProcessParsed("<#6BB6FF>");
                case "3" -> Tag.preProcessParsed("<#A9A9A9>");
                default -> Tag.preProcessParsed("<#FFFAFA>");
            };
        });
        TagResolver fcolorGrad = new CachingTagResolver("fcolor", (a, c) -> {
            String idx = a.hasNext() ? a.pop().value() : "1";
            return switch (idx) {
                case "1" -> Tag.preProcessParsed("<gradient:#A6D8FF:#8CC8FF>");
                case "2" -> Tag.preProcessParsed("<gradient:#6BB6FF:#4DA6FF>");
                case "3" -> Tag.preProcessParsed("<#A9A9A9>");
                default -> Tag.preProcessParsed("<#FFFAFA>");
            };
        });

        Component worldStyle = Component.text("", TextColor.color(0x00A86B));
        Component dispComp = Component.text("Steve", TextColor.color(0x6BB6FF));
        Component msgComp = Component.text("Привет всем на сервере!");

        // 1. Double angle <<display_name>>
        doubleAngleRes = LazyTagResolver.of(new TagResolver[]{
                javaStandard,
                new CachingTagResolver("world_prefix", (a, c) -> Tag.inserting(worldStyle)),
                new CachingTagResolver("display_name", (a, c) -> Tag.selfClosingInserting(dispComp)),
                fcolorHex,
                new CachingTagResolver("message", (a, c) -> Tag.inserting(msgComp))
        });
        doubleAngleAdv = LazyTagResolver.append(advStripMissing, doubleAngleRes);

        // 2. Unclosed <message at EOF + legacy PAPI prefix
        unclosedEofRes = LazyTagResolver.of(new TagResolver[]{javaStandard, fcolorHex});
        unclosedEofAdv = LazyTagResolver.append(advStripMissing, unclosedEofRes);

        // 3. Negated <!shadow>...</!shadow> tab playerlist
        negatedShadowRes = LazyTagResolver.of(new TagResolver[]{
                javaStandard,
                new CachingTagResolver("player_head", (a, c) -> Tag.selfClosingInserting(Component.text("[H] "))),
                new CachingTagResolver("world_prefix", (a, c) -> Tag.inserting(worldStyle)),
                fcolorGrad,
                new CachingTagResolver("player", (a, c) -> Tag.preProcessParsed("TheFaser"))
        });
        negatedShadowAdv = LazyTagResolver.append(advStripMissing, negatedShadowRes);

        // 4. Broken click:run_localization.command
        brokenClickRes = LazyTagResolver.of(new TagResolver[]{
                javaStandard,
                fcolorHex,
                new CachingTagResolver("target", (a, c) -> Tag.selfClosingInserting(Component.text("Griefer42"))),
                new CachingTagResolver("id", (a, c) -> Tag.selfClosingInserting(Component.text("77"))),
                new CachingTagResolver("date", (a, c) -> Tag.selfClosingInserting(Component.text("2026.06.27"))),
                new CachingTagResolver("time", (a, c) -> Tag.selfClosingInserting(Component.text("1h"))),
                new CachingTagResolver("moderator", (a, c) -> Tag.selfClosingInserting(Component.text("Admin"))),
                new CachingTagResolver("reason", (a, c) -> Tag.selfClosingInserting(Component.text("Spam")))
        });
        brokenClickAdv = LazyTagResolver.append(advStripMissing, brokenClickRes);

        // 5. Nested <sprite:<atlas>:<sprite>> inside copy_to_clipboard + open tag
        nestedSpriteRes = LazyTagResolver.of(new TagResolver[]{
                javaStandard,
                fcolorHex,
                new CachingTagResolver("atlas", (a, c) -> Tag.preProcessParsed("gui")),
                new CachingTagResolver("sprite", (a, c) -> {
                    if (!a.hasNext()) return Tag.preProcessParsed("icon/ping_5");
                    String atlas = a.pop().value();
                    String name = a.hasNext() ? a.pop().value() : "";
                    return Tag.inserting(Component.text("[" + atlas + ":" + name + "]"));
                })
        });
        nestedSpriteAdv = LazyTagResolver.append(advStripMissing, nestedSpriteRes);

        // 6. Nested <lang:<name>> & <lang:<type>> + deprecated </fcolor:2>
        nestedLangRes = LazyTagResolver.of(new TagResolver[]{
                javaStandard,
                fcolorHex,
                new CachingTagResolver("name", (a, c) -> Tag.preProcessParsed("entity.minecraft.zombie")),
                new CachingTagResolver("type", (a, c) -> Tag.preProcessParsed("entity.minecraft.zombie")),
                new CachingTagResolver("uuid", (a, c) -> Tag.preProcessParsed("550e8400-e29b-41d4-a716-446655440000"))
        });
        nestedLangAdv = LazyTagResolver.append(advStripMissing, nestedLangRes);

        // 7. /seed unclosed <hover> + closed <click:copy_to_clipboard:<seed>> + stray </fcolor:2>
        seedRes = LazyTagResolver.of(new TagResolver[]{
                javaStandard,
                fcolorHex,
                new CachingTagResolver("seed", (a, c) -> Tag.preProcessParsed("-4209876543210"))
        });
        seedAdv = LazyTagResolver.append(advStripMissing, seedRes);

        // 8. Custom wrapper <url:...>...</url> + unclosed quote <image:"<message>>
        customUrlRes = LazyTagResolver.of(new TagResolver[]{
                javaStandard,
                fcolorHex,
                new CachingTagResolver("url", (a, c) -> {
                    String href = a.hasNext() ? a.pop().value() : "https://flectone.net";
                    return Tag.styling(ClickEvent.openUrl(href));
                }),
                new CachingTagResolver("image", (a, c) -> Tag.styling(TextColor.color(0x6BB6FF))),
                new CachingTagResolver("message", (a, c) -> Tag.preProcessParsed("https://img.example/skin.png"))
        });
        customUrlAdv = LazyTagResolver.append(advStripMissing, customUrlRes);

        // 9. Spawnpoint 14 unclosed <fcolor> + 6 indexed <argument:0..5>
        String[] argVals = {"128", "64", "-256", "0.0", "90.0", "12"};
        spawnpointRes = LazyTagResolver.of(new TagResolver[]{
                javaStandard,
                fcolorHex,
                new CachingTagResolver("argument", (a, c) -> {
                    int idx = a.hasNext() ? a.pop().asInt().orElse(0) : 0;
                    String val = idx >= 0 && idx < argVals.length ? argVals[idx] : "";
                    return Tag.selfClosingInserting(Component.text(val));
                })
        });
        spawnpointAdv = LazyTagResolver.append(advStripMissing, spawnpointRes);

        // 10. 17 /chatsetting gradient color theme previews
        chatsettingRes = LazyTagResolver.of(new TagResolver[]{
                javaStandard,
                fcolorGrad,
                new CachingTagResolver("player", (a, c) -> Tag.preProcessParsed("Flectone"))
        });
        chatsettingAdv = LazyTagResolver.append(advStripMissing, chatsettingRes);
    }

    @Benchmark
    public Component adventure_doubleAngleChat() {
        return advEmpty.deserialize(USER_DOUBLE_ANGLE_CHAT, doubleAngleAdv);
    }

    @Benchmark
    public Component flectone_doubleAngleChat() {
        return fmmPulse.deserialize(USER_DOUBLE_ANGLE_CHAT, doubleAngleRes, removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_unclosedEofPapi() {
        return advEmpty.deserialize(LegacyColorConverter.toMiniMessage(USER_UNCLOSED_EOF_PAPI), unclosedEofAdv);
    }

    @Benchmark
    public Component flectone_unclosedEofPapi() {
        return fmmPulse.deserialize(USER_UNCLOSED_EOF_PAPI, unclosedEofRes, legacyRemoveDisabledOpts);
    }

    @Benchmark
    public Component adventure_negatedShadowTab() {
        return advEmpty.deserialize(USER_NEGATED_SHADOW_TAB, negatedShadowAdv);
    }

    @Benchmark
    public Component flectone_negatedShadowTab() {
        return fmmPulse.deserialize(USER_NEGATED_SHADOW_TAB, negatedShadowRes, removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_brokenClickAction() {
        return advEmpty.deserialize(USER_BROKEN_CLICK_ACTION, brokenClickAdv);
    }

    @Benchmark
    public Component flectone_brokenClickAction() {
        return fmmPulse.deserialize(USER_BROKEN_CLICK_ACTION, brokenClickRes, removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_nestedSpriteCopy() {
        return advEmpty.deserialize(USER_NESTED_SPRITE_COPY, nestedSpriteAdv);
    }

    @Benchmark
    public Component flectone_nestedSpriteCopy() {
        return fmmPulse.deserialize(USER_NESTED_SPRITE_COPY, nestedSpriteRes, removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_nestedLangEntity() {
        return advEmpty.deserialize(USER_NESTED_LANG_ENTITY, nestedLangAdv);
    }

    @Benchmark
    public Component flectone_nestedLangEntity() {
        return fmmPulse.deserialize(USER_NESTED_LANG_ENTITY, nestedLangRes, removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_seedUnclosedHover() {
        return advEmpty.deserialize(USER_SEED_UNCLOSED_HOVER, seedAdv);
    }

    @Benchmark
    public Component flectone_seedUnclosedHover() {
        return fmmPulse.deserialize(USER_SEED_UNCLOSED_HOVER, seedRes, removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_customUrlUnclosedQuote() {
        return advEmpty.deserialize(USER_CUSTOM_URL_UNCLOSED_QUOTE, customUrlAdv);
    }

    @Benchmark
    public Component flectone_customUrlUnclosedQuote() {
        return fmmPulse.deserialize(USER_CUSTOM_URL_UNCLOSED_QUOTE, customUrlRes, removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_spawnpoint14Fcolor() {
        return advEmpty.deserialize(USER_SPAWNPOINT_14_FCOLOR, spawnpointAdv);
    }

    @Benchmark
    public Component flectone_spawnpoint14Fcolor() {
        return fmmPulse.deserialize(USER_SPAWNPOINT_14_FCOLOR, spawnpointRes, removeDisabledOpts);
    }

    @Benchmark
    public Component adventure_chatsetting17Themes() {
        return advEmpty.deserialize(USER_CHATSETTING_17_THEMES[themeAdvIdx++ % USER_CHATSETTING_17_THEMES.length], chatsettingAdv);
    }

    @Benchmark
    public Component flectone_chatsetting17Themes() {
        return fmmPulse.deserialize(USER_CHATSETTING_17_THEMES[themeFmmIdx++ % USER_CHATSETTING_17_THEMES.length], chatsettingRes, removeDisabledOpts);
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.US);

        Options options = new OptionsBuilder()
                .include(UserConfigsBenchmark.class.getSimpleName())
                .addProfiler(GCProfiler.class)
                .build();

        Collection<RunResult> results = new Runner(options).run();
        printSummaryTable(results);
    }

    private static void printSummaryTable(Collection<RunResult> results) {
        Map<String, String> scenarios = new LinkedHashMap<>();
        scenarios.put("doubleAngleChat", "User 01: <<display_name>> vanilla chat");
        scenarios.put("unclosedEofPapi", "User 02: unclosed <message + PAPI legacy");
        scenarios.put("negatedShadowTab", "User 03: <!shadow>...</!shadow> tab");
        scenarios.put("brokenClickAction", "User 04: broken click:run_localization");
        scenarios.put("nestedSpriteCopy", "User 05: nested <sprite:<atlas>:<sprite>>");
        scenarios.put("nestedLangEntity", "User 06: nested <lang:<name>> + </fcolor:2>");
        scenarios.put("seedUnclosedHover", "User 07: unclosed hover + </fcolor:2>");
        scenarios.put("customUrlUnclosedQuote", "User 08: <url:...> + unclosed quote");
        scenarios.put("spawnpoint14Fcolor", "User 09: 14x <fcolor> + 6x <argument:N>");
        scenarios.put("chatsetting17Themes", "User 10: 17x /chatsetting gradient menu");

        Map<String, Double> nsScores = new LinkedHashMap<>();
        Map<String, Double> allocScores = new LinkedHashMap<>();

        for (RunResult runResult : results) {
            String fullName = runResult.getParams().getBenchmark();
            String methodName = fullName.substring(fullName.lastIndexOf('.') + 1);
            nsScores.put(methodName, runResult.getPrimaryResult().getScore());

            Result<?> alloc = runResult.getSecondaryResults().get("gc.alloc.rate.norm");
            allocScores.put(methodName, alloc != null ? alloc.getScore() : 0.0);
        }

        System.out.printf("%nReal User Configs JMH Summary | Java %s (%s) | %s (%d cores)%n%n",
                System.getProperty("java.version"),
                System.getProperty("java.vm.name"),
                System.getProperty("os.name"),
                Runtime.getRuntime().availableProcessors());

        String header = String.format("| %-43s | %17s | %18s | %9s | %16s | %17s | %11s |",
                "Scenario", "Adventure (ns/op)", "FlectoneMM (ns/op)", "CPU Diff", "Adventure (B/op)", "FlectoneMM (B/op)", "Memory Diff");
        String divider = String.format("| %-43s | %17s | %18s | %9s | %16s | %17s | %11s |",
                "-".repeat(43), "-".repeat(16) + ":", "-".repeat(17) + ":", "-".repeat(8) + ":",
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

            System.out.printf("| %-43s | %17s | %18s | %9s | %16s | %17s | %11s |%n",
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
