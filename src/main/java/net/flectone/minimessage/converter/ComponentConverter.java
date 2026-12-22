package net.flectone.minimessage.converter;

import lombok.RequiredArgsConstructor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.TranslationArgument;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Recursively converts raw legacy/MiniMessage markup embedded inside existing {@link Component} trees
 * (including {@link TextComponent} content, {@link TranslatableComponent} arguments, and children)
 * while preserving untouched branches without reallocation.
 */
@RequiredArgsConstructor
public final class ComponentConverter {

    private final @NonNull Predicate<String> needsParsingPredicate;
    private final @NonNull Function<String, Component> textParser;

    /**
     * Creates a converter using {@link #defaultNeedsParsing(String)} and the given text parser.
     *
     * @param textParser parser turning raw embedded strings into Adventure components
     */
    public ComponentConverter(@NonNull Function<String, Component> textParser) {
        this(ComponentConverter::defaultNeedsParsing, textParser);
    }

    /**
     * Default check deciding whether a text node should be re-parsed (contains {@code <} or legacy/hex codes).
     *
     * @param text the text content to inspect
     * @return {@code true} if the text should be parsed
     */
    public static boolean defaultNeedsParsing(@NonNull String text) {
        return text.indexOf('<') >= 0 || LegacyColorConverter.containsLegacyCodes(text);
    }

    /**
     * Checks whether any node inside {@code component} requires parsing.
     *
     * @param component the root component, or {@code null}
     * @return {@code true} if at least one text node, translatable argument, or hover tooltip needs parsing
     */
    public boolean needsParsing(@Nullable Component component) {
        if (component == null) return false;

        if (component instanceof TextComponent textComponent && needsParsingPredicate.test(textComponent.content())) {
            return true;
        }

        if (component instanceof TranslatableComponent translatable) {
            List<TranslationArgument> arguments = translatable.arguments();
            for (int i = 0; i < arguments.size(); i++) {
                if (arguments.get(i).value() instanceof Component argComp && needsParsing(argComp)) {
                    return true;
                }
            }
        }

        List<Component> children = component.children();
        for (int i = 0; i < children.size(); i++) {
            if (needsParsing(children.get(i))) return true;
        }

        return false;
    }

    /**
     * Recursively converts embedded legacy/MiniMessage text inside {@code component}, returning
     * the original reference untouched if no nodes required conversion.
     *
     * @param component the root component, or {@code null}
     * @return the converted component, or {@code null} if {@code component} was {@code null}
     */
    public @Nullable Component convert(@Nullable Component component) {
        if (component == null) return null;

        List<Component> oldChildren = component.children();
        List<Component> newChildren = oldChildren;
        boolean childrenChanged = false;

        if (!oldChildren.isEmpty()) {
            List<Component> mapped = null;

            for (int i = 0; i < oldChildren.size(); i++) {
                Component oldChild = oldChildren.get(i);
                Component newChild = convert(oldChild);
                if (newChild != oldChild) {
                    if (mapped == null) {
                        mapped = new ArrayList<>(oldChildren.size());

                        for (int j = 0; j < i; j++) {
                            mapped.add(oldChildren.get(j));
                        }
                    }

                    childrenChanged = true;
                }

                if (mapped != null) {
                    mapped.add(newChild);
                }
            }

            if (mapped != null) {
                newChildren = mapped;
            }
        }

        if (component instanceof TextComponent textComponent) {
            String content = textComponent.content();
            if (!needsParsingPredicate.test(content)) {
                return childrenChanged ? textComponent.children(newChildren) : component;
            }

            Component parsed = textParser.apply(content);

            if (newChildren.isEmpty()) {
                if (textComponent.style().isEmpty()) return parsed;
                return parsed.style(parsed.style().merge(textComponent.style(), net.kyori.adventure.text.format.Style.Merge.Strategy.IF_ABSENT_ON_TARGET));
            }

            List<Component> combined = new ArrayList<>(1 + newChildren.size());
            combined.add(parsed);
            combined.addAll(newChildren);
            return Component.text("", textComponent.style()).children(combined);
        }

        if (component instanceof TranslatableComponent translatable) {
            List<TranslationArgument> oldArgs = translatable.arguments();
            List<TranslationArgument> newArgs = oldArgs;
            boolean argsChanged = false;

            if (!oldArgs.isEmpty()) {
                List<TranslationArgument> mapped = null;

                for (int i = 0; i < oldArgs.size(); i++) {
                    TranslationArgument oldArg = oldArgs.get(i);
                    TranslationArgument nextArg = oldArg;

                    if (oldArg.value() instanceof Component argComp) {
                        Component converted = convert(argComp);
                        if (converted != argComp) {
                            nextArg = TranslationArgument.component(converted);
                            argsChanged = true;
                        }
                    }

                    if (argsChanged && mapped == null) {
                        mapped = new ArrayList<>(oldArgs.size());

                        for (int j = 0; j < i; j++) {
                            mapped.add(oldArgs.get(j));
                        }
                    }

                    if (mapped != null) {
                        mapped.add(nextArg);
                    }
                }

                if (mapped != null) {
                    newArgs = mapped;
                }
            }

            if (!argsChanged && !childrenChanged) return component;

            TranslatableComponent result = translatable;
            if (argsChanged) result = result.arguments(newArgs);
            if (childrenChanged) result = result.children(newChildren);
            return result;
        }

        return childrenChanged ? component.children(newChildren) : component;
    }

}
