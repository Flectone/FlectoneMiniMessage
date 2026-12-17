package net.flectone.minimessage;

import net.flectone.minimessage.converter.LegacyColorConverter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static net.flectone.minimessage.TestSupport.PLAIN;
import static net.flectone.minimessage.TestSupport.flatten;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegacyColorConverterTest {

    @ParameterizedTest
    @CsvSource({
            "'&0black', '<black>black'",
            "'&1dblue', '<dark_blue>dblue'",
            "'&2dgreen', '<dark_green>dgreen'",
            "'&3daqua', '<dark_aqua>daqua'",
            "'&4dred', '<dark_red>dred'",
            "'&5dpurple', '<dark_purple>dpurple'",
            "'&6gold', '<gold>gold'",
            "'&7gray', '<gray>gray'",
            "'&8dgray', '<dark_gray>dgray'",
            "'&9blue', '<blue>blue'",
            "'&agreen', '<green>green'",
            "'&baqua', '<aqua>aqua'",
            "'&cred', '<red>red'",
            "'&dlpurple', '<light_purple>lpurple'",
            "'&eyellow', '<yellow>yellow'",
            "'&fwhite', '<white>white'",
            "'&AGREEN', '<green>GREEN'",
            "'§csection', '<red>section'",
            "'&kO&lB&mS&nU&oI&rR', '<obf>O<b>B<st>S<u>U<i>I<reset>R'"
    })
    void basicColorsDecorationsAndReset(String input, String expected) {
        assertEquals(expected, LegacyColorConverter.toMiniMessage(input));
    }

    @Test
    void fastResetOnColorAfterDecorations() {
        // Single color followed by another color: no redundant <reset>
        assertEquals("<green>hi <red>world", LegacyColorConverter.toMiniMessage("&ahi &cworld"));

        // Color + bold followed by another color: MUST emit <reset> so bold does not leak!
        assertEquals("<green><b>hi <reset><red>world", LegacyColorConverter.toMiniMessage("&a&lhi &cworld"));

        // Verify actual rendered component has bold=NOT_SET on "world"
        FlectoneMiniMessage mm = FlectoneMiniMessage.flectoneMiniMessage();
        Component comp = mm.deserialize("&a&lhi &cworld", RenderOptions.builder().legacyColors(true).build());
        List<TestSupport.FlatSpan> spans = flatten(comp);
        assertEquals(2, spans.size());
        assertEquals(NamedTextColor.GREEN, spans.get(0).style().color());
        assertEquals(TextDecoration.State.TRUE, spans.get(0).style().decoration(TextDecoration.BOLD));
        assertEquals(NamedTextColor.RED, spans.get(1).style().color());
        assertEquals(TextDecoration.State.NOT_SET, spans.get(1).style().decoration(TextDecoration.BOLD));
    }

    @Test
    void allHexFormatsAmpersandBungeeDoubleHashStandaloneAndCmi() {
        // &#RRGGBB
        assertEquals("<#12abEF>hex", LegacyColorConverter.toMiniMessage("&#12abEFhex"));
        assertEquals("<#123456><b>a <reset><#654321>b", LegacyColorConverter.toMiniMessage("&#123456&la &#654321b"));

        // Bungee &x&R&R&G&G&B&B and §x§R...
        assertEquals("<#FF8800>bungee", LegacyColorConverter.toMiniMessage("&x&F&F&8&8&0&0bungee"));
        assertEquals("<#a1b2c3>section", LegacyColorConverter.toMiniMessage("§x§a§1§b§2§c§3section"));
        assertEquals("<#112233>mixed", LegacyColorConverter.toMiniMessage("&X§1&1§2&2§3&3mixed"));
        // Truncated bungee hex: &x stays literal, remaining valid codes &1 and &2 convert normally
        assertEquals("&x<dark_blue><dark_green>short", LegacyColorConverter.toMiniMessage("&x&1&2short"));

        // Double hash <##RRGGBB>
        assertEquals("<#ABCDEF>double", LegacyColorConverter.toMiniMessage("<##ABCDEF>double"));
        assertEquals("<##zzzzzz>bad", LegacyColorConverter.toMiniMessage("<##zzzzzz>bad"));

        // Standalone #RRGGBB and CMI {#RRGGBB}
        assertEquals("<color:#FF00AA>standalone", LegacyColorConverter.toMiniMessage("#FF00AAstandalone"));
        assertEquals("<color:#00FFAA>cmi", LegacyColorConverter.toMiniMessage("{#00FFAA}cmi"));
    }

    @Test
    void preservesExistingMiniMessageHexTagsIncludingShadowAlpha() {
        assertEquals("<#123456>keep</#123456>", LegacyColorConverter.toMiniMessage("<#123456>keep</#123456>"));
        assertEquals("<color:#123456>keep</color:#123456>", LegacyColorConverter.toMiniMessage("<color:#123456>keep</color:#123456>"));
        assertEquals("<gradient:#123456:#654321>grad</gradient>", LegacyColorConverter.toMiniMessage("<gradient:#123456:#654321>grad</gradient>"));
        assertEquals("<shadow:#11223344>shadow</shadow>", LegacyColorConverter.toMiniMessage("<shadow:#11223344>shadow</shadow>"));
    }

    @Test
    void escapingAndDoubleAmpersandAndEdgeCases() {
        assertEquals("&a literal", LegacyColorConverter.toMiniMessage("\\&a literal"));
        assertEquals("Tom & Jerry", LegacyColorConverter.toMiniMessage("Tom & Jerry"));
        assertEquals("Tom & Jerry", LegacyColorConverter.toMiniMessage("Tom && Jerry"));
        assertEquals("<green>collapsed", LegacyColorConverter.toMiniMessage("&&acollapsed"));
        assertEquals("trailing &", LegacyColorConverter.toMiniMessage("trailing &"));
        assertEquals("trailing &", LegacyColorConverter.toMiniMessage("trailing §"));
        assertEquals("trailing &", LegacyColorConverter.toMiniMessage("trailing &&"));
        assertEquals("unknown &z code", LegacyColorConverter.toMiniMessage("unknown &z code"));
        assertEquals("unknown &z code", LegacyColorConverter.toMiniMessage("unknown §z code"));
        assertEquals("Issue #42 is fine", LegacyColorConverter.toMiniMessage("Issue #42 is fine"));
        assertEquals("#12345 short", LegacyColorConverter.toMiniMessage("#12345 short"));
    }

    @Test
    void zeroAllocationIdentityReturnWhenUnchanged() {
        String clean = "Hello world without any color codes";
        assertSame(clean, LegacyColorConverter.toMiniMessage(clean));

        String withBenignMarkers = "Tom & Jerry #42";
        assertSame(withBenignMarkers, LegacyColorConverter.toMiniMessage(withBenignMarkers));

        assertFalse(LegacyColorConverter.containsLegacyCodes(clean));
        assertTrue(LegacyColorConverter.containsLegacyCodes("&ahello"));
        assertTrue(LegacyColorConverter.containsLegacyCodes("§cworld"));
        assertTrue(LegacyColorConverter.containsLegacyCodes("&#123456hex"));
    }

    @Test
    void customBuilderOptions() {
        LegacyColorConverter strict = LegacyColorConverter.builder()
                .hexStandalone(false)
                .hexCmi(false)
                .decorations(false)
                .build();

        assertEquals("<green>&l#FF0000 {#00FF00}", strict.convert("&a&l#FF0000 {#00FF00}"));
    }

    @Test
    void integratedLegacyAndMiniMessageMixedRendering() {
        FlectoneMiniMessage mm = FlectoneMiniMessage.flectoneMiniMessage();
        RenderOptions opts = RenderOptions.builder().legacyColors(true).build();

        String mixed = "&a&lVIP &x&F&F&5&5&0&0Player <gradient:#00ffff:#ff00ff>Hello</gradient> {#112233}end";
        Component comp = mm.deserialize(mixed, TagResolver.empty(), opts);

        assertEquals("VIP Player Hello end", PLAIN.serialize(comp));
        List<TestSupport.FlatSpan> spans = flatten(comp);
        assertEquals(NamedTextColor.GREEN, spans.get(0).style().color());
        assertEquals(TextDecoration.State.TRUE, spans.get(0).style().decoration(TextDecoration.BOLD));
        assertEquals(TextColor.fromHexString("#FF5500"), spans.get(1).style().color());
        assertEquals(TextDecoration.State.NOT_SET, spans.get(1).style().decoration(TextDecoration.BOLD));
        assertEquals(TextColor.fromHexString("#112233"), spans.getLast().style().color());
    }

}
