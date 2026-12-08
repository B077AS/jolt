package io.github.b077as.jolt.internal;

import io.github.b077as.jolt.Placeholder;

import java.util.ArrayList;
import java.util.List;

/**
 * The platform-independent half of {@link Placeholder}: where its shapes go for a given window size, the pulse, and the
 * picture's pixels. Backends only draw what this computes.
 */
public final class Placeholders {

    /** What the page's {@code jolt.ready()} sends. Never reaches the application's message listeners. */
    public static final String READY_MESSAGE = "\u0001jolt-ready";

    /** One pulse: fade towards the background and back. */
    static final long PULSE_PERIOD_NANOS = 1_600_000_000L;
    /** How far a block fades towards the background at the bottom of the pulse. */
    static final double PULSE_DEPTH = 0.55;
    /** Time between frames of the pulse. */
    public static final int FRAME_MILLIS = 33;

    private Placeholders() {}

    /** A rectangle in device pixels ({@code radius} too) and its colour, {@code 0xRRGGBB}. */
    public record Rect(int x, int y, int width, int height, int radius, int rgb) {}

    /** Pixels ready to draw: premultiplied alpha, bytes in B, G, R, A order (Windows' 32-bit DIB and Cairo's ARGB32 on little-endian). */
    public record Bitmap(int width, int height, byte[] bgra) {}

    public static boolean isReadyMessage(String message) {
        return READY_MESSAGE.equals(message);
    }

    /** Why {@code png} cannot be a placeholder's picture, or {@code null} if it can. Reads the header only. */
    public static String pngProblem(byte[] png) {
        int[] size = ClipboardData.pngSize(png);
        if (size == null) {
            return "not a PNG (or larger than allowed)";
        }
        int depth = png[24] & 0xFF;
        int colorType = png[25] & 0xFF;
        int interlace = png[28] & 0xFF;
        if (depth != 8 || colorType != 2 && colorType != 6) {
            return "only 8-bit RGB or RGBA PNGs are supported (this one has bit depth " + depth + ", colour type " + colorType + ")";
        }
        if (interlace != 0) {
            return "interlaced PNGs are not supported";
        }
        if ((long) size[0] * size[1] > ClipboardData.MAX_DECODED_PIXELS) {
            return "too large: " + size[0] + "x" + size[1];
        }
        return null;
    }

    /** The colour behind everything: the placeholder's own, else the window's, else white. */
    public static int background(Placeholder placeholder, Integer windowBackground) {
        if (placeholder.backgroundRgb() != null) {
            return placeholder.backgroundRgb();
        }
        return windowBackground != null ? windowBackground : 0xFFFFFF;
    }

    /** Where each block goes in a client area of {@code width x height} device pixels at {@code scale} device pixels per logical pixel. */
    public static List<Rect> layout(List<Placeholder.Block> blocks, int width, int height, double scale) {
        List<Rect> out = new ArrayList<>(blocks.size());
        for (Placeholder.Block b : blocks) {
            int[] x = axis(b.left(), b.right(), b.width(), width, scale);
            int[] y = axis(b.top(), b.bottom(), b.height(), height, scale);
            if (x[1] > 0 && y[1] > 0) {
                int radius = Math.min((int) Math.round(b.radius() * scale), Math.min(x[1], y[1]) / 2);
                out.add(new Rect(x[0], y[0], x[1], y[1], radius, b.rgb()));
            }
        }
        return out;
    }

    /** {position, length} along one axis, in device pixels. */
    static int[] axis(Integer start, Integer end, Integer size, int total, double scale) {
        int s = start == null ? 0 : px(start, scale);
        int e = end == null ? 0 : px(end, scale);
        int len = size == null ? 0 : px(size, scale);
        int pos;
        if (start != null && end != null) {
            pos = s;
            len = total - s - e;
        } else if (start != null) {
            pos = s;
            len = size != null ? len : total - s;
        } else if (end != null) {
            len = size != null ? len : total - e;
            pos = total - e - len;
        } else if (size != null) {
            pos = (total - len) / 2;
        } else {
            pos = 0;
            len = total;
        }
        return new int[] {pos, Math.max(0, len)};
    }

    private static int px(int logical, double scale) {
        return (int) Math.round(logical * scale);
    }

    /**
     * A block's colour at time {@code nanos} while pulsing: it fades part of the way towards the background and back. Returns
     * {@code rgb} itself at the start of each period, so the first frame shows the colours as given.
     */
    public static int pulse(int rgb, int background, long nanos) {
        double phase = (Math.floorMod(nanos, PULSE_PERIOD_NANOS)) / (double) PULSE_PERIOD_NANOS;
        double t = PULSE_DEPTH * (1 - Math.cos(2 * Math.PI * phase)) / 2;
        return mix(rgb, background, t);
    }

    static int mix(int from, int to, double t) {
        int r = channel(from >> 16, to >> 16, t);
        int g = channel(from >> 8, to >> 8, t);
        int b = channel(from, to, t);
        return r << 16 | g << 8 | b;
    }

    private static int channel(int from, int to, double t) {
        int a = from & 0xFF;
        int b = to & 0xFF;
        return (int) Math.round(a + (b - a) * t);
    }

