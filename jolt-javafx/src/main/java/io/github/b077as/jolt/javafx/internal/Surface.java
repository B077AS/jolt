package io.github.b077as.jolt.javafx.internal;

import io.github.b077as.jolt.spi.EmbeddedView;
import javafx.geometry.Rectangle2D;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelBuffer;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;

/**
 * The pixels of a view as JavaFX shows them: a {@link PixelBuffer} (premultiplied BGRA, no copy into JavaFX) in an {@link ImageView}. The
 * buffer is bigger than the view by up to a granule in each direction, so that a window that is being resized does not allocate a new
 * one (8 MB at full HD) on every step; the image shows the part that is the view.
 *
 * <p>JavaFX application thread only.
 */
public final class Surface {

    private static final int GRANULE = 256;
    /** A buffer is given up for a smaller one only when this much would be saved in a direction. */
    private static final int SLACK = 768;
    private static final Rectangle2D NOTHING = new Rectangle2D(0, 0, 0, 0);

    private final ImageView image;
    private PixelBuffer<ByteBuffer> pixels;
    private MemorySegment memory;
    private int capacityWidth, capacityHeight, width, height;
    private double scale = 1;

    public Surface(ImageView image) {
        this.image = image;
    }

    private static int round(int pixels) {
        return Math.max(GRANULE, (pixels + GRANULE - 1) / GRANULE * GRANULE);
    }

    /** The view is {@code pxWidth} by {@code pxHeight} physical pixels, shown at {@code scale} pixels per logical pixel. */
    public void resize(int pxWidth, int pxHeight, double scale) {
        int w = Math.max(1, pxWidth), h = Math.max(1, pxHeight);
        int wantedW = round(w), wantedH = round(h);
        if (pixels == null || w > capacityWidth || h > capacityHeight || capacityWidth - wantedW >= SLACK || capacityHeight - wantedH >= SLACK) {
            capacityWidth = wantedW;
            capacityHeight = wantedH;
            ByteBuffer buffer = ByteBuffer.allocateDirect(capacityWidth * capacityHeight * 4);
            memory = MemorySegment.ofBuffer(buffer);
            pixels = new PixelBuffer<>(capacityWidth, capacityHeight, buffer, PixelFormat.getByteBgraPreInstance());
            image.setImage(new WritableImage(pixels));
        }
        if (w != width || h != height || scale != this.scale) {
            width = w;
            height = h;
            this.scale = scale;
            image.setViewport(new Rectangle2D(0, 0, w, h));
            image.setFitWidth(w / scale);
            image.setFitHeight(h / scale);
        }
    }

    /** Takes the new pixels of {@code view}, if it has any, into the image. */
    public void present(EmbeddedView view) {
        if (pixels == null) {
            return;
        }
        int stride = capacityWidth * 4;
        pixels.updateBuffer(buffer -> {
            int[] changed = view.takeFrame(memory, stride, width, height);
            return changed == null ? NOTHING : new Rectangle2D(changed[0], changed[1], changed[2], changed[3]);
        });
    }

    /** The pixel at {@code (x, y)} as {@code 0xAARRGGBB} (premultiplied), or 0 outside; for tests. */
    public int pixel(int x, int y) {
        if (memory == null || x < 0 || y < 0 || x >= width || y >= height) {
            return 0;
        }
        return memory.get(ValueLayout.JAVA_INT, ((long) y * capacityWidth + x) * 4);
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }
}
