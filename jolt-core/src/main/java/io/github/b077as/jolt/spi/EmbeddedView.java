package io.github.b077as.jolt.spi;

import io.github.b077as.jolt.WebWindow;

import java.lang.foreign.MemorySegment;

/**
 * A web view that is not in a window of its own but draws into pixels another toolkit shows (JavaFX, see the
 * {@code jolt-javafx} module), and gets its input from that toolkit. It is a {@link WebWindow} for everything about the
 * <em>page</em>: loading, scripts, messages, {@code Rpc}, the security policy, resources. The calls that only make sense for
 * a window (title, icon, size, full screen, taskbar) do nothing or answer with what the hosting toolkit says.
 *
 * <p>Everything below {@link #layout} is called on the toolkit's UI thread, which is the thread
 * {@link EmbeddingHost#isUiThread()} recognises; {@link EmbeddingHost#frameReady()} and the page-level methods of
 * {@link WebWindow} may be used from any thread.
 *
 * <p>Pixel format is premultiplied BGRA, 4 bytes per pixel, rows from the top. Coordinates of input are physical pixels from
 * the top left corner of the view.
 */
public interface EmbeddedView extends WebWindow {

    /** Modifier bits for the {@code modifiers} of input calls. */
    int SHIFT = 1, CTRL = 2, ALT = 4, META = 8;

    /** Bits for the buttons that are held down while the pointer moves. */
    int BUTTON_PRIMARY = 16, BUTTON_MIDDLE = 32, BUTTON_SECONDARY = 64;

    /** A pointer button. */
    enum Button { PRIMARY, MIDDLE, SECONDARY }

    /**
     * The window the view is in exists and is shown: start (or, if the view moved to another window, continue in) creating the
     * native web view. Windows needs the window as the parent of the web view; a backend that does not, ignores it. Idempotent for the
     * same window. Page calls made before this are queued, as before any web view is ready.
     */
    void attach();

    /**
     * Tells the view where it is and how big: {@code x} and {@code y} are in physical pixels from the top left corner of the
     * client area of the window the view is in (popups of the web view open relative to that), {@code width} and {@code height}
     * are its size in physical pixels and {@code scale} is the window's pixels-per-logical-pixel (1.0, 1.25, 1.5, 2.0...). Call it
     * whenever any of them changes; it is cheap when nothing has.
     */
    void layout(int x, int y, int width, int height, double scale);

    /**
     * Turns rendering on or off. A view that is not shown (its window is minimized, it is not in a scene) should be inactive: it
     * then costs nothing, and takes up where it was when it is active again.
     */
    void setActive(boolean active);

    /**
     * Copies what has changed since the previous call into {@code target}: {@code strideBytes} per row, at least {@code width} by
     * {@code height} pixels, the size last given to {@link #layout}. When the size has changed, or {@code target} is a new
     * buffer, everything is copied.
     *
     * @return the changed rectangle as {@code {x, y, width, height}}, or {@code null} if nothing changed
     */
    int[] takeFrame(MemorySegment target, int strideBytes, int width, int height);

    /**
     * Makes the web view's own background transparent, so that what the toolkit shows behind the view shows through the parts of the
     * page that have no background of their own. By default the view is opaque (see {@link #setBackgroundColor}).
     */
    void makeBackgroundTransparent();

    /** Whether this view needs {@link #key} and {@link #text} (true where the web view is not a native window that gets the keyboard itself). */
    boolean forwardsKeys();

    void pointerMoved(int x, int y, int modifiers);

    /** @param clicks 1, 2 for a double click, ...; {@code modifiers} include the buttons held down after this event */
    void pointerButton(Button button, boolean down, int clicks, int x, int y, int modifiers);

    void pointerExited();

    /** @param deltaX,deltaY wheel movement in notches (one notch is 1.0); positive {@code deltaY} scrolls the content down, i.e. towards its start */
    void wheel(int x, int y, double deltaX, double deltaY, int modifiers);

    /**
     * A key was pressed or released. {@code key} is a name as {@link io.github.b077as.jolt.Shortcut} spells keys ({@code "A"},
     * {@code "Enter"}, {@code "F5"}, {@code "Left"}); only keys that are not text, or that are used with Ctrl or Alt, arrive here: the
     * characters a key produces arrive in {@link #text}. Only called when {@link #forwardsKeys()}.
     */
    void key(boolean down, String key, int modifiers);

    /** Text the user typed (already composed: dead keys, input methods). Only called when {@link #forwardsKeys()}. */
    void text(String text);

    /** The keyboard focus came to, or left, the view. */
    void focusChanged(boolean focused);
}
