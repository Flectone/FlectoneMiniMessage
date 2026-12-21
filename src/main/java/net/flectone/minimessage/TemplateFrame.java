package net.flectone.minimessage;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import net.flectone.minimessage.color.Colorizer;
import net.flectone.minimessage.internal.template.ComponentFrameAssembler;
import net.flectone.minimessage.internal.template.TemplateSyntaxSupport;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.Style;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Encapsulated mutable stack frame owned by {@link TemplateRenderer} during Tier 0 interpretation.
 */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
final class TemplateFrame {

    private final @Nullable String name;
    private final @NonNull List<String> arguments;
    private final @Nullable Style style;
    private final @Nullable Component base;
    private final @Nullable Colorizer colorizer;
    private final List<Component> children = new ArrayList<>();

    static @NonNull TemplateFrame styleFrame(@Nullable String name,
                                             @NonNull List<String> arguments,
                                             @NonNull Style style) {
        return new TemplateFrame(name, arguments, style, null, null);
    }

    static @NonNull TemplateFrame componentFrame(@Nullable String name,
                                                 @NonNull List<String> arguments,
                                                 @NonNull Component base) {
        return new TemplateFrame(name, arguments, null, base, null);
    }

    static @NonNull TemplateFrame colorizerFrame(@Nullable String name,
                                                 @NonNull List<String> arguments,
                                                 @NonNull Colorizer colorizer) {
        return new TemplateFrame(name, arguments, null, null, colorizer);
    }

    @Nullable String name() {
        return name;
    }

    @NonNull List<String> arguments() {
        return arguments;
    }

    boolean isColorizer() {
        return colorizer != null;
    }

    boolean matchesClose(@NonNull String closeName, @NonNull List<String> closeArgs) {
        return closeName.equals(name) && TemplateSyntaxSupport.closes(closeArgs, arguments);
    }

    void addChild(@NonNull Component child) {
        ComponentFrameAssembler.appendNormalized(children, style == null ? Style.empty() : style, child);
    }

    @Nullable Component build() {
        if (colorizer != null) {
            return ComponentFrameAssembler.buildColorizedNormalized(colorizer, children);
        }
        if (base != null) {
            return ComponentFrameAssembler.mergeWithBaseChildren(base, children);
        }
        return ComponentFrameAssembler.buildFromNormalized(style == null ? Style.empty() : style, children);
    }

    @NonNull Component contentForSerialization() {
        if (children.isEmpty()) return Component.empty();
        return Component.text().append(children).build();
    }

    boolean needsPreserving() {
        if (children.isEmpty()) return true;
        for (Component child : children) {
            if (ComponentFrameAssembler.hasText(child)) return true;
        }
        return false;
    }

}
