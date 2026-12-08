package io.github.b077as.jolt;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What a window shows while its web view starts: drawn by the operating system, so it is on screen a fraction of a second
 * after the program starts, while the web view takes a second or more before it can show anything.
 *
 * <p>Give one to a window created hidden ({@link WindowOptions#withVisible(boolean) withVisible(false)} and
 * {@link WindowOptions#withPlaceholder(Placeholder)}). The window then appears at once, showing the placeholder, and the
 * page loads behind it as if it were on screen (its timers and animation frames run at full speed). The page takes the
 * placeholder's place at the first of:
 * <ul>
 *   <li>{@link WebWindow#show()} from Java (so code that shows a hidden window once its page is ready keeps working),</li>
 *   <li>{@code jolt.ready()} from the page,</li>
 *   <li>the {@linkplain #withRevealTimeout(Duration) reveal timeout} (10 seconds unless changed).</li>
 * </ul>
 * Until then {@link WebWindow#isVisible()} answers {@code false} and {@link WebWindow#isShowingPlaceholder()} {@code true}.
 * A window created visible ignores its placeholder.
 *
 * <p>The placeholder is a background colour, a list of {@linkplain Block blocks} (the grey shapes of a "skeleton" screen,
 * placed against the window's edges so they fit any window size), and an optional picture drawn over them. Blocks pulse
 * gently unless {@linkplain #withPulse(boolean) turned off}, and the pointer shows the "starting" cursor over it. Sizes are
 * logical pixels, like the page's CSS pixels, so the placeholder can mirror the page's layout:
 * <pre>{@code
 * int panel = 0x2B2D30;
 * Placeholder skeleton = Placeholder.create()
 *         .withBackgroundColor(0x1E1F22)
 *         .withBlock(Placeholder.Block.of(panel).left(0).top(0).right(0).height(48))              // title bar
 *         .withBlock(Placeholder.Block.of(panel).left(0).top(48).bottom(0).width(240))            // side bar
 *         .withBlock(Placeholder.Block.of(panel).left(264).top(72).right(24).height(32).radius(6)) // a row
 *         .withImage(logoPng, Placeholder.ImageFit.CENTER);
 * WebWindow window = app.createWindow(WindowOptions.defaults().withVisible(false).withPlaceholder(skeleton));
 * }</pre>
 *
 * <p>While the placeholder is up the page cannot be clicked or typed into. A {@linkplain WindowOptions#frameless() frameless}
 * window can be moved by dragging the placeholder on Windows.
 */
public final class Placeholder {

    /** How {@link #withImage(byte[], ImageFit) the picture} is fitted into the window. */
    public enum ImageFit {
        /** In the middle at its own size (see {@link #withImage(byte[], ImageFit, double)}), shrunk if the window is smaller. */
        CENTER,
        /** As large as fits inside the window, keeping its proportions. */
        CONTAIN,
        /** Covers the whole window, keeping its proportions; what sticks out is cut off. */
        COVER,
        /** Stretched to the window's size. */
        STRETCH
    }

    /**
     * A filled rectangle, placed the way CSS places an absolutely positioned box: give the distances from the edges you want
     * it tied to and, along an axis tied to only one edge, its size. Along each axis:
     * <ul>
     *   <li>{@code left} and {@code right}: it stretches between them ({@code width} is ignored);</li>
     *   <li>{@code left} (or {@code right}) and {@code width}: it is tied to that edge;</li>
     *   <li>only {@code left} (or {@code right}): it reaches to the opposite edge;</li>
     *   <li>only {@code width}: it is centred;</li>
     *   <li>nothing: it fills the axis.</li>
     * </ul>
     * The same goes for {@code top}, {@code bottom} and {@code height}. Values are logical pixels; {@code null} means not set.
     *
     * @param rgb    fill colour, {@code 0xRRGGBB}
     * @param radius corner radius in logical pixels; {@code 0} for square corners
     */
    public record Block(Integer left, Integer top, Integer right, Integer bottom, Integer width, Integer height, int rgb,
                        int radius) {

        public Block {
            if (rgb < 0 || rgb > 0xFFFFFF) {
                throw new IllegalArgumentException("rgb must be 0xRRGGBB: " + rgb);
            }
            if (width != null && width < 0 || height != null && height < 0) {
                throw new IllegalArgumentException("a block's size must not be negative: " + width + "x" + height);
            }
            if (radius < 0) {
                throw new IllegalArgumentException("radius must not be negative: " + radius);
            }
        }

        /** A block of colour {@code rgb} ({@code 0xRRGGBB}) that fills the window until it is given a place. */
        public static Block of(int rgb) {
            return new Block(null, null, null, null, null, null, rgb, 0);
        }

        /** A block at {@code x, y} (from the top-left corner) of the given size. */
        public static Block at(int x, int y, int width, int height, int rgb) {
            return new Block(x, y, null, null, width, height, rgb, 0);
        }

        public Block left(int left) {
            return new Block(left, top, right, bottom, width, height, rgb, radius);
        }

        public Block top(int top) {
            return new Block(left, top, right, bottom, width, height, rgb, radius);
        }

        public Block right(int right) {
            return new Block(left, top, right, bottom, width, height, rgb, radius);
        }

        public Block bottom(int bottom) {
            return new Block(left, top, right, bottom, width, height, rgb, radius);
        }

        public Block width(int width) {
            return new Block(left, top, right, bottom, width, height, rgb, radius);
        }

        public Block height(int height) {
            return new Block(left, top, right, bottom, width, height, rgb, radius);
        }

        public Block radius(int radius) {
            return new Block(left, top, right, bottom, width, height, rgb, radius);
        }
    }

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);

    private final Integer backgroundRgb;
    private final List<Block> blocks;
    private final byte[] image;
    private final ImageFit imageFit;
    private final double imageScale;
    private final boolean pulse;
    private final boolean busyCursor;
    private final Duration revealTimeout;

    private Placeholder(Integer backgroundRgb, List<Block> blocks, byte[] image, ImageFit imageFit, double imageScale,
                        boolean pulse, boolean busyCursor, Duration revealTimeout) {
        this.backgroundRgb = backgroundRgb;
        this.blocks = List.copyOf(blocks);
        this.image = image;
        this.imageFit = imageFit;
        this.imageScale = imageScale;
        this.pulse = pulse;
        this.busyCursor = busyCursor;
        this.revealTimeout = revealTimeout;
    }

    /**
     * An empty placeholder: the window's {@linkplain WindowOptions#backgroundRgb() background colour} (white if it has none),
     * the starting cursor and a 10 second reveal timeout. Add blocks and a picture to make it look like the page.
     */
    public static Placeholder create() {
        return new Placeholder(null, List.of(), null, ImageFit.CENTER, 1, true, true, DEFAULT_TIMEOUT);
    }

    /**
     * @param rgb the colour behind everything, {@code 0xRRGGBB}. Without one the window's
     *            {@linkplain WindowOptions#backgroundRgb() background colour} is used, or white
     */
    public Placeholder withBackgroundColor(int rgb) {
        if (rgb < 0 || rgb > 0xFFFFFF) {
            throw new IllegalArgumentException("rgb must be 0xRRGGBB: " + rgb);
        }
        return new Placeholder(rgb, blocks, image, imageFit, imageScale, pulse, busyCursor, revealTimeout);
    }

    /** Adds a block, drawn over the ones added before it. */
    public Placeholder withBlock(Block block) {
        Objects.requireNonNull(block, "block");
        List<Block> more = new ArrayList<>(blocks);
        more.add(block);
        return new Placeholder(backgroundRgb, more, image, imageFit, imageScale, pulse, busyCursor, revealTimeout);
    }

    /** Replaces all blocks. */
    public Placeholder withBlocks(List<Block> blocks) {
        Objects.requireNonNull(blocks, "blocks");
        return new Placeholder(backgroundRgb, blocks, image, imageFit, imageScale, pulse, busyCursor, revealTimeout);
    }

    /** A picture (a logo, or a picture of the page) drawn over the blocks, one image pixel per logical pixel. */
    public Placeholder withImage(byte[] png, ImageFit fit) {
        return withImage(png, fit, 1);
    }

    /**
     * A picture drawn over the blocks.
     *
     * @param png   a PNG with 8 bits per channel, RGB or RGBA (with transparency), not interlaced: what image editors and
     *              browsers save by default. Palette and 16-bit PNGs are refused, and so is anything that is not a PNG
     * @param fit   how it is fitted into the window
     * @param scale how many image pixels make one logical pixel: {@code 2} for a picture drawn for 200% displays, which
     *              then stays sharp there and is shown at half its pixel size at 100%. Only {@link ImageFit#CENTER} uses it
     * @throws IllegalArgumentException if the PNG is not one of the kinds above
     */
    public Placeholder withImage(byte[] png, ImageFit fit, double scale) {
        Objects.requireNonNull(png, "png");
        Objects.requireNonNull(fit, "fit");
        if (!(scale > 0) || Double.isInfinite(scale)) {
            throw new IllegalArgumentException("scale must be positive: " + scale);
        }
        String problem = io.github.b077as.jolt.internal.Placeholders.pngProblem(png);
        if (problem != null) {
            throw new IllegalArgumentException("placeholder image: " + problem);
        }
        return new Placeholder(backgroundRgb, blocks, png.clone(), fit, scale, pulse, busyCursor, revealTimeout);
    }

    /** Whether the blocks pulse (fade a little towards the background and back) to show that something is happening. On by default. */
    public Placeholder withPulse(boolean pulse) {
        return new Placeholder(backgroundRgb, blocks, image, imageFit, imageScale, pulse, busyCursor, revealTimeout);
    }

    /** Whether the pointer shows the operating system's "starting" cursor over the placeholder. On by default. */
    public Placeholder withBusyCursor(boolean busyCursor) {
        return new Placeholder(backgroundRgb, blocks, image, imageFit, imageScale, pulse, busyCursor, revealTimeout);
    }

    /**
     * How long the placeholder may stay up before the page is shown anyway, so a page that never says it is ready (or fails
     * to load) is not hidden for ever. {@link Duration#ZERO} means no limit. The default is 10 seconds.
     */
    public Placeholder withRevealTimeout(Duration timeout) {
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must not be negative: " + timeout);
        }
        return new Placeholder(backgroundRgb, blocks, image, imageFit, imageScale, pulse, busyCursor, timeout);
    }

    /** The background colour ({@code 0xRRGGBB}), or {@code null} to use the window's. */
    public Integer backgroundRgb() {
        return backgroundRgb;
    }

    public List<Block> blocks() {
        return blocks;
    }

    /** The picture's PNG data (a copy), or {@code null}. */
    public byte[] image() {
        return image == null ? null : image.clone();
    }

    public ImageFit imageFit() {
        return imageFit;
    }

    public double imageScale() {
        return imageScale;
    }

    public boolean pulse() {
        return pulse;
    }

    public boolean busyCursor() {
        return busyCursor;
    }

    public Duration revealTimeout() {
        return revealTimeout;
    }

    @Override
    public String toString() {
        return "Placeholder[background=" + (backgroundRgb == null ? "window" : String.format("#%06X", backgroundRgb))
                + ", blocks=" + blocks.size() + ", image=" + (image == null ? "none" : imageFit) + ", pulse=" + pulse
                + ", busyCursor=" + busyCursor + ", revealTimeout=" + revealTimeout + "]";
    }
}
