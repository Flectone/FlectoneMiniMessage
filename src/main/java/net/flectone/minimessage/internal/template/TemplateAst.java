package net.flectone.minimessage.internal.template;

import net.flectone.minimessage.internal.template.CompiledTag.HoverTag;
import net.flectone.minimessage.internal.template.TemplateOp.CloseTagOp;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.flectone.minimessage.tag.TagPresence;
import net.kyori.adventure.text.Component;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure, immutable parsed representation of a MiniMessage template shared across the compiler,
 * Tier 0 renderer, JIT pipeline, and telemetry without exposing AST internals on public API types.
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public record TemplateAst(
        @NonNull String source,
        @Nullable Component plainComponent,
        @NonNull List<TemplateOp> ops,
        @NonNull Set<String> presentTags
) {

    public static final TemplateAst EMPTY = new TemplateAst("", Component.empty(), List.of(), Set.of());

    public static @NonNull TemplateAst of(@NonNull String source,
                                          @Nullable Component plainComponent,
                                          @NonNull List<TemplateOp> ops,
                                          @Nullable Set<String> presentTags) {
        return new TemplateAst(source, plainComponent, ops,
                presentTags != null ? presentTags : computePresentTags(ops));
    }

    public static @NonNull Set<String> computePresentTags(@NonNull List<TemplateOp> ops) {
        if (ops.isEmpty()) {
            return Set.of();
        }

        Set<String> tags = new HashSet<>();
        for (TemplateOp op : ops) {
            if (op instanceof OpenTagOp open) {
                if (!open.name().isEmpty()) {
                    tags.add(open.name());
                    if (open.name().startsWith("!") && open.name().length() > 1) {
                        tags.add(open.name().substring(1));
                    }
                }

                if (open.hasDynamicArgs()) {
                    if (open.compiled() instanceof HoverTag hover) {
                        tags.addAll(hover.ast().presentTags());
                    } else {
                        for (String arg : open.arguments()) {
                            if (arg.indexOf('<') >= 0) {
                                tags.addAll(TagPresence.scan(arg));
                            }
                        }
                    }
                }
            } else if (op instanceof CloseTagOp close && !close.name().isEmpty()) {
                tags.add(close.name());
            }
        }

        return tags.isEmpty() ? Set.of() : Set.copyOf(tags);
    }

}
