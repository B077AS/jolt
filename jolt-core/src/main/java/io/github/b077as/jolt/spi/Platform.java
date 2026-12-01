package io.github.b077as.jolt.spi;

import io.github.b077as.jolt.AppOptions;
import io.github.b077as.jolt.Application;

/**
 * Service provider interface implemented once per operating system backend and registered through
 * {@link java.util.ServiceLoader} ({@code META-INF/services/io.github.b077as.jolt.spi.Platform}).
 */
public interface Platform {

    /** Short name for diagnostics, for example {@code "windows-webview2"}. */
    String name();

    /**
     * Whether this backend can run here: right operating system and architecture, and its native prerequisites
     * (for example the WebView2 runtime) present. Must be cheap and must not throw.
     */
    boolean isSupported();

    /** Why {@link #isSupported()} is false, for the error message when no backend fits. */
    default String unsupportedReason() {
        return "not supported on this system";
    }

    Application createApplication(AppOptions options);

    /** Whether this backend can show a web view inside another toolkit's window, see {@link #createEmbeddedView}. */
    default boolean supportsEmbedding() {
        return false;
    }

    /**
     * Creates a web view that draws into pixels instead of a window (see {@link EmbeddedView}), for a toolkit such as JavaFX that
     * owns the UI thread and the event loop. Call it on that UI thread.
     *
     * @throws UnsupportedOperationException if {@link #supportsEmbedding()} is false
     */
    default EmbeddedView createEmbeddedView(AppOptions app, io.github.b077as.jolt.WindowOptions options, EmbeddingHost host) {
        throw new UnsupportedOperationException(name() + " cannot show a web view inside another toolkit");
    }

    /**
     * Finds the native window of this process whose client area is exactly the given rectangle (physical pixels, screen coordinates, with
     * a tolerance of a pixel or two), for a toolkit that has no public way to tell. Returns 0 if there is none, or when the platform does
     * not need a window handle to embed a view.
     */
    default long findNativeWindow(int clientX, int clientY, int clientWidth, int clientHeight) {
        return 0;
    }
}
