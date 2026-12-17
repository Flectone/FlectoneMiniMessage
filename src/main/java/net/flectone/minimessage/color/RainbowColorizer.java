package net.flectone.minimessage.color;

import lombok.RequiredArgsConstructor;
import net.kyori.adventure.text.format.TextColor;
import org.jspecify.annotations.NonNull;

/**
 * HSV rainbow colorizer matching Adventure's {@code <rainbow>} tag.
 */
@RequiredArgsConstructor
public final class RainbowColorizer implements Colorizer {

    private final boolean reversed;
    private final double dividedPhase;

    private int size;
    private int colorIndex;

    @Override
    public void init(int size) {
        this.size = size;
        this.colorIndex = reversed ? size - 1 : 0;
    }

    @Override
    public @NonNull TextColor color() {
        float hue = (float) (((float) colorIndex / size + dividedPhase) % 1f);
        if (hue < 0f) {
            hue += 1f;
        }

        return hsvToTextColor(hue);
    }

    @Override
    public void advance() {
        if (reversed) {
            if (colorIndex == 0) {
                colorIndex = size - 1;
            } else {
                colorIndex--;
            }
        } else {
            colorIndex++;
        }
    }

    private static @NonNull TextColor hsvToTextColor(float hue) {
        float h = hue * 6f;
        int sector = (int) Math.floor(h);
        float f = h - sector;
        float q = 1f - f;
        float t = 1f - (1f - f);

        return switch (sector) {
            case 0 -> TextColor.color(1f, t, 0f);
            case 1 -> TextColor.color(q, 1f, 0f);
            case 2 -> TextColor.color(0f, 1f, t);
            case 3 -> TextColor.color(0f, q, 1f);
            case 4 -> TextColor.color(t, 0f, 1f);
            default -> TextColor.color(1f, 0f, q);
        };
    }

}
