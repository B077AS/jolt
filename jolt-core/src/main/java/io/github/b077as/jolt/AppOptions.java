package io.github.b077as.jolt;

import io.github.b077as.jolt.internal.AppDirs;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Application-wide settings.
 *
 * @param appId         stable reverse-DNS style identifier, for example {@code com.example.notes}; used to name
 *                      per-application data directories
 * @param dataDirectory where the web engine keeps cookies, caches and local storage; must be writable
 * @param quitWhenLastWindowClosed whether closing the last window ends the event loop
 * @param quietNativeLogs whether to hide known harmless warnings that GTK prints to the console (Linux only; see
 *                      {@link #withQuietNativeLogs}). Other native messages are still printed.
 * @param refuseInjectedCode whether to keep other programs' DLLs out of the application where Windows allows it (see
 *                      {@link #withRefuseInjectedCode})
 */
public record AppOptions(String appId, Path dataDirectory, boolean quitWhenLastWindowClosed, boolean quietNativeLogs,
                         boolean refuseInjectedCode) {

    public AppOptions(String appId, Path dataDirectory, boolean quitWhenLastWindowClosed) {
        this(appId, dataDirectory, quitWhenLastWindowClosed, false);
    }

    public AppOptions(String appId, Path dataDirectory, boolean quitWhenLastWindowClosed, boolean quietNativeLogs) {
        this(appId, dataDirectory, quitWhenLastWindowClosed, quietNativeLogs, false);
    }

    public AppOptions {
        Objects.requireNonNull(appId, "appId");
        if (appId.isBlank()) {
            throw new IllegalArgumentException("appId must not be blank");
        }
        Objects.requireNonNull(dataDirectory, "dataDirectory");
    }

    /** Options with the platform's conventional per-user data directory for {@code appId}. */
    public static AppOptions of(String appId) {
        return new AppOptions(appId, AppDirs.defaultDataDirectory(appId), true);
    }

    public AppOptions withDataDirectory(Path directory) {
        return new AppOptions(appId, directory, quitWhenLastWindowClosed, quietNativeLogs, refuseInjectedCode);
    }

    public AppOptions withQuitWhenLastWindowClosed(boolean quit) {
        return new AppOptions(appId, dataDirectory, quit, quietNativeLogs, refuseInjectedCode);
    }

    /**
     * Hides a short list of known harmless GTK/GLib warnings on Linux, for example
     * {@code GFileInfo created without standard::size} printed by GTK's file chooser. Any other native message is
     * still printed as usual. Off by default. No effect on Windows.
     */
    public AppOptions withQuietNativeLogs(boolean quiet) {
        return new AppOptions(appId, dataDirectory, quitWhenLastWindowClosed, quiet, refuseInjectedCode);
    }

    /**
     * Keeps DLLs that other programs inject (audio effects, lighting control, overlays) out of the application, where
     * Windows allows it. Such a DLL can delay start-up considerably. Off by default. No effect on Linux.
     *
     * <p>With this on, the Java process refuses global window hooks, AppInit DLLs, Winsock layered service providers and
     * legacy input method editors, and WebView2's network service runs in its sandbox. WebView2's browser process cannot
     * be restricted by an application, so injected code still loads there.
     *
     * <p>Leave it off if your users rely on a tool that works by hooking into applications (some accessibility,
     * translation and input tools do), or on a network product built as a layered service provider. The refusal lasts for
     * the life of the Java process. All processes that share one {@link #dataDirectory} must use the same setting while
     * they run at the same time, or WebView2 cannot create the second one's window.
     */
    public AppOptions withRefuseInjectedCode(boolean refuse) {
        return new AppOptions(appId, dataDirectory, quitWhenLastWindowClosed, quietNativeLogs, refuse);
    }
}
