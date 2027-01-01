package io.github.b077as.jolt.win32;

import io.github.b077as.jolt.AppOptions;
import io.github.b077as.jolt.BlockedEvent;
import io.github.b077as.jolt.CloseBehavior;
import io.github.b077as.jolt.CloseDecision;
import io.github.b077as.jolt.ColorScheme;
import io.github.b077as.jolt.ContextMenuInfo;
import io.github.b077as.jolt.ContextMenuProvider;
import io.github.b077as.jolt.CrashEvent;
import io.github.b077as.jolt.DownloadDecision;
import io.github.b077as.jolt.DownloadRequest;
import io.github.b077as.jolt.EditCommand;
import io.github.b077as.jolt.JoltException;
import io.github.b077as.jolt.LoadFailure;
import io.github.b077as.jolt.Menu;
import io.github.b077as.jolt.PageLoad;
import io.github.b077as.jolt.Permission;
import io.github.b077as.jolt.SecurityPolicy;
import io.github.b077as.jolt.Shortcut;
import io.github.b077as.jolt.WindowClosedException;
import io.github.b077as.jolt.WindowOptions;
import io.github.b077as.jolt.internal.BridgeScript;
import io.github.b077as.jolt.internal.ChannelServers;
import io.github.b077as.jolt.internal.NativeResourceHost;
import io.github.b077as.jolt.internal.PageCloseProtocol;
import io.github.b077as.jolt.internal.PageGoneException;
import io.github.b077as.jolt.internal.PageRpc;
import io.github.b077as.jolt.internal.ResourceService;
import io.github.b077as.jolt.internal.SecurityGuard;
import io.github.b077as.jolt.internal.WindowEvents;
import io.github.b077as.jolt.internal.ffi.Native;
import io.github.b077as.jolt.spi.EmbeddedView;
import io.github.b077as.jolt.spi.EmbeddingHost;
import io.github.b077as.jolt.spi.PointerCursor;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * A WebView2 that is hosted in a Windows.UI.Composition visual instead of a window ("visual hosting"), and is shown by another
 * toolkit: see {@link EmbeddedView}. The page, the scripts, the security policy and the resources work as in {@link WindowsWindow}
 * (the same core classes decide), only what is native is different: the web view is created with the toolkit's window as its parent,
 * its pixels come from {@link FrameCapture}, and the pointer is forwarded with {@code SendMouseInput} (the web view gets the keyboard
 * itself, as a child window of the toolkit's window). Context menus, drop-down lists and tooltips of the page are the web view's own
 * pop-up windows, which Windows places correctly because the web view knows where it is.
 *
 * <p>Page-level methods can be called from any thread; everything else runs on the UI thread of the {@link EmbeddingHost}.
 */
final class WindowsEmbeddedView implements EmbeddedView, NativeResourceHost, io.github.b077as.jolt.internal.NativeTerminalHost {

    private static final System.Logger LOG = System.getLogger("io.github.b077as.jolt.win32");

    private static final String VIRTUAL_ORIGIN = SecurityPolicy.APP_ORIGIN;
    private static final int MOVE_FOCUS_PROGRAMMATIC = 0;
    private static final int RESOURCE_CONTEXT_ALL = 0;
    private static final int PERMISSION_STATE_ALLOW = 1;
    private static final int PERMISSION_STATE_DENY = 2;
    private static final int MULTIPLE_AUTOMATIC_DOWNLOADS = 7;
    private static final int KEY_EVENT_KEY_DOWN = 0, KEY_EVENT_SYSTEM_KEY_DOWN = 2;
    private static final int BOUNDS_MODE_USE_RAW_PIXELS = 0;
    private static final int MOVE_FOCUS_NEXT = 1, MOVE_FOCUS_PREVIOUS = 2;

    // COREWEBVIEW2_MOUSE_EVENT_KIND and its virtual keys
    private static final int MOUSE_MOVE = 512, MOUSE_WHEEL = 522, MOUSE_HWHEEL = 526, MOUSE_LEAVE = 675;
    private static final int KEYS_LEFT = 1, KEYS_RIGHT = 2, KEYS_SHIFT = 4, KEYS_CONTROL = 8, KEYS_MIDDLE = 0x10;
    private static final FunctionDescriptor SEND_MOUSE_INPUT =
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, EmbeddedPoint.LAYOUT);

    /** {@code ICoreWebView2Settings3}: Settings 0-20, Settings2 UserAgent 21-22, then 23 get / 24 put. */
    private static final String IID_SETTINGS3 = "fdb5ab74-af33-4854-84f0-0a631deb5eba";
    private static final int SETTINGS3_PUT_ARE_BROWSER_ACCELERATOR_KEYS_ENABLED = 24;
    /** {@code ICoreWebView2Settings4}: slots 25/26 PasswordAutosave get/put, 27/28 GeneralAutofill get/put. */
    private static final String IID_SETTINGS4 = "cb56846c-4168-4d53-b04f-03b6d6796ff2";
    private static final int SETTINGS4_PUT_IS_PASSWORD_AUTOSAVE_ENABLED = 26;
    private static final int SETTINGS4_PUT_IS_GENERAL_AUTOFILL_ENABLED = 28;

    private final AppOptions appOptions;
    private final WindowOptions options;
    private final EmbeddingHost host;
    private final SecurityGuard guard;
    private final WindowEvents events;
    private final WindowsPageEvents pageEvents;
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private final CopyOnWriteArrayList<Consumer<String>> messageListeners = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Runnable> closedListeners = new CopyOnWriteArrayList<>();
    private volatile CloseBehavior closeBehavior = CloseBehavior.CLOSE;
    private volatile ContextMenuProvider contextMenuProvider;
    private volatile boolean pageGone;
    private volatile boolean active = true;
    private volatile boolean focused;

    // UI thread only
    private final List<Runnable> pending = new ArrayList<>();
    private final Set<CompletableFuture<?>> inflight = new HashSet<>();
    private final List<ComHandler> handlers = new ArrayList<>();
    private final Map<String, byte[]> served = new HashMap<>();
    private final Map<String, NamedScript> namedScripts = new HashMap<>();
    private final List<Runnable> heldLoads = new ArrayList<>();
    private int staleScripts;
    private MemorySegment hwnd = MemorySegment.NULL;
    private MemorySegment environment = MemorySegment.NULL;
    private MemorySegment composition = MemorySegment.NULL;
    private MemorySegment controller = MemorySegment.NULL;
    private MemorySegment controller3 = MemorySegment.NULL;
    private MemorySegment webView = MemorySegment.NULL;
    private MemorySegment visual = MemorySegment.NULL;
    private FrameCapture capture;
    private boolean started;
    private boolean webViewReady;
    private boolean destroyed;
    private boolean downloadEventAdded;
    private boolean resourceInterceptionInstalled;
    private boolean contextMenuHooked;
    private ResourceService resourceService;
    private String servedPolicy;
    private long documentCounter;
    private String htmlDocument;
    private String htmlAlias;
    private int x, y, width = 1, height = 1;
    private double scale = 1;

    /** One registration of a named init script; WebView2 tells its id only after a while. */
    private static final class NamedScript {
        private String id;
        private boolean registered;
        private boolean replaced;
    }

    /** UI thread. */
    WindowsEmbeddedView(AppOptions appOptions, WindowOptions options, EmbeddingHost host) {
        this.appOptions = appOptions;
        this.options = options;
        this.host = host;
        this.guard = new SecurityGuard(options.security(), host::runOnUiThread);
        this.events = new WindowEvents(host::runOnUiThread, guard);
        this.pageEvents = new WindowsPageEvents(events, host::runOnUiThread);
        this.scale = host.scale();
    }

    // ---- starting ----

    @Override
    public void attach() {
        if (host.isUiThread()) {
            attachNow();
        } else {
            host.runOnUiThread(this::attachNow);
        }
    }

    private void attachNow() {
        if (destroyed) {
            return;
        }
        long handle = host.nativeWindow();
        if (handle == 0) {
            LOG.log(System.Logger.Level.WARNING, "a view cannot start before it is in a shown window");
            return;
        }
        MemorySegment window = MemorySegment.ofAddress(handle);
        if (!started) {
            started = true;
            hwnd = window;
            begin();
        } else if (!window.equals(hwnd)) {
            hwnd = window; // the view moved to another window
            if (!controller.equals(MemorySegment.NULL)) {
                Com.call(controller, WebView2Abi.ICoreWebView2Controller.PUT_PARENT_WINDOW, Com.HR_PTR, hwnd);
                notifyPosition();
            }
        }
    }

    private void begin() {
        try {
            FrameCapture.ensureShared();
        } catch (RuntimeException | LinkageError e) {
            ready.completeExceptionally(new JoltException("This Windows cannot show a web view inside a JavaFX window: " + e.getMessage(), e));
            return;
        }
        EmbeddedEnvironment.get(appOptions, host::runOnUiThread).whenComplete((env, failure) -> host.runOnUiThread(() -> {
            if (failure != null) {
                ready.completeExceptionally(failure);
                return;
            }
            if (destroyed) {
                return;
            }
            environment = env;
            MemorySegment environment3 = Com.queryInterface(env, WebView2Abi.ICoreWebView2Environment3.IID);
            if (environment3.equals(MemorySegment.NULL)) {
                ready.completeExceptionally(new JoltException("This WebView2 runtime is too old for visual hosting; update the Microsoft Edge WebView2 Runtime"));
                return;
            }
            ComHandler[] handler = new ComHandler[1];
            handler[0] = ComHandler.hrPtr(WebView2Abi.ICoreWebView2CreateCoreWebView2CompositionControllerCompletedHandler.IID,
                    (hr, created) -> {
                        try {
                            onCreated(hr, created);
                        } finally {
                            handler[0].release();
                        }
                    }, host::runOnUiThread);
            try {
                int hr = Com.call(environment3, WebView2Abi.ICoreWebView2Environment3.CREATE_CORE_WEB_VIEW2_COMPOSITION_CONTROLLER,
                        Com.HR_PTR_PTR, hwnd, handler[0].object);
                if (hr < 0) {
                    handler[0].release();
                    ready.completeExceptionally(new JoltException("CreateCoreWebView2CompositionController failed: " + Com.hex(hr)));
                }
            } finally {
                Com.release(environment3);
            }
        }));
    }

    private void onCreated(int hr, MemorySegment created) {
        if (hr < 0 || created.equals(MemorySegment.NULL)) {
            ready.completeExceptionally(new JoltException("Creating the WebView2 controller failed: " + Com.hex(hr)));
            return;
        }
        if (destroyed) {
            MemorySegment doomed = Com.queryInterface(created, WebView2Abi.ICoreWebView2Controller.IID);
            if (!doomed.equals(MemorySegment.NULL)) {
                Com.call(doomed, WebView2Abi.ICoreWebView2Controller.CLOSE, Com.HR_VOID);
                Com.release(doomed);
            }
            return;
        }
        try {
            Com.addRef(created);
            composition = created;
            controller = Com.queryInterface(created, WebView2Abi.ICoreWebView2Controller.IID);
            controller3 = Com.queryInterface(created, WebView2Abi.ICoreWebView2Controller3.IID);
            if (controller.equals(MemorySegment.NULL) || controller3.equals(MemorySegment.NULL)) {
                throw new JoltException("This WebView2 runtime is too old for visual hosting; update the Microsoft Edge WebView2 Runtime");
            }
            Com.callChecked("put_BoundsMode", controller3, WebView2Abi.ICoreWebView2Controller3.PUT_BOUNDS_MODE, Com.HR_INT, BOUNDS_MODE_USE_RAW_PIXELS);
            Com.callChecked("put_ShouldDetectMonitorScaleChanges", controller3,
                    WebView2Abi.ICoreWebView2Controller3.PUT_SHOULD_DETECT_MONITOR_SCALE_CHANGES, Com.HR_INT, 0); // the host tells us
            Com.callChecked("put_RasterizationScale", controller3, WebView2Abi.ICoreWebView2Controller3.PUT_RASTERIZATION_SCALE, Com.HR_DOUBLE, scale);
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment out = arena.allocate(ADDRESS);
                Com.callChecked("get_CoreWebView2", controller, WebView2Abi.ICoreWebView2Controller.GET_CORE_WEB_VIEW2, Com.HR_PTR, out);
                webView = Native.readPointer(out);
            }
            configureSettings();
            if (options.backgroundRgb() != null) {
                applyBackground(options.backgroundRgb()); // before the first navigation, so there is no white flash
            }

            visual = FrameCapture.newVisual();
            FrameCapture.sizeVisual(visual, width, height);
            Com.callChecked("put_RootVisualTarget", composition, WebView2Abi.ICoreWebView2CompositionController.PUT_ROOT_VISUAL_TARGET, Com.HR_PTR, visual);

            addEvent(WebView2Abi.ICoreWebView2.ADD_WEB_MESSAGE_RECEIVED, WebView2Abi.ICoreWebView2WebMessageReceivedEventHandler.IID, this::onWebMessage);
            addEvent(WebView2Abi.ICoreWebView2.ADD_WINDOW_CLOSE_REQUESTED, WebView2Abi.ICoreWebView2WindowCloseRequestedEventHandler.IID,
                    (sender, args) -> requestClose());
            addEvent(WebView2Abi.ICoreWebView2.ADD_NAVIGATION_STARTING, WebView2Abi.ICoreWebView2NavigationStartingEventHandler.IID,
                    this::onTopNavigationStarting);
            addEvent(WebView2Abi.ICoreWebView2.ADD_FRAME_NAVIGATION_STARTING, WebView2Abi.ICoreWebView2NavigationStartingEventHandler.IID,
                    this::onFrameNavigationStarting);
            addEvent(WebView2Abi.ICoreWebView2.ADD_NAVIGATION_COMPLETED, WebView2Abi.ICoreWebView2NavigationCompletedEventHandler.IID,
                    this::onNavigationCompleted);
            addEvent(WebView2Abi.ICoreWebView2.ADD_PROCESS_FAILED, WebView2Abi.ICoreWebView2ProcessFailedEventHandler.IID, this::onProcessFailed);
            addDownloadEvent();
            addEvent(WebView2Abi.ICoreWebView2.ADD_NEW_WINDOW_REQUESTED, WebView2Abi.ICoreWebView2NewWindowRequestedEventHandler.IID,
                    this::onNewWindowRequested);
            addEvent(WebView2Abi.ICoreWebView2.ADD_PERMISSION_REQUESTED, WebView2Abi.ICoreWebView2PermissionRequestedEventHandler.IID,
                    this::onPermissionRequested);
            addControllerEvent(WebView2Abi.ICoreWebView2Controller.ADD_ACCELERATOR_KEY_PRESSED,
                    WebView2Abi.ICoreWebView2AcceleratorKeyPressedEventHandler.IID, this::onAcceleratorKey);
            addControllerEvent(WebView2Abi.ICoreWebView2Controller.ADD_MOVE_FOCUS_REQUESTED,
                    WebView2Abi.ICoreWebView2MoveFocusRequestedEventHandler.IID, this::onMoveFocusRequested);
            ComHandler cursor = ComHandler.ptrPtr(WebView2Abi.ICoreWebView2CursorChangedEventHandler.IID, (sender, args) -> onCursorChanged(),
                    host::runOnUiThread);
            handlers.add(cursor);
            try (Arena arena = Arena.ofConfined()) {
                Com.callChecked("add_CursorChanged", composition, WebView2Abi.ICoreWebView2CompositionController.ADD_CURSOR_CHANGED,
                        Com.HR_PTR_PTR, cursor.object, arena.allocate(JAVA_LONG));
            }
            if (contextMenuProvider != null) {
                hookContextMenu();
            }
            applyDefaultContextMenus();

            applyBounds();
            capture = new FrameCapture(visual, width, height, host::frameReady, host::runOnUiThread);
            capture.setPaused(!active);
            Com.callChecked("put_IsVisible", controller, WebView2Abi.ICoreWebView2Controller.PUT_IS_VISIBLE, Com.HR_INT, active ? 1 : 0);
            if (focused) {
                Com.call(controller, WebView2Abi.ICoreWebView2Controller.MOVE_FOCUS, Com.HR_INT, MOVE_FOCUS_PROGRAMMATIC);
            }

            // Operations queued by callers run only after the bridge script is registered, so every navigation sees it.
            addScriptOnDocumentCreated(BridgeScript.build("window.chrome.webview.postMessage(m)", options.security().bridgeInSubframes()),
                    this::finishInit);
        } catch (RuntimeException e) {
            ready.completeExceptionally(e);
            LOG.log(System.Logger.Level.ERROR, "WebView2 initialization failed", e);
        }
    }

    private void finishInit() {
        webViewReady = true;
        List<Runnable> queued = new ArrayList<>(pending);
        pending.clear();
        for (Runnable op : queued) {
            try {
                op.run();
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.ERROR, "queued view operation failed", e);
            }
        }
        ready.complete(null);
    }

    private void configureSettings() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(ADDRESS);
            Com.callChecked("get_Settings", webView, WebView2Abi.ICoreWebView2.GET_SETTINGS, Com.HR_PTR, out);
            MemorySegment settings = Native.readPointer(out);
            try {
                int devTools = options.devTools() ? 1 : 0;
                Com.call(settings, WebView2Abi.ICoreWebView2Settings.PUT_ARE_DEV_TOOLS_ENABLED, Com.HR_INT, devTools);
                Com.call(settings, WebView2Abi.ICoreWebView2Settings.PUT_ARE_DEFAULT_CONTEXT_MENUS_ENABLED, Com.HR_INT, devTools);
                Com.call(settings, WebView2Abi.ICoreWebView2Settings.PUT_IS_STATUS_BAR_ENABLED, Com.HR_INT, 0);
                Com.call(settings, WebView2Abi.ICoreWebView2Settings.PUT_IS_ZOOM_CONTROL_ENABLED, Com.HR_INT, 0);
                MemorySegment settings3 = Com.queryInterface(settings, IID_SETTINGS3);
                if (!settings3.equals(MemorySegment.NULL)) {
                    try {
                        Com.call(settings3, SETTINGS3_PUT_ARE_BROWSER_ACCELERATOR_KEYS_ENABLED, Com.HR_INT, 0);
                    } finally {
                        Com.release(settings3);
                    }
                }
                MemorySegment settings4 = Com.queryInterface(settings, IID_SETTINGS4);
                if (!settings4.equals(MemorySegment.NULL)) {
                    try {
                        Com.call(settings4, SETTINGS4_PUT_IS_PASSWORD_AUTOSAVE_ENABLED, Com.HR_INT, 0);
                        Com.call(settings4, SETTINGS4_PUT_IS_GENERAL_AUTOFILL_ENABLED, Com.HR_INT, 0);
                    } finally {
                        Com.release(settings4);
                    }
                }
            } finally {
                Com.release(settings);
            }
        }
    }

    private void addEvent(int addSlot, String iid, ComHandler.PtrPtr callback) {
        ComHandler handler = ComHandler.ptrPtr(iid, callback, host::runOnUiThread);
        handlers.add(handler);
        try (Arena arena = Arena.ofConfined()) {
            Com.callChecked("add_event(slot " + addSlot + ")", webView, addSlot, Com.HR_PTR_PTR, handler.object, arena.allocate(JAVA_LONG));
        }
    }

    private void addControllerEvent(int addSlot, String iid, ComHandler.PtrPtr callback) {
        ComHandler handler = ComHandler.ptrPtr(iid, callback, host::runOnUiThread);
        handlers.add(handler);
        try (Arena arena = Arena.ofConfined()) {
            Com.callChecked("add_event(controller slot " + addSlot + ")", controller, addSlot, Com.HR_PTR_PTR, handler.object, arena.allocate(JAVA_LONG));
        }
    }

    private void addDownloadEvent() {
        MemorySegment webView4 = Com.queryInterface(webView, WebView2Abi.ICoreWebView2_4.IID);
        if (webView4.equals(MemorySegment.NULL)) {
            LOG.log(System.Logger.Level.WARNING, "this WebView2 runtime is too old for Jolt to control downloads");
            return;
        }
        try (Arena arena = Arena.ofConfined()) {
            ComHandler handler = ComHandler.ptrPtr(WebView2Abi.ICoreWebView2DownloadStartingEventHandler.IID,
                    (sender, args) -> pageEvents.downloadStarting(args), host::runOnUiThread);
            handlers.add(handler);
            Com.callChecked("add_DownloadStarting", webView4, WebView2Abi.ICoreWebView2_4.ADD_DOWNLOAD_STARTING,
                    Com.HR_PTR_PTR, handler.object, arena.allocate(JAVA_LONG));
            downloadEventAdded = true;
        } finally {
            Com.release(webView4);
        }
    }

    // ---- WebWindow: the page (any thread) ----

    @Override
    public CompletableFuture<Void> ready() {
        return ready;
    }

    @Override
    public void loadUrl(String url) {
        whenReady(() -> {
            htmlDocument = htmlAlias = null;
            navigate(WebView2Abi.ICoreWebView2.NAVIGATE, url);
        });
    }

    @Override
    public void loadHtml(String html) {
        whenReady(() -> serveAndNavigate(html));
    }

    @Override
    public boolean loadResources(ResourceService service) {
        whenReady(() -> {
            resourceService = service;
            htmlDocument = htmlAlias = null;
            installResourceInterception();
            navigate(WebView2Abi.ICoreWebView2.NAVIGATE, VIRTUAL_ORIGIN + service.startPath());
        });
        return true;
    }

    @Override
    public CompletableFuture<String> eval(String script) {
        CompletableFuture<String> result = new CompletableFuture<>();
        host.runOnUiThread(() -> {
            if (destroyed) {
                result.completeExceptionally(new WindowClosedException());
                return;
            }
            inflight.add(result);
            result.whenComplete((r, e) -> inflight.remove(result));
            onceReady(() -> executeScript(script, result));
        });
        return result;
    }

    @Override
    public void addInitScript(String script) {
        whenReady(() -> addScriptOnDocumentCreated(script, id -> {}));
    }

    @Override
    public void setInitScript(String name, String script) {
        java.util.Objects.requireNonNull(name, "name");
        whenReady(() -> {
            NamedScript old = namedScripts.remove(name);
            if (script != null && !script.isBlank()) {
                NamedScript added = new NamedScript();
                namedScripts.put(name, added);
                addScriptOnDocumentCreated(script, id -> {
                    added.id = id;
                    added.registered = true;
                    if (added.replaced) { // set again before WebView2 had said what this one is called
                        if (id != null) {
                            removeScript(id);
                        }
                        staleScriptSettled();
                    }
                });
            }
            if (old != null) {
                old.replaced = true;
                if (!old.registered) {
                    staleScripts++;
                } else if (old.id != null) {
                    removeScript(old.id);
                }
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
            if (t instanceof PageGoneException || pageGone) {
                LOG.log(System.Logger.Level.DEBUG, "postMessage failed: " + t.getMessage());
            } else if (!(t instanceof WindowClosedException)) {
                LOG.log(System.Logger.Level.WARNING, "postMessage failed: " + t.getMessage());
            }
            return null;
        });
    }

    @Override
    public void setBackgroundColor(int rgb) {
        whenReady(() -> applyBackground(rgb));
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
    public void onCloseRequest(Supplier<CloseDecision> handler) {
        events.onCloseRequest(handler);
    }

    @Override
    public void requestClose() {
        host.runOnUiThread(() -> {
            if (!destroyed && !events.interceptClose(this::destroyNow)) {
                destroyNow();
            }
        });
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
    public void reload() {
        whenReady(this::reloadNow);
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
    public void openDevTools() {
        whenReady(() -> {
            if (options.devTools()) {
                Com.callChecked("OpenDevToolsWindow", webView, WebView2Abi.ICoreWebView2.OPEN_DEV_TOOLS_WINDOW, Com.HR_VOID);
            } else {
                LOG.log(System.Logger.Level.WARNING, "openDevTools ignored: devTools are disabled in WindowOptions");
            }
        });
    }

    @Override
    public void edit(EditCommand command) {
        String name = switch (command) {
            case UNDO -> "undo";
            case REDO -> "redo";
            case CUT -> "cut";
            case COPY -> "copy";
            case PASTE -> "paste";
            case SELECT_ALL -> "selectAll";
        };
        whenReady(() -> callDevTools("Input.dispatchKeyEvent", "{\"type\":\"rawKeyDown\",\"commands\":[\"" + name + "\"]}")
                .exceptionally(t -> {
                    LOG.log(System.Logger.Level.WARNING, "edit({0}) failed: {1}", command, t.toString());
                    return null;
                }));
    }

    @Override
    public void setContextMenu(ContextMenuProvider provider) {
        contextMenuProvider = provider;
        whenReady(() -> {
            if (provider != null && !contextMenuHooked) {
                hookContextMenu();
            }
            applyDefaultContextMenus();
        });
    }

    @Override
    public boolean supportsContextMenu() {
        return true;
    }

    @Override
    public void close() {
        host.runOnUiThread(this::destroyNow);
    }

    // ---- WebWindow: window chrome. A view has none; the toolkit's window is the application's to manage. ----

    @Override
    public void setTitle(String title) {}

    @Override
    public void setIcon(byte[] png) {}

    @Override
    public void setTitleBarScheme(ColorScheme scheme) {}

    @Override
    public void setTitleBarColors(int backgroundRgb, int textRgb) {}

    @Override
    public void setSize(int width, int height) {}

    @Override
    public void show() {}

    @Override
    public void hide() {}

    @Override
    public void minimize() {}

    @Override
    public boolean isMinimized() {
        return false;
    }

    /** Whether the web view has the keyboard focus. */
    @Override
    public boolean isFocused() {
        return focused;
    }

    /** Whether the view is shown (see {@link #setActive}). */
    @Override
    public boolean isVisible() {
        return active && !destroyed;
    }

    @Override
    public void setCloseBehavior(CloseBehavior behavior) {
        closeBehavior = java.util.Objects.requireNonNull(behavior, "behavior");
    }

    @Override
    public CloseBehavior closeBehavior() {
        return closeBehavior;
    }

    @Override
    public void focus() {}

    @Override
    public void maximize() {}

    @Override
    public void restore() {}

    @Override
    public boolean isMaximized() {
        return false;
    }

    @Override
    public void setFullscreen(boolean fullscreen) {}

    @Override
    public boolean isFullscreen() {
        return false;
    }

    // ---- EmbeddedView (UI thread) ----

    @Override
    public void layout(int x, int y, int width, int height, double scale) {
        this.x = x;
        this.y = y;
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        boolean scaled = this.scale != scale;
        this.scale = scale;
        if (controller.equals(MemorySegment.NULL) || destroyed) {
            return;
        }
        if (scaled) {
            Com.call(controller3, WebView2Abi.ICoreWebView2Controller3.PUT_RASTERIZATION_SCALE, Com.HR_DOUBLE, scale);
        }
        applyBounds();
    }

    private void applyBounds() {
        FrameCapture.sizeVisual(visual, width, height);
        if (capture != null) {
            capture.resize(width, height);
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment rect = arena.allocate(Win32.RECT);
            rect.set(JAVA_INT, 0, x);
            rect.set(JAVA_INT, 4, y);
            rect.set(JAVA_INT, 8, x + width);
            rect.set(JAVA_INT, 12, y + height);
            Com.call(controller, WebView2Abi.ICoreWebView2Controller.PUT_BOUNDS, Com.HR_RECT, rect);
        }
        notifyPosition();
    }

    /** The web view places its pop-ups from where the window and the view are, so it is told whenever either may have moved. */
    private void notifyPosition() {
        if (!controller.equals(MemorySegment.NULL)) {
            Com.call(controller, WebView2Abi.ICoreWebView2Controller.NOTIFY_PARENT_WINDOW_POSITION_CHANGED, Com.HR_VOID);
        }
    }

    @Override
    public void setActive(boolean active) {
        this.active = active;
        if (capture != null) {
            capture.setPaused(!active);
        }
        if (!controller.equals(MemorySegment.NULL) && !destroyed) {
            Com.call(controller, WebView2Abi.ICoreWebView2Controller.PUT_IS_VISIBLE, Com.HR_INT, active ? 1 : 0);
            if (active) {
                applyBounds();
            }
        }
    }

    @Override
    public int[] takeFrame(MemorySegment target, int strideBytes, int width, int height) {
        FrameCapture current = capture;
        return current == null || destroyed ? null : current.take(target, strideBytes, width, height);
    }

    @Override
    public boolean forwardsKeys() {
        return false; // the web view is a child window of the toolkit's window and gets the keyboard itself
    }

    @Override
    public void key(boolean down, String key, int modifiers) {}

    @Override
    public void text(String text) {}

    @Override
    public void pointerMoved(int x, int y, int modifiers) {
        sendMouse(MOUSE_MOVE, keysOf(modifiers), 0, x, y);
    }

    @Override
    public void pointerButton(Button button, boolean down, int clicks, int x, int y, int modifiers) {
        if (down) {
            notifyPosition(); // the window may have been dragged since the last time: pop-ups must open where the pointer is
        }
        int base = switch (button) {
            case PRIMARY -> 513;   // WM_LBUTTONDOWN
            case SECONDARY -> 516; // WM_RBUTTONDOWN
            case MIDDLE -> 519;    // WM_MBUTTONDOWN
        };
        // down is base, up is base + 1, a second click comes as the "double click" message (base + 2) in place of the down
        int kind = down ? (clicks == 2 ? base + 2 : base) : base + 1;
        sendMouse(kind, keysOf(modifiers), 0, x, y);
    }

    @Override
    public void pointerExited() {
        sendMouse(MOUSE_LEAVE, 0, 0, 0, 0);
    }

    @Override
    public void wheel(int x, int y, double deltaX, double deltaY, int modifiers) {
        if (deltaY != 0) {
            sendMouse(MOUSE_WHEEL, keysOf(modifiers), (int) Math.round(deltaY * 120), x, y);
        }
        if (deltaX != 0) {
            sendMouse(MOUSE_HWHEEL, keysOf(modifiers), (int) Math.round(deltaX * 120), x, y);
        }
    }

    private static int keysOf(int modifiers) {
        return ((modifiers & BUTTON_PRIMARY) != 0 ? KEYS_LEFT : 0) | ((modifiers & BUTTON_SECONDARY) != 0 ? KEYS_RIGHT : 0)
                | ((modifiers & BUTTON_MIDDLE) != 0 ? KEYS_MIDDLE : 0) | ((modifiers & SHIFT) != 0 ? KEYS_SHIFT : 0)
                | ((modifiers & CTRL) != 0 ? KEYS_CONTROL : 0);
    }

    private void sendMouse(int kind, int virtualKeys, int data, int x, int y) {
        if (composition.equals(MemorySegment.NULL) || destroyed) {
            return; // a pointer event can arrive before the web view exists
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment point = arena.allocate(EmbeddedPoint.LAYOUT);
            point.set(JAVA_INT, 0, x);
            point.set(JAVA_INT, 4, y);
            int hr = Com.call(composition, WebView2Abi.ICoreWebView2CompositionController.SEND_MOUSE_INPUT, SEND_MOUSE_INPUT,
                    kind, virtualKeys, data, point);
            if (hr < 0) {
                LOG.log(System.Logger.Level.DEBUG, "SendMouseInput({0}) failed: {1}", kind, Com.hex(hr));
            }
        }
    }

    @Override
    public void focusChanged(boolean focused) {
        this.focused = focused;
        if (controller.equals(MemorySegment.NULL) || destroyed) {
            return;
        }
        if (focused) {
            Com.call(controller, WebView2Abi.ICoreWebView2Controller.MOVE_FOCUS, Com.HR_INT, MOVE_FOCUS_PROGRAMMATIC);
        } else if (EmbeddedWin32.isSameOrChild(hwnd, EmbeddedWin32.focus()) && !EmbeddedWin32.focus().equals(hwnd)) {
            EmbeddedWin32.setFocus(hwnd); // the toolkit's own control has the focus now: the keyboard goes back to its window
        }
    }

    // ---- events from the web view (UI thread, inside the event: decide and queue) ----

    private void onCursorChanged() {
        if (composition.equals(MemorySegment.NULL) || destroyed) {
            return;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment id = arena.allocate(JAVA_INT);
            if (Com.call(composition, WebView2Abi.ICoreWebView2CompositionController.GET_SYSTEM_CURSOR_ID, Com.HR_PTR, id) < 0) {
                return;
            }
            PointerCursor cursor = switch (id.get(JAVA_INT, 0)) { // the IDC_ cursors of Windows
                case 32513 -> PointerCursor.TEXT;
                case 32514 -> PointerCursor.WAIT;
                case 32515 -> PointerCursor.CROSSHAIR;
                case 32642 -> PointerCursor.RESIZE_NWSE;
                case 32643 -> PointerCursor.RESIZE_NESW;
                case 32644 -> PointerCursor.RESIZE_EW;
                case 32645 -> PointerCursor.RESIZE_NS;
                case 32646 -> PointerCursor.MOVE;
                case 32648 -> PointerCursor.NOT_ALLOWED;
                case 32649 -> PointerCursor.HAND;
                case 32650 -> PointerCursor.PROGRESS;
                case 32651 -> PointerCursor.HELP;
                default -> PointerCursor.DEFAULT; // including cursors the page made from an image
            };
            host.cursorChanged(cursor);
        }
    }

    /** Tab went past the last (first) element of the page: the toolkit moves the focus on. */
    private void onMoveFocusRequested(MemorySegment sender, MemorySegment args) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment reason = arena.allocate(JAVA_INT);
            if (Com.call(args, WebView2Abi.ICoreWebView2MoveFocusRequestedEventArgs.GET_REASON, Com.HR_PTR, reason) < 0) {
                return;
            }
            int value = reason.get(JAVA_INT, 0);
            if (value != MOVE_FOCUS_NEXT && value != MOVE_FOCUS_PREVIOUS) {
                return;
            }
            Com.call(args, WebView2Abi.ICoreWebView2MoveFocusRequestedEventArgs.PUT_HANDLED, Com.HR_INT, 1);
            host.runOnUiThread(() -> {
                if (!destroyed) {
                    host.focusLeaving(value == MOVE_FOCUS_NEXT);
                }
            });
        }
    }

    /** A key press in the page: the toolkit's shortcuts get to know about the ones that can be shortcuts. The page still gets it. */
    private void onAcceleratorKey(MemorySegment sender, MemorySegment args) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(JAVA_INT);
            if (Com.call(args, WebView2Abi.ICoreWebView2AcceleratorKeyPressedEventArgs.GET_KEY_EVENT_KIND, Com.HR_PTR, out) < 0) {
                return;
            }
            int kind = out.get(JAVA_INT, 0);
            if (kind != KEY_EVENT_KEY_DOWN && kind != KEY_EVENT_SYSTEM_KEY_DOWN) {
                return;
            }
            if (Com.call(args, WebView2Abi.ICoreWebView2AcceleratorKeyPressedEventArgs.GET_VIRTUAL_KEY, Com.HR_PTR, out) < 0) {
                return;
            }
            boolean ctrl = Win32.isKeyDown(WindowsKeys.VK_CONTROL), shift = Win32.isKeyDown(WindowsKeys.VK_SHIFT);
            boolean alt = Win32.isKeyDown(WindowsKeys.VK_MENU);
            boolean meta = Win32.isKeyDown(WindowsKeys.VK_LWIN) || Win32.isKeyDown(WindowsKeys.VK_RWIN);
            Shortcut shortcut = WindowsKeys.shortcutFor(out.get(JAVA_INT, 0), ctrl, shift, alt, meta);
            if (shortcut == null || !(ctrl || alt || meta || shortcut.key().matches("F\\d+"))) {
                return; // plain typing never leaves the page
            }
            int modifiers = (shift ? SHIFT : 0) | (ctrl ? CTRL : 0) | (alt ? ALT : 0) | (meta ? META : 0);
            String key = shortcut.key();
            host.runOnUiThread(() -> {
                if (!destroyed) {
                    host.shortcut(key, modifiers);
                }
            });
        }
    }

    private void onTopNavigationStarting(MemorySegment sender, MemorySegment args) {
        String uri = readUri(args, WebView2Abi.ICoreWebView2NavigationStartingEventArgs.GET_URI);
        pageEvents.navigationStarting(args, uri, allowNavigation(args, uri));
    }

    private void onFrameNavigationStarting(MemorySegment sender, MemorySegment args) {
        allowNavigation(args, readUri(args, WebView2Abi.ICoreWebView2NavigationStartingEventArgs.GET_URI));
    }

    private boolean allowNavigation(MemorySegment args, String uri) {
        if (guard.allowNavigation(uri)) {
            return true;
        }
        Com.call(args, WebView2Abi.ICoreWebView2NavigationStartingEventArgs.PUT_CANCEL, Com.HR_INT, 1);
        return false;
    }

    private void onNewWindowRequested(MemorySegment sender, MemorySegment args) {
        String uri = readUri(args, WebView2Abi.ICoreWebView2NewWindowRequestedEventArgs.GET_URI);
        if (!guard.allowNewWindow(uri)) {
            Com.call(args, WebView2Abi.ICoreWebView2NewWindowRequestedEventArgs.PUT_HANDLED, Com.HR_INT, 1);
        }
    }

    private void onPermissionRequested(MemorySegment sender, MemorySegment args) {
        String uri = readUri(args, WebView2Abi.ICoreWebView2PermissionRequestedEventArgs.GET_URI);
        int requested = permissionKindOf(args);
        if (requested == MULTIPLE_AUTOMATIC_DOWNLOADS && downloadEventAdded && events.judgesDownloads()) {
            answerPermission(args, PERMISSION_STATE_ALLOW);
            return;
        }
        Permission kind = requested == 1 ? Permission.MICROPHONE : requested == 2 ? Permission.CAMERA : null;
        if (guard.grants(uri, kind)) {
            answerPermission(args, PERMISSION_STATE_ALLOW);
        } else if (!guard.allowPermission(uri, kind)) {
            answerPermission(args, PERMISSION_STATE_DENY);
        }
    }

    private static void answerPermission(MemorySegment args, int state) {
        Com.call(args, WebView2Abi.ICoreWebView2PermissionRequestedEventArgs.PUT_STATE, Com.HR_INT, state);
        MemorySegment args3 = Com.queryInterface(args, WebView2Abi.ICoreWebView2PermissionRequestedEventArgs3.IID);
        if (!args3.equals(MemorySegment.NULL)) {
            try {
                Com.call(args3, WebView2Abi.ICoreWebView2PermissionRequestedEventArgs3.PUT_SAVES_IN_PROFILE, Com.HR_INT, 0);
            } finally {
                Com.release(args3);
            }
        }
    }

    private static int permissionKindOf(MemorySegment args) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(JAVA_INT);
            if (Com.call(args, WebView2Abi.ICoreWebView2PermissionRequestedEventArgs.GET_PERMISSION_KIND, Com.HR_PTR, out) < 0) {
                return 0;
            }
            return out.get(JAVA_INT, 0);
        }
    }

    private static String readUri(MemorySegment args, int getterSlot) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(ADDRESS);
            if (Com.call(args, getterSlot, Com.HR_PTR, out) < 0) {
                return null;
            }
            MemorySegment raw = Native.readPointer(out);
            String uri = Native.readWide(raw);
            Win32.coTaskMemFree(raw);
            return uri;
        }
    }

    private void onNavigationCompleted(MemorySegment sender, MemorySegment args) {
        pageGone = false;
        pageEvents.navigationCompleted(args);
    }

    private void onProcessFailed(MemorySegment sender, MemorySegment args) {
        WindowsPageEvents.AfterCrash after = pageEvents.processFailed(args);
        if (after == WindowsPageEvents.AfterCrash.NOTHING) {
            return;
        }
        pageGone = true;
        PageGoneException gone = new PageGoneException();
        for (CompletableFuture<?> future : new ArrayList<>(inflight)) {
            future.completeExceptionally(gone);
        }
        if (after == WindowsPageEvents.AfterCrash.RELOAD) {
            host.runOnUiThread(() -> {
                if (!destroyed) {
                    reloadNow();
                }
            });
        } else if (after == WindowsPageEvents.AfterCrash.WEB_VIEW_LOST) {
            EmbeddedEnvironment.lost(environment);
        }
    }

    private void onWebMessage(MemorySegment sender, MemorySegment args) {
        String source = readUri(args, WebView2Abi.ICoreWebView2WebMessageReceivedEventArgs.GET_SOURCE);
        if (!guard.allowMessageFrom(source)) {
            return;
        }
        String text;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(ADDRESS);
            if (Com.call(args, WebView2Abi.ICoreWebView2WebMessageReceivedEventArgs.TRY_GET_WEB_MESSAGE_AS_STRING, Com.HR_PTR, out) < 0) {
                return; // not a string message; the bridge only sends strings
            }
            MemorySegment raw = Native.readPointer(out);
            text = Native.readWide(raw);
            Win32.coTaskMemFree(raw);
        }
        if (io.github.b077as.jolt.internal.FrameProtocol.isFrameMessage(text)
                || io.github.b077as.jolt.internal.FileDropProtocol.isDropMessage(text)
                || io.github.b077as.jolt.internal.FileDragProtocol.isDragMessage(text)) {
            return; // title bar kit and file drag and drop are for windows; they never reach the application's listeners
        }
        if (PageRpc.isRpcMessage(text)) {
            PageRpc.deliver(this, text, source);
            return;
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

    // ---- context menu ----

    private void applyDefaultContextMenus() {
        boolean enabled = options.devTools() || contextMenuProvider != null;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(ADDRESS);
            Com.callChecked("get_Settings", webView, WebView2Abi.ICoreWebView2.GET_SETTINGS, Com.HR_PTR, out);
            MemorySegment settings = Native.readPointer(out);
            try {
                Com.call(settings, WebView2Abi.ICoreWebView2Settings.PUT_ARE_DEFAULT_CONTEXT_MENUS_ENABLED, Com.HR_INT, enabled ? 1 : 0);
            } finally {
                Com.release(settings);
            }
        }
    }

    private void hookContextMenu() {
        MemorySegment web11 = Com.queryInterface(webView, WebView2Abi.ICoreWebView2_11.IID);
        if (web11.equals(MemorySegment.NULL)) {
            LOG.log(System.Logger.Level.WARNING, "setContextMenu has no effect: the installed WebView2 runtime is too old for it");
            return;
        }
        try {
            ComHandler handler = ComHandler.ptrPtr(WebView2Abi.ICoreWebView2ContextMenuRequestedEventHandler.IID,
                    this::onContextMenuRequested, host::runOnUiThread);
            handlers.add(handler);
            try (Arena arena = Arena.ofConfined()) {
                Com.callChecked("add_ContextMenuRequested", web11, WebView2Abi.ICoreWebView2_11.ADD_CONTEXT_MENU_REQUESTED,
                        Com.HR_PTR_PTR, handler.object, arena.allocate(JAVA_LONG));
            }
            contextMenuHooked = true;
        } finally {
            Com.release(web11);
        }
    }

    private void onContextMenuRequested(MemorySegment sender, MemorySegment args) {
        ContextMenuProvider provider = contextMenuProvider;
        if (provider == null) {
            return; // the web view does what it would have done
        }
        int pointX = 0, pointY = 0;
        String page = "", link = "", source = "", selection = "";
        boolean editable = false, hasSelection = false;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment point = arena.allocate(8, 4);
            if (Com.call(args, WebView2Abi.ICoreWebView2ContextMenuRequestedEventArgs.GET_LOCATION, Com.HR_PTR, point) >= 0) {
                pointX = point.get(JAVA_INT, 0);
                pointY = point.get(JAVA_INT, 4);
            }
            MemorySegment out = arena.allocate(ADDRESS);
            if (Com.call(args, WebView2Abi.ICoreWebView2ContextMenuRequestedEventArgs.GET_CONTEXT_MENU_TARGET, Com.HR_PTR, out) >= 0) {
                MemorySegment target = Native.readPointer(out);
                try {
                    editable = targetFlag(target, WebView2Abi.ICoreWebView2ContextMenuTarget.GET_IS_EDITABLE);
                    page = targetText(target, WebView2Abi.ICoreWebView2ContextMenuTarget.GET_PAGE_URI);
                    if (targetFlag(target, WebView2Abi.ICoreWebView2ContextMenuTarget.GET_HAS_LINK_URI)) {
                        link = targetText(target, WebView2Abi.ICoreWebView2ContextMenuTarget.GET_LINK_URI);
                    }
                    if (targetFlag(target, WebView2Abi.ICoreWebView2ContextMenuTarget.GET_HAS_SOURCE_URI)) {
                        source = targetText(target, WebView2Abi.ICoreWebView2ContextMenuTarget.GET_SOURCE_URI);
                    }
                    hasSelection = targetFlag(target, WebView2Abi.ICoreWebView2ContextMenuTarget.GET_HAS_SELECTION);
                    if (hasSelection) {
                        selection = targetText(target, WebView2Abi.ICoreWebView2ContextMenuTarget.GET_SELECTION_TEXT);
                    }
                } finally {
                    Com.release(target);
                }
            }
        }
        // The point is relative to the web view's own corner, like the points of SendMouseInput; the info is in logical pixels
        int logicalX = (int) Math.round(pointX / scale), logicalY = (int) Math.round(pointY / scale);
        ContextMenuInfo info = new ContextMenuInfo(logicalX, logicalY, page, link, source, editable, hasSelection, selection);
        Com.call(args, WebView2Abi.ICoreWebView2ContextMenuRequestedEventArgs.PUT_HANDLED, Com.HR_INT, 1); // the web view shows nothing
        host.runOnUiThread(() -> {
            if (destroyed) {
                return;
            }
            Menu menu;
            try {
                menu = provider.menuFor(info);
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.ERROR, "the context menu provider failed", e);
                return;
            }
            if (menu != null && !menu.items().isEmpty()) {
                host.showMenu(menu, info.x(), info.y());
            }
        });
    }

    private static boolean targetFlag(MemorySegment target, int slot) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(JAVA_INT);
            return Com.call(target, slot, Com.HR_PTR, out) >= 0 && out.get(JAVA_INT, 0) != 0;
        }
    }

    private static String targetText(MemorySegment target, int slot) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(ADDRESS);
            if (Com.call(target, slot, Com.HR_PTR, out) < 0) {
                return "";
            }
            MemorySegment raw = Native.readPointer(out);
            if (raw.equals(MemorySegment.NULL)) {
                return "";
            }
            String text = Native.readWide(raw);
            Win32.coTaskMemFree(raw);
            return text;
        }
    }

    // ---- documents and resources (UI thread) ----

    private void serveAndNavigate(String html) {
        String path = "/doc/" + (++documentCounter) + ".html";
        served.clear();
        served.put(path, html.getBytes(StandardCharsets.UTF_8));
        htmlDocument = path;
        htmlAlias = null;
        servedPolicy = ChannelServers.policyFor(this, guard.policy().htmlContentSecurityPolicy());
        installResourceInterception();
        navigate(WebView2Abi.ICoreWebView2.NAVIGATE, VIRTUAL_ORIGIN + path);
    }

    private void installResourceInterception() {
        if (resourceInterceptionInstalled) {
            return;
        }
        try (Arena arena = Arena.ofConfined()) {
            Com.callChecked("AddWebResourceRequestedFilter", webView, WebView2Abi.ICoreWebView2.ADD_WEB_RESOURCE_REQUESTED_FILTER,
                    Com.HR_PTR_INT, Native.allocWide(arena, VIRTUAL_ORIGIN + "/*"), RESOURCE_CONTEXT_ALL);
        }
        addEvent(WebView2Abi.ICoreWebView2.ADD_WEB_RESOURCE_REQUESTED, WebView2Abi.ICoreWebView2WebResourceRequestedEventHandler.IID,
                this::onResourceRequested);
        resourceInterceptionInstalled = true;
    }

    private void onResourceRequested(MemorySegment sender, MemorySegment args) {
        ResourceRequests.Incoming request = ResourceRequests.read(args, resourceService != null ? resourceService.maxBody() : ResourceService.MAX_BODY);
        String uri = request == null ? null : request.uri();
        String path = uri == null || !uri.startsWith(VIRTUAL_ORIGIN) ? "" : virtualPath(uri);
        byte[] document = served.get(htmlAlias != null && htmlAlias.equals(path) ? htmlDocument : path);
        if (document != null) {
            Map<String, String> headers = new HashMap<>();
            headers.put("Content-Type", "text/html; charset=utf-8");
            headers.put("Cache-Control", "no-store");
            if (servedPolicy != null) {
                headers.put("Content-Security-Policy", servedPolicy);
            }
            ResourceRequests.respond(environment, args, 200, headers, document);
        } else if (resourceService != null && request != null && uri.startsWith(VIRTUAL_ORIGIN)) {
            serveResource(args, request);
        } else {
            ResourceRequests.respond(environment, args, 404, Map.of(), new byte[0]);
        }
    }

    private void serveResource(MemorySegment args, ResourceRequests.Incoming request) {
        ResourceService service = resourceService;
        int refused = request.body() == null ? 413 : service.admit(request.method(), request.headers(), VIRTUAL_ORIGIN);
        MemorySegment deferral = refused != 0 ? MemorySegment.NULL : ResourceRequests.deferral(args);
        if (refused != 0 || deferral.equals(MemorySegment.NULL)) {
            ResourceRequests.respond(environment, args, refused != 0 ? refused : 500, ResourceService.baseHeaders(), new byte[0]);
            return;
        }
        Com.addRef(args); // the event must outlive this callback
        boolean head = request.method().equals("HEAD");
        service.serveAsync(request.method(), request.uri(), request.headers(), request.body())
                .thenAccept(response -> host.runOnUiThread(() -> {
                    try {
                        if (!destroyed) {
                            ResourceRequests.respond(environment, args, response.status(), response.headers(),
                                    head ? new byte[0] : response.body());
                        }
                    } catch (RuntimeException e) {
                        LOG.log(System.Logger.Level.ERROR, "answering a resource request failed", e);
                    } finally {
                        if (destroyed) {
                            Com.release(deferral);
                        } else {
                            ResourceRequests.complete(deferral); // always, or the page waits for this request forever
                        }
                        Com.release(args);
                    }
                }));
    }

    private static String virtualPath(String uri) {
        String path = uri.substring(VIRTUAL_ORIGIN.length());
        int cut = -1;
        for (int i = 0; i < path.length(); i++) {
            if (path.charAt(i) == '?' || path.charAt(i) == '#') {
                cut = i;
                break;
            }
        }
        return cut < 0 ? path : path.substring(0, cut);
    }

    private void reloadNow() {
        if (htmlDocument != null) {
            String source = readUri(webView, WebView2Abi.ICoreWebView2.GET_SOURCE);
            if (source != null && source.startsWith(VIRTUAL_ORIGIN + "/")) {
                htmlAlias = virtualPath(source);
            }
        }
        onceScriptsSettled(() -> Com.callChecked("Reload", webView, WebView2Abi.ICoreWebView2.RELOAD, Com.HR_VOID));
    }

    private void navigate(int slot, String text) {
        onceScriptsSettled(() -> {
            try (Arena arena = Arena.ofConfined()) {
                Com.callChecked("navigate", webView, slot, Com.HR_PTR, Native.allocWide(arena, text));
            }
        });
    }

    private void onceScriptsSettled(Runnable load) {
        if (staleScripts == 0) {
            load.run();
        } else {
            heldLoads.add(load);
        }
    }

    private void staleScriptSettled() {
        if (--staleScripts > 0) {
            return;
        }
        List<Runnable> held = new ArrayList<>(heldLoads);
        heldLoads.clear();
        if (!destroyed) {
            held.forEach(Runnable::run);
        }
    }

    private void removeScript(String id) {
        if (destroyed) {
            return;
        }
        try (Arena arena = Arena.ofConfined()) {
            int hr = Com.call(webView, WebView2Abi.ICoreWebView2.REMOVE_SCRIPT_TO_EXECUTE_ON_DOCUMENT_CREATED, Com.HR_PTR, Native.allocWide(arena, id));
            if (hr < 0) {
                LOG.log(System.Logger.Level.ERROR, "RemoveScriptToExecuteOnDocumentCreated failed: " + Com.hex(hr));
            }
        }
    }

    private void addScriptOnDocumentCreated(String script, Runnable onRegistered) {
        addScriptOnDocumentCreated(script, id -> onRegistered.run());
    }

    private void addScriptOnDocumentCreated(String script, Consumer<String> onRegistered) {
        ComHandler[] handler = new ComHandler[1];
        handler[0] = ComHandler.hrPtr(WebView2Abi.ICoreWebView2AddScriptToExecuteOnDocumentCreatedCompletedHandler.IID, (hr, id) -> {
            try {
                if (hr < 0) {
                    LOG.log(System.Logger.Level.ERROR, "AddScriptToExecuteOnDocumentCreated failed: " + Com.hex(hr));
                }
                onRegistered.accept(hr < 0 ? null : Native.readWide(id));
            } finally {
                handler[0].release();
            }
        }, host::runOnUiThread);
        try (Arena arena = Arena.ofConfined()) {
            int hr = Com.call(webView, WebView2Abi.ICoreWebView2.ADD_SCRIPT_TO_EXECUTE_ON_DOCUMENT_CREATED, Com.HR_PTR_PTR,
                    Native.allocWide(arena, script), handler[0].object);
            if (hr < 0) {
                handler[0].release();
                throw new JoltException("AddScriptToExecuteOnDocumentCreated failed: " + Com.hex(hr));
            }
        }
    }

    /** Evaluates through the DevTools Protocol's {@code Runtime.evaluate}: {@code ExecuteScript} turns a failing script into a successful {@code null}. */
    private void executeScript(String script, CompletableFuture<String> result) {
        ComHandler[] handler = new ComHandler[1];
        handler[0] = ComHandler.hrPtr(WebView2Abi.ICoreWebView2CallDevToolsProtocolMethodCompletedHandler.IID, (hr, json) -> {
            try {
                if (hr < 0) {
                    result.completeExceptionally(new JoltException("Script execution failed: " + Com.hex(hr)));
                } else {
                    try {
                        result.complete(DevToolsResult.valueOrThrow(Native.readWide(json)));
                    } catch (JoltException e) {
                        result.completeExceptionally(e);
                    }
                }
            } finally {
                handler[0].release();
            }
        }, host::runOnUiThread);
        try (Arena arena = Arena.ofConfined()) {
            int hr = Com.call(webView, WebView2Abi.ICoreWebView2.CALL_DEV_TOOLS_PROTOCOL_METHOD, Com.HR_PTR_PTR_PTR,
                    Native.allocWide(arena, "Runtime.evaluate"), Native.allocWide(arena, DevToolsResult.evaluateParams(script)), handler[0].object);
            if (hr < 0) {
                handler[0].release();
                result.completeExceptionally(new JoltException("CallDevToolsProtocolMethod failed: " + Com.hex(hr)));
            }
        }
    }

    /** Calls a DevTools Protocol method; the future gets the raw JSON answer. UI thread, web view ready. Package-private for tests. */
    CompletableFuture<String> callDevTools(String method, String paramsJson) {
        CompletableFuture<String> result = new CompletableFuture<>();
        ComHandler[] handler = new ComHandler[1];
        handler[0] = ComHandler.hrPtr(WebView2Abi.ICoreWebView2CallDevToolsProtocolMethodCompletedHandler.IID, (hr, json) -> {
            try {
                if (hr < 0) {
                    result.completeExceptionally(new JoltException(method + " failed: " + Com.hex(hr)));
                } else {
                    result.complete(Native.readWide(json));
                }
            } finally {
                handler[0].release();
            }
        }, host::runOnUiThread);
        try (Arena arena = Arena.ofConfined()) {
            int hr = Com.call(webView, WebView2Abi.ICoreWebView2.CALL_DEV_TOOLS_PROTOCOL_METHOD, Com.HR_PTR_PTR_PTR,
                    Native.allocWide(arena, method), Native.allocWide(arena, paramsJson), handler[0].object);
            if (hr < 0) {
                handler[0].release();
                result.completeExceptionally(new JoltException("CallDevToolsProtocolMethod failed: " + Com.hex(hr)));
            }
        }
        return result;
    }

    private void applyBackground(int rgb) {
        MemorySegment controller2 = Com.queryInterface(controller, WebView2Abi.ICoreWebView2Controller2.IID);
        if (controller2.equals(MemorySegment.NULL)) {
            return;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment color = arena.allocate(Com.COLOR);
            color.set(java.lang.foreign.ValueLayout.JAVA_BYTE, 0, (byte) 0xFF);       // alpha: opaque
            color.set(java.lang.foreign.ValueLayout.JAVA_BYTE, 1, (byte) (rgb >> 16));
            color.set(java.lang.foreign.ValueLayout.JAVA_BYTE, 2, (byte) (rgb >> 8));
            color.set(java.lang.foreign.ValueLayout.JAVA_BYTE, 3, (byte) rgb);
            Com.call(controller2, WebView2Abi.ICoreWebView2Controller2.PUT_DEFAULT_BACKGROUND_COLOR, Com.HR_COLOR, color);
        } finally {
            Com.release(controller2);
        }
    }

    @Override
    public void makeBackgroundTransparent() {
        whenReady(this::makeTransparentNow);
    }

    private void makeTransparentNow() {
        MemorySegment controller2 = Com.queryInterface(controller, WebView2Abi.ICoreWebView2Controller2.IID);
        if (controller2.equals(MemorySegment.NULL)) {
            return;
        }
        try (Arena arena = Arena.ofConfined()) {
            Com.call(controller2, WebView2Abi.ICoreWebView2Controller2.PUT_DEFAULT_BACKGROUND_COLOR, Com.HR_COLOR, arena.allocate(Com.COLOR)); // all zero
        } finally {
            Com.release(controller2);
        }
    }

    // ---- queueing and ending ----

    private void whenReady(Runnable op) {
        host.runOnUiThread(() -> onceReady(op));
    }

    private void onceReady(Runnable op) {
        if (destroyed) {
            return;
        }
        if (webViewReady) {
            op.run();
        } else {
            pending.add(op);
        }
    }

    /** Ends the page's process the way a crash would. For tests. */
    void crashPageProcess() {
        whenReady(() -> callDevTools("Page.crash", "{}").exceptionally(t -> null));
    }

    private void destroyNow() {
        if (destroyed) {
            return;
        }
        destroyed = true;
        events.windowGone();
        WindowClosedException closed = new WindowClosedException();
        for (CompletableFuture<?> future : new ArrayList<>(inflight)) {
            future.completeExceptionally(closed);
        }
        inflight.clear();
        pending.clear();
        ready.completeExceptionally(closed); // no-op if already completed
        if (capture != null) {
            capture.close();
            capture = null;
        }
        if (!controller.equals(MemorySegment.NULL)) {
            pageEvents.windowClosing();
            Com.call(controller, WebView2Abi.ICoreWebView2Controller.CLOSE, Com.HR_VOID);
            Com.release(webView);
            Com.release(controller3);
            Com.release(controller);
            Com.release(composition);
            if (!visual.equals(MemorySegment.NULL)) {
                Com.release(visual);
            }
            webView = controller = controller3 = composition = visual = MemorySegment.NULL;
        }
        for (ComHandler handler : handlers) {
            handler.release();
        }
        handlers.clear();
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
        return WindowsTerminals.backend();
    }
}
