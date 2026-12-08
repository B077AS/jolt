package io.github.b077as.jolt.linux;

import io.github.b077as.jolt.Shortcut;
import io.github.b077as.jolt.internal.ffi.Native;
import io.github.b077as.jolt.spi.EmbeddedView;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_DOUBLE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;

/**
 * What showing a WebKitGTK web view inside another toolkit needs of GTK 3, GDK, Cairo and WebKitGTK: a {@code GtkOffscreenWindow} that
 * holds the web view and keeps its pixels in a Cairo surface, and the means to give the web view the pointer and keyboard events the
 * toolkit received (GDK events made by hand and delivered with {@code gtk_main_do_event}). Every signature was checked against the
 * installed {@code -dev} headers.
 *
 * <p>The structures of the events are laid out by hand for the 64-bit ABI; each offset says which field it is.
 */
final class GtkEmbed {

    private static final Arena LIBS = Arena.global();
    private static final SymbolLookup GTK = SymbolLookup.libraryLookup("libgtk-3.so.0", LIBS);
    private static final SymbolLookup GDK = SymbolLookup.libraryLookup("libgdk-3.so.0", LIBS);
    private static final SymbolLookup GOBJECT = SymbolLookup.libraryLookup("libgobject-2.0.so.0", LIBS);
    private static final SymbolLookup CAIRO = SymbolLookup.libraryLookup("libcairo.so.2", LIBS);
    private static final SymbolLookup WEBKIT = SymbolLookup.libraryLookup("libwebkit2gtk-4.1.so.0", LIBS);

    // GdkEventType
    static final int GDK_MOTION_NOTIFY = 3, GDK_BUTTON_PRESS = 4, GDK_2BUTTON_PRESS = 5, GDK_BUTTON_RELEASE = 7, GDK_KEY_PRESS = 8,
            GDK_KEY_RELEASE = 9, GDK_LEAVE_NOTIFY = 11, GDK_FOCUS_CHANGE = 12, GDK_SCROLL = 31;
    static final int GDK_SCROLL_SMOOTH = 4;
    // GdkModifierType
    static final int GDK_SHIFT_MASK = 1, GDK_CONTROL_MASK = 4, GDK_MOD1_MASK = 8, GDK_SUPER_MASK = 1 << 26;
    static final int GDK_BUTTON1_MASK = 256, GDK_BUTTON2_MASK = 512, GDK_BUTTON3_MASK = 1024;
    static final int CAIRO_FORMAT_ARGB32 = 0, CAIRO_OPERATOR_SOURCE = 1;

    private static MethodHandle gtk(String name, FunctionDescriptor descriptor) {
        return Native.downcall(GTK, name, descriptor);
    }

    private static MethodHandle gdk(String name, FunctionDescriptor descriptor) {
        return Native.downcall(GDK, name, descriptor);
    }

    private static MethodHandle cairo(String name, FunctionDescriptor descriptor) {
        return Native.downcall(CAIRO, name, descriptor);
    }

    private static MethodHandle webkit(String name, FunctionDescriptor descriptor) {
        return Native.downcall(WEBKIT, name, descriptor);
    }

