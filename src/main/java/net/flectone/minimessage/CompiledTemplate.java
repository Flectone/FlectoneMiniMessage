package net.flectone.minimessage;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import net.flectone.minimessage.internal.jit.JitRunner;
import net.flectone.minimessage.internal.jit.TemplateProfile;
import net.flectone.minimessage.internal.template.TemplateAst;
import net.kyori.adventure.text.Component;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Immutable, pre-parsed MiniMessage template that can be rendered repeatedly
 * against different {@link net.kyori.adventure.text.minimessage.tag.resolver.TagResolver}s
 * without re-tokenizing the input string.
 */
@Accessors(fluent = true)
public final class CompiledTemplate {

    /** Shared empty compiled template representing {@code ""}. */
    public static final CompiledTemplate EMPTY = new CompiledTemplate(TemplateAst.EMPTY);

    record BoundSlot(@NonNull Object ownerToken, @NonNull TemplateProfile profile) {
    }

    @Getter(AccessLevel.PACKAGE)
    private final @NonNull TemplateAst ast;
    private final AtomicInteger hits = new AtomicInteger();
    @Getter(AccessLevel.PACKAGE)
    private volatile @Nullable BoundSlot boundSlot;

    CompiledTemplate(@NonNull TemplateAst ast) {
        this.ast = ast;
    }

    /**
     * Returns the raw MiniMessage source string from which this template was compiled.
     *
     * @return the original template string
     */
    public @NonNull String source() {
        return ast.source();
    }

    /**
     * Returns the lowercase names of all tags referenced by this template.
     *
     * @return an unmodifiable set of tag names
     */
    public @NonNull Set<String> presentTags() {
        return ast.presentTags();
    }

    /**
     * Returns {@code true} if this template contains no tags and renders directly to a cached plain component.
     *
     * @return {@code true} when the template has no tags
     */
    public boolean isPlain() {
        return ast.plainComponent() != null;
    }

    @Nullable Component plainComponent() {
        return ast.plainComponent();
    }

    int incrementHits() {
        return hits.incrementAndGet();
    }

    void bindSlot(@NonNull BoundSlot slot) {
        this.boundSlot = slot;
    }

    @Nullable TemplateProfile profile() {
        BoundSlot slot = this.boundSlot;
        return slot != null ? slot.profile() : null;
    }

    @Nullable JitRunner jitRunner() {
        BoundSlot slot = this.boundSlot;
        return slot != null ? slot.profile().runner() : null;
    }

}
