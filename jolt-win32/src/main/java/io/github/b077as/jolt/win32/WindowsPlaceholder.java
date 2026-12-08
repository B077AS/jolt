package io.github.b077as.jolt.win32;

import io.github.b077as.jolt.Placeholder;
import io.github.b077as.jolt.internal.Placeholders;
import io.github.b077as.jolt.internal.ffi.Native;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.util.List;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * Draws a window's {@link Placeholder} with GDI while its web view starts. The GDI functions live here, not in {@link Win32},
 * so a program without a placeholder does not pay for binding them at startup. UI thread only.
 */
final class WindowsPlaceholder {

    /** The id of the pulse timer ({@code SetTimer}); the window has no other. */
    static final long TIMER_ID = 0x4A4F4C54L; // "JOLT"
    static final int WM_PAINT = 0x000F;
    static final int WM_TIMER = 0x0113;
    static final int WM_SETCURSOR = 0x0020;
    static final int HTCLIENT = 1;
    private static final int IDC_APPSTARTING = 32650;
    private static final int SRCCOPY = 0x00CC0020;
    /** BLENDFUNCTION {AC_SRC_OVER, 0, 255, AC_SRC_ALPHA} as the 4 bytes it is passed by value. */
    private static final int BLEND_PREMULTIPLIED = 0x01FF0000;