    private static final MethodHandle OFFSCREEN_WINDOW_NEW = gtk("gtk_offscreen_window_new", FunctionDescriptor.of(ADDRESS));
    private static final MethodHandle OFFSCREEN_WINDOW_GET_SURFACE = gtk("gtk_offscreen_window_get_surface", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle WIDGET_SET_SIZE_REQUEST = gtk("gtk_widget_set_size_request", FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, JAVA_INT));
    private static final MethodHandle WIDGET_QUEUE_DRAW = gtk("gtk_widget_queue_draw", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle WIDGET_SET_VISUAL = gtk("gtk_widget_set_visual", FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));
    private static final MethodHandle WIDGET_SET_APP_PAINTABLE = gtk("gtk_widget_set_app_paintable", FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT));
    private static final MethodHandle WIDGET_GET_WINDOW = gtk("gtk_widget_get_window", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle WIDGET_GRAB_FOCUS = gtk("gtk_widget_grab_focus", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle WIDGET_SEND_FOCUS_CHANGE = gtk("gtk_widget_send_focus_change", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    private static final MethodHandle WIDGET_SHOW_ALL = gtk("gtk_widget_show_all", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle MAIN_DO_EVENT = gtk("gtk_main_do_event", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle SCREEN_GET_DEFAULT = gdk("gdk_screen_get_default", FunctionDescriptor.of(ADDRESS));
    private static final MethodHandle SCREEN_GET_RGBA_VISUAL = gdk("gdk_screen_get_rgba_visual", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle EVENT_NEW = gdk("gdk_event_new", FunctionDescriptor.of(ADDRESS, JAVA_INT));
    private static final MethodHandle EVENT_FREE = gdk("gdk_event_free", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle EVENT_SET_DEVICE = gdk("gdk_event_set_device", FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));
    private static final MethodHandle DISPLAY_GET_DEFAULT = gdk("gdk_display_get_default", FunctionDescriptor.of(ADDRESS));
    private static final MethodHandle DISPLAY_GET_DEFAULT_SEAT = gdk("gdk_display_get_default_seat", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle SEAT_GET_POINTER = gdk("gdk_seat_get_pointer", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle SEAT_GET_KEYBOARD = gdk("gdk_seat_get_keyboard", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle KEYMAP_GET_FOR_DISPLAY = gdk("gdk_keymap_get_for_display", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle KEYMAP_GET_ENTRIES_FOR_KEYVAL = gdk("gdk_keymap_get_entries_for_keyval",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
    private static final MethodHandle UNICODE_TO_KEYVAL = gdk("gdk_unicode_to_keyval", FunctionDescriptor.of(JAVA_INT, JAVA_INT));
    private static final MethodHandle G_OBJECT_REF = Native.downcall(GOBJECT, "g_object_ref", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle G_FREE = Native.downcall(SymbolLookup.libraryLookup("libglib-2.0.so.0", LIBS), "g_free", FunctionDescriptor.ofVoid(ADDRESS));

    private static final MethodHandle CAIRO_IMAGE_SURFACE_CREATE_FOR_DATA = cairo("cairo_image_surface_create_for_data",
            FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT));
    private static final MethodHandle CAIRO_CREATE = cairo("cairo_create", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle CAIRO_DESTROY = cairo("cairo_destroy", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle CAIRO_SURFACE_DESTROY = cairo("cairo_surface_destroy", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle CAIRO_SURFACE_FLUSH = cairo("cairo_surface_flush", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle CAIRO_SET_OPERATOR = cairo("cairo_set_operator", FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT));
    private static final MethodHandle CAIRO_SAVE = cairo("cairo_save", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle CAIRO_RESTORE = cairo("cairo_restore", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle CAIRO_RECTANGLE = cairo("cairo_rectangle",
            FunctionDescriptor.ofVoid(ADDRESS, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE));
    private static final MethodHandle CAIRO_CLIP = cairo("cairo_clip", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle CAIRO_SET_SOURCE_SURFACE = cairo("cairo_set_source_surface",
            FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, JAVA_DOUBLE, JAVA_DOUBLE));
    private static final MethodHandle CAIRO_PAINT = cairo("cairo_paint", FunctionDescriptor.ofVoid(ADDRESS));

    private static final MethodHandle WEB_VIEW_SET_ZOOM_LEVEL = webkit("webkit_web_view_set_zoom_level", FunctionDescriptor.ofVoid(ADDRESS, JAVA_DOUBLE));
    private static final MethodHandle WEB_VIEW_SET_BACKGROUND_COLOR = webkit("webkit_web_view_set_background_color", FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));
    private static final MethodHandle OPTION_MENU_GET_N_ITEMS = webkit("webkit_option_menu_get_n_items", FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle OPTION_MENU_GET_ITEM = webkit("webkit_option_menu_get_item", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT));
    private static final MethodHandle OPTION_MENU_ACTIVATE_ITEM = webkit("webkit_option_menu_activate_item", FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT));
    private static final MethodHandle OPTION_MENU_CLOSE = webkit("webkit_option_menu_close", FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle OPTION_ITEM_GET_LABEL = webkit("webkit_option_menu_item_get_label", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle OPTION_ITEM_IS_ENABLED = webkit("webkit_option_menu_item_is_enabled", FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle OPTION_ITEM_IS_GROUP_LABEL = webkit("webkit_option_menu_item_is_group_label", FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle OPTION_ITEM_IS_SELECTED = webkit("webkit_option_menu_item_is_selected", FunctionDescriptor.of(JAVA_INT, ADDRESS));

    private GtkEmbed() {}

    private static Object call(MethodHandle handle, Object... arguments) {
        try {
            return handle.invokeWithArguments(arguments);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    // ---- the off-screen window ----

    /** A window that is never on screen; what it draws is kept in a Cairo surface. With an alpha channel where the screen has one. */
    static MemorySegment offscreenWindowNew() {
        MemorySegment window = (MemorySegment) call(OFFSCREEN_WINDOW_NEW);
        MemorySegment screen = (MemorySegment) call(SCREEN_GET_DEFAULT);
        MemorySegment visual = screen.equals(MemorySegment.NULL) ? MemorySegment.NULL : (MemorySegment) call(SCREEN_GET_RGBA_VISUAL, screen);
        if (!visual.equals(MemorySegment.NULL)) {
            call(WIDGET_SET_VISUAL, window, visual); // before it is realized: otherwise the surface has no alpha
        }
        // GtkWindow paints the theme's window background under its child unless the application paints it; the web view
        // paints every pixel itself, and where a transparent page leaves it see-through the theme's colour must not show
        call(WIDGET_SET_APP_PAINTABLE, window, 1);
        return window;
    }

    static MemorySegment offscreenSurface(MemorySegment window) {
        return (MemorySegment) call(OFFSCREEN_WINDOW_GET_SURFACE, window);
    }

    static void showAll(MemorySegment widget) {
        call(WIDGET_SHOW_ALL, widget);
    }

    static void setSizeRequest(MemorySegment widget, int width, int height) {
        call(WIDGET_SET_SIZE_REQUEST, widget, width, height);
    }

    static void queueDraw(MemorySegment widget) {
        call(WIDGET_QUEUE_DRAW, widget);
    }

    /** The page is laid out and rasterised at this many device pixels per CSS pixel (the window's scale), so it is as sharp as the screen. */
    static void setZoom(MemorySegment webView, double zoom) {
        call(WEB_VIEW_SET_ZOOM_LEVEL, webView, zoom);
    }

    /** Fully transparent background: what is behind the view shows through the page. */
    static void setTransparentBackground(MemorySegment webView) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment color = arena.allocate(32, 8); // GdkRGBA: four doubles, all zero
            call(WEB_VIEW_SET_BACKGROUND_COLOR, webView, color);
        }
    }

    // ---- Cairo: copying what the off-screen window drew ----

    /** A Cairo surface over {@code memory}, which holds ARGB32 pixels ({@code stride} bytes per row); {@code [surface, cr]}. */
    static MemorySegment[] targetFor(MemorySegment memory, int stride, int height) {
        MemorySegment surface = (MemorySegment) call(CAIRO_IMAGE_SURFACE_CREATE_FOR_DATA, memory, CAIRO_FORMAT_ARGB32, stride / 4, height, stride);
        MemorySegment cr = (MemorySegment) call(CAIRO_CREATE, surface);
        call(CAIRO_SET_OPERATOR, cr, CAIRO_OPERATOR_SOURCE);
        return new MemorySegment[] {surface, cr};
    }

    static void releaseTarget(MemorySegment[] target) {
        if (target != null) {
            call(CAIRO_DESTROY, target[1]);
            call(CAIRO_SURFACE_DESTROY, target[0]);
        }
    }

    /** Copies the rectangle of {@code source} into {@code target} (at the same place), replacing what is there. */
    static void copy(MemorySegment source, MemorySegment[] target, int x, int y, int width, int height) {
        MemorySegment cr = target[1];
        call(CAIRO_SAVE, cr);
        call(CAIRO_RECTANGLE, cr, (double) x, (double) y, (double) width, (double) height);
        call(CAIRO_CLIP, cr);
        call(CAIRO_SET_SOURCE_SURFACE, cr, source, 0.0, 0.0);
        call(CAIRO_PAINT, cr);
        call(CAIRO_RESTORE, cr);
        call(CAIRO_SURFACE_FLUSH, target[0]);
    }

    // ---- events made by hand ----

    private static MemorySegment event(int type, MemorySegment widgetWindow) {
        MemorySegment event = ((MemorySegment) call(EVENT_NEW, type)).reinterpret(128);
        call(G_OBJECT_REF, widgetWindow); // the event owns a reference to its window and gives it back in gdk_event_free
        event.set(ADDRESS, 8, widgetWindow);
        event.set(JAVA_BYTE, 16, (byte) 1); // send_event
        return event;
    }

    private static MemorySegment gdkWindowOf(MemorySegment widget) {
        return (MemorySegment) call(WIDGET_GET_WINDOW, widget);
    }

    private static void deliver(MemorySegment event, boolean keyboard) {
        MemorySegment seat = (MemorySegment) call(DISPLAY_GET_DEFAULT_SEAT, call(DISPLAY_GET_DEFAULT));
        call(EVENT_SET_DEVICE, event, call(keyboard ? SEAT_GET_KEYBOARD : SEAT_GET_POINTER, seat));
        call(MAIN_DO_EVENT, event);
        call(EVENT_FREE, event);
    }

    private static int time() {
        return (int) (System.nanoTime() / 1_000_000);
    }

    private static int gdkState(int modifiers) {
        return ((modifiers & EmbeddedView.SHIFT) != 0 ? GDK_SHIFT_MASK : 0) | ((modifiers & EmbeddedView.CTRL) != 0 ? GDK_CONTROL_MASK : 0)
                | ((modifiers & EmbeddedView.ALT) != 0 ? GDK_MOD1_MASK : 0) | ((modifiers & EmbeddedView.META) != 0 ? GDK_SUPER_MASK : 0)
                | ((modifiers & EmbeddedView.BUTTON_PRIMARY) != 0 ? GDK_BUTTON1_MASK : 0)
                | ((modifiers & EmbeddedView.BUTTON_MIDDLE) != 0 ? GDK_BUTTON2_MASK : 0)
                | ((modifiers & EmbeddedView.BUTTON_SECONDARY) != 0 ? GDK_BUTTON3_MASK : 0);
    }

    /** The pointer moved to {@code (x, y)} in the web view. */
    static void motion(MemorySegment webView, int x, int y, int modifiers) {
        MemorySegment event = event(GDK_MOTION_NOTIFY, gdkWindowOf(webView));
        event.set(JAVA_INT, 20, time());
        event.set(JAVA_DOUBLE, 24, x);
        event.set(JAVA_DOUBLE, 32, y);
        event.set(JAVA_INT, 48, gdkState(modifiers));
        event.set(JAVA_DOUBLE, 64, x);
        event.set(JAVA_DOUBLE, 72, y);
        deliver(event, false);
    }

    /** A button went down or up; a second click is a plain press that comes after the first: WebKit counts clicks itself. */
    static void button(MemorySegment webView, EmbeddedView.Button button, boolean down, int x, int y, int modifiers) {
        MemorySegment event = event(down ? GDK_BUTTON_PRESS : GDK_BUTTON_RELEASE, gdkWindowOf(webView));
        event.set(JAVA_INT, 20, time());
        event.set(JAVA_DOUBLE, 24, x);
        event.set(JAVA_DOUBLE, 32, y);
        event.set(JAVA_INT, 48, gdkState(modifiers));
        event.set(JAVA_INT, 52, switch (button) {
            case PRIMARY -> 1;
            case MIDDLE -> 2;
            case SECONDARY -> 3;
        });
        event.set(JAVA_DOUBLE, 64, x);
        event.set(JAVA_DOUBLE, 72, y);
        deliver(event, false);
    }

    /** The pointer left the web view. */
    static void leave(MemorySegment webView) {
        MemorySegment event = event(GDK_LEAVE_NOTIFY, gdkWindowOf(webView));
        event.set(JAVA_INT, 32, time()); // GdkEventCrossing: type, window, send_event, subwindow@24, time@32
        deliver(event, false);
    }

    /** Smooth scrolling; {@code deltaY} is positive for the page moving towards its start (GDK's positive y is the other way). */
    static void scroll(MemorySegment webView, int x, int y, double deltaX, double deltaY, int modifiers) {
        MemorySegment event = event(GDK_SCROLL, gdkWindowOf(webView));
        event.set(JAVA_INT, 20, time());
        event.set(JAVA_DOUBLE, 24, x);
        event.set(JAVA_DOUBLE, 32, y);
        event.set(JAVA_INT, 40, gdkState(modifiers));
        event.set(JAVA_INT, 44, GDK_SCROLL_SMOOTH);
        event.set(JAVA_DOUBLE, 56, x);
        event.set(JAVA_DOUBLE, 64, y);
        event.set(JAVA_DOUBLE, 72, deltaX);
        event.set(JAVA_DOUBLE, 80, -deltaY);
        deliver(event, false);
    }

    /** The GDK key value of a key named as a {@link Shortcut} spells it, or 0. */
    static int keyval(String name) {
        try {
            return GtkKeys.keyval(Shortcut.of(name));
        } catch (IllegalArgumentException e) {
            return 0;
        }
    }

    /** The GDK key value of a character. */
    static int keyvalOf(int codePoint) {
        return (int) call(UNICODE_TO_KEYVAL, codePoint);
    }

    /** A key went down or up in the web view. */
    static void key(MemorySegment webView, boolean down, int keyval, int modifiers) {
        MemorySegment event = event(down ? GDK_KEY_PRESS : GDK_KEY_RELEASE, gdkWindowOf(webView));
        event.set(JAVA_INT, 20, time());
        event.set(JAVA_INT, 24, gdkState(modifiers));
        event.set(JAVA_INT, 28, keyval);
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment keys = arena.allocate(ADDRESS), count = arena.allocate(JAVA_INT);
            MemorySegment map = (MemorySegment) call(KEYMAP_GET_FOR_DISPLAY, call(DISPLAY_GET_DEFAULT));
            if ((int) call(KEYMAP_GET_ENTRIES_FOR_KEYVAL, map, keyval, keys, count) != 0 && count.get(JAVA_INT, 0) > 0) {
                MemorySegment first = keys.get(ADDRESS, 0).reinterpret(12); // GdkKeymapKey: keycode, group, level
                event.set(JAVA_SHORT, 48, (short) first.get(JAVA_INT, 0)); // hardware_keycode
                call(G_FREE, keys.get(ADDRESS, 0));
            }
        }
        deliver(event, true);
    }

    /** The keyboard focus came to the web view or left it. */
    static void focus(MemorySegment window, MemorySegment webView, boolean in) {
        MemorySegment event = ((MemorySegment) call(EVENT_NEW, GDK_FOCUS_CHANGE)).reinterpret(128);
        MemorySegment gdk = gdkWindowOf(window);
        call(G_OBJECT_REF, gdk);
        event.set(ADDRESS, 8, gdk);
        event.set(JAVA_BYTE, 16, (byte) 1);
        event.set(JAVA_SHORT, 18, (short) (in ? 1 : 0));
        if (in) {
            call(WIDGET_GRAB_FOCUS, webView);
        }
        call(WIDGET_SEND_FOCUS_CHANGE, webView, event);
        call(EVENT_FREE, event);
    }

    // ---- WebKitOptionMenu: the list of a <select> ----

    static int optionCount(MemorySegment menu) {
        return (int) call(OPTION_MENU_GET_N_ITEMS, menu);
    }

    static MemorySegment optionItem(MemorySegment menu, int index) {
        return (MemorySegment) call(OPTION_MENU_GET_ITEM, menu, index);
    }

    static String optionLabel(MemorySegment item) {
        MemorySegment label = (MemorySegment) call(OPTION_ITEM_GET_LABEL, item);
        return label.equals(MemorySegment.NULL) ? "" : Gtk.readUtf8(label);
    }

    static boolean optionDisabled(MemorySegment item) {
        return (int) call(OPTION_ITEM_IS_ENABLED, item) == 0 || (int) call(OPTION_ITEM_IS_GROUP_LABEL, item) != 0;
    }

    static boolean optionSelected(MemorySegment item) {
        return (int) call(OPTION_ITEM_IS_SELECTED, item) != 0;
    }

    static void optionActivate(MemorySegment menu, int index) {
        call(OPTION_MENU_ACTIVATE_ITEM, menu, index);
    }

    static void optionClose(MemorySegment menu) {
        call(OPTION_MENU_CLOSE, menu);
    }

    static MemorySegment ref(MemorySegment object) {
        return (MemorySegment) call(G_OBJECT_REF, object);
    }
}
