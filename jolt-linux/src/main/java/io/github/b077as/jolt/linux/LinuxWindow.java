package io.github.b077as.jolt.linux;

import io.github.b077as.jolt.Permission;
import io.github.b077as.jolt.BlockedEvent;
import io.github.b077as.jolt.CloseBehavior;
import io.github.b077as.jolt.CloseDecision;
import io.github.b077as.jolt.CrashEvent;
import io.github.b077as.jolt.DownloadDecision;
import io.github.b077as.jolt.DownloadRequest;
import io.github.b077as.jolt.LoadFailure;
import io.github.b077as.jolt.PageLoad;
import io.github.b077as.jolt.ColorScheme;
import io.github.b077as.jolt.ContextMenuInfo;
import io.github.b077as.jolt.ContextMenuProvider;
import io.github.b077as.jolt.EditCommand;
import io.github.b077as.jolt.JoltException;
import io.github.b077as.jolt.Menu;
import io.github.b077as.jolt.PrintOptions;
import io.github.b077as.jolt.SecurityPolicy;
import io.github.b077as.jolt.WebWindow;
import io.github.b077as.jolt.WindowClosedException;
import io.github.b077as.jolt.WindowOptions;
import io.github.b077as.jolt.internal.BlobBodyShim;
import io.github.b077as.jolt.internal.BridgeScript;
import io.github.b077as.jolt.internal.ClipboardData;
import io.github.b077as.jolt.internal.DownloadNameScript;
import io.github.b077as.jolt.internal.FileDragProtocol;
import io.github.b077as.jolt.internal.FileDropProtocol;
import io.github.b077as.jolt.internal.FrameProtocol;
import io.github.b077as.jolt.internal.FrameScript;
import io.github.b077as.jolt.internal.NativeDialogHost;
import io.github.b077as.jolt.internal.NativeFileDragHost;
import io.github.b077as.jolt.internal.PageCloseProtocol;
import io.github.b077as.jolt.internal.Placeholders;
import io.github.b077as.jolt.internal.PageFileDrag;
import io.github.b077as.jolt.internal.PageGoneException;
import io.github.b077as.jolt.internal.PageRpc;
import io.github.b077as.jolt.internal.PageFileDrop;
import io.github.b077as.jolt.internal.NativeResourceHost;
import io.github.b077as.jolt.internal.ResourceService;
import io.github.b077as.jolt.internal.SecurityGuard;
import io.github.b077as.jolt.internal.ChannelServers;
import io.github.b077as.jolt.internal.HtmlPolicy;
import io.github.b077as.jolt.internal.WindowEvents;
import io.github.b077as.jolt.spi.EmbeddedView;
import io.github.b077as.jolt.spi.EmbeddingHost;

import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A GTK 3 top-level window containing a WebKitGTK web view.
 *
 * <p>Public methods may be called from any thread; they hop to the UI thread. Unlike WebView2, WebKitGTK creates
 * the web view synchronously, so the window is ready as soon as the constructor returns.
 */
