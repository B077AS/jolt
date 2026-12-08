package io.github.b077as.jolt.javafx;

import io.github.b077as.jolt.AppOptions;
import io.github.b077as.jolt.JoltException;
import io.github.b077as.jolt.spi.Platform;
import io.github.b077as.jolt.spi.Platforms;

/**
 * Settings shared by all {@link JoltView}s of an application: where the web engine keeps its data, and which platform backend runs.
 *
 * <pre>{@code
 * JoltFx.configure(AppOptions.of("com.example.chat"));   // before the first JoltView
 * }</pre>
 */
public final class JoltFx {

    private static AppOptions options;
    private static Platform platform;

    private JoltFx() {}

    /**
     * Sets the application-wide options: mostly the {@link AppOptions#appId() id} and the {@link AppOptions#dataDirectory() data directory}
     * where WebView2 / WebKitGTK keep cookies, local storage and caches. Call it before the first {@link JoltView} is made; without it
     * the data goes to a directory named after {@code jolt-javafx}, which is shared with every other application that does the same.
     * {@link AppOptions#quitWhenLastWindowClosed()} has no meaning here (the JavaFX application decides when it ends).
     *
     * @throws IllegalStateException if a view has been made already
     */
    public static synchronized void configure(AppOptions appOptions) {
        java.util.Objects.requireNonNull(appOptions, "appOptions");
        if (platform != null) {
            throw new IllegalStateException("JoltFx.configure must be called before the first JoltView is made");
        }
        options = appOptions;
    }

    /** The options in force. */
    public static synchronized AppOptions options() {
        if (options == null) {
            options = AppOptions.of("jolt-javafx");
        }
        return options;
    }

    /** Whether a web view can be shown inside a JavaFX window on this system (a backend that supports it and a web engine that is installed). */
    public static boolean isSupported() {
        try {
            platform();
            return true;
        } catch (JoltException | UnsupportedOperationException e) {
            return false;
        }
    }

    static synchronized Platform platform() {
        if (platform == null) {
            Platform selected = Platforms.select();
            if (!selected.supportsEmbedding()) {
                throw new UnsupportedOperationException(selected.name() + " cannot show a web view inside a JavaFX window");
            }
            options();
            platform = selected;
        }
        return platform;
    }
}
