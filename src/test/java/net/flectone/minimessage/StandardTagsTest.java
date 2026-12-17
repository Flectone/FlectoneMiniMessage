package net.flectone.minimessage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static net.flectone.minimessage.TestSupport.assertMatchesAdventure;

class StandardTagsTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple",
            "gold", "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple",
            "yellow", "white", "grey", "dark_grey"
    })
    void namedColorsAllForms(String color) {
        assertMatchesAdventure("<" + color + ">hello</" + color + ">");
        assertMatchesAdventure("<" + color.toUpperCase() + ">hello</" + color.toUpperCase() + ">");
        assertMatchesAdventure("<color:" + color + ">hello</color:" + color + ">");
        assertMatchesAdventure("<colour:" + color + ">hello</colour>");
        assertMatchesAdventure("<c:" + color + ">hello</c:" + color + ">");
        assertMatchesAdventure("<" + color + "/>after");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<#000000>black</#000000>",
            "<#ffffff>white</#ffffff>",
            "<#A6D8FF>sky<#5494FF>blue",
            "<color:#929493>closed with arg</color:#929493>",
            "<color:#929493>mismatch close</color:#000001>still colored</color>",
            "<c:#12345>short hex allowed by adventure</c>",
            "<#1234567>too long hex",
            "<#gggggg>invalid hex",
            "<color>missing arg",
            "<color:>empty arg",
            "<color:notacolor>bad arg",
            "<color:#00A86B>",
            "<#00A86B><b>",
            "<red></red>",
            "<red></red><blue></blue>",
            "<b><red></red><blue></blue></b>",
            "<red>a<red>b</red>c</red>",
            "<red><blue>override</blue>back</red>"
    })
    void hexAndEdgeColorCases(String input) {
        assertMatchesAdventure(input);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "b", "bold", "i", "em", "italic", "u", "underlined", "st", "strikethrough", "obf", "obfuscated"
    })
    void allDecorationsAndNegations(String dec) {
        assertMatchesAdventure("<" + dec + ">on</" + dec + ">");
        assertMatchesAdventure("<" + dec + ":true>explicit true</" + dec + ">");
        assertMatchesAdventure("<" + dec + ":false>explicit false</" + dec + ">");
        assertMatchesAdventure("<" + dec + ":random>non-false is true</" + dec + ">");
        assertMatchesAdventure("<!" + dec + ">negated</!" + dec + ">");
        assertMatchesAdventure("<!" + dec + ":true>negated with arg is literal</!" + dec + ">");
        assertMatchesAdventure("<" + dec + ">a<!" + dec + ">b</!" + dec + ">c</" + dec + ">");
        assertMatchesAdventure("<" + dec + ">a<" + dec + ":false>b</" + dec + ":false>c</" + dec + ">");
        assertMatchesAdventure("<" + dec + "/>self closing");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<b><i><u><st><obf><red>everything</red></obf></st></u></i></b>",
            "<red><b>hello<reset>plain",
            "<red><b>hello<reset/>plain",
            "<red>a</reset>b",
            "<reset>already plain",
            "<hover:show_text:'tip'><red>a<reset>b</hover>",
            "line1<br>line2<newline>line3<br/>line4",
            "<red>a<br>b<newline>c</red>",
            "a<br></br>b"
    })
    void resetAndNewline(String input) {
        assertMatchesAdventure(input);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<click:open_url:'https://flectone.net/pulse'>url</click>",
            "<click:open_url:https://example.com/a/b?x=1&y=2>unquoted url</click>",
            "<click:open_file:'/tmp/file.log'>file</click>",
            "<click:run_command:'/say hello world'>run</click>",
            "<click:suggest_command:'/msg Steve '>suggest</click>",
            "<click:change_page:5>page</click>",
            "<click:change_page:abc>bad page</click>",
            "<click:copy_to_clipboard:'copy:with:colons'>copy</click>",
            "<click:custom:'flectone:action'>custom no nbt</click>",
            "<click:custom:'flectone:action':'{id:1}'>custom with nbt</click>",
            "<click:custom:'INVALID KEY!'>bad custom key</click>",
            "<click:unknown:val>unknown action</click>",
            "<click:open_url>missing val</click>",
            "<click>missing all</click>",
            "<click:run_command:'/a'><b>nested <red>click</red></b></click>",
            "<click:run_command:'/a'/>selfclose"
    })
    void clickEvents(String input) {
        assertMatchesAdventure(input);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<hover:show_text:'simple'>text</hover>",
            "<hover:show_text:''>empty</hover>",
            "<hover:show_text:'<red><b>rich</b> <gradient:red:blue>grad</gradient></red>'>rich</hover>",
            "<hover:show_text:'line1<br>line2'>multiline</hover>",
            "<hover:show_text:'outer <hover:show_text:\"inner\">nest</hover>'>nested hover</hover>",
            "<hover:show_item:'minecraft:diamond':3>item</hover>",
            "<hover:show_entity:'minecraft:pig':00000000-0000-0000-0000-000000000001:'<red>Piggy'>entity</hover>",
            "<hover:show_text>missing arg</hover>",
            "<hover:invalid:'x'>bad action</hover>",
            "<hover>empty</hover>",
            "<hover:show_text:'tip'/>selfclose",
            "<hover:show_text:'only hover'>"
    })
    void hoverEvents(String input) {
        assertMatchesAdventure(input);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<insert:'shift click me'>text</insert>",
            "<insert:simple>text</insert>",
            "<insert:''>empty</insert>",
            "<insert>missing</insert>",
            "<font:uniform>uniform</font>",
            "<font:minecraft:alt>alt</font>",
            "<font:custom:my_font>custom</font>",
            "<font:INVALID KEY!>bad</font>",
            "<font>missing</font>",
            "<shadow:#11223344>hex8</shadow>",
            "<shadow:#112233>hex6</shadow>",
            "<shadow:#112233:0.5>hex6alpha</shadow>",
            "<shadow:red>named</shadow>",
            "<shadow:red:0.75>namedalpha</shadow>",
            "<shadow:red:0>zero</shadow>",
            "<shadow:red:1>one</shadow>",
            "<!shadow>none</!shadow>",
            "<!shadow:0.5>negated with arg is literal</!shadow>",
            "<shadow:invalid>bad</shadow>",
            "<shadow:red:notnum>badalpha</shadow>",
            "<shadow>missing</shadow>"
    })
    void insertFontAndShadow(String input) {
        assertMatchesAdventure(input);
    }

    @Test
    void delegatedAdventureStandardTags() {
        assertMatchesAdventure("<lang:block.minecraft.stone>");
        assertMatchesAdventure("<tr:chat.type.text:'<red>Steve':'Hello'>");
        assertMatchesAdventure("<translate:death.attack.player:'Alice':'Bob'>");
        assertMatchesAdventure("<lang_or:custom.key:'Fallback text'>");
        assertMatchesAdventure("<tr_or:custom.key:'Fallback':'arg1'>");
        assertMatchesAdventure("<key:key.jump>");
        assertMatchesAdventure("<red><key:key.sprint></red>");
        assertMatchesAdventure("<sel:@p>");
        assertMatchesAdventure("<selector:@a:', '>");
        assertMatchesAdventure("<score:Player:kills>");
        assertMatchesAdventure("<nbt:block:'0 0 0':'CustomName'>");
        assertMatchesAdventure("<nbt:entity:'@p':'Health':', ':true>");
        assertMatchesAdventure("<red><lang:item.minecraft.diamond><b>!</b></red>");
    }

}
