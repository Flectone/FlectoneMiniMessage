package net.flectone.minimessage;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static net.flectone.minimessage.TestSupport.assertMatchesAdventure;

class EscapingAndQuotingTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "plain text",
            "Привет мир! 12345 🔥🚀",
            "\\<red>escaped tag",
            "\\\\<red>literal backslash then red",
            "\\\\\\<red>backslash and escaped tag",
            "\\\\\\\\<red>two backslashes then red",
            "\\n\\t\\a\\z\\1\\:",
            "trailing\\",
            "\\",
            "\\\\",
            "<red>\\<blue>escaped inside color</red>",
            "<notvalid\\<red>escape inside invalid tag",
            "<hover:show_text:'a\\'b\\\\c'>escaped single quotes</hover>",
            "<hover:show_text:\"a\\\"b\\\\c\">escaped double quotes</hover>",
            "<hover:show_text:'{\"text\": \"json in single quotes\"}'>json hover</hover>",
            "<hover:show_text:\"it's fine in double quotes\">apostrophe</hover>",
            "<insert:'a\\:b'>colon escape in quotes</insert>",
            "<insert:a\\:b>unquoted backslash literal</insert>"
    })
    void escapingRules(String input) {
        assertMatchesAdventure(input);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<>",
            "</>",
            "<//>",
            "< >",
            "<red >",
            "< red>",
            "<3",
            "<3 <red>heart</red> <3",
            ">:(",
            ":+1:",
            "a < b > c",
            "a < b && c > d",
            "<<<red>>>",
            "<red<blue>nested open angle",
            "<not_a_tag 'unclosed quote> <red>hi</red>",
            "<not_a_tag \"unclosed quote> <red>hi</red>",
            "<unclosed '<red>inside quotes</red>",
            "<unclosed \"<red>inside quotes</red>",
            "<a::b> <tag:> <::>",
            "<div class=\"x\">html-like</div>",
            "<script>alert('xss')</script>",
            "<click:open_url:'https://a.com/x:y:z'>quoted url colons</click>",
            "<click:open_url:https://a.com/path/to/page>unquoted url</click>",
            "<hover:show_text:'a <3 b'>emoticon in hover</hover>"
    })
    void quotesMalformedAndEmoticons(String input) {
        assertMatchesAdventure(input);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<red><blue><green>unclosed cascade",
            "</red>stray close",
            "<red>a</blue>b</red>",
            "<b><i>cross close</b>still italic?</i>",
            "<red><b><u>one</b>two</u>three</red>",
            "<color:red>a</color:blue>b</color:red>",
            "<color:red>a</color>b",
            "<red><b></b></red>",
            "<red>a</red><red>b</red>",
            "<b>a</b><b>b</b>",
            "<b>a<i>b</i>c</b>",
            "<red>a<b>b<blue>c</blue>d</b>e</red>"
    })
    void tagClosingAndNesting(String input) {
        assertMatchesAdventure(input);
    }

}
