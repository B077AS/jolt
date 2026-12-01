package io.github.b077as.jolt.spi;

import java.util.List;
import java.util.function.IntConsumer;

/**
 * What an {@link EmbeddedView} needs from the toolkit that shows it, and how it reports things to it. Implemented by
 * {@code jolt-javafx}.
 */
public interface EmbeddingHost {

    /** Runs {@code task} on the toolkit's UI thread, later (never inside this call), in order. Any thread. */
    void runOnUiThread(Runnable task);

    /** Whether the calling thread is the toolkit's UI thread. */
    boolean isUiThread();

    /**
     * The native handle of the window the view is in ({@code HWND} on Windows), or 0 when it is not in a shown window. Windows needs
     * it as the parent of the web view; it is only asked for on the UI thread.
     */
    long nativeWindow();

    /** The window's pixels-per-logical-pixel now. UI thread. */
    double scale();

    /** New pixels are ready for {@link EmbeddedView#takeFrame}. Any thread, often; implementations coalesce. */
    void frameReady();

    /** The pointer should look like this while it is over the view. UI thread. */
    void cursorChanged(PointerCursor cursor);

    /** The text of the tooltip to show while the pointer rests where it is, or {@code null} for none. UI thread. */
    void tooltipChanged(String text);

    /** Tab (or Shift+Tab) went past the last (first) focusable element of the page: the keyboard focus should move on. UI thread. */
    void focusLeaving(boolean forward);

    /**
     * A key that was pressed in the page and may be a shortcut of the application (a function key, or a combination with Ctrl or Alt),
     * for toolkits whose shortcuts would not otherwise see it because the web view has the keyboard. {@code key} is spelled as
     * {@link io.github.b077as.jolt.Shortcut} spells keys. UI thread.
     */
    void shortcut(String key, int modifiers);

    /**
     * Shows {@code menu}, which the context menu provider chose for a right click, with its top left corner at {@code x}, {@code y}
     * (logical pixels in the view). UI thread.
     */
    void showMenu(io.github.b077as.jolt.Menu menu, int x, int y);

    /** A drop-down list of the page ({@code <select>}) was opened and the view leaves showing it to the toolkit. UI thread. */
    void optionMenu(OptionMenu menu);

    /**
     * A list the toolkit shows for the page.
     *
     * @param labels    the entries; an entry that is a group heading or disabled is marked by the caller in {@code disabled}
     * @param disabled  one flag per entry
     * @param selected  the index of the selected entry, or -1
     * @param x         left edge of the select element in logical pixels of the view
     * @param y         top edge
     * @param width     its width
     * @param height    its height (the list opens below it)
     * @param choose    call with the index of the entry the user picked
     * @param dismissed call when the list closed without a choice
     */
    record OptionMenu(List<String> labels, List<Boolean> disabled, int selected, int x, int y, int width, int height,
                      IntConsumer choose, Runnable dismissed) {
        public OptionMenu {
            labels = List.copyOf(labels);
            disabled = List.copyOf(disabled);
        }
    }
}
