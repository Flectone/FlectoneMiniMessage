package net.flectone.minimessage;

import net.flectone.minimessage.converter.ComponentConverter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextDecoration;
import org.junit.jupiter.api.Test;

import java.util.List;

import static net.flectone.minimessage.TestSupport.PLAIN;
import static net.flectone.minimessage.TestSupport.flatten;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ComponentConverterTest {

    @Test
    void returnsSameInstanceWhenNothingNeedsParsing() {
        FlectoneMiniMessage mm = FlectoneMiniMessage.flectoneMiniMessage();
        Component plain = Component.text("Clean text", NamedTextColor.AQUA)
                .append(Component.text(" child", NamedTextColor.GRAY));

        ComponentConverter converter = new ComponentConverter(text -> mm.deserialize(text, RenderOptions.builder().legacyColors(true).build()));
        assertFalse(converter.needsParsing(plain));
        assertSame(plain, converter.convert(plain));
        assertNull(converter.convert(null));
    }

    @Test
    void convertsEmbeddedLegacyAndMiniMessagePreservingParentStyle() {
        FlectoneMiniMessage mm = FlectoneMiniMessage.flectoneMiniMessage();
        Style parentStyle = Style.style(NamedTextColor.YELLOW, TextDecoration.UNDERLINED, ClickEvent.openUrl("https://flectone.net"));
        Component foreign = Component.text("&aHello <blue>World</blue>", parentStyle);

        Component converted = mm.convertComponent(foreign);
        assertNotNull(converted);
        assertEquals("Hello World", PLAIN.serialize(converted));

        List<TestSupport.FlatSpan> spans = flatten(converted);
        assertEquals(2, spans.size());
        assertEquals(NamedTextColor.GREEN, spans.get(0).style().color());
        assertEquals(TextDecoration.State.TRUE, spans.get(0).style().decoration(TextDecoration.UNDERLINED));
        assertNotNull(spans.get(0).style().clickEvent());

        assertEquals(NamedTextColor.BLUE, spans.get(1).style().color());
        assertEquals(TextDecoration.State.TRUE, spans.get(1).style().decoration(TextDecoration.UNDERLINED));
        assertNotNull(spans.get(1).style().clickEvent());
    }

    @Test
    void convertsTranslatableArgumentsAndDeepChildren() {
        FlectoneMiniMessage mm = FlectoneMiniMessage.flectoneMiniMessage();
        Component translatable = Component.translatable("chat.type.text",
                Component.text("&#FF0000RedPlayer"),
                Component.text("<gradient:#00ff00:#0000ff>Msg</gradient>")
        ).append(Component.text(" &e&lTail"));

        ComponentConverter converter = new ComponentConverter(text -> mm.deserialize(text, RenderOptions.builder().legacyColors(true).build()));
        assertTrue(converter.needsParsing(translatable));

        Component converted = converter.convert(translatable);
        assertNotNull(converted);
        TranslatableComponent tr = (TranslatableComponent) converted;
        assertEquals("RedPlayer", PLAIN.serialize((Component) tr.arguments().get(0).value()));
        assertEquals("Msg", PLAIN.serialize((Component) tr.arguments().get(1).value()));
        assertEquals(" Tail", PLAIN.serialize(tr.children().getFirst()));
    }

}
