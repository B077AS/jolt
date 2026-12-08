package io.github.b077as.jolt.linux;

import io.github.b077as.jolt.ColorScheme;
import io.github.b077as.jolt.WebWindow;
import io.github.b077as.jolt.WindowOptions;
import io.github.b077as.jolt.contract.WebWindowContract;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import io.github.b077as.jolt.internal.ffi.Native;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reads back what GTK and WebKit themselves hold for a real window after the appearance calls: the window icon, the dark
 * theme preference and the web view background. (The shared contract only proves the calls leave the window working.)
 *
 * <p>Wayland note: a Wayland compositor takes a window's icon from its desktop entry, so on Wayland the icon is not
 * visible to the user. GTK still stores it, which is what is checked here.
 */
@EnabledOnOs(OS.LINUX)
class LinuxAppearanceTest {

    /** Creates a window, runs {@code act}, then reads toolkit state queued behind everything {@code act} dispatched. */
    private static <T> T observe(WindowOptions options, Consumer<WebWindow> act, Function<LinuxWindow, T> read) {
        CompletableFuture<T> result = new CompletableFuture<>();
        WebWindowContract.runApp(30, app -> {
            LinuxWindow window = (LinuxWindow) app.createWindow(options.withSize(300, 200));
            window.ready().thenRun(() -> {
                act.accept(window);
                app.dispatch(() -> {
                    try {
                        result.complete(read.apply(window));
                    } catch (Throwable t) {
                        result.completeExceptionally(t);
                    }
                    window.close();
                });
            });
        });
        return result.getNow(null);
    }

    private static final Consumer<WebWindow> NOTHING = w -> { };

    // Typed wrappers, so the assert methods are not ambiguous about boxed and primitive results.
    private static boolean flag(WindowOptions options, Consumer<WebWindow> act, Function<LinuxWindow, Boolean> read) {
        return observe(options, act, read);
    }

    private static int number(WindowOptions options, Consumer<WebWindow> act, Function<LinuxWindow, Integer> read) {
        return observe(options, act, read);
    }

    @Test
    void noIconMeansGtkHoldsNone() {
        assertFalse(flag(WindowOptions.defaults(), NOTHING, w -> Gtk.windowHasIcon(w.nativeWindow())));
    }

    @Test
    void anIconInTheOptionsIsHeldByTheWindow() {
        assertTrue(flag(WindowOptions.defaults().withIcon(WebWindowContract.samplePng()), NOTHING,
                w -> Gtk.windowHasIcon(w.nativeWindow())));
    }

    @Test
    void anIconFileIsHeldByTheWindowViaItsLargestPngImage() {
        assertTrue(flag(WindowOptions.defaults().withIcon(WebWindowContract.sampleIco()), NOTHING,
                w -> Gtk.windowHasIcon(w.nativeWindow())));
        assertTrue(flag(WindowOptions.defaults(), w -> w.setIcon(WebWindowContract.sampleIco()),
                w -> Gtk.windowHasIcon(w.nativeWindow())));
    }

    @Test
    void settingTheIconLaterIsHeldByTheWindow() {
        assertTrue(flag(WindowOptions.defaults(), w -> w.setIcon(WebWindowContract.samplePng()),
                w -> Gtk.windowHasIcon(w.nativeWindow())));
    }

    @Test
    void anUndecodableIconLeavesTheWindowWithoutAnIcon() {
        assertFalse(flag(WindowOptions.defaults().withIcon("not a png".getBytes()), NOTHING,
                w -> Gtk.windowHasIcon(w.nativeWindow())));
    }

    @Test
    void theDarkThemePreferenceFollowsTheOptionsAndTheSetter() {
        assertTrue(flag(WindowOptions.defaults().withTitleBarScheme(ColorScheme.DARK), NOTHING, w -> Gtk.preferDarkTheme()));
        assertFalse(flag(WindowOptions.defaults().withTitleBarScheme(ColorScheme.LIGHT), NOTHING, w -> Gtk.preferDarkTheme()));
        assertTrue(flag(WindowOptions.defaults().withTitleBarScheme(ColorScheme.LIGHT),
                w -> w.setTitleBarScheme(ColorScheme.DARK), w -> Gtk.preferDarkTheme()));
        assertFalse(flag(WindowOptions.defaults().withTitleBarScheme(ColorScheme.DARK),
                w -> w.setTitleBarScheme(ColorScheme.LIGHT), w -> Gtk.preferDarkTheme()));
    }

    @Test
    void theWebViewBackgroundColourFromTheOptionsAndTheSetterIsHeld() {
        assertEquals(0x101418, number(WindowOptions.defaults().withBackgroundColor(0x101418), NOTHING,
                w -> Gtk.backgroundColor(w.nativeWebView())));
        assertEquals(0xF4F5FA, number(WindowOptions.defaults().withBackgroundColor(0x101418),
                w -> w.setBackgroundColor(0xF4F5FA), w -> Gtk.backgroundColor(w.nativeWebView())));
    }