final class LinuxWindow implements WebWindow, NativeResourceHost, NativeDialogHost, NativeFileDragHost, FrameProtocol.Host, EmbeddedView,
        io.github.b077as.jolt.internal.NativeTerminalHost {

    private static final System.Logger LOG = System.getLogger("io.github.b077as.jolt.linux");
    /** Name of the {@code window.webkit.messageHandlers.<name>} channel; must match the bridge script. */
    private static final String MESSAGE_HANDLER = "jolt";

    private final LinuxApplication app;
    private final WindowOptions options;
    /** Not null for a view drawn into another toolkit (JavaFX): the window is then an off-screen one, with none of a window's chrome. */
    private final EmbeddingHost embedding;
    private volatile boolean viewActive = true;
    private volatile boolean viewFocused;
    private int viewWidth = 1, viewHeight = 1;
    private double viewScale = 1;
    private boolean dirty;
    private int dirtyX0, dirtyY0, dirtyX1, dirtyY1;
    private MemorySegment lastTarget = MemorySegment.NULL;
    private int lastStride;
    private MemorySegment[] cairoTarget;
    private final SecurityGuard guard;
    private final WindowEvents events;
    private final GtkPageEvents pageEvents;
    private final GtkAppDownloads appDownloads;
    /** What {@code loadHtml} last showed, so that it can be shown again; null once something else was loaded. UI thread. */
    private String loadedHtml;
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private final CopyOnWriteArrayList<Consumer<String>> messageListeners = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Runnable> closedListeners = new CopyOnWriteArrayList<>();

    // UI thread only
    private final Set<CompletableFuture<?>> inflight = new HashSet<>();
    private final long id;
    private MemorySegment window;
    private MemorySegment webView;
    private MemorySegment contentManager;
    private boolean destroyed;
    /** The scripts of {@link #setInitScript}, by name, each holding a reference. */
    private final Map<String, MemorySegment> namedScripts = new HashMap<>();
    /** The page's process ended and no load has started since. */
    private volatile boolean pageGone;
    private boolean progressShown;
    /** {@link #destroyNow} has started; the window goes as soon as an open dialog has returned. */
    private volatile boolean closing;
    private LinuxDialogs dialogs;
    /** Whether the window has been shown at least once (UI thread). */
    private boolean shown;
    /** Asked to be maximized before it was first shown. Readable from any thread. */
    private volatile boolean maximizeWhenShown;
    /** The window manager's word on it, kept up to date by the window-state signal. Readable from any thread. */
    private volatile boolean maximized;
    /** Asked to be full screen before it was first shown. Readable from any thread. */
    private volatile boolean fullscreenWhenShown;
    /** The window manager's word on it, kept up to date by the window-state signal. Readable from any thread. */
    private volatile boolean fullscreen;
    /** Mirrors of the window's state for callers on other threads; kept up to date on the UI thread. */
    private volatile boolean visible;
    private volatile boolean iconified;
    /** Being mapped minimized on Wayland: until the focus that comes with mapping is gone again it means nothing. UI thread. */
    private boolean mappingMinimized;
    /** Fed by the window-state signal (GDK_WINDOW_STATE_FOCUSED): the window manager gave this window the keyboard focus. */
    private volatile boolean focused;
    private volatile CloseBehavior closeBehavior = CloseBehavior.CLOSE;
    private ResourceService resourceService;
    /** The box that holds the menu bar above the web view; NULL until the first menu bar (UI thread). */
    private MemorySegment contentBox = MemorySegment.NULL;
    /** What sits in the window: the web view, or the overlay that holds it under a placeholder (and keeps holding it after). */
    private MemorySegment content = MemorySegment.NULL;
    /** What the window shows until its page is revealed; null without a placeholder and once revealed. UI thread. */
    private GtkPlaceholder placeholder;
    /** The placeholder is up, over the web view. Readable from any thread. */
    private volatile boolean placeholderUp;
    private GtkMenus.Built menuBar;
    private MemorySegment menuAccelGroup = MemorySegment.NULL;
    private volatile ContextMenuProvider contextMenuProvider;

    /** Must be called on the UI thread. */
    LinuxWindow(LinuxApplication app, WindowOptions options) {
        this(app, options, null);
    }

    /** Must be called on the UI thread. @param embedding the toolkit that shows this view, or {@code null} for a window of its own */
    LinuxWindow(LinuxApplication app, WindowOptions options, EmbeddingHost embedding) {
        this.app = app;
        this.options = options;
        this.embedding = embedding;
        this.guard = new SecurityGuard(options.security(), app::dispatch);
        this.events = new WindowEvents(app::dispatch, guard);
        this.pageEvents = new GtkPageEvents(events);
        this.appDownloads = new GtkAppDownloads(pageEvents);

        if (embedding != null) {
            window = GtkEmbed.offscreenWindowNew(); // never on screen: its pixels are copied into the toolkit's image
        } else {
            window = Gtk.windowNew();
            Gtk.windowSetTitle(window, options.title());
            Gtk.windowSetDefaultSize(window, options.width(), options.height());
            if (options.frameless()) {
                Gtk.windowSetDecorated(window, false); // the page draws the title bar
            }
            if (!options.resizable()) {
                Gtk.windowSetResizable(window, false);
            }
            // A closed owner, or one from another application, is ignored.
            if (options.owner() instanceof LinuxWindow owner && owner.app == app && !owner.destroyed) {
                Gtk.windowSetOwner(window, owner.window);
            }
        }

        contentManager = Gtk.newUserContentManager();
        if (!Gtk.registerScriptMessageHandler(contentManager, MESSAGE_HANDLER)) {
            throw new JoltException("Could not register the script message handler");
        }
        boolean subframes = options.security().bridgeInSubframes();
        Gtk.addUserScript(contentManager,
                BridgeScript.build("window.webkit.messageHandlers." + MESSAGE_HANDLER + ".postMessage(m)", subframes),
                subframes ? Gtk.USER_CONTENT_INJECT_ALL_FRAMES : Gtk.USER_CONTENT_INJECT_TOP_FRAME);
        if (options.frameless()) {
            // after the bridge: the frame script talks through window.jolt
            Gtk.addUserScript(contentManager, FrameScript.build("linux", options.resizable()), Gtk.USER_CONTENT_INJECT_TOP_FRAME);
        }
        if (embedding != null) {
            // the cursor and the tooltip of the page, for the toolkit to show: the web view has no window of its own to do it in
            Gtk.addUserScript(contentManager, EmbeddedHover.script(), Gtk.USER_CONTENT_INJECT_TOP_FRAME);
        }
        webView = Gtk.newWebView(app.webContext(), contentManager);
        Gtk.setDeveloperExtras(webView, options.devTools());
        GtkMedia.enable(webView);

        this.id = app.register(this);
        MemorySegment key = MemorySegment.ofAddress(id);
        Gtk.connect(window, "destroy", Callbacks.DESTROY, key);
        if (embedding == null) {
            Gtk.connect(window, "delete-event", Callbacks.DELETE_EVENT, key);
            Gtk.connect(window, "window-state-event", Callbacks.WINDOW_STATE, key);
        } else {
            Gtk.connect(window, "damage-event", Callbacks.DAMAGE, key);
            Gtk.connect(webView, "show-option-menu", Callbacks.SHOW_OPTION_MENU, key);
        }
        Gtk.connect(contentManager, "script-message-received::" + MESSAGE_HANDLER, Callbacks.SCRIPT_MESSAGE, key);
        Gtk.connect(webView, "close", Callbacks.WEB_VIEW_CLOSE, key);
        Gtk.connect(webView, "decide-policy", Callbacks.DECIDE_POLICY, key);
        Gtk.connect(webView, "permission-request", Callbacks.PERMISSION_REQUEST, key);
        Gtk.connect(webView, "load-changed", Callbacks.LOAD_CHANGED, key);
        Gtk.connect(webView, "load-failed", Callbacks.LOAD_FAILED, key);
        Gtk.connect(webView, "web-process-terminated", Callbacks.PROCESS_TERMINATED, key);
        if (embedding == null) { // dragging files in and out is for windows
            Gtk.connect(webView, "drag-data-received", Callbacks.DRAG_DATA_RECEIVED, key);
            Gtk.connect(webView, "drag-drop", Callbacks.DRAG_DROP, key);
            Gtk.connect(webView, "drag-data-get", Callbacks.DRAG_DATA_GET, key);
            Gtk.connect(webView, "drag-end", Callbacks.DRAG_END, key);
            Gtk.connect(webView, "drag-failed", Callbacks.DRAG_FAILED, key);
        }
        // Always connected: the handler asks the window, which suppresses the web view's menu unless devtools are on or a provider is set
        Gtk.connect(webView, "context-menu", Callbacks.CONTEXT_MENU, key);

        // Appearance first, so the window never shows in the wrong colours or without its icon.
        if (embedding == null && options.titleBarScheme() != null) {
            Gtk.setPreferDarkTheme(options.titleBarScheme() == ColorScheme.DARK);
        }
        if (embedding == null && options.icon() != null && !Gtk.setWindowIcon(window, options.icon())) {
            LOG.log(System.Logger.Level.WARNING, "The window icon could not be decoded; it must be PNG or ICO data");
        }
        if (embedding == null) {
            app.installDesktopIcon(options.title(), options.icon());
        }
        if (options.backgroundRgb() != null) {
            Gtk.setBackgroundColor(webView, options.backgroundRgb());
        }

        if (embedding == null && options.resizable() && (options.minWidth() > 0 || options.minHeight() > 0)) {
            Gtk.windowSetMinSize(window, options.minWidth(), options.minHeight());
        }

        if (embedding == null && !options.visible() && options.placeholder() != null) {
            placeholder = new GtkPlaceholder(options.placeholder(), options.backgroundRgb(), window, webView, id);
            content = placeholder.content();
            placeholderUp = true;
        } else {
            Gtk.containerAdd(window, webView);
            content = webView;
        }
        Gtk.widgetShow(webView);
        if (embedding != null) {
            GtkEmbed.setSizeRequest(webView, viewWidth, viewHeight);
            GtkEmbed.showAll(window);
        } else if (options.maximized() && options.resizable()) {
            Gtk.windowMaximize(window); // before the window is shown this sets the state it opens in
            maximizeWhenShown = true;
        } else if (options.centered()) {
            Gtk.windowSetPosition(window, Gtk.WIN_POS_CENTER);
        }
        if (embedding == null && (options.visible() || placeholderUp)) {
            Gtk.widgetShow(window);
            shown = true;
            visible = true;
            maximizeWhenShown = false; // from here the window manager's state counts
            fullscreenWhenShown = false;
        }
        if (placeholderUp) {
            placeholder.focus();
            revealAfter(options.placeholder().revealTimeout());
        }
        ready.complete(null);
    }

    // ---- WebWindow (any thread) ----

    @Override
    public CompletableFuture<Void> ready() {
        return ready;
    }

    @Override
    public void loadUrl(String url) {
        app.dispatch(() -> {
            if (!destroyed) {
                loadedHtml = null;
                pageEvents.applicationLoads();
                Gtk.loadUri(webView, url);
            }
        });
    }

    @Override
    public void loadHtml(String html) {
        app.dispatch(() -> {
            if (!destroyed) {
                // load_html has no response headers, so the Content-Security-Policy goes into the document
                loadedHtml = HtmlPolicy.inject(html, ChannelServers.policyFor(this, guard.policy().htmlContentSecurityPolicy()));
                showLoadedHtml(SecurityPolicy.APP_ORIGIN + "/");
            }
        });
    }

    /** @param address the address the document gets, on a real origin the policy can recognise */
    private void showLoadedHtml(String address) {
        pageEvents.applicationLoads();
        Gtk.loadHtml(webView, loadedHtml, address);
    }

    @Override
    public void reload() {
        app.dispatch(() -> {
            if (!destroyed) {
                reloadNow();
            }
        });
    }

    private void reloadNow() {
        String uri = Gtk.webViewUri(webView);
        boolean forgotten = uri == null || uri.isEmpty(); // so it is after the web process ended
        String page = forgotten ? pageEvents.committedUri() : uri;
        // WebKit would reload a load_html document by fetching its made-up address, so it is handed the document again.
        // The page may have changed that address itself (a fragment, history.pushState); it keeps the one it has.
        if (loadedHtml != null && page != null && page.startsWith(SecurityPolicy.APP_ORIGIN + "/")) {
            if (forgotten || page.indexOf('#') < 0) {
                showLoadedHtml(page);
            } else {
                // loading the address being shown, fragment and all, only scrolls to the fragment: leave it first
                String html = loadedHtml;
                eval("history.replaceState(null, '', '/jolt-reload'); 0").whenComplete((result, failure) -> app.dispatch(() -> {
                    if (!destroyed && html.equals(loadedHtml)) { // nothing else was loaded meanwhile
                        showLoadedHtml(page);
                    }
                }));
            }
            return;
        }
        pageEvents.applicationLoads();
        if (forgotten && page != null) {
            Gtk.loadUri(webView, page);
        } else {
            GtkPageEvents.reload(webView);
        }
    }

    @Override
    public void onLoad(Consumer<PageLoad> listener) {
        events.onLoad(listener);
    }

    @Override
    public void onLoadFailed(Consumer<LoadFailure> listener) {
        events.onLoadFailed(listener);
    }

    @Override
    public void onCrash(Consumer<CrashEvent> listener) {
        events.onCrash(listener);
    }

    @Override
    public void setReloadOnCrash(boolean reload) {
        events.setReloadOnCrash(reload);
    }

    @Override
    public void onDownload(Function<DownloadRequest, DownloadDecision> handler) {
        events.onDownload(handler);
    }

    @Override
    public void onCloseRequest(Supplier<CloseDecision> handler) {
        events.onCloseRequest(handler);
    }

    @Override
    public void requestClose() {
        app.dispatch(() -> {
            if (!destroyed && !onDeleteEvent()) {
                destroyNow();
            }
        });
    }

    void onLoadChanged(int event) {
        if (!destroyed) {
            pageGone = false;
            pageEvents.loadChanged(webView, event);
        }
    }

    void onLoadFailed(String uri, MemorySegment error) {
        if (!destroyed) {
            pageEvents.loadFailed(uri, error);
        }
    }

    void onProcessTerminated(int reason) {
        if (destroyed) {
            return;
        }
        boolean again = pageEvents.processTerminated(reason);
        pageGone = true;
        PageGoneException gone = new PageGoneException();
        for (CompletableFuture<?> future : new ArrayList<>(inflight)) {
            future.completeExceptionally(gone);
        }
        if (again) {
            app.dispatch(() -> { // not inside the signal
                if (!destroyed) {
                    reloadNow();
                }
            });
        }
    }

    boolean onDecideDestination(MemorySegment download, String suggestedName) {
        if (destroyed) {
            GtkPageEvents.cancel(download);
            return true;
        }
        return pageEvents.decideDestination(download, suggestedName);
    }

    /** Ends the page's process the way a crash would. For tests. */
    void crashPageProcess() {
        app.dispatch(() -> {
            if (!destroyed) {
                GtkPageEvents.terminateWebProcess(webView);
            }
        });
    }

    /**
     * Serves the app's files from inside WebKitGTK through a URI scheme of our own ({@code jolt://app}). The origin is added to
     * the window's trusted origins. Returns false on a system whose WebKitGTK is too old for that.
     */
    @Override
    public boolean loadResources(ResourceService service) {
        if (!GtkResources.available()) {
            return false;
        }
        app.dispatch(() -> {
            if (destroyed) {
                return;
            }
            resourceService = service;
            app.ensureResourceScheme();
            // WebKitGTK aborts the process on a request body that holds a Blob; the script sends bytes instead (see BlobBodyShim)
            Gtk.addUserScript(contentManager, BlobBodyShim.script(GtkResources.ORIGIN));
            // downloads from this scheme are saved by Jolt, which has to be told the name a link gives them
            Gtk.addUserScript(contentManager, DownloadNameScript.script(GtkResources.ORIGIN));
            guard.set(guard.policy().withTrustedOrigins(GtkResources.ORIGIN));
            loadedHtml = null;
            pageEvents.applicationLoads();
            Gtk.loadUri(webView, GtkResources.ORIGIN + service.startPath());
        });
        return true;
    }

    @Override
    public CompletableFuture<String> eval(String script) {
        CompletableFuture<String> result = new CompletableFuture<>();
        app.dispatch(() -> {
            if (destroyed) {
                result.completeExceptionally(new WindowClosedException());
                return;
            }
            inflight.add(result);
            result.whenComplete((r, e) -> inflight.remove(result));
            long requestId = app.registerEval(result);
            Gtk.evaluateJavascript(webView, script, Callbacks.EVAL_DONE, MemorySegment.ofAddress(requestId));
        });
        return result;
    }

    @Override
    public void setTaskbarProgress(io.github.b077as.jolt.TaskbarProgress progress) {
        java.util.Objects.requireNonNull(progress, "progress");
        app.dispatch(() -> {
            if (!destroyed) {
                progressShown = progress.state() != io.github.b077as.jolt.TaskbarProgress.State.NONE;
                app.launcherProgress().set(progress);
            }
        });
    }

    /** Best effort: true when there is a session bus; whether the desktop draws it is up to the desktop. */
    @Override
    public boolean supportsTaskbarProgress() {
        String runtime = System.getenv("XDG_RUNTIME_DIR");
        return System.getenv("DBUS_SESSION_BUS_ADDRESS") != null
                || runtime != null && java.nio.file.Files.exists(java.nio.file.Path.of(runtime, "bus"));
    }

    @Override
    public void addInitScript(String script) {
        app.dispatch(() -> {
            if (!destroyed) {
                Gtk.addUserScript(contentManager, script);
            }
        });
    }

    @Override
    public void setInitScript(String name, String script) {
        java.util.Objects.requireNonNull(name, "name");
        if (!Gtk.canRemoveUserScripts()) {
            throw new UnsupportedOperationException("replacing an init script needs WebKitGTK 2.32 or newer");
        }
        app.dispatch(() -> {
            if (destroyed) {
                return;
            }
            MemorySegment old = namedScripts.remove(name);
            if (old != null) {
                Gtk.removeUserScript(contentManager, old);
            }
            if (script != null && !script.isBlank()) {
                namedScripts.put(name, Gtk.addRemovableUserScript(contentManager, script));
            }
        });
    }

    @Override
    public CompletableFuture<Boolean> askPageToClose() {
        return events.askPage(this::eval);
    }

    @Override
    public void onMessage(Consumer<String> listener) {
        messageListeners.add(listener);
    }

    @Override
    public void postMessage(String message) {
        eval(BridgeScript.dispatch(message)).exceptionally(t -> {
            if (t instanceof PageGoneException || pageGone) { // the crash is reported once, not once per message it takes along
                LOG.log(System.Logger.Level.DEBUG, "postMessage failed: " + t.getMessage());
            } else if (!(t instanceof WindowClosedException)) { // closing with a message in flight is expected, not a problem
                LOG.log(System.Logger.Level.WARNING, "postMessage failed: " + t.getMessage());
            }
            return null;
        });
    }

    @Override
    public void setTitle(String title) {
        if (embedding != null) {
            return;
        }
        app.dispatch(() -> {
            if (!destroyed) {
                Gtk.windowSetTitle(window, title);
            }
        });
    }

    @Override
    public void setIcon(byte[] png) {
        if (embedding != null) {
            return;
        }
        byte[] copy = png == null ? null : png.clone();
        app.dispatch(() -> {
            if (!destroyed && copy != null && !Gtk.setWindowIcon(window, copy)) {
                LOG.log(System.Logger.Level.WARNING, "The window icon could not be decoded; it must be PNG or ICO data");
            }
            if (!destroyed && copy != null) {
                app.installDesktopIcon(options.title(), copy);
            }
        });
    }

    @Override
    public void setTitleBarScheme(ColorScheme scheme) {
        if (embedding != null) {
            return;
        }
        app.dispatch(() -> {
            if (!destroyed && scheme != null) {
                Gtk.setPreferDarkTheme(scheme == ColorScheme.DARK);
            }
        });
    }

    @Override
    public void setTitleBarColors(int backgroundRgb, int textRgb) {
        // Linux desktops draw (or let the toolkit draw) the title bar themselves; there is no portable way to colour it.
        LOG.log(System.Logger.Level.DEBUG, "Custom title bar colours are not supported on Linux; ignored");
    }

    @Override
    public void setBackgroundColor(int rgb) {
        app.dispatch(() -> {
            if (!destroyed) {
                Gtk.setBackgroundColor(webView, rgb);
            }
        });
    }

    @Override
    public void setSize(int width, int height) {
        if (embedding != null) {
            return;
        }
        app.dispatch(() -> {
            if (!destroyed) {
                Gtk.windowResize(window, width, height);
            }
        });
    }

    @Override
    public void show() {
        if (embedding != null) {
            return;
        }
        app.dispatch(() -> {
            if (destroyed) {
                return;
            }
            // A placeholder window is already on screen: showing it again would pull it in front of whatever the user
            // switched to while it started.
            if (!placeholderUp || !visible) {
                Gtk.widgetShow(window);
                shown = true;
                visible = true;
                maximizeWhenShown = false;
                fullscreenWhenShown = false;
            }
            revealPlaceholder();
        });
    }

    @Override
    public void hide() {
        if (embedding != null) {
            return;
        }
        app.dispatch(() -> {
            if (!destroyed) {
                Gtk.widgetHide(window);
                visible = false;
            }
        });
    }

    @Override
    public void minimize() {
        if (embedding != null) {
            return;
        }
        app.dispatch(() -> {
            if (!destroyed) {
                if (visible) {
                    Gtk.windowIconify(window);
                } else {
                    // never shown, or hidden: it has to be shown to be on the taskbar, already minimized
                    showMinimized();
                }
                if (DesktopEntry.onWayland()) {
                    // xdg-shell never tells a client that its window was minimized, so GDK sends no ICONIFIED state;
                    // the focus event on restore (onFocusedChanged) takes it back
                    iconified = true;
                }
            }
        });
    }

    private void showMinimized() {
        if (DesktopEntry.onWayland()) {
            // xdg-shell can only minimize a window the compositor already knows, and GTK drops the request before that
            mappingMinimized = true;
            Gtk.windowSetFocusOnMap(window, false);
            Gtk.widgetShow(window);
            Gtk.windowIconify(window);
            Gtk.windowSetFocusOnMap(window, true);
        } else {
            Gtk.windowIconify(window); // X11: the window is mapped as an icon, so it never takes the focus
            Gtk.widgetShow(window);
        }
        shown = true;
        visible = true;
        maximizeWhenShown = false;
        fullscreenWhenShown = false;
    }

    @Override
    public boolean isMinimized() {
        return embedding == null && iconified;
    }

    @Override
    public boolean isFocused() {
        if (embedding != null) {
            return viewFocused && !destroyed;
        }
        return focused && visible && !iconified && !destroyed;
    }

    @Override
    public boolean isVisible() {
        if (embedding != null) {
            return viewActive && !destroyed;
        }
        return visible && !placeholderUp;
    }

    @Override
    public boolean isShowingPlaceholder() {
        return embedding == null && placeholderUp && visible && !destroyed;
    }

    // ---- the placeholder (UI thread) ----

    /** Shows the page where the placeholder was, once. */
    private void revealPlaceholder() {
        if (!placeholderUp || destroyed) {
            return;
        }
        placeholderUp = false;
        placeholder.dispose();
        placeholder = null;
        GtkPlaceholder.grabFocus(webView);
    }

    /** Reveals the page after {@code timeout} if nothing else has; {@link Duration#ZERO}: never. */
    private void revealAfter(Duration timeout) {
        if (timeout.isZero()) {
            return;
        }
        CompletableFuture.delayedExecutor(timeout.toMillis(), TimeUnit.MILLISECONDS)
                .execute(() -> app.dispatch(this::revealPlaceholder));
    }

    void onPlaceholderDraw(MemorySegment cr) {
        if (placeholder != null) {
            placeholder.draw(cr);
        }
    }

    /** @return whether the pulse goes on */
    boolean onPlaceholderTick() {
        return placeholder != null && placeholder.tick();
    }

    /** A frameless window's title bar is in the page, which is not there yet: dragging the placeholder moves the window instead. */
    void onPlaceholderPress(MemorySegment event) {
        if (placeholder != null && options.frameless() && GtkPlaceholder.isMoveButton(event)) {
            Gtk.windowBeginMoveDrag(window);
        }
    }

    @Override
    public void setCloseBehavior(CloseBehavior behavior) {
        closeBehavior = java.util.Objects.requireNonNull(behavior, "behavior");
    }

    @Override
    public CloseBehavior closeBehavior() {
        return closeBehavior;
    }

    // ---- FrameProtocol.Host (UI thread) ----

    @Override
    public void toggleMaximize() {
        if (destroyed || !options.resizable()) {
            return;
        }
        if (maximized) {
            Gtk.windowUnmaximize(window);
        } else {
            Gtk.windowMaximize(window);
        }
    }

    @Override
    public void beginMove() {
        if (!destroyed) {
            Gtk.windowBeginMoveDrag(window);
        }
    }

    @Override
    public void beginResize(int edge) {
        if (!destroyed && !maximized && options.resizable()) {
            // protocol edges 1 left, 2 right, 3 top, 4 top-left, 5 top-right, 6 bottom, 7 bottom-left, 8 bottom-right
            final int[] gdkEdges = {3, 4, 1, 0, 2, 6, 5, 7};
            Gtk.windowBeginResizeDrag(window, gdkEdges[edge - 1]);
        }
    }

    @Override
    public void focus() {
        if (embedding != null) {
            return;
        }
        app.dispatch(() -> {
            if (!destroyed) {
                mappingMinimized = false;
                Gtk.windowDeiconify(window);
                Gtk.windowPresent(window); // also shows a hidden window; on Wayland the compositor may only mark it as wanting attention
                shown = true;
                visible = true;
                maximizeWhenShown = false;
                fullscreenWhenShown = false;
            }
        });
    }

    @Override
    public void maximize() {
        if (embedding != null) {
            return;
        }
        app.dispatch(() -> {
            if (!destroyed && options.resizable()) {
                Gtk.windowMaximize(window);
                if (!shown) {
                    maximizeWhenShown = true;
                }
            }
        });
    }

    @Override
    public void restore() {
        if (embedding != null) {
            return;
        }
        app.dispatch(() -> {
            if (!destroyed) {
                maximizeWhenShown = false;
                if (iconified) {
                    // as on Windows: a minimized window comes back as it was, maximized or not
                    mappingMinimized = false;
                    Gtk.windowDeiconify(window);
                    Gtk.windowPresent(window);
                } else {
                    Gtk.windowUnmaximize(window);
                }
            }
        });
    }

    @Override
    public boolean isMaximized() {
        return maximizeWhenShown || maximized;
    }

    @Override
    public void setFullscreen(boolean on) {
        if (embedding != null) {
            return;
        }
        app.dispatch(() -> {
            if (destroyed) {
                return;
            }
            if (on) {
                Gtk.windowFullscreen(window); // before the window is shown this sets the state it opens in
                if (!shown) {
                    fullscreenWhenShown = true;
                }
            } else {
                fullscreenWhenShown = false;
                Gtk.windowUnfullscreen(window);
            }
        });
    }

    @Override
    public void toggleFullscreen() {
        setFullscreen(!isFullscreen());
    }

    @Override
    public boolean isFullscreen() {
        return fullscreenWhenShown || fullscreen;
    }

    /** The window-state signal: the window manager made the window full screen or took it out of it. */
    void onFullscreenChanged(boolean now) {
        fullscreen = now;
        pushFrameState();
    }

    /** The window-state signal: the window manager maximized or restored the window. */
    void onIconifiedChanged(boolean nowIconified) {
        iconified = nowIconified;
    }

    /** The window-state signal: the window gained or lost the keyboard focus. */
    void onFocusedChanged(boolean nowFocused, boolean stateSaysIconified) {
        focused = nowFocused;
        // GTK reports a window that is mapped minimized as minimized and focused in one go (X11): that focus is not real
        // Wayland does not report the minimized state, but does report a passing focus for the window it maps
        if (nowFocused && !stateSaysIconified && !mappingMinimized) {
            iconified = false; // a minimized window cannot have the focus (Wayland sends no iconified state)
        } else if (!nowFocused) {
            mappingMinimized = false;
        }
        pushFrameState();
    }

    @Override
    public void reportState() {
        pushFrameState();
    }

    /** Tells a frameless page whether the window is maximized and in front. UI thread. */
    private void pushFrameState() {
        if (options.frameless() && !destroyed) {
            eval(FrameProtocol.stateScript(maximized, focused || !shown, isFullscreen())).exceptionally(t -> null);
        }
    }

    /**
     * The user, or the page, asks for the window to be closed. Returns true to keep the window for now: it is only hidden,
     * or the close handler decides (and destroys it later if it allows).
     */
    boolean onDeleteEvent() {
        if (closeBehavior == CloseBehavior.HIDE && !closing) {
            Gtk.widgetHide(window);
            visible = false;
            return true;
        }
        return !closing && events.interceptClose(this::destroyNow);
    }

    void onMaximizedChanged(boolean nowMaximized) {
        maximized = nowMaximized;
        pushFrameState();
    }

    @Override
    public void openDevTools() {
        app.dispatch(() -> {
            if (destroyed) {
                return;
            }
            if (options.devTools()) {
                Gtk.showInspector(webView);
            } else {
                LOG.log(System.Logger.Level.WARNING, "openDevTools ignored: devTools are disabled in WindowOptions");
            }
        });
    }

    // ---- menu bar, context menu, editing commands and printing (compiled but not yet run on Linux) ----

    private int menuBarHeight;

    @Override
    public void setMenuBar(Menu menu) {
        if (options.frameless()) {
            LOG.log(System.Logger.Level.WARNING, "setMenuBar ignored: a frameless window has no place for a native menu bar");
            return;
        }
        app.dispatch(() -> applyMenuBar(menu));
    }

    @Override
    public boolean supportsMenuBar() {
        return !options.frameless() && GtkMenus.available();
    }

    /** UI thread. */
    private void applyMenuBar(Menu menu) {
        if (destroyed) {
            return;
        }
        if (!GtkMenus.available()) {
            LOG.log(System.Logger.Level.WARNING, "setMenuBar ignored: native menus are not available on this system");
            return;
        }
        GtkMenus.Built old = menuBar;
        MemorySegment oldGroup = menuAccelGroup;
        int oldHeight = menuBarHeight;
        menuBar = null;
        menuAccelGroup = MemorySegment.NULL;
        menuBarHeight = 0;
        if (menu != null && !menu.items().isEmpty()) {
            if (contentBox.equals(MemorySegment.NULL)) {
                contentBox = GtkMenus.makeRoomForBar(window, content);
            }
            menuAccelGroup = GtkMenus.newAccelGroup();
            GtkMenus.addAccelGroup(window, menuAccelGroup);
            menuBar = GtkMenus.build(menu, true, menuAccelGroup);
            menuBarHeight = GtkMenus.placeBar(contentBox, menuBar.root);
        }
        if (old != null) {
            old.destroy();
            GtkMenus.removeAccelGroup(window, oldGroup);
        }
        // The bar takes its height from the page: give it back, so the page area keeps its size
        int taken = menuBarHeight - oldHeight;
        if (taken != 0 && !maximized && !fullscreen) {
            if (shown) {
                int[] geometry = Gtk.windowGeometry(window);
                Gtk.windowResize(window, geometry[2], Math.max(1, geometry[3] + taken));
            } else {
                if (embedding == null) {
                    Gtk.windowSetDefaultSize(window, options.width(), options.height() + menuBarHeight);
                }
            }
        }
    }

    @Override
    public void setContextMenu(ContextMenuProvider provider) {
        contextMenuProvider = provider;
    }

    @Override
    public boolean supportsContextMenu() {
        return GtkMenus.available();
    }

    /**
     * The web view's {@code context-menu} signal, which may be raised by the keyboard too ({@code event} is the GDK event or NULL).
     *
     * @return true to stop the web view from showing its own menu
     */
    boolean onContextMenu(MemorySegment event, MemorySegment hit) {
        if (embedding != null) {
            return embeddedContextMenu(event, hit);
        }
        ContextMenuProvider provider = contextMenuProvider;
        if (provider == null || destroyed || !GtkMenus.available()) {
            return !options.devTools(); // as before there were providers: no menu, unless the developer tools want theirs
        }
        try {
            String page = Gtk.webViewUri(webView);
            Menu menu = provider.menuFor(GtkMenus.describe(hit, event, page == null ? "" : page));
            if (menu != null && !menu.items().isEmpty()) {
                GtkMenus.popup(app, webView, menu, event);
            }
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR, "the context menu failed", e);
        }
        return true;
    }

    @Override
    public void edit(EditCommand command) {
        String name = switch (command) {
            case UNDO -> "Undo";
            case REDO -> "Redo";
            case CUT -> "Cut";
            case COPY -> "Copy";
            case PASTE -> "Paste";
            case SELECT_ALL -> "SelectAll";
        };
        app.dispatch(() -> {
            if (!destroyed && GtkMenus.available()) {
                GtkMenus.execute(webView, name);
            }
        });
    }

    @Override
    public CompletableFuture<byte[]> printToPdf(PrintOptions printOptions) {
        java.util.Objects.requireNonNull(printOptions, "options");
        CompletableFuture<byte[]> result = new CompletableFuture<>();
        app.dispatch(() -> {
            if (destroyed) {
                result.completeExceptionally(new WindowClosedException());
                return;
            }
            inflight.add(result);
            result.whenComplete((r, e) -> inflight.remove(result));
            GtkPrinting.start(app, webView, printOptions, result);
        });
        return result;
    }

    @Override
    public SecurityPolicy security() {
        return guard.policy();
    }

    @Override
    public void setSecurity(SecurityPolicy policy) {
        guard.set(policy);
    }

    @Override
    public void onBlocked(Consumer<BlockedEvent> listener) {
        guard.onBlocked(listener);
    }

    @Override
    public void onClosed(Runnable listener) {
        closedListeners.add(listener);
    }

    @Override
    public void close() {
        app.dispatch(this::destroyNow);
    }

    // ---- UI thread ----

    /** The GTK window and web view, for tests that check what the toolkit holds. */
    MemorySegment nativeWindow() {
        return window;
    }

    MemorySegment nativeWebView() {
        return webView;
    }

    /** Destroys the native window now; its "destroy" signal then calls {@link #onDestroyed()}. */
    void destroyNow() {
        if (!destroyed) {
            closing = true;
            if (dialogs != null && dialogs.isShowing()) {
                dialogs.respond(false); // LinuxDialogs calls destroyNow again once the dialog has returned
                return;
            }
            Gtk.widgetDestroy(window);
        }
    }

    @Override
    public synchronized LinuxDialogs dialogs() {
        if (dialogs == null) {
            dialogs = new LinuxDialogs(app, this);
        }
        return dialogs;
    }

    /** Whether the native window is destroyed or about to be. */
    boolean isDestroyed() {
        return destroyed || closing;
    }

    /**
     * Navigation and new-window decisions. Returns true when the decision was made here (blocked). WebKitGTK never opens a
     * new window without the application's help, so allowing one is simply leaving the default.
     */
    boolean onDecidePolicy(MemorySegment decision, int type) {
        if (type == Gtk.POLICY_DECISION_RESPONSE) {
            String address = GtkPageEvents.mainResponseUri(decision);
            if (GtkAppDownloads.isAppAddress(address)) {
                return appDownloads.saveInstead(decision, address);
            }
            return GtkPageEvents.downloadInstead(decision);
        }
        if (type != Gtk.POLICY_DECISION_NAVIGATION_ACTION && type != Gtk.POLICY_DECISION_NEW_WINDOW_ACTION) {
            return false; // not ours to decide
        }
        String uri = Gtk.decisionUri(decision);
        boolean allowed = type == Gtk.POLICY_DECISION_NEW_WINDOW_ACTION ? guard.allowNewWindow(uri) : guard.allowNavigation(uri);
        if (allowed) {
            return false;
        }
        Gtk.ignoreDecision(decision);
        return true;
    }

    boolean onPermissionRequest(MemorySegment request) {
        String uri = destroyed ? null : Gtk.webViewUri(webView);
        if (grantsMedia(request, uri)) {
            GtkMedia.allow(request);
            return true;
        }
        if (guard.allowPermission(uri)) {
            return false;
        }
        Gtk.denyPermission(request);
        return true;
    }

    /** Whether {@code request} is for the microphone/camera and the SecurityPolicy grants all of what it needs to {@code uri}. */
    private boolean grantsMedia(MemorySegment request, String uri) {
        if (GtkMedia.isDeviceInfo(request)) {
            return guard.grants(uri, Permission.MICROPHONE) || guard.grants(uri, Permission.CAMERA);
        }
        java.util.Set<Permission> needed = GtkMedia.kindsOf(request);
        if (needed == null) {
            return false;
        }
        for (Permission p : needed) {
            if (!guard.grants(uri, p)) {
                return false;
            }
        }
        return true;
    }

    // ---- files dropped on the window and dragged out of it (UI thread) ----
    //
    // WebKitGTK never tells a page where a dropped file lives, but GTK tells the web view widget: while a drag from another program is
    // over it, "drag-data-received" delivers the text/uri-list; at the drop, "drag-drop" fires. The page's own "drop" event then sends
    // the file names and the drop zone (FileDropScript), and FileDropProtocol checks the two agree.

    /** Longest uri-list read from a drag; a hostile source could offer anything. */
    private static final int MAX_URI_LIST_BYTES = 4 * 1024 * 1024;
    /** How long after the drop the page's message may take to arrive. */
    private static final long DROP_MESSAGE_WINDOW_NANOS = 10_000_000_000L;
    /** How long after the drop a late delivery of the drag data still counts as part of it. */
    private static final long LATE_DATA_NANOS = 1_000_000_000L;

    /** What the drag over the window currently offers, from another program. */
    private List<Path> offeredFiles = List.of();
    /** What was dropped, until the page's message claims it. */
    private List<Path> droppedFiles = List.of();
    private long droppedAtNanos;
    /** Files of a drag out that is under way (set between {@link #beginFileDrag} and the end of the drag), and who to tell. */
    private List<Path> dragOutFiles;
    private Consumer<Boolean> dragOutFinished;
    private boolean dragOutFailed;

    void onDragDataReceived(MemorySegment context, MemorySegment selection) {
        if (destroyed || !PageFileDrop.isEnabled(this) || !GtkDragDrop.isExternal(context)
                || !GtkDragDrop.URI_LIST.equals(GtkDragDrop.targetName(selection))) {
            return;
        }
        byte[] bytes = GtkDragDrop.data(selection, MAX_URI_LIST_BYTES);
        List<Path> files = bytes == null ? List.of() : ClipboardData.parseUriList(new String(bytes, StandardCharsets.UTF_8));
        offeredFiles = files;
        if (System.nanoTime() - droppedAtNanos < LATE_DATA_NANOS) {
            droppedFiles = files;
        }
    }

    void onDragDrop(MemorySegment context) {
        if (destroyed || !PageFileDrop.isEnabled(this)) {
            return;
        }
        // a drag that started in this program (a link dragged inside the page, our own drag out) is not a drop from the file manager
        droppedFiles = GtkDragDrop.isExternal(context) ? offeredFiles : List.of();
        droppedAtNanos = System.nanoTime();
        offeredFiles = List.of();
    }

    /** The files of the last drop, once: what the page's message is checked against. */
    private List<Path> takeDroppedFiles() {
        List<Path> files = System.nanoTime() - droppedAtNanos <= DROP_MESSAGE_WINDOW_NANOS ? droppedFiles : List.of();
        droppedFiles = List.of();
        return files;
    }

    @Override
    public boolean beginFileDrag(List<Path> files, Consumer<Boolean> finished) {
        if (destroyed || dragOutFiles != null) {
            return false;
        }
        dragOutFiles = files;
        dragOutFinished = finished;
        dragOutFailed = false;
        if (!GtkDragDrop.begin(webView)) {
            dragOutFiles = null;
            dragOutFinished = null;
            return false;
        }
        return true;
    }

    void onDragDataGet(MemorySegment selection) {
        List<Path> files = dragOutFiles;
        if (files != null) { // otherwise it is one of WebKit's own drags
            GtkDragDrop.setUriList(selection, ClipboardData.uriList(files).getBytes(StandardCharsets.UTF_8));
        }
    }

    void onDragFailed() {
        if (dragOutFiles != null) {
            dragOutFailed = true;
        }
    }

    void onDragEnd() {
        finishDragOut(!dragOutFailed);
    }

    private void finishDragOut(boolean dropped) {
        Consumer<Boolean> finished = dragOutFinished;
        boolean ours = dragOutFiles != null;
        dragOutFiles = null;
        dragOutFinished = null;
        dragOutFailed = false;
        if (ours && finished != null) {
            finished.accept(dropped);
        }
    }

    void onScriptMessage(String text) {
        if (text == null || destroyed) {
            return;
        }
        // The page that sent it. WebKitGTK does not say which frame, so the top-level page stands in; with navigation
        // locked, no untrusted frame can be inside a trusted page.
        String source = Gtk.webViewUri(webView);
        if (!guard.allowMessageFrom(source)) {
            return;
        }
        if (embedding != null && EmbeddedHover.isHover(text)) {
            EmbeddedHover.Hover hover = EmbeddedHover.parse(text);
            embedding.cursorChanged(hover.cursor());
            embedding.tooltipChanged(hover.title());
            return; // never reaches the application's message listeners
        }
        if (Placeholders.isReadyMessage(text)) {
            revealPlaceholder(); // jolt.ready(): nothing to do without a placeholder
            return; // never reaches the application's message listeners
        }
        if (DownloadNameScript.isNameMessage(text)) {
            appDownloads.nameReported(text);
            return; // never reaches the application's message listeners
        }
        if (FrameProtocol.isFrameMessage(text)) {
            if (options.frameless()) {
                FrameProtocol.handle(text, this);
            }
            return; // never reaches the application, frameless or not
        }
        if (FileDropProtocol.isDropMessage(text)) {
            PageFileDrop.deliver(this, text, takeDroppedFiles());
            return; // never reaches the application's message listeners
        }
        if (FileDragProtocol.isDragMessage(text)) {
            PageFileDrag.handle(this, text);
            return;
        }
        if (PageRpc.isRpcMessage(text)) {
            PageRpc.deliver(this, text, source);
            return; // never reaches the application's message listeners
        }
        if (PageCloseProtocol.isCloseMessage(text)) {
            events.pageAnswered(text, source, this::focus);
            return;
        }
        for (Consumer<String> listener : messageListeners) {
            try {
                listener.accept(text);
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.ERROR, "message listener failed", e);
            }
        }
    }

    /**
     * A request for the app's own scheme. WebKitGTK asks on the UI thread and does not wait, so the answer is produced on a worker
     * thread (the handler may be slow) and put back here.
     */
    void onSchemeRequest(MemorySegment request) {
        ResourceService service = resourceService;
        if (service == null) {
            GtkResources.respond(request, 404, ResourceService.baseHeaders(), new byte[0]);
            return;
        }
        GtkResources.Incoming incoming = GtkResources.read(request, service.maxBody());
        int refused = incoming.body() == null ? 413 : service.admit(incoming.method(), incoming.headers(), GtkResources.ORIGIN);
        if (refused != 0) {
            GtkResources.respond(request, refused, ResourceService.baseHeaders(), new byte[0]);
            return;
        }
        GtkResources.ref(request); // the request must outlive this callback
        boolean head = incoming.method().equals("HEAD");
        service.serveAsyncFollowingRedirects(incoming.method(), incoming.uri(), incoming.headers(), incoming.body())
                .thenAccept(response -> app.dispatch(() -> {
                    try {
                        if (!destroyed) {
                            if (String.valueOf(incoming.headers().get("accept")).startsWith("text/html")) { // a navigation
                                appDownloads.answering(incoming.uri(), response);
                            }
                            GtkResources.respond(request, response.status(), response.headers(), head ? new byte[0] : response.body());
                        }
                    } catch (RuntimeException e) {
                        LOG.log(System.Logger.Level.ERROR, "answering a resource request failed", e);
                    } finally {
                        Gtk.unref(request);
                    }
                }));
    }

    /**
     * WebKit started a download. One from the app's own scheme would fail, so it is cancelled and Jolt fetches and saves
     * the file instead.
     *
     * @return whether that is the case
     */
    boolean takeOverDownload(MemorySegment download) {
        String url = GtkPageEvents.downloadUri(download);
        if (destroyed || !GtkAppDownloads.isAppAddress(url)) {
            return false;
        }
        GtkPageEvents.cancel(download);
        ResourceService service = resourceService;
        if (service != null) {
            service.serveAsyncFollowingRedirects("GET", url, Map.of("accept", "*/*"), new byte[0])
                    .thenAccept(response -> app.dispatch(() -> {
                        if (!destroyed) {
                            appDownloads.save(url, response);
                        }
                    }));
        }
        return true;
    }

    // ---- EmbeddedView: a view drawn into another toolkit (UI thread) ----

    private void requireEmbedded() {
        if (embedding == null) {
            throw new IllegalStateException("this is a window of its own, not a view in another toolkit");
        }
    }

    @Override
    public void attach() {
        // WebKitGTK needs no window of the other toolkit: the web view lives in its own off-screen window from the start
    }

    @Override
    public void layout(int x, int y, int width, int height, double scale) {
        requireEmbedded();
        int w = Math.max(1, width), h = Math.max(1, height);
        boolean resized = w != viewWidth || h != viewHeight, scaled = scale != viewScale;
        viewWidth = w;
        viewHeight = h;
        viewScale = scale;
        if (destroyed) {
            return;
        }
        if (scaled) {
            GtkEmbed.setZoom(webView, scale); // the page is laid out in the window's logical pixels and drawn in its physical ones
        }
        if (resized || scaled) {
            GtkEmbed.setSizeRequest(webView, w, h);
            Gtk.windowResize(window, w, h);
            markAllDirty();
            GtkEmbed.queueDraw(webView);
        }
    }

    @Override
    public void setActive(boolean active) {
        requireEmbedded();
        viewActive = active;
        if (destroyed) {
            return;
        }
        if (active) {
            GtkEmbed.showAll(window);
        } else {
            Gtk.widgetHide(window); // the page then knows it is hidden, and WebKit stops painting
        }
    }

    private void markAllDirty() {
        dirty = true;
        dirtyX0 = dirtyY0 = 0;
        dirtyX1 = dirtyY1 = Integer.MAX_VALUE;
    }

    /** The off-screen window's {@code damage-event}: part of what it draws has changed. */
    void onDamage(MemorySegment event) {
        if (embedding == null || destroyed) {
            return;
        }
        MemorySegment area = event.reinterpret(40); // GdkEventExpose: area at 20
        int x = area.get(java.lang.foreign.ValueLayout.JAVA_INT, 20), y = area.get(java.lang.foreign.ValueLayout.JAVA_INT, 24);
        int w = area.get(java.lang.foreign.ValueLayout.JAVA_INT, 28), h = area.get(java.lang.foreign.ValueLayout.JAVA_INT, 32);
        if (!dirty) {
            dirty = true;
            dirtyX0 = x;
            dirtyY0 = y;
            dirtyX1 = x + w;
            dirtyY1 = y + h;
        } else {
            dirtyX0 = Math.min(dirtyX0, x);
            dirtyY0 = Math.min(dirtyY0, y);
            dirtyX1 = Math.max(dirtyX1, x + w);
            dirtyY1 = Math.max(dirtyY1, y + h);
        }
        embedding.frameReady();
    }

    @Override
    public int[] takeFrame(MemorySegment target, int strideBytes, int width, int height) {
        requireEmbedded();
        if (destroyed || strideBytes <= 0) {
            return null;
        }
        if (!target.equals(lastTarget) || strideBytes != lastStride) { // a new buffer: it has nothing in it yet
            GtkEmbed.releaseTarget(cairoTarget);
            cairoTarget = GtkEmbed.targetFor(target, strideBytes, (int) (target.byteSize() / strideBytes));
            lastTarget = target;
            lastStride = strideBytes;
            markAllDirty();
        }
        if (!dirty) {
            return null;
        }
        MemorySegment source = GtkEmbed.offscreenSurface(window);
        int x0 = Math.max(0, dirtyX0), y0 = Math.max(0, dirtyY0), x1 = Math.min(width, dirtyX1), y1 = Math.min(height, dirtyY1);
        dirty = false;
        if (source.equals(MemorySegment.NULL) || x1 <= x0 || y1 <= y0) {
            return null;
        }
        GtkEmbed.copy(source, cairoTarget, x0, y0, x1 - x0, y1 - y0); // straight from the off-screen window into JavaFX's buffer
        return new int[] {x0, y0, x1 - x0, y1 - y0};
    }

    @Override
    public boolean forwardsKeys() {
        return true; // there is no window of its own for the keyboard to go to: the toolkit hands the keys over
    }

    @Override
    public void pointerMoved(int x, int y, int modifiers) {
        if (!destroyed) {
            GtkEmbed.motion(webView, x, y, modifiers);
        }
    }

    @Override
    public void pointerButton(Button button, boolean down, int clicks, int x, int y, int modifiers) {
        if (!destroyed) {
            GtkEmbed.button(webView, button, down, x, y, modifiers);
        }
    }

    @Override
    public void pointerExited() {
        if (!destroyed) {
            GtkEmbed.leave(webView);
        }
    }

    @Override
    public void wheel(int x, int y, double deltaX, double deltaY, int modifiers) {
        if (!destroyed) {
            GtkEmbed.scroll(webView, x, y, deltaX, deltaY, modifiers);
        }
    }

    @Override
    public void key(boolean down, String key, int modifiers) {
        int keyval = GtkEmbed.keyval(key);
        if (!destroyed && keyval != 0) {
            GtkEmbed.key(webView, down, keyval, modifiers);
        }
    }

    @Override
    public void text(String text) {
        if (destroyed) {
            return;
        }
        text.codePoints().forEach(codePoint -> {
            int keyval = GtkEmbed.keyvalOf(codePoint);
            if (keyval != 0) {
                GtkEmbed.key(webView, true, keyval, 0);
                GtkEmbed.key(webView, false, keyval, 0);
            }
        });
    }

    @Override
    public void focusChanged(boolean focused) {
        viewFocused = focused;
        if (!destroyed) {
            GtkEmbed.focus(window, webView, focused);
        }
    }

    @Override
    public void makeBackgroundTransparent() {
        app.dispatch(() -> {
            if (!destroyed) {
                GtkEmbed.setTransparentBackground(webView);
            }
        });
    }

    /** A right click, with the application's menu provider: its menu is shown by the toolkit. The web view's own menu cannot be shown from an off-screen window. */
    private boolean embeddedContextMenu(MemorySegment event, MemorySegment hit) {
        ContextMenuProvider provider = contextMenuProvider;
        if (provider == null || destroyed || !GtkMenus.available()) {
            return true;
        }
        try {
            String page = Gtk.webViewUri(webView);
            io.github.b077as.jolt.ContextMenuInfo found = GtkMenus.describe(hit, event, page == null ? "" : page);
            // the event is in device pixels, the info in logical ones
            io.github.b077as.jolt.ContextMenuInfo info = new io.github.b077as.jolt.ContextMenuInfo((int) Math.round(found.x() / viewScale),
                    (int) Math.round(found.y() / viewScale), found.pageUrl(), found.linkUrl(), found.sourceUrl(), found.editable(),
                    found.hasSelection(), found.selectedText());
            Menu menu = provider.menuFor(info);
            if (menu != null && !menu.items().isEmpty()) {
                app.dispatch(() -> { // not inside the signal
                    if (!destroyed) {
                        embedding.showMenu(menu, info.x(), info.y());
                    }
                });
            }
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR, "the context menu failed", e);
        }
        return true;
    }

    /** A {@code <select>} was opened: the toolkit shows the list, and what it picks is handed back to the page. */
    boolean onShowOptionMenu(MemorySegment menu, MemorySegment rectangle) {
        if (embedding == null || destroyed) {
            return false;
        }
        MemorySegment held = GtkEmbed.ref(menu); // the menu lives until the toolkit has answered
        int count = GtkEmbed.optionCount(held);
        List<String> labels = new ArrayList<>();
        List<Boolean> disabled = new ArrayList<>();
        int selected = -1;
        for (int i = 0; i < count; i++) {
            MemorySegment item = GtkEmbed.optionItem(held, i);
            labels.add(GtkEmbed.optionLabel(item));
            disabled.add(GtkEmbed.optionDisabled(item));
            if (GtkEmbed.optionSelected(item)) {
                selected = i;
            }
        }
        MemorySegment area = rectangle.reinterpret(16); // GdkRectangle: x, y, width, height in device pixels
        double scale = viewScale;
        EmbeddingHost.OptionMenu list = new EmbeddingHost.OptionMenu(labels, disabled, selected,
                (int) Math.round(area.get(java.lang.foreign.ValueLayout.JAVA_INT, 0) / scale),
                (int) Math.round(area.get(java.lang.foreign.ValueLayout.JAVA_INT, 4) / scale),
                (int) Math.round(area.get(java.lang.foreign.ValueLayout.JAVA_INT, 8) / scale),
                (int) Math.round(area.get(java.lang.foreign.ValueLayout.JAVA_INT, 12) / scale),
                index -> app.dispatch(() -> {
                    if (!destroyed) {
                        GtkEmbed.optionActivate(held, index);
                    }
                    Gtk.unref(held);
                }),
                () -> app.dispatch(() -> {
                    if (!destroyed) {
                        GtkEmbed.optionClose(held);
                    }
                    Gtk.unref(held);
                }));
        app.dispatch(() -> { // not inside the signal
            if (!destroyed) {
                embedding.optionMenu(list);
            } else {
                Gtk.unref(held);
            }
        });
        return true;
    }

    void onDestroyed() {
        if (destroyed) {
            return;
        }
        destroyed = true;
        events.windowGone();
        namedScripts.values().forEach(Gtk::unrefUserScript);
        namedScripts.clear();
        pageEvents.windowClosing();
        finishDragOut(false); // a drag out that never got to end
        if (progressShown) {
            app.launcherProgress().set(io.github.b077as.jolt.TaskbarProgress.none()); // a bar left by a window that is gone
        }
        WindowClosedException closed = new WindowClosedException();
        for (CompletableFuture<?> future : new ArrayList<>(inflight)) {
            future.completeExceptionally(closed);
        }
        inflight.clear();
        ready.completeExceptionally(closed); // no-op if already completed

        placeholderUp = false;
        if (placeholder != null) {
            placeholder.release(); // its drawing area goes with the window
            placeholder = null;
        }
        if (menuBar != null) {
            menuBar.release(); // the widgets go with the window; only the callbacks have to be forgotten
            menuBar = null;
        }
        GtkEmbed.releaseTarget(cairoTarget);
        cairoTarget = null;
        Gtk.unref(contentManager); // the web view holds its own reference and is destroyed with the window
        contentManager = webView = window = MemorySegment.NULL;
        app.windowDestroyed(id);
        for (Runnable listener : closedListeners) {
            try {
                listener.run();
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.ERROR, "onClosed listener failed", e);
            }
        }
    }

    @Override
    public io.github.b077as.jolt.internal.PtyBackend ptyBackend() {
        return LinuxTerminals.backend();
    }
}
