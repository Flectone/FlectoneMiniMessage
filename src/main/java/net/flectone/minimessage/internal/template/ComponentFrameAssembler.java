package net.flectone.minimessage.internal.template;

import net.flectone.minimessage.color.ColorTransform;
import net.flectone.minimessage.color.Colorizer;
import net.flectone.minimessage.color.GradientColorizer;
import net.flectone.minimessage.color.RainbowColorizer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.VirtualComponent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure, Adventure-compatible component frame assembly, text joining, leading-text hoisting,
 * and colorizer application shared by Tier 0 interpretation and JIT-compiled runners.
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public final class ComponentFrameAssembler {

    private ComponentFrameAssembler() {
    }

    public static @NonNull Component nonNull(@Nullable Component component) {
        return component == null ? Component.empty() : component;
    }

    public static @Nullable Component buildGradient(TextColor @NonNull [] colors, double phase, Component @NonNull ... rawChildren) {
        return buildColorized(new GradientColorizer(colors, phase), rawChildren);
    }

    public static @Nullable Component buildRainbow(boolean reversed, double dividedPhase, Component @NonNull ... rawChildren) {
        return buildColorized(new RainbowColorizer(reversed, dividedPhase), rawChildren);
    }

    public static @Nullable Component buildColorized(@NonNull Colorizer colorizer, Component @NonNull [] rawChildren) {
        List<Component> normalized = collectNormalized(Style.empty(), rawChildren);
        return buildColorizedNormalized(colorizer, normalized);
    }

    public static @Nullable Component buildColorizedNormalized(@NonNull Colorizer colorizer,
                                                               @NonNull List<Component> normalized) {
        if (normalized.isEmpty()) return null;

        int size = ColorTransform.sizeOf(normalized);
        if (size <= 0) {
            return normalized.size() == 1 ? normalized.getFirst() : Component.text("", Style.empty()).children(normalized);
        }

        colorizer.init(size);
        List<Component> colored = new ArrayList<>(Math.max(4, size));
        ColorTransform.applyInto(normalized, colorizer, colored);

        if (colored.isEmpty()) return null;
        if (colored.size() == 1) return colored.getFirst();
        return Component.text("", Style.empty()).children(colored);
    }

    public static @NonNull Component mergeWithBaseChildren(@NonNull Component base,
                                                           @NonNull List<Component> children) {
        if (children.isEmpty()) {
            return base;
        }
        List<Component> baseChildren = base.children();
        if (baseChildren.isEmpty()) {
            return base.children(children);
        }
        List<Component> merged = new ArrayList<>(baseChildren.size() + children.size());
        merged.addAll(baseChildren);
        merged.addAll(children);
        return base.children(merged);
    }

    public static @Nullable Component prependAndBuild(@Nullable Component leading, Component @NonNull [] rawChildren) {
        if (rawChildren.length == 0) {
            return leading;
        }
        if (leading == null || isUnstyledEmptyLeaf(leading)) {
            return buildFrameN(Style.empty(), rawChildren);
        }
        Component[] all = new Component[rawChildren.length + 1];
        all[0] = leading;
        System.arraycopy(rawChildren, 0, all, 1, rawChildren.length);
        return buildFrameN(Style.empty(), all);
    }

    public static @Nullable Component buildFrame1(@NonNull Style style, @Nullable Component c0) {
        Component n0 = normalizeChild(style, c0);
        if (n0 == null) {
            return style.isEmpty() ? null : Component.text("", style);
        }
        return mergeFrameStyle(n0, style);
    }

    public static @Nullable Component buildFrame2(@NonNull Style style, @Nullable Component c0, @Nullable Component c1) {
        Component n0 = normalizeChild(style, c0);
        Component n1 = normalizeChild(style, c1);

        if (n0 == null) {
            return n1 == null
                    ? (style.isEmpty() ? null : Component.text("", style))
                    : mergeFrameStyle(n1, style);
        }
        if (n1 == null) {
            return mergeFrameStyle(n0, style);
        }

        if (isEmptyLeafText(n1)) {
            Component only = isEmptyLeafText(n0) ? Component.empty() : n0;
            return mergeFrameStyle(only, style);
        }
        if (isEmptyLeafText(n0)) {
            return mergeFrameStyle(n1, style);
        }
        if (canJoinText(n0, n1)) {
            return mergeFrameStyle(joinText((TextComponent) n0, (TextComponent) n1), style);
        }

        return finalizeNormalized(style, List.of(n0, n1));
    }

    public static @Nullable Component buildFrameN(@NonNull Style style, Component @NonNull ... rawChildren) {
        List<Component> children = collectNormalized(style, rawChildren);
        return buildFromNormalized(style, children);
    }

    public static @Nullable Component buildFromNormalized(@NonNull Style style, @NonNull List<Component> children) {
        int size = children.size();
        if (size == 0) {
            return style.isEmpty() ? null : Component.text("", style);
        }
        if (size == 1) {
            return mergeFrameStyle(children.getFirst(), style);
        }
        return finalizeNormalized(style, children);
    }

    public static @NonNull List<Component> collectNormalized(@NonNull Style style, Component @NonNull [] rawChildren) {
        List<Component> children = new ArrayList<>(rawChildren.length);
        for (int i = 0; i < rawChildren.length; i++) {
            appendNormalized(children, style, rawChildren[i]);
        }
        return children;
    }

    public static void appendNormalized(@NonNull List<Component> children,
                                        @NonNull Style frameStyle,
                                        @Nullable Component rawChild) {
        Component child = normalizeChild(frameStyle, rawChild);
        if (child == null) return;

        if (children.isEmpty()) {
            children.add(child);
            return;
        }
        if (isEmptyLeafText(child)) {
            if (children.size() == 1 && isEmptyLeafText(children.getFirst())) {
                children.set(0, Component.empty());
            }
            return;
        }
        if (children.size() == 1 && isEmptyLeafText(children.getFirst())) {
            children.set(0, child);
            return;
        }
        int lastIdx = children.size() - 1;
        Component prev = children.get(lastIdx);
        if (canJoinText(prev, child)) {
            children.set(lastIdx, joinText((TextComponent) prev, (TextComponent) child));
            return;
        }
        children.add(child);
    }

    private static @NonNull Component finalizeNormalized(@NonNull Style style, @NonNull List<Component> children) {
        Component leading = children.getFirst();
        if (leading instanceof TextComponent leadingText
                && !(leading instanceof VirtualComponent)
                && leadingText.style().isEmpty()) {
            List<Component> leadingChildren = leadingText.children();
            List<Component> rest = children.subList(1, children.size());
            if (leadingChildren.isEmpty()) {
                return Component.text(leadingText.content(), style).children(rest);
            }
            List<Component> hoisted = new ArrayList<>(leadingChildren.size() + rest.size());
            hoisted.addAll(leadingChildren);
            hoisted.addAll(rest);
            return Component.text(leadingText.content(), style).children(hoisted);
        }
        return Component.text("", style).children(children);
    }

    public static @Nullable Component normalizeChild(@NonNull Style frameStyle, @Nullable Component child) {
        if (child == null || isUnstyledEmptyLeaf(child)) return null;

        if (!frameStyle.isEmpty() && child instanceof TextComponent tc && !(child instanceof VirtualComponent)) {
            if (tc.style().equals(frameStyle)) {
                child = tc.style(Style.empty());
                if (isUnstyledEmptyLeaf(child)) return null;
            }
        }
        return child;
    }

    public static @NonNull Component mergeFrameStyle(@NonNull Component child, @NonNull Style frameStyle) {
        if (frameStyle.isEmpty()) return child;

        Style childStyle = child.style();
        if (childStyle.isEmpty()) return child.style(frameStyle);

        return child.style(childStyle.merge(frameStyle, Style.Merge.Strategy.IF_ABSENT_ON_TARGET));
    }

    public static boolean isEmptyLeafText(@NonNull Component component) {
        return component instanceof TextComponent tc
                && !(component instanceof VirtualComponent)
                && tc.content().isEmpty()
                && tc.children().isEmpty();
    }

    public static boolean isUnstyledEmptyLeaf(@NonNull Component component) {
        return isEmptyLeafText(component) && component.style().isEmpty();
    }

    public static boolean canJoinText(@NonNull Component left, @NonNull Component right) {
        return left instanceof TextComponent leftText
                && !(left instanceof VirtualComponent)
                && leftText.children().isEmpty()
                && right instanceof TextComponent rightText
                && !(right instanceof VirtualComponent)
                && leftText.style().equals(rightText.style());
    }

    public static @NonNull TextComponent joinText(@NonNull TextComponent left, @NonNull TextComponent right) {
        String combined = left.content() + right.content();
        List<Component> rightChildren = right.children();
        return rightChildren.isEmpty()
                ? Component.text(combined, left.style())
                : Component.text(combined, left.style()).children(rightChildren);
    }

    public static boolean hasText(@NonNull Component component) {
        if (!(component instanceof TextComponent tc)) return false;
        if (!tc.content().isEmpty()) return true;

        for (Component child : tc.children()) {
            if (hasText(child)) return true;
        }
        return false;
    }

}
