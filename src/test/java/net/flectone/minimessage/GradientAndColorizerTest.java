package net.flectone.minimessage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static net.flectone.minimessage.TestSupport.assertMatchesAdventure;

class GradientAndColorizerTest {

    @ParameterizedTest
    @ValueSource(strings = {"-1.0", "-0.75", "-0.5", "-0.25", "-0.01", "0", "0.0", "0.25", "0.5", "0.75", "0.99", "1.0"})
    void gradientTransitionAndPridePhases(String phase) {
        assertMatchesAdventure("<gradient:#ff0000:#00ff00:" + phase + ">Hello Gradient World!</gradient>");
        assertMatchesAdventure("<gradient:red:yellow:blue:" + phase + ">Three Color Gradient</gradient>");
        assertMatchesAdventure("<gradient:" + phase + ">Default White To Black</gradient>");
        assertMatchesAdventure("<gradient:red:blue:" + phase + ">X</gradient>");
        assertMatchesAdventure("<transition:#ff0000:#0000ff:" + phase + ">Transition</transition>");
        assertMatchesAdventure("<transition:red:green:blue:" + phase + ">Three Transition</transition>");
        assertMatchesAdventure("<pride:" + phase + ">Pride Phase</pride>");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "pride", "progress", "trans", "bi", "pan", "nb", "lesbian", "ace",
            "agender", "demisexual", "genderqueer", "genderfluid", "intersex", "aro",
            "femboy", "intersex inclusive", "baker", "philly", "queer", "gay",
            "bigender", "demigender"
    })
    void all22AdventurePrideFlags(String flag) {
        String arg = flag.contains(" ") ? "'" + flag + "'" : flag;
        assertMatchesAdventure("<pride:" + arg + ">Hello Pride Flag World!</pride>");
        assertMatchesAdventure("<pride:" + arg.toUpperCase() + ">Hello Pride Flag World!</pride>");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ":0", ":1", ":3", ":5", ":9", ":10", ":15", ":!", ":!0", ":!3", ":!7", ":abc", ":!abc"})
    void rainbowVariants(String arg) {
        assertMatchesAdventure("<rainbow" + arg + ">Hello Rainbow World!</rainbow>");
        assertMatchesAdventure("<rainbow" + arg + ">X</rainbow>");
        assertMatchesAdventure("<rainbow" + arg + ">🌈🔥✨</rainbow>");
    }

    @Test
    void unicodeSurrogatesZwjAndMultilingualGradients() {
        assertMatchesAdventure("<gradient:#ff0000:#0000ff>🔥✨🚀🎉Привет мир! 你好世界 مرحبا</gradient>");
        assertMatchesAdventure("<gradient:#00ff00:#ff00ff>👨‍👩‍👧‍👦🏳️‍🌈👍🏽</gradient>");
        assertMatchesAdventure("<rainbow>Привет 🌍 日本語 123</rainbow>");
        assertMatchesAdventure("<pride:'intersex inclusive'>🌈✨🏳️‍⚧️🏳️‍🌈</pride>");
    }

    @Test
    void nestedColorsStylesAndNonTextComponentsInsideGradient() {
        assertMatchesAdventure("<gradient:red:blue>aaa<green>bbb</green>ccc</gradient>");
        assertMatchesAdventure("<gradient:red:blue>aaa<#00ff00><b>bbb</b></#00ff00>ccc</gradient>");
        assertMatchesAdventure("<gradient:red:blue>hello <lang:item.minecraft.diamond> world</gradient>");
        assertMatchesAdventure("<gradient:red:blue>hello <key:key.jump> world</gradient>");
        // Explicit color on non-TextComponent must NOT advance colorizer index (matches Adventure AbstractColorChangingTag)
        assertMatchesAdventure("<gradient:red:blue>hello <white><key:key.jump></white> world</gradient>");
        assertMatchesAdventure("<gradient:red:blue><b><hover:show_text:'hi'>bold hover</hover></b></gradient>");
        assertMatchesAdventure("<hover:show_text:'tip'><click:suggest_command:'/msg '><gradient:#A6D8FF:#5494FF>Flectone</gradient></click></hover>");
        assertMatchesAdventure("<gradient:red:blue>outer <gradient:yellow:green>inner</gradient> outer</gradient>");
        assertMatchesAdventure("<gradient:red:blue>ab<br>cd</gradient>");
        assertMatchesAdventure("<gradient:red:blue>abc<reset>plain");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<gradient>Default gradient</gradient>",
            "<gradient:#ff0000:#00ff00:#0000ff:#ffff00:#00ffff>Five colors</gradient>",
            "<gradient:#111111:#111111>Same colors</gradient>",
            "<gradient:red:blue></gradient>",
            "<gradient:red:blue>A</gradient>",
            "<gradient:red:blue>AB</gradient>",
            "<gradient:red>single color invalid</gradient>",
            "<gradient:red:blue:1.5>phase too high</gradient>",
            "<gradient:red:blue:-1.5>phase too low</gradient>",
            "<gradient:notacolor:blue>bad color</gradient>",
            "<gradient:RED:BLUE>uppercase named rejected by adventure</gradient>",
            "<gradient:red:blue/>self closing",
            "<transition>Default transition</transition>",
            "<transition:0.5>no colors invalid</transition>",
            "<transition:red>single color invalid</transition>",
            "<transition:red:blue:1.5>bad phase</transition>",
            "<transition:red:blue/>self closing",
            "<pride>default pride</pride>",
            "<pride:unknown_flag>bad flag</pride>",
            "<pride:1.5>bad phase</pride>"
    })
    void invalidAndBoundaryColorizerCases(String input) {
        assertMatchesAdventure(input);
    }

}
