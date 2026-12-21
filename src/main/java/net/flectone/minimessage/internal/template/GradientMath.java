package net.flectone.minimessage.internal.template;

import net.flectone.minimessage.internal.template.CompiledTag.GradientTag;
import net.kyori.adventure.text.format.TextColor;
import org.jspecify.annotations.NonNull;

/**
 * Pure color-stop normalization and transition interpolation math for standard colorizer tags.
 */
final class GradientMath {

    private GradientMath() {
    }

    static @NonNull GradientTag normalizeGradient(TextColor @NonNull [] colors, double phase) {
        if (phase < 0.0) {
            return new GradientTag(reverse(colors), 1.0 + phase);
        }
        return new GradientTag(colors, phase);
    }

    static @NonNull TextColor transitionColor(TextColor @NonNull [] colors, float phase) {
        boolean reversed = phase < 0f;
        TextColor[] values = reversed ? reverse(colors) : colors;
        float adjustedPhase = reversed ? phase + 1f : phase;

        float step = 1f / (values.length - 1);
        for (int i = 1; i < values.length; i++) {
            float point = i * step;
            if (point >= adjustedPhase) {
                float factor = 1f + (adjustedPhase - point) * (values.length - 1);
                return reversed
                        ? TextColor.lerp(1f - factor, values[i], values[i - 1])
                        : TextColor.lerp(factor, values[i - 1], values[i]);
            }
        }
        return values[0];
    }

    static TextColor @NonNull [] reverse(TextColor @NonNull [] colors) {
        TextColor[] reversed = new TextColor[colors.length];
        for (int i = 0; i < colors.length; i++) {
            reversed[i] = colors[colors.length - 1 - i];
        }
        return reversed;
    }

}
