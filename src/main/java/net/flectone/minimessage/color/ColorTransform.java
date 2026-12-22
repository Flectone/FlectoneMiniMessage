package net.flectone.minimessage.color;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.VirtualComponent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Applies a {@link Colorizer} across Adventure component trees while respecting explicit child colors,
 * virtual components, and Unicode surrogate pairs.
 */
public final class ColorTransform {

    private ColorTransform() {
    }

    /**
     * Counts the total number of colorable code points across a list of components.
     *
     * @param components the components to measure
     * @return total colorable code point count
     */
    public static int sizeOf(@NonNull List<Component> components) {
        int size = 0;

        for (Component component : components) {
            size += sizeOf(component);
        }

        return size;
    }

    /**
     * Counts the number of colorable code points inside a single component subtree.
     *
     * @param component the component to measure
     * @return colorable code point count
     */
    public static int sizeOf(@NonNull Component component) {
        int size = 0;

        if (component instanceof TextComponent textComponent) {
            String content = textComponent.content();
            if (!content.isEmpty()) {
                size += content.codePointCount(0, content.length());
            }
        } else {
            size++;
        }

        for (Component child : component.children()) {
            size += sizeOf(child);
        }

        return size;
    }

    /**
     * Applies {@code colorizer} across all components in {@code components}, appending the colored results to {@code out}.
     *
     * @param components source components
     * @param colorizer initialized colorizer
     * @param out destination list receiving colored components
     */
    public static void applyInto(@NonNull List<Component> components, @NonNull Colorizer colorizer, @NonNull List<Component> out) {
        for (Component component : components) {
            applySingleInto(component, colorizer, out);
        }
    }

    /**
     * Applies {@code colorizer} to a single component subtree, appending the colored result(s) to {@code out}.
     *
     * @param component source component
     * @param colorizer initialized colorizer
     * @param out destination list receiving colored components
     */
    public static void applySingleInto(@NonNull Component component, @NonNull Colorizer colorizer, @NonNull List<Component> out) {
        if (component.style().color() != null) {
            advanceTree(component, colorizer);
            out.add(component);
            return;
        }

        if (component instanceof VirtualComponent virtualComponent) {
            out.add(applyToVirtual(virtualComponent, colorizer));
            return;
        }

        if (component instanceof TextComponent textComponent) {
            applyToTextInto(textComponent, colorizer, out);
            return;
        }

        out.add(applyToOther(component, colorizer));
    }

    private static @NonNull Component apply(@NonNull Component component, @NonNull Colorizer colorizer) {
        if (component.style().color() != null) {
            advanceTree(component, colorizer);
            return component;
        }

        if (component instanceof VirtualComponent virtualComponent) {
            return applyToVirtual(virtualComponent, colorizer);
        }

        if (component instanceof TextComponent textComponent) {
            return applyToText(textComponent, colorizer);
        }

        return applyToOther(component, colorizer);
    }

    private static void advanceTree(@NonNull Component component, @NonNull Colorizer colorizer) {
        if (component instanceof TextComponent textComponent && !textComponent.content().isEmpty()) {
            advanceBy(textComponent.content(), colorizer);
        }

        for (Component child : component.children()) {
            advanceTree(child, colorizer);
        }
    }

    private static void applyToTextInto(@NonNull TextComponent component, @NonNull Colorizer colorizer, @NonNull List<Component> out) {
        String content = component.content();
        List<Component> children = component.children();
        if (content.isEmpty() && children.isEmpty()) return;

        if (component.style().isEmpty()) {
            if (!content.isEmpty()) {
                emitColoredRuns(content, colorizer, out);
            }

            for (Component child : children) {
                applySingleInto(child, colorizer, out);
            }

            return;
        }

        out.add(applyToText(component, colorizer));
    }

    private static @NonNull Component applyToText(@NonNull TextComponent component, @NonNull Colorizer colorizer) {
        String content = component.content();
        List<Component> children = component.children();
        if (content.isEmpty() && children.isEmpty()) return component;

        Style style = component.style();
        List<Component> parts = new ArrayList<>();

        if (!content.isEmpty()) {
            emitColoredRuns(content, colorizer, parts);
        }

        for (Component child : children) {
            applySingleInto(child, colorizer, parts);
        }

        if (parts.isEmpty()) return Component.empty().style(style);

        if (parts.size() == 1) {
            Component single = parts.getFirst();
            return style.isEmpty() ? single : single.style(single.style().merge(style, Style.Merge.Strategy.IF_ABSENT_ON_TARGET));
        }

        return Component.text("", style).children(parts);
    }

    private static void emitColoredRuns(@NonNull String content, @NonNull Colorizer colorizer, @NonNull List<Component> out) {
        int index = 0;
        int length = content.length();
        TextColor nextColor = colorizer.color();

        while (index < length) {
            TextColor runColor = nextColor;
            int runStart = index;

            index += Character.charCount(content.codePointAt(index));
            colorizer.advance();

            while (index < length) {
                nextColor = colorizer.color();
                if (!nextColor.equals(runColor)) break;

                index += Character.charCount(content.codePointAt(index));
                colorizer.advance();
            }

            String slice = runStart == 0 && index == length ? content : content.substring(runStart, index);
            out.add(Component.text(slice, runColor));
        }
    }

    private static @NonNull Component applyToVirtual(@NonNull VirtualComponent component, @NonNull Colorizer colorizer) {
        if (!component.content().isEmpty()) {
            advanceBy(component.content(), colorizer);
        }

        List<Component> children = component.children();
        if (children.isEmpty()) return component;

        List<Component> updated = new ArrayList<>(children.size());

        for (Component child : children) {
            updated.add(apply(child, colorizer));
        }

        return component.children(updated);
    }

    private static @NonNull Component applyToOther(@NonNull Component component, @NonNull Colorizer colorizer) {
        Component colored = component.colorIfAbsent(colorizer.color());
        colorizer.advance();

        List<Component> children = component.children();
        if (children.isEmpty()) return colored;

        List<Component> updated = new ArrayList<>(children.size());

        for (Component child : children) {
            updated.add(apply(child, colorizer));
        }

        return colored.children(updated);
    }

    private static void advanceBy(@NonNull String content, @NonNull Colorizer colorizer) {
        int count = content.codePointCount(0, content.length());
        for (int i = 0; i < count; i++) {
            colorizer.advance();
        }
    }

}