    /**
     * Where GTK put the window, read back once it is on screen. Only under X11: a Wayland compositor chooses window
     * positions itself and an application cannot even ask where its window is.
     */
    private static int[] geometryOnScreen(WindowOptions options) {
        return geometryOnScreen(options, w -> { });
    }

    private static int[] geometryOnScreen(WindowOptions options, java.util.function.Consumer<WebWindow> act) {
        CompletableFuture<int[]> result = new CompletableFuture<>();
        WebWindowContract.runApp(30, app -> {
            LinuxWindow window = (LinuxWindow) app.createWindow(options);
            // a few round trips through the main loop so the window has been mapped and placed
            act.accept(window);
            window.eval("1").thenCompose(a -> window.eval("2")).thenCompose(a -> window.eval("3")).thenRun(() -> app.dispatch(() -> {
                try {
                    int[] g = Gtk.windowGeometry(window.nativeWindow());
                    int[] area = workArea(window.nativeWindow());
                    result.complete(new int[] {g[0], g[1], g[2], g[3], g[4], g[5], area[0], area[1], area[2], area[3]});
                } catch (Throwable t) {
                    result.completeExceptionally(t);
                }
                window.close();
            }));
            window.loadHtml("<p>placement</p>");
        });
        return result.getNow(null);
    }

private static final SymbolLookup GTK3 = SymbolLookup.libraryLookup("libgtk-3.so.0", Arena.global());
private static final MethodHandle WIDGET_GET_WINDOW = Native.downcall(GTK3, "gtk_widget_get_window", FunctionDescriptor.of(ADDRESS, ADDRESS));
private static final MethodHandle DISPLAY_GET_DEFAULT = Native.downcall(GTK3, "gdk_display_get_default", FunctionDescriptor.of(ADDRESS));
private static final MethodHandle MONITOR_AT_WINDOW = Native.downcall(GTK3, "gdk_display_get_monitor_at_window",
        FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS));
private static final MethodHandle MONITOR_GET_WORKAREA = Native.downcall(GTK3, "gdk_monitor_get_workarea", FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));

/** {@code x, y, width, height} of the work area of the monitor the window is on. UI thread. */
private static int[] workArea(MemorySegment window) throws Throwable {
    MemorySegment monitor = (MemorySegment) MONITOR_AT_WINDOW.invoke((MemorySegment) DISPLAY_GET_DEFAULT.invoke(),
            (MemorySegment) WIDGET_GET_WINDOW.invoke(window));
    try (Arena arena = Arena.ofConfined()) {
        MemorySegment rect = arena.allocate(JAVA_INT, 4); // GdkRectangle
        MONITOR_GET_WORKAREA.invoke(monitor, rect);
        return new int[] {rect.getAtIndex(JAVA_INT, 0), rect.getAtIndex(JAVA_INT, 1), rect.getAtIndex(JAVA_INT, 2), rect.getAtIndex(JAVA_INT, 3)};
    }
}

@Test
void aNewWindowIsCenteredOnTheScreenUnderX11() {
        org.junit.jupiter.api.Assumptions.assumeTrue("x11".equalsIgnoreCase(System.getenv("GDK_BACKEND")),
                "window positions can only be read and chosen under X11");
        int[] g = geometryOnScreen(WindowOptions.defaults().withSize(700, 500));
        // GTK centres in the monitor's work area: the screen less the desktop's panels (the whole screen under Xvfb)
        int expectedX = g[6] + (g[8] - g[2]) / 2;
        int expectedY = g[7] + (g[9] - g[3]) / 2;
        assertTrue(Math.abs(g[0] - expectedX) <= 2, "x " + g[0] + " but the centre of a " + g[8] + " wide work area is " + expectedX);
        assertTrue(Math.abs(g[1] - expectedY) <= 2, "y " + g[1] + " but the centre of a " + g[9] + " high work area is " + expectedY);
    }

    @Test
    void aWindowCannotBeResizedBelowItsMinimumSize() {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getenv("JOLT_TEST_KIOSK_COMPOSITOR") == null,
                "the kiosk compositor keeps every window the size of the screen");
        int[] g = geometryOnScreen(WindowOptions.defaults().withSize(900, 700).withMinSize(600, 400), w -> w.setSize(200, 150));
        assertTrue(g[2] >= 600 && g[2] < 700, "width " + g[2] + " after asking for 200 with a minimum of 600");
        assertTrue(g[3] >= 400 && g[3] < 500, "height " + g[3] + " after asking for 150 with a minimum of 400");
    }

    @Test
    void exactTitleBarColoursAreIgnoredWithoutHarm() {
        // Linux desktops own the title bar, so this is documented as unsupported; it must simply not break anything.
        String outcome = observe(WindowOptions.defaults(), w -> w.setTitleBarColors(0x101418, 0xE8EAED), w -> "ok");
        assertEquals("ok", outcome);
    }
}
