package net.flectone.minimessage.color;

import net.kyori.adventure.text.format.TextColor;
import org.jspecify.annotations.NonNull;

/**
 * Per-codepoint color generator used to apply {@code <gradient>}, {@code <rainbow>},
 * and {@code <pride>} tags across component subtrees.
 */
public interface Colorizer {

    /**
     * Initializes the colorizer for a run of {@code size} colorable code points.
     *
     * @param size total number of code points in the colored region
     */
    void init(int size);

    /**
     * Returns the color at the current cursor position.
     *
     * @return the current text color
     */
    @NonNull TextColor color();

    /**
     * Advances the cursor by one code point.
     */
    void advance();

}
