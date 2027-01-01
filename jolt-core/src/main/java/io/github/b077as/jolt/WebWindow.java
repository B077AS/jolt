package io.github.b077as.jolt;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A native window hosting a web view. All methods are safe to call from any thread; calls made before the web
 * view has finished initializing are queued and applied in order once {@link #ready()} completes.
 *
 * <p>Listeners and futures complete on the UI thread.
 */
public interface WebWindow {

    /** Completes when the underlying web view is initialized, or fails if the platform web view is unavailable. */
    CompletableFuture<Void> ready();

    /**
     * Navigates to {@code url}. With the default {@link SecurityPolicy} this only works for trusted origins; others are blocked
     * and reported to {@link #onBlocked}.
     */
    void loadUrl(String url);

    /**
     * Shows a web app made of several files. The page is served from {@code resources} and navigated to its {@code index.html},
     * so it can use relative links, {@code <link>}, ES modules and {@code fetch}, and the files stay separate. Browser storage
     * (localStorage, IndexedDB) lives under the page's origin and survives restarts.
     *
     * <p>The files are served inside the web view itself (WebView2 and WebKitGTK both let an application answer requests for an
     * address of its own), so nothing listens on the network. A platform or web view that cannot do that falls back to a server on
     * a loopback port, see {@link #loadResources(AppResources, int)}.
     */
    default void loadResources(AppResources resources) {
        loadResources(resources, (RequestHandler) null);
    }

    /**
     * Like {@link #loadResources(AppResources)}, and {@code handler} answers requests the page makes to its own app (htmx's
     * {@code hx-get} and {@code hx-post}, {@code fetch} calls to an API, plain forms) before the files do, so Java can return
     * HTML fragments or JSON. It works with any front end; htmx is not required.
     *
     * <p>With the in-process transport only this window's own web view can reach the handler, so there is no cross-site request
     * forgery to defend against; a request whose {@code Origin} is not the app's is still refused. Over the loopback fallback,
     * where any local program or web page could connect, requests are guarded instead: see
     * {@link #loadResources(AppResources, RequestHandler, int)}. {@code GET} requests must never change anything either way.
     * See {@link RequestHandler} for threading.
     */
    default void loadResources(AppResources resources, RequestHandler handler) {
        loadResources(resources, handler, ResourceOptions.defaults());
    }

    /**
     * Like {@link #loadResources(AppResources, RequestHandler)} with settings such as the largest request body, for uploads.
     */
    default void loadResources(AppResources resources, RequestHandler handler, ResourceOptions options) {
        io.github.b077as.jolt.internal.ResourceService service =
                new io.github.b077as.jolt.internal.ResourceService(resources, handler, options);
        service.contentSecurityPolicy(() -> io.github.b077as.jolt.internal.ChannelServers.policyFor(this, security().appContentSecurityPolicy()));
        if (this instanceof io.github.b077as.jolt.internal.NativeResourceHost host && host.loadResources(service)) {
            return;
        }
        loadResourcesOverLoopback(resources, handler, options, 0);
    }

    /**
     * Serves {@code resources} from a server on a loopback port instead of inside the web view, on a fixed {@code port} so the
     * origin, and the browser storage under it, stays the same between runs ({@code 0} picks a free one, and storage is then lost
     * on the next run). Use it when you want to open the same address in a normal browser to debug, or as a fallback.
     */
    default void loadResources(AppResources resources, int port) {
        loadResources(resources, null, port);
    }

    /**
     * Like {@link #loadResources(AppResources, int)} with a {@code handler}. Because any program on the machine, and any website
     * the user has open in a browser, can send requests to a loopback port, they are guarded: a {@code POST}, {@code PUT},
     * {@code PATCH} or {@code DELETE} is refused unless it carries this run's secret, which Jolt adds by itself to htmx requests
     * and to {@code fetch} calls from the app's page (and exposes as {@code window.joltCsrfToken} for anything else, such as
     * {@code XMLHttpRequest}). Plain HTML {@code <form method=post>} forms get it as a hidden field (urlencoded or
     * multipart; for {@code form.submit()}, use {@code requestSubmit()} or {@code hx-post}). Other websites and local programs
     * cannot learn the secret.
     */
    default void loadResources(AppResources resources, RequestHandler handler, int port) {
        loadResourcesOverLoopback(resources, handler, ResourceOptions.defaults(), port);
    }

    /** Like {@link #loadResources(AppResources, RequestHandler, int)} with {@link ResourceOptions}. */
    default void loadResourcesOverLoopback(AppResources resources, RequestHandler handler, ResourceOptions options, int port) {
        io.github.b077as.jolt.internal.AssetServer server;
        try {
            server = new io.github.b077as.jolt.internal.AssetServer(resources, handler, options, port);
        } catch (java.io.IOException e) {
            throw new JoltException("cannot serve the app's files on port " + port, e);
        }
        onClosed(server::close);
        server.contentSecurityPolicy(() -> io.github.b077as.jolt.internal.ChannelServers.policyFor(this, security().appContentSecurityPolicy()));
        if (handler != null) {
            addInitScript(server.initScript());
        }
        setSecurity(security().withTrustedOrigins(server.origin()));
        loadUrl(server.origin() + options.startPath());
    }

    /**
     * Navigates to a document built from {@code html}. The page gets the origin {@link SecurityPolicy#APP_ORIGIN}, which is
     * always trusted, and the {@link SecurityPolicy#htmlContentSecurityPolicy()}: by default inline scripts and styles run,
     * but nothing is loaded from other hosts.
     */
    void loadHtml(String html);

    /**
     * The operating system's file dialogs (open, save, choose a folder), owned by this window.
     *
     * @throws UnsupportedOperationException if this window's platform has none
     */
    default Dialogs dialogs() {
        if (this instanceof io.github.b077as.jolt.internal.NativeDialogHost host) {
            return host.dialogs();
        }
        throw new UnsupportedOperationException("this window cannot show native dialogs");
    }

    /**
     * Lets the pages of this window save files with {@code jolt.saveAs(data, options)}: the operating system's save dialog opens,
     * and the bytes the page hands over are written to the file the user chooses. Only pages whose origin the
     * {@link SecurityPolicy} trusts can use it, the user always picks the file, and the page learns only its name. Enable it before
     * the page loads.
     *
     * <pre>{@code
     * const saved = await jolt.saveAs(blobOrBytesOrText, { name: "report.pdf", title: "Export", filters: [{ name: "PDF", extensions: ["pdf"] }] });
     * if (saved) console.log(saved.name, saved.size); else console.log("cancelled");   // null when the user cancels
     * }</pre>
     */
    default void enableSaveAs() {
        enableSaveAs(null);
    }

    /** Like {@link #enableSaveAs()}, with the folder the save dialog starts in ({@code null}: where the system last had the user). */
    default void enableSaveAs(java.nio.file.Path initialDirectory) {
        io.github.b077as.jolt.internal.PageSaveAs.enable(this, initialDirectory);
    }

    /**
     * Lets the pages of this window show system notifications with {@code jolt.notify(title, body)}, sent through
     * {@code app} (see {@link Application#notify}). Only pages whose origin the {@link SecurityPolicy} trusts can use it,
     * and a window is limited to 5 notifications per 10 seconds. Enable it before the page loads.
     *
     * <pre>{@code
     * const shown = await jolt.notify("Export finished", "report.pdf is ready", {   // resolves false if the system did not show it
     *   onclick: () => console.log("opened"),
     *   buttons: [{ label: "Open", onclick: () => open() }, { label: "Later", onclick: () => {} }],   // up to 5
     *   reply: { label: "Send", placeholder: "Reply", onreply: (text) => send(text) },               // Windows only
     * });
     * }</pre>
     * The callbacks stay in the page and run when the user uses the notification, for as long as the page and the application
     * are alive; the page remembers the last 32 notifications.
     */
    default void enableNotifications(Application app) {
        io.github.b077as.jolt.internal.PageNotify.enable(this, app);
    }

    /**
     * Lets the pages of this window open other windows with {@code jolt.openWindow(path, options)} and talk to the pages of the
     * app's other windows with {@code jolt.broadcast(text)}. The page never opens anything by itself: {@code opener} is asked
     * for every request and creates the window, or refuses (see {@link WindowOpener}). Only pages whose origin the
     * {@link SecurityPolicy} trusts can use it, and a window is limited to 10 requests per 10 seconds. Enable it before the
     * page loads.
     *
     * <pre>{@code
     * const opened = await jolt.openWindow("/message/42", { key: "message-42", title: "Re: lunch", width: 900, height: 700 });
     * // true: a window opened, or the one with that key was brought to the front; false: the app refused
     *
     * jolt.broadcast("message-42:read");                        // goes to every other window that has enabled this
     * const stop = jolt.onBroadcast((text) => refreshList(text)); // call stop() to unsubscribe
     * }</pre>
     * {@code path} is an address inside the app (it must start with one {@code /}); anything else is rejected. Pass {@code null}
     * as {@code opener} to give a window {@code broadcast} only. Windows created by the opener get the same abilities.
     */
    default void enableOpenWindow(Application app, WindowOpener opener) {
        io.github.b077as.jolt.internal.PageWindows.enable(this, app, opener);
    }

    /**
     * Calls {@code listener} when the user drops files or folders from the file manager onto this window, with their paths. A web
     * page is never told where its files live, so this is the way to get them: the page marks drop areas with
     * {@code data-jolt-drop="name"} and the listener learns which one the files landed on ({@link FileDrop#zone()}).
     *
     * <pre>{@code
     * window.onFileDrop(drop -> {
     *     if ("avatar".equals(drop.zone())) setAvatar(drop.files().get(0));
     *     else addAttachments(drop.files());
     * });
     * }</pre>
     * <pre>{@code
     * <div data-jolt-drop="avatar">Drop a picture here</div>
     * <style>
     *   [data-jolt-drop-over] { outline: 2px dashed dodgerblue; }
     *   html[data-jolt-drop-active] body { cursor: copy; }
     * </style>
     * }</pre>
     * {@code data-jolt-drop-over} is set on the area under the pointer while files are dragged over it, and
     * {@code data-jolt-drop-active} on {@code <html>} while they are over the window at all. Once this is called the web view never navigates to a dropped file, wherever it lands. Register the first listener before the
     * page loads. Only pages whose origin the {@link SecurityPolicy} trusts take part, and every path is checked: it must be
     * absolute and local (no {@code \\server\share}), and the files must be the ones the platform reported, not ones the page
     * named. The listener runs on the UI thread; several listeners may be registered.
     *
     * <p>The page's own {@code dragover}/{@code drop} handlers still run, so a page can show a preview with {@code FileReader}
     * as well. Dragging files <em>out</em> of the window is {@link #setFileDragSource}.
     */
    default void onFileDrop(Consumer<FileDrop> listener) {
        io.github.b077as.jolt.internal.PageFileDrop.enable(this, listener);
    }

    /**
     * Lets the user drag files out of this window's page into the file manager, the desktop or another application. The page marks
     * what can be dragged with {@code data-jolt-drag-file="token"} on a {@code draggable} element; when the user starts dragging it,
     * {@code source} is asked which files that token stands for. The page never names a file or learns a path.
     *
     * <pre>{@code
     * window.setFileDragSource(token -> token.startsWith("attachment:")
     *         ? List.of(store.fileOf(token.substring("attachment:".length())))
     *         : null);                                     // null or empty: no drag
     * }</pre>
     * <pre>{@code
     * <li draggable="true" data-jolt-drag-file="attachment:42">report.pdf</li>
     * }</pre>
     * The target can only copy the files, never move them. Only pages whose origin the {@link SecurityPolicy} trusts can start a
     * drag, and only while the user is dragging. Call it before the page loads; calling it again replaces the source. The web view's
     * own drag of that element is cancelled, so the element's {@code dragstart} handlers still run but nothing from the page ends
     * up on the system's drag.
     */
    default void setFileDragSource(FileDragSource source) {
        io.github.b077as.jolt.internal.PageFileDrag.enable(this, source);
    }

    /**
     * Puts buttons in the strip under this window's preview when the pointer rests on its taskbar icon, for the actions a user
     * wants without bringing the window up (mute, pause, next, leave a call). <b>Windows only</b>; elsewhere this does nothing and
     * {@link #supportsTaskbarButtons()} is {@code false}.
     *
     * <pre>{@code
     * window.setTaskbarButtons(List.of(
     *         TaskbarButton.of("Mute", muteIcon, () -> toggleMute()),
     *         TaskbarButton.of("Leave call", hangupIcon, () -> leave()).withEnabled(inCall)));
     * }</pre>
     * At most {@link TaskbarButton#MAX_BUTTONS}. Windows only lets a program add the buttons once, so the <em>number</em> of buttons
     * is fixed by the first call that has any: later calls can change icons, tooltips and which are enabled, and may give fewer
     * (the rest are hidden), but not more. The buttons appear once the window has been shown; an empty list hides them all.
     * Callbacks run on the UI thread.
     *
     * @throws IllegalArgumentException if there are more buttons than allowed, or than the first call had
     */
    default void setTaskbarButtons(java.util.List<TaskbarButton> buttons) {}

    /** Whether {@link #setTaskbarButtons} does anything on this window's platform. */
    default boolean supportsTaskbarButtons() {
        return false;
    }

    /**
     * Shows progress on this window's taskbar icon: a bar along the icon (green, red or yellow) or a marquee for work of unknown
     * length. On <b>Windows</b> it is the taskbar icon's progress; on <b>Linux</b> it is best effort: the Unity launcher API
     * ({@code com.canonical.Unity.LauncherEntry}) drawn by KDE Plasma, Ubuntu's dock and Dash to Dock, and ignored by other desktops,
     * and the application needs an installed {@code <appId>.desktop} file for the desktop to match it (Linux has only a bar: an error or
     * paused state looks like a normal one, and it is one bar for the application). Where it does nothing
     * {@link #supportsTaskbarProgress()} is {@code false}. Call it again
     * with each step, and with {@link TaskbarProgress#none()} when the work is over. It is kept and shown as soon as the window has a
     * taskbar button, and again if Explorer restarts. Any thread.
     *
     * <pre>{@code
     * window.setTaskbarProgress(TaskbarProgress.normal(done / (double) total));
     * }</pre>
     */
    default void setTaskbarProgress(TaskbarProgress progress) {}

    /** Whether {@link #setTaskbarProgress} can do anything here: always on Windows, on Linux when there is a session bus (not proof the desktop draws it). */
    default boolean supportsTaskbarProgress() {
        return false;
    }

    /**
     * Gives this window a menu bar under its title bar: {@code File  Edit  View ...} with the usual drop-down menus and keyboard
     * accelerators (see {@link Menu}). {@code null} or an empty menu removes it. It replaces the previous bar, so to change a checkbox
     * or enable an entry, build the menu again and set it again. The page area keeps its size: a window that is not maximized or full
     * screen grows by the height of the bar.
     *
     * <p>A <b>frameless</b> window has no place for a native bar: {@link #supportsMenuBar()} is {@code false} for it and the call is
     * ignored (draw the menu in the page, or use {@link #setContextMenu}). While the web view has the keyboard focus, an accelerator
     * of the bar is handled before the page sees the key press. Callbacks run on the UI thread.
     */
    default void setMenuBar(Menu menu) {}

    /** Whether {@link #setMenuBar} does anything for this window: false on a platform that has no native menu bar and for a frameless window. */
    default boolean supportsMenuBar() {
        return false;
    }

    /**
     * Shows a menu of your own when the user right-clicks in the page, instead of the web view's. {@code provider} is asked for every
     * right click (and for the menu key) and is told what is under the pointer; the menu it returns pops up at that place as a native
     * menu. {@code null} gives the old behaviour back: no menu, or the web view's own one in a window created with
     * {@link WindowOptions#devTools()}. Pages cannot influence what the menu offers.
     *
     * <p>The commands of a text field's menu are {@link #edit(EditCommand)}. A page that draws its own context menu in the DOM still
     * works: only a window with a provider uses the native one.
     */
    default void setContextMenu(ContextMenuProvider provider) {}

    /** Whether {@link #setContextMenu} does anything for this window. */
    default boolean supportsContextMenu() {
        return false;
    }

    /**
     * Runs an editing command on the page's focused element or selection, as a text field's context menu would: cut, copy, paste, undo, redo or
     * select all. They act on what the user is looking at; {@link EditCommand#PASTE} pastes the system clipboard's text.
     *
     * @throws UnsupportedOperationException if this window cannot do it
     */
    default void edit(EditCommand command) {
        throw new UnsupportedOperationException("this window cannot run editing commands");
    }

    /** {@link #printToPdf(PrintOptions)} with {@link PrintOptions#defaults()}. */
    default CompletableFuture<byte[]> printToPdf() {
        return printToPdf(PrintOptions.defaults());
    }

    /**
     * Renders the page currently shown as a PDF document and returns its bytes, without any dialog; save them with
     * {@link Dialogs} or hand them to something else. The page is laid out for the paper like a print, so a style sheet can adapt it with
     * {@code @media print} and {@code @page}. Only the document in the window is printed; it must have finished loading. Fails with
     * {@link UnsupportedOperationException} if this window cannot, and with {@link JoltException} if the web view reports an error.
     * Safe from any thread.
     *
     * <pre>{@code
     * window.printToPdf(PrintOptions.defaults().withLandscape(true))
     *       .thenAccept(pdf -> Files.write(Path.of("report.pdf"), pdf));
     * }</pre>
     */
    default CompletableFuture<byte[]> printToPdf(PrintOptions options) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("this window cannot print to PDF"));
    }

    /**
     * Opens the web view's print dialog for the page, where the user picks a printer, pages and copies (and "Save as PDF"). It is what
     * {@code window.print()} does in the page, so a page can call that itself. The dialog belongs to the web view: this does not tell
     * you what the user chose.
     */
    default void print() {
        eval("window.print()").exceptionally(t -> null);
    }

    /** {@link #enableTerminals(TerminalOptions)} with {@link TerminalOptions#defaults()}. */
    default Terminals enableTerminals() {
        return enableTerminals(TerminalOptions.defaults());
    }

    /**
     * Lets the pages of this window run terminals: the system's shells, or any console program, in a pseudo-terminal, with
     * {@code jolt.terminal}. Draw them with <a href="https://xtermjs.org">xterm.js</a>. Enable it before the page loads; a second
     * call returns the same {@link Terminals} and keeps the first options.
     *
     * <pre>{@code
     * const term = new Terminal();                        // xterm.js
     * term.open(element);
     * const session = await jolt.terminal.open();         // or open('cmd'), see jolt.terminal.shells()
     * session.attach(term);
     * session.onExit((code) => console.log(code));
     * }</pre>
     *
     * <p><strong>A script in such a page can run anything the user can.</strong> Only pages whose origin the
     * {@link SecurityPolicy} trusts reach a terminal, and they choose a shell by id, never a command; but once a terminal is open
     * any script in the page can type into it. Enable this only for windows that never run content you did not write.
     *
     * @throws UnsupportedOperationException if this window's platform has no terminals
     */
    default Terminals enableTerminals(TerminalOptions options) {
        return io.github.b077as.jolt.internal.PageTerminals.enable(this, options);
    }

    /** Opens a {@link BinaryChannel} with the default {@link ChannelOptions}. */
    default BinaryChannel openChannel(String name) {
        return openChannel(name, ChannelOptions.defaults());
    }

    /**
     * Opens a {@link BinaryChannel}: a named pipe for large or binary data between Java and the page, which reaches it as
     * {@code jolt.channel(name)}. Open it before the page loads. Each window has its own channels.
     *
     * @throws IllegalStateException if a channel of that name is already open on this window
     */
    default BinaryChannel openChannel(String name, ChannelOptions options) {
        if (name != null && name.startsWith("jolt.")) {
            throw new IllegalArgumentException("channel names starting with \"jolt.\" are reserved: " + name);
        }
        return io.github.b077as.jolt.internal.ChannelServers.of(this).open(name, options);
    }

    /**
     * Evaluates {@code script} in the page. The future completes with the JSON encoding of the script's
     * completion value (for example {@code "42"}, {@code "\"text\""}, or {@code "null"}).
     * Fails with {@link WindowClosedException} if the window is closed before the result arrives.
     */
    CompletableFuture<String> eval(String script);

    /** Registers a script that runs in every document before the page's own scripts. */
    void addInitScript(String script);

    /**
     * Like {@link #addInitScript}, for a script that changes: the one set here under {@code name} before is replaced, and
     * {@code null} or a blank script removes it. Typical for settings a page reads before its first paint, so that a
     * reloaded page starts from the current ones:
     *
     * <pre>{@code
     * window.setInitScript("settings", "window.settings = " + json + ";");   // again after every change
     * }</pre>
     *
     * <p>It applies to documents loaded afterwards; the one showing is not touched. The script runs after those registered
     * before it was last set, so do not rely on its place among other init scripts.
     *
     * @param name any text of your choosing; the names are this window's own
     * @throws UnsupportedOperationException if this window cannot replace scripts (both of Jolt's backends can; on Linux
     *                                       with WebKitGTK 2.32 or newer)
     */
    default void setInitScript(String name, String script) {
        throw new UnsupportedOperationException("this window cannot replace init scripts");
    }

    /**
     * Registers a listener for strings the page sends with {@code window.jolt.postMessage(text)}.
     * Runs on the UI thread.
     */
    void onMessage(Consumer<String> listener);

    /** Delivers {@code message} to listeners registered with {@code window.jolt.onMessage(cb)}. */
    void postMessage(String message);

    void setTitle(String title);

    /**
     * Sets the window icon. {@code png} is PNG data (a square image of at least 256x256 pixels with a transparent
     * background) or the bytes of a Windows {@code .ico} file with several sizes, which looks best on Windows because no
     * image has to be scaled. Bad data is logged and ignored.
     *
     * <p>On Wayland, applications cannot set their own window icon: the compositor takes it from the application's
     * desktop entry, so this has no visible effect there. On X11 and Windows it does.
     */
    void setIcon(byte[] png);

    /**
     * Makes the operating system draw this window's title bar light or dark. The page cannot do this itself, but it can
     * ask Java to (see the guide: register a handler that calls this when the page's theme changes).
     *
     * <p>Windows 10 (2004 and later) and 11 honour it. On Linux it sets GTK's dark-theme preference for the whole
     * application, which a desktop title bar follows when the window manager draws it; some desktops ignore it.
     */
    void setTitleBarScheme(ColorScheme scheme);

    /**
     * Gives the title bar an exact background and text colour ({@code 0xRRGGBB}), so it can match the page. Needs
     * <b>Windows 11</b>; ignored on Windows 10 and on Linux, where the desktop owns the title bar.
     */
    void setTitleBarColors(int backgroundRgb, int textRgb);

    /**
     * Sets the colour ({@code 0xRRGGBB}) the web view shows before and behind the page. Use your page's background colour so
     * a dark page does not flash white while it loads.
     */
    void setBackgroundColor(int rgb);

    /** Sets the client-area size in logical (DPI-independent) pixels. */
    void setSize(int width, int height);

    /**
     * Shows the window and starts the web view painting. Works the same for a window created hidden
     * ({@link WindowOptions#visible()} {@code false}): the page then renders as soon as the window appears. A window that
     * was asked to start maximized is maximized now.
     *
     * <p>A window that is {@linkplain #isShowingPlaceholder() showing its placeholder} is already on screen: this replaces the
     * placeholder with the page (and shows the window again if it was hidden meanwhile).
     */
    void show();

    /**
     * Whether the window is on screen showing its {@link Placeholder} instead of the page: from its creation until
     * {@link #show()}, the page's {@code jolt.ready()} or the placeholder's reveal timeout. Meanwhile {@link #isVisible()}
     * answers {@code false}. Can be called from any thread.
     */
    default boolean isShowingPlaceholder() {
        return false;
    }

    void hide();

    /**
     * Minimizes the window to the taskbar (or dock); {@link #focus()} or {@link #restore()} brings it back. A window that is
     * hidden, such as one created with {@code withVisible(false)}, appears there minimized without taking the focus; one that
     * was to be maximized still is when restored. Needs a window manager on X11, and Wayland compositors may ignore it.
     */
    void minimize();

    /** Whether the window is minimized. Can be called from any thread. */
    boolean isMinimized();

    /**
     * Whether this window is the one the user is typing into: shown, not minimized, and the active window of the system. It is
     * {@code false} while another application (or another window of this one, such as a file dialog) is in front. Use it to decide,
     * for example, whether a new message needs a notification or can just appear in the list. A snapshot that can change at any
     * moment; can be called from any thread.
     */
    boolean isFocused();

    /**
     * Whether the window is shown (not hidden with {@link #hide()}, by {@link CloseBehavior#HIDE} or before {@link #show()}).
     * {@code false} while the window {@linkplain #isShowingPlaceholder() shows its placeholder}: the page is not on screen yet.
     * Can be called from any thread.
     */
    boolean isVisible();

    /**
     * Chooses what the close button does: {@link CloseBehavior#CLOSE} (the default) destroys the window, {@link CloseBehavior#HIDE}
     * only hides it so the application keeps running, for example in the tray. It can be changed at any time and applies to the
     * next click. A window that is hidden this way comes back with {@link #focus()} or {@link #show()}. Closing from code
     * ({@link #close()}, {@link Application#quit()}) always closes.
     */
    void setCloseBehavior(CloseBehavior behavior);

    /** The current setting, see {@link #setCloseBehavior}. */
    CloseBehavior closeBehavior();

    /**
     * Brings the window to the front and gives it the keyboard focus; a minimized window is restored and a hidden one is shown.
     * The system may refuse to take focus away from another application (Windows and Wayland compositors both can); the
     * window is then raised or flashes in the taskbar instead. Does nothing once the window is closed.
     */
    void focus();

    /**
     * Maximizes the window. On a window that is still hidden it is remembered and takes effect when the window is first
     * shown. On Linux it needs a window manager or compositor that honours the request (a bare X server does not).
     */
    void maximize();

    /**
     * Undoes {@link #maximize()}: the window goes back to its normal size and position. A minimized window comes back as it was
     * before, maximized or not.
     */
    void restore();

    /**
     * Whether the window is maximized, or will be when it is first shown. Can be called from any thread. A request to
     * maximize is carried out on the UI thread, so right after {@link #maximize()} this may still say {@code false}.
     */
    boolean isMaximized();

    /**
     * Puts the window into, or takes it out of, full-screen mode: it covers the whole screen it is on, without title bar, border or
     * taskbar. Leaving full screen returns the window to the size, position and maximized state it had before. On a window that is
     * still hidden it is remembered and takes effect when the window is first shown. On Linux it needs a window manager or
     * compositor that honours the request. The browser's own F11 stays disabled; this is the way to do it.
     *
     * <p>A frameless window can do the same from its page with {@code jolt.frame.setFullscreen(true)} or
     * {@code jolt.frame.toggleFullscreen()}; the page sees it as {@code data-jolt-fullscreen} on {@code <html>}.
     */
    void setFullscreen(boolean fullscreen);

    /**
     * Whether the window is full screen, or will be when it is first shown. Can be called from any thread. A request is carried out
     * on the UI thread, so right after {@link #setFullscreen} this may still say the old value.
     */
    boolean isFullscreen();

    /** Opens the browser developer tools, if enabled in {@link WindowOptions}. */
    void openDevTools();

    /** The security policy currently in force. */
    SecurityPolicy security();

    /**
     * Replaces the security policy. Takes effect for everything that happens from now on (navigations, messages,
     * permission requests); a page that is already showing is not reloaded. Only {@link SecurityPolicy#bridgeInSubframes()}
     * is fixed when the window is created.
     */
    void setSecurity(SecurityPolicy policy);

    /**
     * Registers a listener called when the policy stops something, for example to open a blocked link in the user's
     * browser. Runs on the UI thread.
     */
    void onBlocked(Consumer<BlockedEvent> listener);

    /** Registers a callback that runs once after the window has been destroyed. */
    void onClosed(Runnable listener);

    /**
     * Decides what happens when the user tries to close the window (the close button, Alt+F4, the window menu, a frameless
     * title bar's close button), or the page calls {@code window.close()}, or the application calls {@link #requestClose}.
     * The handler runs on the UI thread and answers with a {@link CloseDecision}, now or later:
     *
     * <pre>{@code
     * window.onCloseRequest(() -> document.isSaved() ? CloseDecision.allow() : CloseDecision.cancel());
     * }</pre>
     *
     * <p>It is only asked when the window would actually be destroyed: with {@link CloseBehavior#HIDE} the window is simply
     * hidden. {@link #close()} and {@link Application#quit()} are the application's own decision and do not ask, so an
     * application with a "Quit" command checks for unsaved work there itself. A handler that throws, returns {@code null}
     * or whose decision fails keeps the window open. There is one handler per window; {@code null} removes it.
     */
    void onCloseRequest(Supplier<CloseDecision> handler);

    /**
     * Asks the page whether the window may close. Only the page may know what would be lost, so it decides with a handler:
     *
     * <pre>{@code
     * // page
     * jolt.onCloseRequest(async (request) => {
     *   if (!editor.isDirty()) return true;
     *   request.bringToFront();                       // the window may be hidden or behind others
     *   return await askTheUser('Discard changes?');  // true closes; anything else, or an error, keeps it open
     * });
     *
     * // Java: for the close button ...
     * window.onCloseRequest(() -> CloseDecision.when(window.askPageToClose()));
     * // ... and for the application's own quit command, which no close request announces
     * window.askPageToClose().thenAccept(close -> { if (close) app.quit(); });
     * }</pre>
     *
     * <p>The result is {@code true} when the handler returns {@code true}, and also when there is nobody to ask: the page
     * registered no handler, is not trusted, is gone, or did not respond within five seconds (a page that hangs cannot keep
     * the window open). Once the handler has the question it may take as long as the user needs. The result is
     * {@code false} when the handler says no, or when the page is replaced or crashes while deciding. While a question is
     * waiting, asking again gives the same answer. The result completes on the UI thread. One handler per page: registering
     * another replaces it, and the function {@code onCloseRequest} returns removes it.
     */
    default CompletableFuture<Boolean> askPageToClose() {
        return CompletableFuture.completedFuture(true);
    }

    /**
     * Asks the window to close as if the user had clicked its close button: it is hidden with {@link CloseBehavior#HIDE},
     * and otherwise the {@link #onCloseRequest} handler decides.
     */
    void requestClose();

    /**
     * Registers a listener called when the top-level page has finished loading. Frames inside it and moves within a
     * document ({@code #anchors}, {@code history.pushState}) are not reported. Register it before loading. Runs on the UI
     * thread.
     */
    void onLoad(Consumer<PageLoad> listener);

    /**
     * Registers a listener called when the top-level page could not be loaded, including answers with an HTTP status of 400
     * or more. Register it before loading. Runs on the UI thread.
     */
    void onLoadFailed(Consumer<LoadFailure> listener);

    /** Loads the current page again. */
    void reload();

    /**
     * Registers a listener called when the process running the page crashes or stops responding; see {@link CrashEvent}.
     * Pending {@link #eval} results fail when it ends. Runs on the UI thread.
     */
    void onCrash(Consumer<CrashEvent> listener);

    /**
     * Whether the page is loaded again by itself after its process ends. Off by default. A page that keeps crashing is
     * reloaded at most three times a minute. Only the document is loaded again: whatever the page held in memory is gone.
     */
    void setReloadOnCrash(boolean reload);

    /**
     * Decides about files the page wants to download (a link with {@code download}, a {@code blob:} the page made, an
     * answer sent as an attachment). The handler runs on the UI thread and returns a {@link DownloadDecision}. Without a
     * handler downloads are refused and reported to {@link #onBlocked}, unless
     * {@link SecurityPolicy#blockDownloads()} is off. With a handler, the handler alone decides, for every page. There is
     * one handler per window; {@code null} removes it.
     */
    void onDownload(Function<DownloadRequest, DownloadDecision> handler);

    /** Closes the window, without asking the {@link #onCloseRequest} handler. */
    void close();
}
