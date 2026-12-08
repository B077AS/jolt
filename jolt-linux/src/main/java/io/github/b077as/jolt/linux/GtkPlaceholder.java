package io.github.b077as.jolt.linux;

import io.github.b077as.jolt.Placeholder;
import io.github.b077as.jolt.internal.Placeholders;
import io.github.b077as.jolt.internal.ffi.Native;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_DOUBLE;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/**
 * A window's {@link Placeholder} on GTK: a drawing area laid over the web view in a {@code GtkOverlay}. The web view stays
 * mapped underneath, so WebKit treats the page as visible (timers and animation frames at full speed) while nothing of it
 * can be seen or clicked. Revealing destroys the drawing area; the overlay stays, so the web view is never reparented (which
 * would make WebKit drop and rebuild its drawing). The functions are bound here, not in {@link Gtk}, so a program without a
 * placeholder does not pay for them at startup. UI thread only.
 */
final class GtkPlaceholder {

    private static final Arena LIBS = Arena.global();
    private static final SymbolLookup GTK = SymbolLookup.libraryLookup("libgtk-3.so.0", LIBS);
    private static final SymbolLookup GDK = SymbolLookup.libraryLookup("libgdk-3.so.0", LIBS);
    private static final SymbolLookup GOBJECT = SymbolLookup.libraryLookup("libgobject-2.0.so.0", LIBS);
    private static final SymbolLookup CAIRO = SymbolLookup.libraryLookup("libcairo.so.2", LIBS);

