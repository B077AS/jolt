package io.github.b077as.jolt.linux;

import io.github.b077as.jolt.Placeholder;
import io.github.b077as.jolt.Placeholder.Block;
import io.github.b077as.jolt.internal.ClipboardData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the GTK placeholder draws, rendered with Cairo into an image (no display needed). The shared contract, run by
 * {@link LinuxBackendTest}, covers the behaviour in a real window.
 */
@EnabledOnOs(OS.LINUX)
class LinuxPlaceholderTest {

    private static final int BACKGROUND = 0x1E1F22;
    private static final int PANEL = 0x2B3040;

    /** {@code 0xRRGGBB} at {@code x, y} of a B, G, R, A image. */
    static int pixel(byte[] bgra, int width, int x, int y) {
        int i = (y * width + x) * 4;
        return (bgra[i + 2] & 0xFF) << 16 | (bgra[i + 1] & 0xFF) << 8 | bgra[i] & 0xFF;
    }

    private static Placeholder skeleton() {
        return Placeholder.create().withBackgroundColor(BACKGROUND).withPulse(false)
                .withBlock(Block.of(PANEL).left(0).top(0).right(0).height(40))
                .withBlock(Block.of(PANEL).left(0).top(40).bottom(0).width(100))
                .withBlock(Block.of(PANEL).right(10).bottom(10).width(60).height(30).radius(15));
    }

    @Test
    void blocksArePaintedWhereTheirEdgesSayOverTheBackground() {
        byte[] bgra = GtkPlaceholder.render(skeleton(), null, 400, 300);
        assertEquals(PANEL, pixel(bgra, 400, 200, 20), "title bar");
        assertEquals(PANEL, pixel(bgra, 400, 50, 200), "side bar");
        assertEquals(BACKGROUND, pixel(bgra, 400, 250, 150), "the open middle");
        assertEquals(PANEL, pixel(bgra, 400, 360, 275), "the middle of the rounded block in the bottom-right corner");
        assertEquals(BACKGROUND, pixel(bgra, 400, 331, 261), "its rounded corner leaves the background");
    }

    @Test
    void withoutItsOwnBackgroundThePlaceholderUsesTheWindowsColour() {
        assertEquals(0x336699, pixel(GtkPlaceholder.render(Placeholder.create(), 0x336699, 50, 50), 50, 25, 25));
        assertEquals(0xFFFFFF, pixel(GtkPlaceholder.render(Placeholder.create(), null, 50, 50), 50, 25, 25));
    }

    @Test
    void thePictureIsBlendedOverWhatIsUnderIt() {
        byte[] rgba = new byte[20 * 20 * 4];
        for (int i = 0; i < rgba.length; i += 4) {
            rgba[i] = (byte) 255; // red
            rgba[i + 3] = (byte) (i < rgba.length / 2 ? 255 : 128); // top half opaque, bottom half half see-through
        }
        byte[] png = ClipboardData.encodePng(new ClipboardData.Image(20, 20, rgba));
        Placeholder withPicture = Placeholder.create().withBackgroundColor(0x000000).withImage(png, Placeholder.ImageFit.CENTER);
        byte[] bgra = GtkPlaceholder.render(withPicture, null, 100, 100);
        assertEquals(0xFF0000, pixel(bgra, 100, 50, 45), "opaque part");
        int blended = pixel(bgra, 100, 50, 55);
        assertTrue(Math.abs((blended >> 16) - 128) <= 2 && (blended & 0xFFFF) == 0, "half see-through over black: " + Integer.toHexString(blended));
        assertEquals(0x000000, pixel(bgra, 100, 10, 10), "outside the picture");
    }
}
