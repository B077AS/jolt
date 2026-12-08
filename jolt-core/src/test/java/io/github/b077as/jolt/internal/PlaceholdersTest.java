package io.github.b077as.jolt.internal;

import io.github.b077as.jolt.Placeholder;
import io.github.b077as.jolt.Placeholder.Block;
import io.github.b077as.jolt.Placeholder.ImageFit;
import io.github.b077as.jolt.WindowOptions;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlaceholdersTest {

    /** A PNG of {@code width x height} pixels, every one {@code r, g, b, a}. */
    static byte[] png(int width, int height, int r, int g, int b, int a) {
        byte[] rgba = new byte[width * height * 4];
        for (int i = 0; i < rgba.length; i += 4) {
            rgba[i] = (byte) r;
            rgba[i + 1] = (byte) g;
            rgba[i + 2] = (byte) b;
            rgba[i + 3] = (byte) a;
        }
        return ClipboardData.encodePng(new ClipboardData.Image(width, height, rgba));
    }

    private static Placeholders.Rect only(Block block, int width, int height, double scale) {
        List<Placeholders.Rect> rects = Placeholders.layout(List.of(block), width, height, scale);
        assertEquals(1, rects.size());
        return rects.getFirst();
    }

    private static void assertRect(int x, int y, int w, int h, Placeholders.Rect r) {
        assertEquals(List.of(x, y, w, h), List.of(r.x(), r.y(), r.width(), r.height()), r.toString());
    }

    // ---- layout ----

    @Test
    void aBlockWithNothingSetFillsTheWindow() {
        assertRect(0, 0, 800, 600, only(Block.of(0x111111), 800, 600, 1));
    }

    @Test
    void aBlockTiedToBothEdgesStretchesBetweenThemAndIgnoresItsSize() {
        assertRect(10, 20, 770, 540, only(Block.of(0).left(10).right(20).top(20).bottom(40).width(5).height(5), 800, 600, 1));
    }

    @Test
    void aBlockTiedToOneEdgeWithASizeStaysAgainstThatEdge() {
        assertRect(10, 20, 100, 30, only(Block.of(0).left(10).top(20).width(100).height(30), 800, 600, 1));
        // right and bottom: measured from the far edges, so it moves when the window grows
        assertRect(800 - 20 - 100, 600 - 40 - 30, 100, 30, only(Block.of(0).right(20).bottom(40).width(100).height(30), 800, 600, 1));
    }

    @Test
    void aBlockTiedToOneEdgeWithoutASizeReachesTheOppositeEdge() {
        assertRect(240, 48, 560, 552, only(Block.of(0).left(240).top(48), 800, 600, 1));
        assertRect(0, 0, 780, 590, only(Block.of(0).right(20).bottom(10), 800, 600, 1));
    }

    @Test
    void aBlockWithOnlyASizeIsCentred() {
        assertRect(350, 275, 100, 50, only(Block.of(0).width(100).height(50), 800, 600, 1));
    }

    @Test
    void theAtShorthandPlacesFromTheTopLeftCorner() {
        assertRect(5, 6, 7, 8, only(Block.at(5, 6, 7, 8, 0), 800, 600, 1));
    }

    @Test
    void logicalPixelsAreScaledToDevicePixels() {
        Placeholders.Rect r = only(Block.of(0).left(10).top(0).right(0).height(48).radius(6), 1600, 1200, 1.5);
        assertRect(15, 0, 1585, 72, r);
        assertEquals(9, r.radius());
    }

    @Test
    void blocksWithNoRoomLeftAreDroppedAndTheOthersKeepTheirColours() {
        List<Placeholders.Rect> rects = Placeholders.layout(List.of(
                Block.of(0xAA0000).left(0).width(100),
                Block.of(0x00BB00).left(500).right(500), // nothing left between the two edges
                Block.of(0x0000CC).right(0).width(100)), 800, 600, 1);
        assertEquals(2, rects.size());
        assertEquals(0xAA0000, rects.get(0).rgb());
        assertEquals(0x0000CC, rects.get(1).rgb());
    }

    @Test
    void aRadiusLargerThanHalfTheBlockIsCut() {
        assertEquals(10, only(Block.at(0, 0, 100, 20, 0).radius(50), 800, 600, 1).radius());
    }

    // ---- pulse ----

    @Test
    void thePulseStartsAtTheGivenColourAndFadesPartWayTowardsTheBackground() {
        assertEquals(0x808080, Placeholders.pulse(0x808080, 0x000000, 0));
        assertEquals(0x808080, Placeholders.pulse(0x808080, 0x000000, Placeholders.PULSE_PERIOD_NANOS));
        int deepest = Placeholders.pulse(0x808080, 0x000000, Placeholders.PULSE_PERIOD_NANOS / 2);
        int expected = (int) Math.round(0x80 * (1 - Placeholders.PULSE_DEPTH));
        assertEquals(expected << 16 | expected << 8 | expected, deepest);
    }

    @Test
    void onlyAPlaceholderWithBlocksAndThePulseOnAnimates() {
        assertFalse(Placeholders.animates(Placeholder.create()));
        assertTrue(Placeholders.animates(Placeholder.create().withBlock(Block.of(0))));
        assertFalse(Placeholders.animates(Placeholder.create().withBlock(Block.of(0)).withPulse(false)));
    }

    // ---- background ----

    @Test
    void theBackgroundIsThePlaceholdersThenTheWindowsThenWhite() {
        assertEquals(0x123456, Placeholders.background(Placeholder.create().withBackgroundColor(0x123456), 0x654321));
        assertEquals(0x654321, Placeholders.background(Placeholder.create(), 0x654321));
        assertEquals(0xFFFFFF, Placeholders.background(Placeholder.create(), null));
    }

    // ---- the picture ----

    @Test
    void aCentredPictureHasItsOwnSizeTimesTheDisplayScaleOverItsOwnScale() {
        assertRect(350, 250, 100, 100, Placeholders.imageRect(ImageFit.CENTER, 1, 100, 100, 800, 600, 1));
        assertRect(300, 200, 200, 200, Placeholders.imageRect(ImageFit.CENTER, 1, 100, 100, 800, 600, 2));
        // drawn for 200%: half its pixel size at 100%, its own pixels at 200%
        assertRect(375, 275, 50, 50, Placeholders.imageRect(ImageFit.CENTER, 2, 100, 100, 800, 600, 1));
        assertRect(350, 250, 100, 100, Placeholders.imageRect(ImageFit.CENTER, 2, 100, 100, 800, 600, 2));
    }

    @Test
    void aCentredPictureLargerThanTheWindowIsShrunkKeepingItsProportions() {
        assertRect(0, 150, 800, 300, Placeholders.imageRect(ImageFit.CENTER, 1, 1600, 600, 800, 600, 1));
    }

    @Test
    void containCoverAndStretchFillTheWindowInTheirOwnWays() {
        assertRect(100, 0, 600, 600, Placeholders.imageRect(ImageFit.CONTAIN, 1, 10, 10, 800, 600, 1));
        assertRect(0, -100, 800, 800, Placeholders.imageRect(ImageFit.COVER, 1, 10, 10, 800, 600, 1));
        assertRect(0, 0, 800, 600, Placeholders.imageRect(ImageFit.STRETCH, 1, 10, 10, 800, 600, 1));
    }

    @Test
    void decodingPremultipliesAndOrdersTheBytesBlueGreenRedAlpha() {
        Placeholders.Bitmap bitmap = Placeholders.decode(png(2, 1, 200, 100, 50, 128));
        assertNotNull(bitmap);
        assertEquals(2, bitmap.width());
        assertEquals(1, bitmap.height());
        byte[] first = java.util.Arrays.copyOf(bitmap.bgra(), 4);
        assertArrayEquals(new byte[] {(byte) 25, (byte) 50, (byte) 100, (byte) 128}, first);
        assertNull(Placeholders.decode(null));
    }

    @Test
    void shrinkingAveragesAndGrowingKeepsAPlainColour() {
        byte[] src = new byte[] {0, 0, 0, (byte) 255, (byte) 200, (byte) 200, (byte) 200, (byte) 255};
        Placeholders.Bitmap half = Placeholders.resize(new Placeholders.Bitmap(2, 1, src), 1, 1);
        assertEquals(100, half.bgra()[0] & 0xFF);
        assertEquals(255, half.bgra()[3] & 0xFF);

        Placeholders.Bitmap plain = Placeholders.decode(png(3, 3, 10, 20, 30, 255));
        Placeholders.Bitmap grown = Placeholders.resize(plain, 7, 5);
        for (int i = 0; i < grown.bgra().length; i += 4) {
            assertEquals(30, grown.bgra()[i] & 0xFF);
            assertEquals(20, grown.bgra()[i + 1] & 0xFF);
            assertEquals(10, grown.bgra()[i + 2] & 0xFF);
        }
        assertTrue(Placeholders.resize(plain, 3, 3) == plain, "the same size is not copied");
    }

    @Test
    void onlyPlainEightBitPngsAreAccepted() {
        assertNull(Placeholders.pngProblem(png(4, 4, 1, 2, 3, 4)));
        assertNotNull(Placeholders.pngProblem(new byte[] {1, 2, 3}));
        byte[] palette = png(4, 4, 1, 2, 3, 4);
        palette[25] = 3;
        assertTrue(Placeholders.pngProblem(palette).contains("colour type 3"));
        byte[] sixteen = png(4, 4, 1, 2, 3, 4);
        sixteen[24] = 16;
        assertNotNull(Placeholders.pngProblem(sixteen));
        byte[] interlaced = png(4, 4, 1, 2, 3, 4);
        interlaced[28] = 1;
        assertTrue(Placeholders.pngProblem(interlaced).contains("interlaced"));
    }

    // ---- the public options ----

    @Test
    void aPlaceholderRefusesWhatItCannotDraw() {
        assertThrows(IllegalArgumentException.class, () -> Placeholder.create().withImage(new byte[] {1, 2, 3}, ImageFit.CENTER));
        assertThrows(IllegalArgumentException.class, () -> Placeholder.create().withImage(png(1, 1, 0, 0, 0, 0), ImageFit.CENTER, 0));
        assertThrows(IllegalArgumentException.class, () -> Placeholder.create().withRevealTimeout(Duration.ofSeconds(-1)));
        assertThrows(IllegalArgumentException.class, () -> Placeholder.create().withBackgroundColor(0x1000000));
        assertThrows(IllegalArgumentException.class, () -> Block.of(-1));
        assertThrows(IllegalArgumentException.class, () -> Block.of(0).width(-1));
        assertThrows(IllegalArgumentException.class, () -> Block.of(0).radius(-1));
    }

    @Test
    void aPlaceholderIsImmutableAndKeepsItsOwnCopyOfThePicture() {
        byte[] picture = png(2, 2, 9, 9, 9, 255);
        Placeholder base = Placeholder.create();
        Placeholder full = base.withBlock(Block.of(1)).withImage(picture, ImageFit.COVER).withPulse(false).withBusyCursor(false)
                .withRevealTimeout(Duration.ZERO);
        assertTrue(base.blocks().isEmpty());
        assertNull(base.image());
        assertEquals(1, full.blocks().size());
        assertEquals(ImageFit.COVER, full.imageFit());
        assertFalse(full.pulse());
        assertFalse(full.busyCursor());
        assertEquals(Duration.ZERO, full.revealTimeout());
        picture[40] ^= 1;
        assertFalse(java.util.Arrays.equals(picture, full.image()));
        assertEquals(Duration.ofSeconds(10), base.revealTimeout());
        assertThrows(UnsupportedOperationException.class, () -> full.blocks().add(Block.of(0)));
    }

    @Test
    void windowOptionsCarryThePlaceholderThroughEveryOtherSetting() {
        Placeholder placeholder = Placeholder.create();
        WindowOptions options = WindowOptions.defaults().withPlaceholder(placeholder).withTitle("t").withSize(10, 10)
                .withVisible(false).withFrameless(true).withMaximized(true).withBackgroundColor(1);
        assertTrue(options.placeholder() == placeholder);
        assertNull(WindowOptions.defaults().placeholder());
        // the constructor from before there were placeholders still works
        WindowOptions old = new WindowOptions("t", 1, 1, false, true, null, null, null, null, false, true, 0, 0, null, false, true);
        assertNull(old.placeholder());
    }

    @Test
    void thePagesReadyCallIsPartOfTheBridgeAndRecognised() {
        assertTrue(BridgeScript.build("x(m)").contains("ready: () => send('\\u0001jolt-ready')"));
        assertTrue(Placeholders.isReadyMessage("\u0001jolt-ready"));
        assertFalse(Placeholders.isReadyMessage("ready"));
    }
}