    private static final MethodHandle OVERLAY_NEW = Native.downcall(GTK, "gtk_overlay_new", FunctionDescriptor.of(ADDRESS));
    private static final MethodHandle OVERLAY_ADD_OVERLAY = Native.downcall(GTK, "gtk_overlay_add_overlay",
            FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));
    private static final MethodHandle DRAWING_AREA_NEW = Native.downcall(GTK, "gtk_drawing_area_new", FunctionDescriptor.of(ADDRESS));
    private static final MethodHandle WIDGET_ADD_TICK_CALLBACK = Native.downcall(GTK, "gtk_widget_add_tick_callback",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
    private static final MethodHandle WIDGET_QUEUE_DRAW = Native.downcall(GTK, "gtk_widget_queue_draw", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle WIDGET_DESTROY = Native.downcall(GTK, "gtk_widget_destroy", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle WIDGET_SHOW = Native.downcall(GTK, "gtk_widget_show", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle WIDGET_GET_WINDOW = Native.downcall(GTK, "gtk_widget_get_window", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle WIDGET_GET_ALLOCATED_WIDTH = Native.downcall(GTK, "gtk_widget_get_allocated_width",
            FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle WIDGET_GET_ALLOCATED_HEIGHT = Native.downcall(GTK, "gtk_widget_get_allocated_height",
            FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle WIDGET_SET_CAN_FOCUS = Native.downcall(GTK, "gtk_widget_set_can_focus",
            FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT));
    private static final MethodHandle WIDGET_GRAB_FOCUS = Native.downcall(GTK, "gtk_widget_grab_focus", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle WIDGET_ADD_EVENTS = Native.downcall(GTK, "gtk_widget_add_events", FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT));
    private static final MethodHandle CONTAINER_ADD = Native.downcall(GTK, "gtk_container_add", FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));
    private static final MethodHandle CURSOR_NEW_FROM_NAME = Native.downcall(GDK, "gdk_cursor_new_from_name",
            FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS));
    private static final MethodHandle DISPLAY_GET_DEFAULT = Native.downcall(GDK, "gdk_display_get_default", FunctionDescriptor.of(ADDRESS));
    private static final MethodHandle WINDOW_SET_CURSOR = Native.downcall(GDK, "gdk_window_set_cursor", FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));
    private static final MethodHandle OBJECT_UNREF = Native.downcall(GOBJECT, "g_object_unref", FunctionDescriptor.ofVoid(ADDRESS));

    private static final MethodHandle SET_SOURCE_RGB = Native.downcall(CAIRO, "cairo_set_source_rgb",
            FunctionDescriptor.ofVoid(ADDRESS, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE));
    private static final MethodHandle RECTANGLE = Native.downcall(CAIRO, "cairo_rectangle",
            FunctionDescriptor.ofVoid(ADDRESS, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE));
    private static final MethodHandle ARC = Native.downcall(CAIRO, "cairo_arc",
            FunctionDescriptor.ofVoid(ADDRESS, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE));
    private static final MethodHandle NEW_SUB_PATH = Native.downcall(CAIRO, "cairo_new_sub_path", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle CLOSE_PATH = Native.downcall(CAIRO, "cairo_close_path", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle FILL = Native.downcall(CAIRO, "cairo_fill", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle PAINT = Native.downcall(CAIRO, "cairo_paint", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle SAVE = Native.downcall(CAIRO, "cairo_save", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle RESTORE = Native.downcall(CAIRO, "cairo_restore", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle TRANSLATE = Native.downcall(CAIRO, "cairo_translate",
            FunctionDescriptor.ofVoid(ADDRESS, JAVA_DOUBLE, JAVA_DOUBLE));
    private static final MethodHandle SCALE = Native.downcall(CAIRO, "cairo_scale", FunctionDescriptor.ofVoid(ADDRESS, JAVA_DOUBLE, JAVA_DOUBLE));
    private static final MethodHandle SET_SOURCE_SURFACE = Native.downcall(CAIRO, "cairo_set_source_surface",
            FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, JAVA_DOUBLE, JAVA_DOUBLE));
    private static final MethodHandle IMAGE_SURFACE_CREATE_FOR_DATA = Native.downcall(CAIRO, "cairo_image_surface_create_for_data",
            FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT));
    private static final MethodHandle IMAGE_SURFACE_CREATE = Native.downcall(CAIRO, "cairo_image_surface_create",
            FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT));
    private static final MethodHandle IMAGE_SURFACE_GET_DATA = Native.downcall(CAIRO, "cairo_image_surface_get_data",
            FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle IMAGE_SURFACE_GET_STRIDE = Native.downcall(CAIRO, "cairo_image_surface_get_stride",
            FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle SURFACE_FLUSH = Native.downcall(CAIRO, "cairo_surface_flush", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle CREATE = Native.downcall(CAIRO, "cairo_create", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle DESTROY = Native.downcall(CAIRO, "cairo_destroy", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle SURFACE_DESTROY = Native.downcall(CAIRO, "cairo_surface_destroy", FunctionDescriptor.ofVoid(ADDRESS));

    private static final int CAIRO_FORMAT_ARGB32 = 0;
    private static final int GDK_BUTTON_PRESS_MASK = 1 << 8;
    /** GdkEventButton on 64-bit: type(4) pad(4) window(8) send_event(1) pad(3) time(4) x(8) y(8) axes(8) state(4) button(4). */
    private static final long EVENT_BUTTON_OFFSET = 52;

    private final Placeholder placeholder;
    private final int background;
    private final Placeholders.Bitmap image;
    private final boolean animates;
    private final long started = System.nanoTime();
    /** Holds the picture's pixels for as long as the Cairo surface that reads them. */
    private final Arena pixels = Arena.ofShared();
    private MemorySegment imageSurface = MemorySegment.NULL;
    private MemorySegment area = MemorySegment.NULL;
    /** Holds the web view and, over it, the drawing area; stays in the window after the drawing area is gone. */
    private MemorySegment overlay = MemorySegment.NULL;
    private boolean cursorSet;
    private boolean disposed;

    /**
     * Puts {@code webView} into a new overlay in {@code window}, with the placeholder's drawing area over it.
     *
     * @param id the window's registry id, passed to the callbacks
     */
    GtkPlaceholder(Placeholder placeholder, Integer windowBackground, MemorySegment window, MemorySegment webView, long id) {
        this(placeholder, windowBackground);
        overlay = (MemorySegment) call(OVERLAY_NEW);
        call(CONTAINER_ADD, overlay, webView);
        area = (MemorySegment) call(DRAWING_AREA_NEW);
        call(WIDGET_SET_CAN_FOCUS, area, 1); // takes the keyboard while it is up, so keys do not reach the page behind it
        call(WIDGET_ADD_EVENTS, area, GDK_BUTTON_PRESS_MASK);
        call(OVERLAY_ADD_OVERLAY, overlay, area);
        MemorySegment key = MemorySegment.ofAddress(id);
        Gtk.connect(area, "draw", Callbacks.PLACEHOLDER_DRAW, key);
        Gtk.connect(area, "button-press-event", Callbacks.PLACEHOLDER_PRESS, key);
        call(WIDGET_SHOW, area);
        call(WIDGET_SHOW, overlay);
        call(CONTAINER_ADD, window, overlay);
        if (animates) {
            int ignored = (int) call(WIDGET_ADD_TICK_CALLBACK, area, Callbacks.PLACEHOLDER_TICK, key, MemorySegment.NULL);
        }
    }

    /** Only draws; no widgets. For {@link #render}. */
    private GtkPlaceholder(Placeholder placeholder, Integer windowBackground) {
        this.placeholder = placeholder;
        this.background = Placeholders.background(placeholder, windowBackground);
        this.image = Placeholders.decode(placeholder.image());
        this.animates = Placeholders.animates(placeholder);
    }

    /**
     * Draws {@code placeholder} into a new {@code width x height} image instead of a window and returns its pixels: B, G, R, A,
     * rows from the top. For tests, which can then check colours without a display.
     */
    static byte[] render(Placeholder placeholder, Integer windowBackground, int width, int height) {
        GtkPlaceholder painter = new GtkPlaceholder(placeholder, windowBackground);
        MemorySegment surface = (MemorySegment) call(IMAGE_SURFACE_CREATE, CAIRO_FORMAT_ARGB32, width, height);
        try {
            MemorySegment cr = (MemorySegment) call(CREATE, surface);
            painter.paint(cr, width, height);
            call(DESTROY, cr);
            call(SURFACE_FLUSH, surface);
            int stride = (int) call(IMAGE_SURFACE_GET_STRIDE, surface);
            MemorySegment data = ((MemorySegment) call(IMAGE_SURFACE_GET_DATA, surface)).reinterpret((long) stride * height);
            byte[] out = new byte[width * height * 4];
            for (int y = 0; y < height; y++) {
                MemorySegment.copy(data, java.lang.foreign.ValueLayout.JAVA_BYTE, (long) y * stride, out, y * width * 4, width * 4);
            }
            return out;
        } finally {
            call(SURFACE_DESTROY, surface);
            painter.freeImage();
        }
    }

    /** The widget that now sits in the window in place of the web view. */
    MemorySegment content() {
        return overlay;
    }

    /** Takes the keyboard focus, once the window is on screen. */
    void focus() {
        if (!disposed) {
            call(WIDGET_GRAB_FOCUS, area);
        }
    }

    /** Gives {@code widget} the keyboard focus (the web view, once the page is revealed). */
    static void grabFocus(MemorySegment widget) {
        call(WIDGET_GRAB_FOCUS, widget);
    }

    /** Frees what was drawn with, after the window (and with it the drawing area) has been destroyed. */
    void release() {
        if (disposed) {
            return;
        }
        disposed = true;
        freeImage();
    }

    /** The next frame of the pulse; {@code false} once there is none to draw. */
    boolean tick() {
        if (disposed) {
            return false;
        }
        call(WIDGET_QUEUE_DRAW, area);
        return true;
    }

    /** Whether a press on it should move the window (button 1). */
    static boolean isMoveButton(MemorySegment event) {
        return event.reinterpret(EVENT_BUTTON_OFFSET + 4).get(JAVA_INT, EVENT_BUTTON_OFFSET) == 1;
    }

    /** Takes the drawing area away; the page underneath shows. */
    void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        call(WIDGET_DESTROY, area); // also ends its tick callback and its signal connections
        freeImage();
    }

    private void freeImage() {
        if (!imageSurface.equals(MemorySegment.NULL)) {
            call(SURFACE_DESTROY, imageSurface);
            imageSurface = MemorySegment.NULL;
        }
        pixels.close();
    }

    /** Answers the area's {@code draw} signal. Cairo works in logical pixels here; GTK has already scaled it for the display. */
    void draw(MemorySegment cr) {
        if (disposed) {
            return;
        }
        if (!cursorSet && placeholder.busyCursor()) {
            cursorSet = true;
            setStartingCursor();
        }
        paint(cr, (int) call(WIDGET_GET_ALLOCATED_WIDTH, area), (int) call(WIDGET_GET_ALLOCATED_HEIGHT, area));
    }

    private void paint(MemorySegment cr, int width, int height) {
        setColour(cr, background);
        call(PAINT, cr);
        long now = System.nanoTime() - started;
        for (Placeholders.Rect b : Placeholders.layout(placeholder.blocks(), width, height, 1)) {
            setColour(cr, animates ? Placeholders.pulse(b.rgb(), background, now) : b.rgb());
            if (b.radius() > 0) {
                roundedRectangle(cr, b.x(), b.y(), b.width(), b.height(), b.radius());
            } else {
                call(RECTANGLE, cr, (double) b.x(), (double) b.y(), (double) b.width(), (double) b.height());
            }
            call(FILL, cr);
        }
        if (image != null) {
            Placeholders.Rect at = Placeholders.imageRect(placeholder.imageFit(), placeholder.imageScale(), image.width(),
                    image.height(), width, height, 1);
            call(SAVE, cr);
            call(TRANSLATE, cr, (double) at.x(), (double) at.y());
            call(SCALE, cr, at.width() / (double) image.width(), at.height() / (double) image.height());
            call(SET_SOURCE_SURFACE, cr, imageSurface(), 0.0, 0.0);
            call(PAINT, cr);
            call(RESTORE, cr);
        }
    }

    private MemorySegment imageSurface() {
        if (imageSurface.equals(MemorySegment.NULL)) {
            MemorySegment data = pixels.allocate(image.bgra().length, 8);
            MemorySegment.copy(MemorySegment.ofArray(image.bgra()), 0, data, 0, data.byteSize());
            // Cairo's ARGB32 is premultiplied, native-endian: B, G, R, A in memory on little-endian machines, as decoded
            imageSurface = (MemorySegment) call(IMAGE_SURFACE_CREATE_FOR_DATA, data, CAIRO_FORMAT_ARGB32, image.width(),
                    image.height(), image.width() * 4);
        }
        return imageSurface;
    }

    private void setStartingCursor() {
        MemorySegment gdkWindow = (MemorySegment) call(WIDGET_GET_WINDOW, area);
        if (gdkWindow.equals(MemorySegment.NULL)) {
            return;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment cursor = (MemorySegment) call(CURSOR_NEW_FROM_NAME, call(DISPLAY_GET_DEFAULT), arena.allocateFrom("progress"));
            if (!cursor.equals(MemorySegment.NULL)) {
                call(WINDOW_SET_CURSOR, gdkWindow, cursor);
                call(OBJECT_UNREF, cursor); // the window keeps its own reference
            }
        }
    }

    private static void setColour(MemorySegment cr, int rgb) {
        call(SET_SOURCE_RGB, cr, (rgb >> 16 & 0xFF) / 255.0, (rgb >> 8 & 0xFF) / 255.0, (rgb & 0xFF) / 255.0);
    }

    private static void roundedRectangle(MemorySegment cr, double x, double y, double w, double h, double r) {
        call(NEW_SUB_PATH, cr);
        call(ARC, cr, x + w - r, y + r, r, -Math.PI / 2, 0.0);
        call(ARC, cr, x + w - r, y + h - r, r, 0.0, Math.PI / 2);
        call(ARC, cr, x + r, y + h - r, r, Math.PI / 2, Math.PI);
        call(ARC, cr, x + r, y + r, r, Math.PI, 3 * Math.PI / 2);
        call(CLOSE_PATH, cr);
    }

    private static Object call(MethodHandle handle, Object... args) {
        try {
            return handle.invokeWithArguments(args);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }
}