    /** Whether anything moves: only then do backends draw more than once. */
    public static boolean animates(Placeholder placeholder) {
        return placeholder.pulse() && !placeholder.blocks().isEmpty();
    }

    /** Where the picture of {@code imageWidth x imageHeight} pixels goes in the client area. */
    public static Rect imageRect(Placeholder.ImageFit fit, double imageScale, int imageWidth, int imageHeight,
                                 int width, int height, double scale) {
        double w;
        double h;
        switch (fit) {
            case STRETCH -> {
                return new Rect(0, 0, width, height, 0, 0);
            }
            case CONTAIN, COVER -> {
                double sx = width / (double) imageWidth;
                double sy = height / (double) imageHeight;
                double s = fit == Placeholder.ImageFit.CONTAIN ? Math.min(sx, sy) : Math.max(sx, sy);
                w = imageWidth * s;
                h = imageHeight * s;
            }
            default -> {
                double s = scale / imageScale;
                w = imageWidth * s;
                h = imageHeight * s;
                if (w > width || h > height) { // shrunk to fit, keeping its proportions
                    double fitIn = Math.min(width / w, height / h);
                    w *= fitIn;
                    h *= fitIn;
                }
            }
        }
        int iw = Math.max(1, (int) Math.round(w));
        int ih = Math.max(1, (int) Math.round(h));
        return new Rect((width - iw) / 2, (height - ih) / 2, iw, ih, 0, 0);
    }

    /** The picture's pixels, or {@code null} if there is none or it cannot be decoded after all. */
    public static Bitmap decode(byte[] png) {
        if (png == null) {
            return null;
        }
        ClipboardData.Image image = ClipboardData.decodePng(png);
        if (image == null) {
            return null;
        }
        byte[] rgba = image.rgba();
        byte[] bgra = new byte[rgba.length];
        for (int i = 0; i < rgba.length; i += 4) {
            int a = rgba[i + 3] & 0xFF;
            bgra[i] = (byte) premultiply(rgba[i + 2] & 0xFF, a);
            bgra[i + 1] = (byte) premultiply(rgba[i + 1] & 0xFF, a);
            bgra[i + 2] = (byte) premultiply(rgba[i] & 0xFF, a);
            bgra[i + 3] = (byte) a;
        }
        return new Bitmap(image.width(), image.height(), bgra);
    }

    private static int premultiply(int c, int a) {
        return (c * a + 127) / 255;
    }

    /**
     * {@code source} resized to {@code width x height}: averaging when it shrinks (so a large picture does not turn grainy),
     * bilinear when it grows. For backends that cannot scale smoothly themselves.
     */
    public static Bitmap resize(Bitmap source, int width, int height) {
        if (source.width() == width && source.height() == height) {
            return source;
        }
        byte[] out = new byte[width * height * 4];
        int sw = source.width();
        int sh = source.height();
        byte[] src = source.bgra();
        double fx = sw / (double) width;
        double fy = sh / (double) height;
        if (fx >= 1 && fy >= 1) {
            for (int y = 0; y < height; y++) {
                int y0 = (int) (y * fy);
                int y1 = Math.max(y0 + 1, Math.min(sh, (int) ((y + 1) * fy)));
                for (int x = 0; x < width; x++) {
                    int x0 = (int) (x * fx);
                    int x1 = Math.max(x0 + 1, Math.min(sw, (int) ((x + 1) * fx)));
                    int b = 0, g = 0, r = 0, a = 0;
                    for (int yy = y0; yy < y1; yy++) {
                        int row = yy * sw;
                        for (int xx = x0; xx < x1; xx++) {
                            int i = (row + xx) * 4;
                            b += src[i] & 0xFF;
                            g += src[i + 1] & 0xFF;
                            r += src[i + 2] & 0xFF;
                            a += src[i + 3] & 0xFF;
                        }
                    }
                    int n = (y1 - y0) * (x1 - x0);
                    int o = (y * width + x) * 4;
                    out[o] = (byte) (b / n);
                    out[o + 1] = (byte) (g / n);
                    out[o + 2] = (byte) (r / n);
                    out[o + 3] = (byte) (a / n);
                }
            }
        } else {
            for (int y = 0; y < height; y++) {
                double sy = Math.max(0, Math.min(sh - 1, (y + 0.5) * fy - 0.5));
                int y0 = (int) sy;
                int y1 = Math.min(sh - 1, y0 + 1);
                double wy = sy - y0;
                for (int x = 0; x < width; x++) {
                    double sx = Math.max(0, Math.min(sw - 1, (x + 0.5) * fx - 0.5));
                    int x0 = (int) sx;
                    int x1 = Math.min(sw - 1, x0 + 1);
                    double wx = sx - x0;
                    int o = (y * width + x) * 4;
                    for (int c = 0; c < 4; c++) {
                        double top = (src[(y0 * sw + x0) * 4 + c] & 0xFF) * (1 - wx) + (src[(y0 * sw + x1) * 4 + c] & 0xFF) * wx;
                        double bottom = (src[(y1 * sw + x0) * 4 + c] & 0xFF) * (1 - wx) + (src[(y1 * sw + x1) * 4 + c] & 0xFF) * wx;
                        out[o + c] = (byte) Math.round(top * (1 - wy) + bottom * wy);
                    }
                }
            }
        }
        return new Bitmap(width, height, out);
    }
}
