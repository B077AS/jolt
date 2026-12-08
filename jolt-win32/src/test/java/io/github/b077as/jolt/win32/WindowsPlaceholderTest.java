package io.github.b077as.jolt.win32;

import io.github.b077as.jolt.Placeholder;
import io.github.b077as.jolt.Placeholder.Block;
import io.github.b077as.jolt.WindowOptions;
import io.github.b077as.jolt.contract.WebWindowContract;
import io.github.b077as.jolt.internal.ClipboardData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the Windows placeholder draws (rendered into a bitmap, so the screen and other windows cannot get in the way) and
 * where the web view is kept while it is up. The shared contract covers the behaviour both backends must have.
 */
@EnabledOnOs(OS.WINDOWS)
class WindowsPlaceholderTest {

    private static final int BACKGROUND = 0x1E1F22;
    private static final int PANEL = 0x2B3040;

    /** {@code 0xRRGGBB} at {@code x, y} of a B, G, R, A bitmap; alpha is ignored (GDI leaves it 0). */
    static int pixel(byte[] bgra, int width, int x, int y) {
        int i = (y * width + x) * 4;
        return (bgra[i + 2] & 0xFF) << 16 | (bgra[i + 1] & 0xFF) << 8 | bgra[i] & 0xFF;
    }

    private static Placeholder skeleton() {
        return Placeholder.create().withBackgroundColor(BACKGROUND).withPulse(false)
                .withBlock(Block.of(PANEL).left(0).top(0).right(0).height(40))      // title bar
                .withBlock(Block.of(PANEL).left(0).top(40).bottom(0).width(100))    // side bar
                .withBlock(Block.of(PANEL).right(10).bottom(10).width(60).height(30).radius(15));
    }

    @Test
    void blocksArePaintedWhereTheirEdgesSayOverTheBackground() {
        byte[] bgra = new WindowsPlaceholder(skeleton(), null).render(400, 300, 1);
        assertEquals(PANEL, pixel(bgra, 400, 200, 20), "title bar");
        assertEquals(PANEL, pixel(bgra, 400, 50, 200), "side bar");
        assertEquals(BACKGROUND, pixel(bgra, 400, 250, 150), "the open middle");
        assertEquals(PANEL, pixel(bgra, 400, 360, 275), "the middle of the rounded block in the bottom-right corner");
        assertEquals(BACKGROUND, pixel(bgra, 400, 331, 261), "its rounded corner leaves the background");
    }

    @Test
    void sizesAreLogicalPixelsScaledForTheDisplay() {
        byte[] bgra = new WindowsPlaceholder(skeleton(), null).render(800, 600, 2);
        assertEquals(PANEL, pixel(bgra, 800, 400, 75), "the 40 px title bar is 80 device pixels tall at 200%");
        assertEquals(PANEL, pixel(bgra, 800, 195, 300), "the 100 px side bar is 200 wide");
        assertEquals(BACKGROUND, pixel(bgra, 800, 205, 300));
    }

    @Test
    void withoutItsOwnBackgroundThePlaceholderUsesTheWindowsColour() {
        byte[] bgra = new WindowsPlaceholder(Placeholder.create(), 0x336699).render(50, 50, 1);
        assertEquals(0x336699, pixel(bgra, 50, 25, 25));
        assertEquals(0xFFFFFF, pixel(new WindowsPlaceholder(Placeholder.create(), null).render(50, 50, 1), 50, 25, 25));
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
        byte[] bgra = new WindowsPlaceholder(withPicture, null).render(100, 100, 1);
        assertEquals(0xFF0000, pixel(bgra, 100, 50, 45), "opaque part");
        int blended = pixel(bgra, 100, 50, 55);
        assertTrue(Math.abs((blended >> 16) - 128) <= 2 && (blended & 0xFFFF) == 0, "half see-through over black: " + Integer.toHexString(blended));
        assertEquals(0x000000, pixel(bgra, 100, 10, 10), "outside the picture");
    }

    @Test
    void theWebViewIsKeptBesideTheClientAreaUntilThePageIsRevealed() {
        List<String> seen = new CopyOnWriteArrayList<>();
        WebWindowContract.runApp(30, app -> {
            WindowsWindow window = (WindowsWindow) app.createWindow(WindowOptions.defaults().withSize(400, 300).withVisible(false)
                    .withPlaceholder(skeleton().withRevealTimeout(Duration.ZERO)));
            seen.add("native window visible " + Win32.isWindowVisible(window.hwnd()));
            window.ready().thenRun(() -> app.dispatch(() -> {
                int[] hidden = window.webViewBounds();
                seen.add("up: right edge left of the client area " + (hidden[2] <= 0) + ", full width " + (hidden[2] - hidden[0] > 300));
                window.show();
                app.dispatch(() -> {
                    seen.add("revealed: " + Arrays.toString(Arrays.copyOf(window.webViewBounds(), 2)));
                    window.close();
                });
            }));
        });
        assertEquals(List.of("native window visible true", "up: right edge left of the client area true, full width true",
                "revealed: [0, 0]"), seen);
    }
}