    private static final SymbolLookup USER32 = SymbolLookup.libraryLookup("user32.dll", Arena.global());
    private static final SymbolLookup GDI32 = SymbolLookup.libraryLookup("gdi32.dll", Arena.global());
    private static final MethodHandle BEGIN_PAINT = Native.downcall(USER32, "BeginPaint", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS));
    private static final MethodHandle END_PAINT = Native.downcall(USER32, "EndPaint", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    private static final MethodHandle INVALIDATE_RECT = Native.downcall(USER32, "InvalidateRect",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT));
    private static final MethodHandle SET_TIMER = Native.downcall(USER32, "SetTimer",
            FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG, JAVA_INT, ADDRESS));
    private static final MethodHandle KILL_TIMER = Native.downcall(USER32, "KillTimer", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG));
    private static final MethodHandle SET_CURSOR = Native.downcall(USER32, "SetCursor", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle CREATE_COMPATIBLE_DC = Native.downcall(GDI32, "CreateCompatibleDC", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle CREATE_COMPATIBLE_BITMAP = Native.downcall(GDI32, "CreateCompatibleBitmap",
            FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT));
    private static final MethodHandle SELECT_OBJECT = Native.downcall(GDI32, "SelectObject", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS));
    private static final MethodHandle DELETE_DC = Native.downcall(GDI32, "DeleteDC", FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle BIT_BLT = Native.downcall(GDI32, "BitBlt",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT));
    private static final MethodHandle CREATE_ROUND_RECT_RGN = Native.downcall(GDI32, "CreateRoundRectRgn",
            FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT));
    private static final MethodHandle FILL_RGN = Native.downcall(GDI32, "FillRgn", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
    private static final MethodHandle CREATE_DIB_SECTION = Native.downcall(GDI32, "CreateDIBSection",
            FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, JAVA_INT));
    private static final MethodHandle GDI_FLUSH = Native.downcall(GDI32, "GdiFlush", FunctionDescriptor.of(JAVA_INT));
    private static final MethodHandle ALPHA_BLEND = Native.downcall(GDI32, "GdiAlphaBlend",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT,
                    JAVA_INT, JAVA_INT));

    private final Placeholder placeholder;
    private final int background;
    private final Placeholders.Bitmap image;
    private final boolean animates;
    private final long started = System.nanoTime();
    /** The picture resized for the current window, as a DIB section; recreated when its size changes. */
    private MemorySegment imageBitmap = MemorySegment.NULL;
    private int imageWidth;
    private int imageHeight;

    WindowsPlaceholder(Placeholder placeholder, Integer windowBackground) {
        this.placeholder = placeholder;
        this.background = Placeholders.background(placeholder, windowBackground);
        this.image = Placeholders.decode(placeholder.image());
        this.animates = Placeholders.animates(placeholder);
    }

    boolean busyCursor() {
        return placeholder.busyCursor();
    }

    /** Starts the pulse, if there is one. */
    void start(MemorySegment hwnd) {
        if (animates) {
            try {
                long ignored = (long) SET_TIMER.invokeExact(hwnd, TIMER_ID, Placeholders.FRAME_MILLIS, MemorySegment.NULL);
            } catch (Throwable t) {
                throw rethrow(t);
            }
        }
    }

    /** Stops the pulse and frees what was drawn with. */
    void dispose(MemorySegment hwnd) {
        try {
            int ignored = (int) KILL_TIMER.invokeExact(hwnd, TIMER_ID);
        } catch (Throwable t) {
            throw rethrow(t);
        }
        dropImageBitmap();
    }

    static void invalidate(MemorySegment hwnd) {
        try {
            int ignored = (int) INVALIDATE_RECT.invokeExact(hwnd, MemorySegment.NULL, 0);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    static void setStartingCursor() {
        try {
            MemorySegment ignored = (MemorySegment) SET_CURSOR.invokeExact(Win32.loadCursor(IDC_APPSTARTING));
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** Answers WM_PAINT: draws the whole client area off screen, then copies it in one go, so a pulse never flickers. */
    void paint(MemorySegment hwnd) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ps = arena.allocate(72); // PAINTSTRUCT
            MemorySegment hdc = (MemorySegment) BEGIN_PAINT.invokeExact(hwnd, ps);
            try {
                MemorySegment rect = arena.allocate(Win32.RECT);
                Win32.getClientRect(hwnd, rect);
                int width = rect.get(JAVA_INT, 8);
                int height = rect.get(JAVA_INT, 12);
                if (width > 0 && height > 0 && !hdc.equals(MemorySegment.NULL)) {
                    double scale = Win32.dpiForWindow(hwnd) / 96.0;
                    MemorySegment memory = (MemorySegment) CREATE_COMPATIBLE_DC.invokeExact(hdc);
                    MemorySegment bitmap = (MemorySegment) CREATE_COMPATIBLE_BITMAP.invokeExact(hdc, width, height);
                    MemorySegment old = (MemorySegment) SELECT_OBJECT.invokeExact(memory, bitmap);
                    draw(memory, rect, width, height, scale, arena);
                    int ignored = (int) BIT_BLT.invokeExact(hdc, 0, 0, width, height, memory, 0, 0, SRCCOPY);
                    MemorySegment ignored2 = (MemorySegment) SELECT_OBJECT.invokeExact(memory, old);
                    Win32.deleteObject(bitmap);
                    ignored = (int) DELETE_DC.invokeExact(memory);
                }
            } finally {
                int ignored = (int) END_PAINT.invokeExact(hwnd, ps);
            }
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /**
     * Draws into a new {@code width x height} bitmap instead of a window and returns its pixels: B, G, R, A, rows from the top.
     * For tests, which can then check colours without depending on what is on the screen.
     */
    byte[] render(int width, int height, double scale) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment dc = (MemorySegment) CREATE_COMPATIBLE_DC.invokeExact(MemorySegment.NULL);
            MemorySegment bits = arena.allocate(ADDRESS);
            MemorySegment section = (MemorySegment) CREATE_DIB_SECTION.invokeExact(dc, bitmapInfo(arena, width, height), 0, bits,
                    MemorySegment.NULL, 0);
            MemorySegment old = (MemorySegment) SELECT_OBJECT.invokeExact(dc, section);
            MemorySegment rect = arena.allocate(Win32.RECT);
            rect.set(JAVA_INT, 8, width);
            rect.set(JAVA_INT, 12, height);
            draw(dc, rect, width, height, scale, arena);
            int ignored = (int) GDI_FLUSH.invokeExact();
            byte[] out = bits.get(ADDRESS, 0).reinterpret((long) width * height * 4).toArray(java.lang.foreign.ValueLayout.JAVA_BYTE);
            MemorySegment ignored2 = (MemorySegment) SELECT_OBJECT.invokeExact(dc, old);
            Win32.deleteObject(section);
            ignored = (int) DELETE_DC.invokeExact(dc);
            return out;
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** A BITMAPINFOHEADER for a top-down 32-bit bitmap (no colour table). */
    private static MemorySegment bitmapInfo(Arena arena, int width, int height) {
        MemorySegment info = arena.allocate(40);
        info.set(JAVA_INT, 0, 40);
        info.set(JAVA_INT, 4, width);
        info.set(JAVA_INT, 8, -height); // negative: rows top to bottom
        info.set(java.lang.foreign.ValueLayout.JAVA_SHORT, 12, (short) 1);
        info.set(java.lang.foreign.ValueLayout.JAVA_SHORT, 14, (short) 32);
        return info;
    }

    private void draw(MemorySegment dc, MemorySegment rect, int width, int height, double scale, Arena arena) throws Throwable {
        fill(dc, rect, background);
        long now = System.nanoTime() - started;
        List<Placeholders.Rect> blocks = Placeholders.layout(placeholder.blocks(), width, height, scale);
        for (Placeholders.Rect b : blocks) {
            int rgb = b.rgb();
            if (animates) {
                rgb = Placeholders.pulse(rgb, background, now);
            }
            if (b.radius() > 0) {
                MemorySegment region = (MemorySegment) CREATE_ROUND_RECT_RGN.invokeExact(b.x(), b.y(), b.x() + b.width() + 1,
                        b.y() + b.height() + 1, b.radius() * 2, b.radius() * 2);
                MemorySegment brush = Win32.createSolidBrush(colorRef(rgb));
                int ignored = (int) FILL_RGN.invokeExact(dc, region, brush);
                Win32.deleteObject(brush);
                Win32.deleteObject(region);
            } else {
                rect.set(JAVA_INT, 0, b.x());
                rect.set(JAVA_INT, 4, b.y());
                rect.set(JAVA_INT, 8, b.x() + b.width());
                rect.set(JAVA_INT, 12, b.y() + b.height());
                fill(dc, rect, rgb);
            }
        }
        if (image != null) {
            Placeholders.Rect at = Placeholders.imageRect(placeholder.imageFit(), placeholder.imageScale(), image.width(),
                    image.height(), width, height, scale);
            MemorySegment source = imageBitmap(dc, at.width(), at.height(), arena);
            if (!source.equals(MemorySegment.NULL)) {
                MemorySegment imageDc = (MemorySegment) CREATE_COMPATIBLE_DC.invokeExact(dc);
                MemorySegment old = (MemorySegment) SELECT_OBJECT.invokeExact(imageDc, source);
                int ignored = (int) ALPHA_BLEND.invokeExact(dc, at.x(), at.y(), at.width(), at.height(), imageDc, 0, 0,
                        at.width(), at.height(), BLEND_PREMULTIPLIED);
                MemorySegment ignored2 = (MemorySegment) SELECT_OBJECT.invokeExact(imageDc, old);
                ignored = (int) DELETE_DC.invokeExact(imageDc);
            }
        }
    }

    /** The picture at {@code width x height} as a top-down 32-bit DIB section, made once per size. */
    private MemorySegment imageBitmap(MemorySegment dc, int width, int height, Arena arena) throws Throwable {
        if (!imageBitmap.equals(MemorySegment.NULL) && imageWidth == width && imageHeight == height) {
            return imageBitmap;
        }
        dropImageBitmap();
        Placeholders.Bitmap resized = Placeholders.resize(image, width, height);
        MemorySegment bits = arena.allocate(ADDRESS);
        MemorySegment section = (MemorySegment) CREATE_DIB_SECTION.invokeExact(dc, bitmapInfo(arena, width, height), 0 /* DIB_RGB_COLORS */, bits,
                MemorySegment.NULL, 0);
        if (section.equals(MemorySegment.NULL)) {
            return MemorySegment.NULL;
        }
        MemorySegment pixels = bits.get(ADDRESS, 0).reinterpret((long) width * height * 4);
        MemorySegment.copy(MemorySegment.ofArray(resized.bgra()), 0, pixels, 0, pixels.byteSize());
        imageBitmap = section;
        imageWidth = width;
        imageHeight = height;
        return section;
    }

    private void dropImageBitmap() {
        if (!imageBitmap.equals(MemorySegment.NULL)) {
            Win32.deleteObject(imageBitmap);
            imageBitmap = MemorySegment.NULL;
        }
    }

    private static void fill(MemorySegment dc, MemorySegment rect, int rgb) {
        MemorySegment brush = Win32.createSolidBrush(colorRef(rgb));
        Win32.fillRect(dc, rect, brush);
        Win32.deleteObject(brush);
    }

    private static int colorRef(int rgb) {
        return (rgb & 0xFF) << 16 | rgb & 0xFF00 | rgb >> 16 & 0xFF;
    }

    private static RuntimeException rethrow(Throwable t) {
        if (t instanceof RuntimeException r) {
            return r;
        }
        if (t instanceof Error e) {
            throw e;
        }
        return new IllegalStateException(t);
    }
}
