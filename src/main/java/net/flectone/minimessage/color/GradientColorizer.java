package net.flectone.minimessage.color;

import net.kyori.adventure.text.format.TextColor;
import org.jspecify.annotations.NonNull;

/**
 * Multi-stop linear RGB gradient colorizer matching Adventure's {@code <gradient>} and {@code <pride>} interpolation.
 */
public final class GradientColorizer implements Colorizer {

    private final TextColor[] colors;
    private final double normalizedPhase;

    private double multiplier;
    private double phase;
    private int index;

    /**
     * Creates a gradient colorizer from pre-normalized stops and phase.
     *
     * @param normalizedColors color stops (at least 2, reversed if original phase was negative)
     * @param normalizedPhase normalized phase in {@code [0.0, 1.0]}
     */
    public GradientColorizer(TextColor @NonNull [] normalizedColors, double normalizedPhase) {
        this.colors = normalizedColors;
        this.normalizedPhase = normalizedPhase;
    }

    @Override
    public void init(int size) {
        multiplier = size == 1 ? 0 : (double) (colors.length - 1) / (size - 1);
        phase = normalizedPhase * (colors.length - 1);
        index = 0;
    }

    @Override
    public @NonNull TextColor color() {
        double position = (index * multiplier) + phase;
        int lowUnclamped = (int) Math.floor(position);
        int high = Math.floorMod((int) Math.ceil(position), colors.length);
        int low = Math.floorMod(lowUnclamped, colors.length);

        return TextColor.lerp((float) position - lowUnclamped, colors[low], colors[high]);
    }

    @Override
    public void advance() {
        index++;
    }

}
