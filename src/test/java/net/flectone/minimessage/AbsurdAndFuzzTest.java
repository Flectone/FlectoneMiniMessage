package net.flectone.minimessage;

import net.flectone.minimessage.tag.LazyTagResolver;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static net.flectone.minimessage.TestSupport.ALL_STANDARD_BUNDLE;
import static net.flectone.minimessage.TestSupport.ENGINE;
import static net.flectone.minimessage.TestSupport.PLAIN;
import static net.flectone.minimessage.TestSupport.assertMatchesAdventure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class AbsurdAndFuzzTest {

    @Test
    void deeplyNested100TagsAndMassiveRepeatedToggles() {
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            deep.append(i % 2 == 0 ? "<b>" : "<#112233>");
        }
        deep.append("CORE");
        for (int i = 99; i >= 0; i--) {
            deep.append(i % 2 == 0 ? "</b>" : "</#112233>");
        }
        assertMatchesAdventure(deep.toString());

        StringBuilder toggles = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            toggles.append(i % 3 == 0 ? "<red>a" : (i % 3 == 1 ? "<b>b</b>" : "<reset>c"));
        }
        assertMatchesAdventure(toggles.toString());
    }

    @Test
    void absurdCrossClosingAndBrokenSyntaxSoup() {
        assertMatchesAdventure("<b><i><u><st><obf><red>1</b>2</i>3</u>4</st>5</obf>6</red>7");
        assertMatchesAdventure("<<<<<<<<<<red>>>>>>>>>>");
        assertMatchesAdventure("<hover:show_text:'<hover:show_text:\"<hover:show_text:\\'deep\\'>mid</hover>\">top</hover>'>base</hover>");
        assertMatchesAdventure("<click:open_url:'https://a:b@c.com:8080/p?x=1:2&y=<>'>link</click>");
        assertMatchesAdventure("SELECT * FROM users WHERE age < 18 AND score > 100 AND name != '<admin>';");
        assertMatchesAdventure("{\"a\": \"<red>not json?\", \"b\": \"<3 >:( \\\\<blue>\"}");
        assertMatchesAdventure("<gradient:red:blue><rainbow><pride:trans><transition:red:green:0.5>chaos</transition></pride></rainbow></gradient>");
        assertMatchesAdventure("<color:#123456><color:#654321><color:#abcdef></color:#123456>after outer close");
        assertMatchesAdventure("\\\\\\\\\\\\\\<red>\\\\\\<blue>\\\\<green>\\<yellow><aqua>ok");
        assertMatchesAdventure("<red>'unclosed single <blue>\"unclosed double <green>still parsed");
    }

    @Test
    void realisticComplexChatLineWithAllFeaturesCombined() {
        TagResolver resolver = LazyTagResolver.of(new TagResolver[]{
                ALL_STANDARD_BUNDLE,
                TagResolver.resolver("fcolor", (args, ctx) -> {
                    int idx = args.hasNext() ? args.pop().asInt().orElse(1) : 1;
                    return switch (idx) {
                        case 1 -> Tag.preProcessParsed("<#A6D8FF>");
                        case 2 -> Tag.preProcessParsed("<gradient:#6BB6FF:#4DA6FF>");
                        default -> Tag.preProcessParsed("<#FFFAFA>");
                    };
                }),
                Placeholder.unparsed("player", "Flectone"),
                TagResolver.resolver("world", (args, ctx) -> Tag.inserting(ENGINE.deserialize("<color:#98FB98>", ALL_STANDARD_BUNDLE, RenderOptions.DEFAULT))),
                TagResolver.resolver("prefix", Tag.preProcessParsed("<#FFD700>[Admin] ")),
                TagResolver.resolver("message", Tag.selfClosingInserting(
                        ENGINE.deserialize("&aПривет! <gradient:#ff0000:#0000ff>Тест 🔥</gradient>", ALL_STANDARD_BUNDLE, RenderOptions.builder().legacyColors(true).build())
                ))
        });

        String template = "<hover:show_text:'<fcolor:2>Написать <player>'><click:suggest_command:'/msg <player> '><prefix><fcolor:2><player></click></hover> <world>»<fcolor:3> <message><reset>";
        Component comp = ENGINE.deserialize(template, resolver, RenderOptions.DEFAULT);
        assertNotNull(comp);
        assertEquals("[Admin] Flectone » Привет! Тест 🔥", PLAIN.serialize(comp));
    }

    @Test
    void deterministicDifferentialFuzzerAgainstAdventure() {
        Random rng = new Random(20261217L);
        String[] openTags = {
                "<red>", "<blue>", "<green>", "<#123456>", "<#AABBCC>", "<color:gold>", "<c:#ff00ff>",
                "<b>", "<i>", "<u>", "<st>", "<obf>", "<!b>", "<!i>", "<b:false>", "<i:true>",
                "<gradient:red:blue>", "<gradient:#ff0000:#00ff00:#0000ff:0.3>", "<gradient:white:black:-0.4>",
                "<rainbow>", "<rainbow:!3>", "<pride:trans>", "<pride:0.5>", "<pride:'intersex inclusive'>",
                "<transition:red:yellow:0.5>", "<reset>", "<br>", "<newline>",
                "<hover:show_text:'<red>tip'>", "<hover:show_text:'plain'>",
                "<click:suggest_command:'/msg '>", "<click:open_url:'https://a.b/c'>", "<click:copy_to_clipboard:'x:y'>",
                "<insert:'ins'>", "<font:uniform>", "<shadow:black:0.5>", "<!shadow>",
                "<lang:item.minecraft.apple>", "<key:key.jump>",
                "<unknown>", "<bad:arg>", "<#12345>", "<gradient:red>", "<!b:true>"
        };
        String[] closeTags = {
                "</red>", "</blue>", "</color>", "</c>", "</b>", "</i>", "</u>", "</st>", "</!b>",
                "</gradient>", "</rainbow>", "</pride>", "</transition>", "</hover>", "</click>",
                "</insert>", "</font>", "</shadow>", "</reset>", "</unknown>", "</br>"
        };
        String[] texts = {
                "hello", " world ", "A", "123", "Привет", "🔥✨", " <3 ", " >:( ",
                "\\<red>", "\\\\", "a:b", "   ", "test_text"
        };

        for (int i = 0; i < 300; i++) {
            int parts = 2 + rng.nextInt(10);
            StringBuilder sb = new StringBuilder();
            for (int p = 0; p < parts; p++) {
                int kind = rng.nextInt(10);
                if (kind < 4) {
                    sb.append(openTags[rng.nextInt(openTags.length)]);
                } else if (kind < 8) {
                    sb.append(texts[rng.nextInt(texts.length)]);
                } else {
                    sb.append(closeTags[rng.nextInt(closeTags.length)]);
                }
            }
            assertMatchesAdventure(sb.toString());
        }
    }

}
