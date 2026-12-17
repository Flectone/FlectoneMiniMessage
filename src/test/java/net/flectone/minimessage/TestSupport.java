package net.flectone.minimessage;

import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.KeybindComponent;
import net.kyori.adventure.text.NBTComponent;
import net.kyori.adventure.text.ScoreComponent;
import net.kyori.adventure.text.SelectorComponent;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.VirtualComponent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class TestSupport {

    static final MiniMessage ADVENTURE_REF = MiniMessage.builder()
            .tags(TagResolver.empty())
            .emitVirtuals(false)
            .build();

    static final FlectoneMiniMessage ENGINE = FlectoneMiniMessage.builder()
            .tags(TagResolver.empty())
            .build();

    static final GsonComponentSerializer GSON = GsonComponentSerializer.gson();
    static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    static final TagResolver ALL_STANDARD_BUNDLE = StandardTagIndex.bundle(
            StandardTags.hoverEvent(),
            StandardTags.clickEvent(),
            StandardTags.color(),
            StandardTags.keybind(),
            StandardTags.translatable(),
            StandardTags.translatableFallback(),
            StandardTags.insertion(),
            StandardTags.font(),
            StandardTags.decorations(),
            StandardTags.gradient(),
            StandardTags.rainbow(),
            StandardTags.reset(),
            StandardTags.newline(),
            StandardTags.transition(),
            StandardTags.selector(),
            StandardTags.score(),
            StandardTags.nbt(),
            StandardTags.pride(),
            StandardTags.shadowColor()
    );

    private TestSupport() {
    }

    static void assertMatchesAdventure(String input) {
        assertMatchesAdventure(input, ALL_STANDARD_BUNDLE);
    }

    static void assertMatchesAdventure(String input, TagResolver resolver) {
        Component actual = ENGINE.deserialize(input, resolver, RenderOptions.DEFAULT);
        Component expected = ADVENTURE_REF.deserialize(input, resolver);

        List<FlatSpan> actualSpans = flatten(actual);
        List<FlatSpan> expectedSpans = flatten(expected);

        assertEquals(expectedSpans, actualSpans, () -> "Spans mismatch for input: " + input
                + "\n  actual JSON  : " + GSON.serialize(actual)
                + "\n  expected JSON: " + GSON.serialize(expected));

        if (actualSpans.isEmpty() && expectedSpans.isEmpty()) {
            Style actStyle = normalizeHover(actual.style());
            Style expStyle = normalizeHover(expected.style());
            assertEquals(expStyle, actStyle, () -> "Empty component style mismatch for input: " + input
                    + "\n  actual JSON  : " + GSON.serialize(actual)
                    + "\n  expected JSON: " + GSON.serialize(expected));
        }
    }

    record FlatSpan(String kind, String content, Style style) {
    }

    static List<FlatSpan> flatten(Component component) {
        List<FlatSpan> raw = new ArrayList<>();
        flattenInto(component, Style.empty(), raw);

        List<FlatSpan> merged = new ArrayList<>(raw.size());
        for (FlatSpan span : raw) {
            if (span.kind().equals("text") && span.content().isEmpty()) continue;
            if (!merged.isEmpty() && span.kind().equals("text")) {
                FlatSpan prev = merged.getLast();
                if (prev.kind().equals("text") && prev.style().equals(span.style())) {
                    merged.set(merged.size() - 1, new FlatSpan("text", prev.content() + span.content(), prev.style()));
                    continue;
                }
            }
            merged.add(span);
        }
        return merged;
    }

    private static Style normalizeHover(Style style) {
        HoverEvent<?> hover = style.hoverEvent();
        if (hover != null && hover.action() == HoverEvent.Action.SHOW_TEXT && hover.value() instanceof Component c) {
            return style.hoverEvent(HoverEvent.showText(Component.text(flatten(c).toString())));
        }
        return style;
    }

    private static void flattenInto(Component component, Style parentStyle, List<FlatSpan> out) {
        Style own = normalizeHover(component.style());
        Style eff = own.merge(parentStyle, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);

        if (component instanceof TextComponent tc && !(component instanceof VirtualComponent)) {
            if (!tc.content().isEmpty()) {
                out.add(new FlatSpan("text", tc.content(), eff));
            }
        } else if (component instanceof VirtualComponent) {
            // Virtual wrapper only delegates children
        } else if (component instanceof TranslatableComponent tr) {
            out.add(new FlatSpan("translatable", tr.key() + "|" + tr.fallback() + "|" + tr.arguments().size(), eff));
        } else if (component instanceof KeybindComponent kb) {
            out.add(new FlatSpan("keybind", kb.keybind(), eff));
        } else if (component instanceof SelectorComponent sel) {
            out.add(new FlatSpan("selector", sel.pattern() + "|" + sel.separator(), eff));
        } else if (component instanceof ScoreComponent sc) {
            out.add(new FlatSpan("score", sc.name() + "|" + sc.objective(), eff));
        } else if (component instanceof NBTComponent<?> nbt) {
            out.add(new FlatSpan("nbt", nbt.nbtPath() + "|" + nbt.interpret(), eff));
        } else {
            out.add(new FlatSpan("other", component.getClass().getSimpleName() + ":" + GSON.serialize(component.children(List.of())), eff));
        }

        for (Component child : component.children()) {
            flattenInto(child, eff, out);
        }
    }

}
