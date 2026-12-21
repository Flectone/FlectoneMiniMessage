package net.flectone.minimessage;

import net.flectone.minimessage.internal.template.TemplateAst;
import net.flectone.minimessage.internal.template.TemplateParser;
import net.kyori.adventure.text.format.TextColor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Thin imperative cache shell around the pure {@link TemplateParser}, owning only the optional
 * per-engine parsed color cache.
 */
final class TemplateCompiler {

    private final int maxHoverCompileDepth;
    private final @Nullable BoundedCache<String, TextColor> colorCache;

    TemplateCompiler(@NonNull FlectoneMiniMessageProperties props) {
        this.maxHoverCompileDepth = props.maxHoverCompileDepth();
        int maxColorCacheSize = props.colorCacheSize();
        this.colorCache = maxColorCacheSize > 0 ? new BoundedCache<>(maxColorCacheSize, 64) : null;
    }

    void clearColorCache() {
        if (colorCache != null) {
            colorCache.clear();
        }
    }

    @NonNull CompiledTemplate compile(@NonNull String source) {
        if (source.isEmpty()) return CompiledTemplate.EMPTY;
        return new CompiledTemplate(compileAst(source));
    }

    @NonNull TemplateAst compileAst(@NonNull String source) {
        return TemplateParser.parse(source, maxHoverCompileDepth, this::parseColor);
    }

    private @Nullable TextColor parseColor(@NonNull String value) {
        if (value.isEmpty()) return null;

        BoundedCache<String, TextColor> cache = this.colorCache;
        if (cache != null) {
            TextColor cached = cache.get(value);
            if (cached != null) return cached;
        }

        TextColor color = TemplateParser.parseColorValue(value);
        if (color != null && cache != null) {
            cache.put(value, color);
        }
        return color;
    }

}
