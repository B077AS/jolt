---
title: API at a glance
group: Reference
position: 440
description: A quick lookup of the main Jolt types and calls for Java and for the page, with links to the page that explains each.
updated: 2026-12-08
---

A quick lookup of the main types and calls, with a link to the page that explains each. Everything here is in the package `io.github.b077as.jolt`
unless noted.

<a id="app"></a>

## Application and options

| Call | What it does |
|---|---|
| `Application.create(AppOptions)` | Builds the app on the matching backend. |
| `AppOptions.of(id)` | App id, data folder. `withDataDirectory`, `withQuitWhenLastWindowClosed`, `withQuietNativeLogs`, `withRefuseInjectedCode` (0.5.2, [slow start-up](troubleshooting.md#injected)). |
| `app.run(onStart)` / `app.quit()` | Run the event loop (blocks) / stop it. |
| `app.createWindow(WindowOptions)` / `app.windows()` | Open a window / list open windows. |
| `app.dispatch`, `app.submit`, `app.isUiThread` | Run on the UI thread; check the thread. |
| `app.onSessionEnd(listener)` | Since 0.5.1. Sign-out, shutdown or termination: save now. [Closing and crashes](../desktop/lifecycle.md#session-end) |
| `app.openExternal(URI)` | Open an http, https or mailto address in the user's program. |
| `app.notify(Notification)` | System notification. [Notifications](../desktop/notifications.md) |
| `app.isTraySupported()`, `app.createTray(icon, tooltip)`, `app.autostart()` | [Tray and autostart](../desktop/tray.md) |
| `SingleInstance.acquire(...)` | Allow one copy per user. [Tray](../desktop/tray.md) |
| `app.clipboard()` | Read and write text, HTML, images and files. [Clipboard](../desktop/clipboard.md) |
| `app.urlSchemes()`, `UrlSchemes.findUrl(args, scheme)` | Open the app for `myapp://` links. [Custom links](../desktop/url-schemes.md) |
| `app.setJumpList(JumpList)`, `app.supportsJumpList()` | Tasks and categories on the taskbar or launcher icon menu. [Taskbar](../desktop/taskbar.md) |
| `app.registerHotkey(Shortcut, Runnable)`, `app.supportsGlobalHotkeys()` | A key combination that works while another program has the focus (Windows only). [Menus and hotkeys](../desktop/menus.md#hotkey) |

<a id="rpc"></a>

## Rpc: the page calls Java

Since 0.4.2, with streaming, interceptors and TypeScript in 0.5.0. Explained on [Calling Java from the page](../start/rpc.md).

| Java | Page | Notes |
|---|---|---|
| `Rpc.create([RpcOptions])`, `rpc.attach(window)` / `detach` |  | Attach before the page loads. One `Rpc` can serve several windows. |
| `rpc.on(name, handler)`, `on(name, Type.class, handler)` | `await jolt.call(name, params, { signal, timeout, onProgress })` | Handlers run on virtual threads. A `JoltRpcError` has `code`, `message` and `data`. |
| `call.progress(data)`, `call.checkCancelled()`, `call.window()` | `onProgress`, an `AbortSignal` | `RpcCall`, the second handler parameter. |
| `rpc.emit(name, data)` | `jolt.onEvent(name, cb)` | Java to page. Returns a function that unsubscribes. |
| Return a `Flow.Publisher`, or `call.stream()` for an `RpcStream` (`send`, `complete`, `fail`) | `for await (const x of jolt.stream(name, params, { signal }))` | Since 0.5.0. The page sets the pace, `RpcOptions.streamWindow` items at most. |
| `rpc.onException(Type.class, (call, e) -> new RpcException(...))`, `rpc.onError(listener)` |  | What the page is told for an exception. `RpcException.exposing(e)` while developing. |
| `rpc.before(...)`, `rpc.around((call, next) -> ...)` |  | Since 0.5.0. `RpcInterceptor`. |
| `rpc.typeScript()`, `rpc.writeTypeScript(path)` | typed `window.jolt` | Since 0.5.0. |
| `rpc.register(controller)`, `@JoltRpc`, `@JoltRpcExceptionHandler` |  | Since 0.5.0. Annotated classes instead of `on`, by reflection. |
| `rpc.onPageReplaced(window -> ...)` |  | Since 0.5.2. Drop what you held for an earlier page. [RPC](../start/rpc.md#replaced) |
| `RpcOptions`, `JsonCodec` |  | `withCodec`, `withMaxConcurrentCalls` (64), `withMaxMessageChars` (8 million), `withStreamWindow` (64), `withExecutor`. `JsonCodec.basic()` or `JsonCodec.of(...)`. |

<a id="window"></a>

## WebWindow: showing a page

| Call | What it does |
|---|---|
| `loadHtml(html)` | Show an HTML string. |
| `loadResources(AppResources, [handler], [ResourceOptions])` | Show a multi-file page; optional Java request handler. [Serving files](../serving/router.md) |
| `AppResources.classpath(base)` / `directory(path)` | Files from the jar / from a folder. |
| `loadUrl(url)` | Show an address (trusted origins only). |
| `ready()` | Future that completes when the web view has started. |
| `reload()` | Since 0.5.1. Load the current page again. |
| `onLoad`, `onLoadFailed` | Since 0.5.1. Whether the page arrived. [Loading](../desktop/lifecycle.md#load) |
| `onCrash`, `setReloadOnCrash` | Since 0.5.1. The page's process died or hangs. [Crashes](../desktop/lifecycle.md#crash) |

<a id="talking"></a>

## WebWindow: talking to the page

| Java | Page | Notes |
|---|---|---|
| `window.onMessage(Consumer<String>)` | `jolt.postMessage(text)` | Page to Java. [Messaging](../start/messaging.md) |
| `window.postMessage(text)` | `jolt.onMessage(cb)` | Java to page. |
| `window.eval(script)` |  | Run a script; JSON result as a future. |
| `window.addInitScript(script)` |  | Runs before the page's scripts. |
| `window.setInitScript(name, script)` |  | Since 0.5.2. A named one you can replace or remove. [Start-up scripts](../desktop/lifecycle.md#init-scripts) |
| `window.askPageToClose()` | `jolt.onCloseRequest(handler)` | Since 0.5.2. The page decides whether to close. [Closing](../desktop/lifecycle.md#ask-page) |
| `window.show()` | `jolt.ready()` | Since 0.5.3, the page can reveal itself: replaces the window's placeholder. [Placeholder](../desktop/window-options.md#placeholder) |
| `window.openChannel(name, [ChannelOptions])` | `jolt.channel(name)` | Binary pipe. [Channels](../serving/channels.md) |
| `window.enableTerminals([TerminalOptions])` | `jolt.terminal.open()` | Shells in the window. [Terminals](../desktop/terminal.md) |
| `window.dialogs()`, `enableSaveAs()` | `jolt.saveAs(...)` | [Dialogs](../desktop/dialogs.md) |
| `window.enableNotifications(app)` | `jolt.notify(...)` | [Notifications](../desktop/notifications.md) |
| `window.enableOpenWindow(app, opener)` | `jolt.openWindow`, `jolt.broadcast`, `jolt.onBroadcast` | [Pop-out windows](../desktop/popout-windows.md) |
| (frameless windows) | `jolt.frame.minimize/toggleMaximize/close/menu` | [Window look](../desktop/window-options.md) |
|  | `jolt.frame.isMaximized/isFocused/isFullscreen`, `onChange(cb)`, `setFullscreen`, `toggleFullscreen` | Window state and full screen. [Window state](../desktop/window-options.md#state) |
| `window.onFileDrop(Consumer<FileDrop>)` | `data-jolt-drop="zone"` | Files dropped onto the window, as paths. [Dragging files](../desktop/file-drag-drop.md) |
| `window.setFileDragSource(FileDragSource)` | `data-jolt-drag-file="token"` | Drag files out of the window. [Dragging files](../desktop/file-drag-drop.md#out) |

<a id="control"></a>

## WebWindow: controlling the window

| Call | What it does |
|---|---|
| `setTitle`, `setSize`, `setIcon` | Title, size, icon. |
| `setTitleBarScheme`, `setTitleBarColors`, `setBackgroundColor` | Colours. |
| `show`, `hide`, `focus`, `minimize`, `maximize`, `restore`, `close` | State changes. |
| `setFullscreen(boolean)`, `isFullscreen()` | Cover the whole screen. [Full screen](../desktop/window-options.md#fullscreen) |
| `setTaskbarProgress(TaskbarProgress)` | Progress bar on the taskbar icon. [Taskbar](../desktop/taskbar.md#progress) |
| `setTaskbarButtons(List<TaskbarButton>)` | Up to 7 buttons in the Windows taskbar preview. [Taskbar](../desktop/taskbar.md#buttons) |
| `isVisible`, `isFocused`, `isMinimized`, `isMaximized` | State queries. |
| `isShowingPlaceholder()` | Since 0.5.3. On screen with its placeholder, page not shown yet (`isVisible` is `false` meanwhile). [Placeholder](../desktop/window-options.md#placeholder) |
| `setMenuBar(Menu)`, `supportsMenuBar()` | A native menu bar with shortcuts. [Menus](../desktop/menus.md#menubar) |
| `setContextMenu(ContextMenuProvider)`, `edit(EditCommand)` | Your own right-click menu; cut, copy, paste and more. [Menus](../desktop/menus.md#context) |
| `printToPdf(PrintOptions)`, `print()` | The page as PDF bytes; the print dialog. [Print and PDF](../desktop/menus.md#print) |
| `setCloseBehavior(CloseBehavior)` | `CLOSE` (default) or `HIDE`. |
| `onCloseRequest(handler)`, `requestClose()` | Since 0.5.1. Keep the window open or decide later; ask it to close as the user would. [Closing](../desktop/lifecycle.md#close) |
| `onDownload(handler)` | Since 0.5.1. Refuse or save a download. [Downloads](../desktop/downloads.md) |
| `onClosed(Runnable)` | Called when the window has closed. |
| `openDevTools()` | Developer tools (create with `withDevTools(true)`). |
| `security()`, `setSecurity(...)`, `onBlocked(...)` | [Security](security.md) |

<a id="options"></a>

## WindowOptions

Immutable; start from `WindowOptions.defaults()`. Methods: `withTitle`, `withSize`, `withMinSize`, `withIcon`, `withTitleBarScheme`,
`withBackgroundColor`, `withMaximized`, `withCentered`, `withVisible`, `withFrameless`, `withResizable` (0.4.2), `withPlaceholder` (0.5.3),
`withOwner`, `withDevTools`, `withSecurity`. See [Window look and placement](../desktop/window-options.md).

<a id="requests"></a>

## Handling page requests

| Type | Main members |
|---|---|
| `RequestHandler` | `AppResponse handle(AppRequest)`; return `null` to let files answer. |
| `Router` | `get/post/put/patch/delete(pattern, route)`, `group`, `before`, `onException(Type.class, (request, error) -> response)`, `onError((request, error) -> ...)` as a listener (changed in 0.5.0). |
| `AppRequest` | `method`, `path`, `param`, `queryParams`, `form`, `formValue`, `bodyText`, `header`, `isHtmx`, `parts`, `part`. |
| `AppResponse` | `html`, `text`, `status`, `redirect`, `withStatus`, `withHeader`. |
| `ResourceOptions` | `withMaxRequestBytes` (default 8 MB, max 1 GB), `withStartPath`. |

<a id="more"></a>

## Other types

| Type | Used for |
|---|---|
| `SecurityPolicy`, `BlockedEvent` | What pages are trusted. [Security](security.md) |
| `withCspSource`, `withoutCspSource`, `withContentSecurityPolicy` | On `SecurityPolicy`: what your pages may load. [Content-Security-Policy](security.md#csp) |
| `PageLoad`, `LoadFailure`, `CrashEvent`, `CloseDecision`, `SessionEndReason` | [Loading, closing and crashes](../desktop/lifecycle.md) |
| `DownloadRequest`, `DownloadDecision` | [Downloads](../desktop/downloads.md) |
| `Permission` | `MICROPHONE` and `CAMERA`, granted with `SecurityPolicy.withGrantedPermissions`. [Security](security.md#permissions) |
| `Clipboard`, `ClipboardContent` | Formats, reads, writes, `secret(...)` and `onChange`. [Clipboard](../desktop/clipboard.md) |
| `FileDrop`, `FileDragSource` | Dropped files with zone and position; the token-to-files callback for drags out. [Dragging files](../desktop/file-drag-drop.md) |
| `UrlSchemes` | `register`, `unregister`, `isRegistered`, `findUrl`. [Custom links](../desktop/url-schemes.md) |
| `TaskbarProgress`, `TaskbarButton`, `JumpList`, `JumpItem` | [Taskbar](../desktop/taskbar.md) |
| `Dialogs`, `FileDialogOptions`, `FileFilter` | Native file dialogs. [Dialogs](../desktop/dialogs.md) |
| `Notification` | Toasts with click, buttons and reply. |
| `Tray`, `TrayMenu`, `Autostart`, `CloseBehavior` | [Tray](../desktop/tray.md) |
| `Menu`, `Shortcut`, `Hotkey`, `ContextMenuInfo`, `EditCommand` | Menu bar, context menu and global hotkeys. [Menus, hotkeys and PDF](../desktop/menus.md) |
| `PrintOptions`, `Paper` | Options for `printToPdf`. [Print and PDF](../desktop/menus.md#print) |
| `io.github.b077as.jolt.spring.JoltSpringApplication` | Run a Spring Boot 4 application in a window (module `jolt-spring-boot-starter`). [Spring Boot](../serving/spring-boot.md) |
| `BinaryChannel`, `ChannelOptions` | [Channels](../serving/channels.md) |
| `OpenWindowRequest`, `WindowOpener` | [Pop-out windows](../desktop/popout-windows.md) |
| `Placeholder`, `Placeholder.Block`, `Placeholder.ImageFit` | Since 0.5.3. What a hidden window shows while its web view starts. [Placeholder](../desktop/window-options.md#placeholder) |
| `io.github.b077as.jolt.credentials.CredentialStore` | OS keystore. [Saving passwords](credentials.md) |
| `io.github.b077as.jolt.javafx.JoltView`, `JoltFx` | Since 0.5.3. A web page as a JavaFX node (module `jolt-javafx`); `view.page()` is a `WebWindow`. [JavaFX](javafx.md) |
