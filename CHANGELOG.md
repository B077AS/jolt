# Changelog

All published versions of Jolt, newest first. Every module (`jolt-core`, `jolt-win32`, `jolt-linux`, `jolt-credentials`, `jolt-javafx`, `jolt-spring-boot-starter`, `jolt-mcp`) is
released with the same version number. Jolt is early software (version 0.x): APIs can still change between versions, and
this file says when they do.

The latest version is the one on [Maven Central](https://central.sonatype.com/artifact/io.github.b077as/jolt-core).

## 0.6.2 - 2027-01-01

### Added
- **Terminals inside your window.** `WebWindow.enableTerminals()` lets the page run the system's shells in a real pseudo-terminal
  (`jolt.terminal.open()`, then `session.attach(term)` with [xterm.js](https://xtermjs.org)): PowerShell, Command Prompt, Git Bash and WSL on
  Windows, the user's shell, bash, zsh and fish on Linux. Java can start programs in a terminal too, for a Run button. Built on ConPTY and
  Linux pseudo-terminals through FFM, with no new dependency. Off until enabled; the page picks a shell by id and never sends a command line.
  Closing the terminal, the window or reloading the page ends the shell and what it started, and a page that cannot keep up makes the
  program wait. A terminal can start in a folder of its own (`terminals.open(shell, folder)`, and from the page once
  `withDirectoriesFromPage()` allows it), a running session can move to another xterm.js view (`session.detach()`), Java hears of every
  terminal with `onOpen`, and the TypeScript declarations include `jolt.terminal`. They work in a `JoltView` too.

### Fixed
- **Linux: `minimize()` on a hidden window.** On Wayland the window appeared and took the focus instead of being minimized. On X11 it was
  minimized but `isMinimized()` said `false`.
- **Linux: `restore()` on a minimized window** did nothing; it now brings the window back, as on Windows.
- **`jolt-mcp`: a number too large for the argument's type**, such as `1e400`, reached the tool as `0`. It is now refused, and so is `null`
  inside a map.
- **`jolt-mcp`: a `BigDecimal` argument** was rounded to a `double` on the way. It now arrives with every digit that was sent.
- **`jolt-mcp`: a request with the wrong shape** (such as `arguments` that is a list) was answered with the exception's text, naming Java
  classes. It now gets a plain error. A `McpToolException` without a message no longer turns into a protocol error.

### Security
- **A page with a channel could connect to every local port.** The default Content-Security-Policy allows `ws://127.0.0.1:*`, because a
  window's channel port is not known beforehand, so a page could also open WebSockets to other programs on this computer (on Linux, plain HTTP
  too). Documents served to a window that has a channel (terminals, pop-outs, `jolt.saveAs` and `jolt.notify` use one) now allow that
  channel's port only. A document loaded before the window's first channel keeps the wider source, so enable what you use before loading the
  page. If your page connects to another local server of yours, name it: `withCspSource("connect-src", "ws://127.0.0.1:8080")`.

### Not yet verified
- Terminals on Windows before 11, with PowerShell 7 or a real WSL distribution, on musl, and with IME input.

## 0.6.1 - 2026-12-31

### Added
- **`jolt-mcp`: an agent no longer has to open your app to list its tools.** While it listens, `McpEndpoint` leaves a description of itself next
  to the socket (`<socket>.mcp`). With `"protocol": "mcp"` in jpack's bridge settings (jpack 0.2.1), the bridge answers an agent from it while the
  app is closed and starts the app for a tool call only. Declare your tools before you start listening.

## 0.6.0 - 2026-12-31

### Added
- **`jolt-mcp`: let AI agents use your app** through the Model Context Protocol, on the official MCP Java SDK. `McpEndpoint` declares tools whose
  arguments are records (`@Describe`, `@Nullable`/`Optional`), checks what an agent sends, runs each call on a virtual thread with a timeout and
  cancellation, sends only `McpToolException` messages back, and serves the running app over a Unix domain socket that `McpBridge` (or jpack's
  bridge mode) connects an agent to. Off until switched on; reports who is connected and what was called.

### Fixed
- **`WebWindow.minimize()` on a window that was never shown** now puts it on the taskbar minimized without taking the focus. On Windows it came
  back un-maximized when restored; on Linux it stayed invisible.
- **`jolt-credentials` on Linux without libsecret** threw `ExceptionInInitializerError` (and `NoClassDefFoundError` on later tries) from
  `CredentialStore.open` instead of `CredentialStoreUnavailableException`, so an application could not fall back.

## 0.5.3 - 2026-12-08

### Added
- **`jolt-javafx`: a web page as a JavaFX node.** `JoltView` is a `Region`; `view.page()` is a `WebWindow`, so `loadResources` with a `Router`,
  `loadHtml`, `eval`, messages, `Rpc`, the `SecurityPolicy`, downloads, load and crash events, `setContextMenu` and `edit` work on it as they do
  on a window. The browser draws off-screen and JavaFX shows its pixels like an image, so JavaFX menus, modals, tooltips and animations
  can sit over the page, which a web view in a window of its own cannot allow; the page can also be clipped, faded, rotated or made
  transparent (`makeBackgroundTransparent`). Pointer, wheel, keyboard and focus go to the page; the page's cursor is the view's cursor; a
  context menu provider's `Menu` is shown as a JavaFX `ContextMenu`. `JoltFx.configure(AppOptions)` sets the data directory.
  - **Windows** (Windows 10 1903 or later): WebView2 in visual hosting mode, captured with Windows.Graphics.Capture and copied, changed
    rectangle by rectangle, into a JavaFX `PixelBuffer`. The web view is a child of the stage's window, so it gets the keyboard (and input
    methods) from the system; Tab leaves the page into the JavaFX controls and shortcut keys reach the scene. The browser's own
    drop-down lists, tooltips and context menus appear in the right place, also after the window moves. Tested on Windows 11: pixels
    equal the browser's at 100%, 125% and 150% scaling, 145 frames a second reach JavaFX at 1920x1009, and the delay from a change in the
    page to it being on screen is about the same as in a window of its own once JavaFX renders at the screen's rate
    (`-Djavafx.animation.pulse`).
  - **Linux**: WebKitGTK in a `GtkOffscreenWindow` on JavaFX's own GTK thread; the pointer and keys are handed over as GDK events,
    drop-down lists become JavaFX menus, the cursor and tooltips come from a small script in the page. Tested on Linux in Docker (X11,
    software rendering).
  - Tested (`JoltViewTest`, 14 tests in a real window on both systems, with made-up JavaFX events so that the pointer is never moved):
    pixels, JavaFX nodes drawn over the page (checked in a scene snapshot, which a native window could not appear in), clip and opacity,
    clicks and cursors, a text selection dragged out of the view and back (the page is not told the pointer left while a button is held), resizing, a context menu provider, `Rpc` with a `Router` over the app's own origin, the security policy,
    transparency, a hidden view that keeps its last pixels, disposing, and typed text on Linux.
- **The platform SPI** (`io.github.b077as.jolt.spi`) has `Platform.supportsEmbedding`, `createEmbeddedView` and `findNativeWindow`, with
  `EmbeddedView` (what a backend gives a toolkit: layout, frames, input) and `EmbeddingHost` (what the toolkit gives the backend).
- **A placeholder while the web view starts** (`WindowOptions.withPlaceholder(Placeholder)`). A window created hidden appears at once
  and shows a skeleton drawn by the operating system: a background colour, blocks placed against the window's edges like absolutely
  positioned CSS boxes (so they fit any window size, with rounded corners if wanted), an optional PNG picture (centred, contained,
  covering or stretched) and a gentle pulse, with the "starting" pointer over it. The page loads behind it as if it were shown (timers
  and animation frames at full speed) and takes its place at the first of `show()`, the page's new `jolt.ready()` or a reveal timeout
  (10 s by default). Meanwhile `isVisible()` is `false` and the new `WebWindow.isShowingPlaceholder()` is `true`, so code that shows a
  hidden window once its page is ready keeps working unchanged; `show()` does not pull the window to the front a second time. A
  frameless window can be dragged by its placeholder. Windows keeps the web view just outside the client area and paints with GDI;
  Linux lays a Cairo drawing area over the web view in a `GtkOverlay`. Measured on Windows 11: the first pixels of a test page come
  0.35 s after the program starts instead of 1.5 s; QueryExe's window 1.3 s instead of 4.2 s. Tested by `PlaceholdersTest` (22),
  seven contract tests in a real window, and pixel checks of what each backend draws (`WindowsPlaceholderTest`, `LinuxPlaceholderTest`).

### Fixed
- **Frameless windows on KDE Plasma under Wayland** had a title bar and border from KWin: GTK only tells the compositor that a
  window draws its own decorations when GTK draws a title bar itself. Jolt now says so for frameless windows on Wayland. Checked
  with screenshots on Plasma 6.7 (Wayland and X11); GNOME, which never adds server-side decorations, is not affected.
- **`jolt-javafx` on Linux: a transparent page showed the GTK theme's window colour** instead of what is behind the view (the
  off-screen window painted its theme background under the web view; with a dark theme the page sat on dark grey).

### Tested on Linux since
On a real desktop (Kali, KDE Plasma 6.7, GTK 3.24.52, WebKitGTK 2.52.6, one 1920x1080 monitor at 100%), under Wayland and X11: the whole
`jolt-linux` suite (219 tests, including the seven placeholder contract tests), and `jolt-javafx` (20 tests; JavaFX runs on XWayland).
The placeholder was also checked by screenshots on both: blocks, rounded corners, the pulse animating, frameless, and the page in
its place after `show()`.

### Not yet verified
- The placeholder on Windows 10, and how the reveal looks to the eye (checked by sampling screen pixels every 20 ms on Windows: no
  white or dark frame in between, but a single frame could slip through); on Linux the busy cursor and dragging a frameless window
  by its placeholder were not tried.
- `jolt-javafx` on Linux with several monitors or fractional scaling, and whether WebKitGTK renders on the GPU there; on Windows 10;
  with a screen reader (the page is not visible to one on Windows). `JoltViewTest.aSelectionDragThatLeavesTheViewAndComesBack...`
  failed once in about ten runs on the Linux desktop (not reproduced; possibly the real pointer resting over the test window).
- Not supported yet: dragging files into or out of the page, input methods for Asian languages on Linux, Tab leaving the page on Linux.

### Changed
- `WindowOptions` has a new record component, `placeholder`. The constructor without it is kept.
- `WebView2Abi` was generated again with the visual-hosting interfaces added (`ICoreWebView2CompositionController`, `Environment3`,
  `Controller3` and the handlers); the interfaces that were there before are unchanged.

## 0.5.2 - 2026-12-01

### Added
- **Refusing injected code (Windows):** `AppOptions.withRefuseInjectedCode(true)` keeps DLLs that other programs inject (audio
  effects, lighting control, overlays) out of the Java process and out of WebView2's network service, which then runs in its
  sandbox. WebView2's browser process cannot be restricted by an application. Off by default, because it also stops tools that
  work by hooking into applications (some accessibility and input tools) from loading into the Java process. On one PC with
  such a DLL installed, the first window took 53 ms to create instead of 840 ms and an empty page was on screen after 1.6 s
  instead of 3.2 s; a PC without injected code should not expect that gain. Tested on Windows 11: `InjectedCodeTest`.
- **Asking the page before closing:** `WebWindow.askPageToClose()` and the page's `jolt.onCloseRequest(handler)`. Use it for
  the close button (`CloseDecision.when(window.askPageToClose())`) and for an application's own quit command. Only an answer of
  `true` closes; a page with no handler, no page, or one that does not respond within five seconds does not keep the window open;
  a page replaced or crashed while deciding does. `request.bringToFront()` shows the window before the user is asked. Tested:
  `WindowEventsTest` and three contract tests in a real web view.
- **`WebWindow.setInitScript(name, script)`:** an init script that can be replaced and removed, for settings a page reads before
  its first paint. On Linux it needs WebKitGTK 2.32 or newer. Tested in a real web view, including two changes in a row.
- **`Rpc.onPageReplaced`:** called when a window shows a new document (reload, reloaded crash, navigation), before any of its
  calls is handled, so an application can drop what it held for the earlier page. Tested: `RpcTest` and a contract test.
- **`SecurityPolicy.withCspSource` / `withoutCspSource`:** change one directive of the Content-Security-Policy instead of
  editing the default text. Tested: `CspTest`.
- **Spring Boot:** `jolt.window.recover-from-crashes` (on by default).

### Changed
- **Spring Boot: a page whose process crashes is now loaded again, and a lost web view ends the application** instead of leaving
  a blank window. `jolt.window.recover-from-crashes=false` restores the earlier behaviour.
- A warning is logged when a channel is opened (`openChannel`, pop-out windows, `jolt.saveAs`, `jolt.notify`) under a
  Content-Security-Policy that refuses it. The documentation of the default policy now names all of these as users of its
  `ws://127.0.0.1:*` source; before, it named only channels and `jolt.saveAs`, and removing the source broke pop-out windows
  without a word from Java.
- TypeScript declarations follow a type-use `@Nullable` inside a type (`List<@Nullable String>`), and on what a `@JoltRpc` method
  returns or takes.

### Fixed
- **Spring Boot: the context is closed when Windows signs out or shuts down.** Until now the process ended without destroying
  the beans.
- **Spring Boot: a first page that cannot be loaded is reported in the window.** An HTTP error answer is left as the server
  wrote it.
- A crashed page no longer logs a "postMessage failed" warning for every message that was on its way.

## 0.5.1 - 2026-11-28

### Added
- **TypeScript declarations: null-marking.** A record component can now be required without an annotation on every one: mark the record,
  a class around it, its package or its module `@NullMarked` (JSpecify), and only the `@Nullable` components stay `name?: T | null`.
  `@NullUnmarked` cancels it (the closest marker wins). Annotations are still matched by simple name, so there is no new dependency,
  and a type-use `@Nullable` / `@NonNull` (JSpecify's) is read too. Lombok's `@NonNull` has no effect (it is not kept at run
  time). Tested: `NullMarkedTypeScriptTest` (4).
- **Load events:** `WebWindow.onLoad` (`PageLoad`) and `onLoadFailed` (`LoadFailure`: HTTP status 400 or more, host not found,
  connection, timeout, certificate, other), and `WebWindow.reload()`.
- **Web process crashes:** `onCrash` (`CrashEvent`) and `setReloadOnCrash` (at most three reloads a minute). Pending `eval`
  results fail when the page's process ends.
- **Close requests:** `onCloseRequest` returns a `CloseDecision` (allow, cancel, or a future) when the user, a frameless title
  bar or `window.close()` asks to close the window; `requestClose()` does the same from Java. `close()` and `quit()` do not ask.
- **Session end:** `Application.onSessionEnd` for a Windows sign-out or shutdown, and for termination signals.
- **Downloads:** `onDownload` returns a `DownloadDecision` (deny, save to a path, or a path chosen later). Suggested file names
  are made safe. New: `BlockedEvent.Kind.DOWNLOAD`, `SecurityPolicy.withBlockDownloads`.
- **Content-Security-Policy** on your own content: `SecurityPolicy.DEFAULT_APP_CSP` for `loadResources` (both transports) and
  `DEFAULT_HTML_CSP` for `loadHtml`; `withContentSecurityPolicy`, `withAppContentSecurityPolicy`,
  `withHtmlContentSecurityPolicy`. A request handler's own header wins. On Linux the source that lets binary channels connect
  (`ws://127.0.0.1:*`) also lets a page send HTTP requests to 127.0.0.1.

### Changed
- **Breaking: pages served with `loadResources` can no longer use inline scripts, `onclick="..."` attributes or `eval`**, and
  neither `loadResources` nor `loadHtml` content can load anything from other hosts, unless the policy is changed.
- **Breaking: downloads are refused** unless the window has an `onDownload` handler or `blockDownloads` is off. Before, the web
  view handled them by itself.
- **Breaking:** `SecurityPolicy` has three more record components and lost its six-argument constructor. `WebWindow` and
  `Application` have new methods an implementation of your own must provide.
- The page's `window.close()` now behaves like the close button: with `CloseBehavior.HIDE` it hides the window.
- **No autofill suggestions on Windows.** The web view no longer offers saved addresses, emails or card data in form fields and no longer
  offers to save passwords (WebView2 `IsGeneralAutofillEnabled` and `IsPasswordAutosaveEnabled` are off). WebKitGTK has no such feature,
  so Linux is unchanged. Runtimes older than the setting keep their default. Not covered by a test (the suggestion pop-up is a separate OS
  window); only that every window still opens and renders.

### Fixed
- **Windows: the window opens in front.** If you clicked into another application while an app was starting, Windows refused to
  give the new window the foreground, so it opened behind everything and only its taskbar button flashed. The window now forces itself to
  the front when it first appears (and on `focus()`).
- `jolt.frame.close()` and the ready-made title bar's close button destroyed a window set to `CloseBehavior.HIDE` instead of
  hiding it.
- **Linux: the app's own files can be downloaded** with the default in-app transport. WebKitGTK cannot download from the
  `jolt://app` scheme (an attachment, a file it cannot show and `<a download>` did nothing), so Jolt saves these itself,
  through `onDownload` like any other download. As with every answer of that transport, the file is held in memory. For
  `<a download>` the request handler receives a plain `GET`.
  Not covered: a frame inside the page that navigates to an attachment; a link inside a frame is, but gets the name from
  the answer or the address, not from `download`.

## 0.5.0 - 2026-11-20

### Added
- **RPC: server streaming.** A handler returns a `Flow.Publisher` or calls `call.stream()` for an `RpcStream` (`send` / `complete` /
  `fail`), and the page reads it with `jolt.stream(method, params, { signal })`, an async iterator (`for await`, `break` stops the
  producer in Java). The page asks for more items as it consumes them (new `more` message), so at most `RpcOptions.streamWindow`
  (default 64) are on their way: `send` waits, a `Publisher` is asked for no more, and a page cannot grant more than the window. A
  stream counts as a running call until it ends, ends with an error after the items already sent if the handler throws (exception
  handlers apply), and is cancelled by the page (a `break`, an abort, a reload) like any call. A handler may return its
  `RpcStream` to let another thread finish it. A plain value for `jolt.stream` is a stream of one; a streaming method called with
  `jolt.call` is answered with the new code `stream_required`. Wire: `"st":true` on the call, `more`, `item`, `end`. Tested:
  `RpcStreamTest` (13) and the contract test `rpcStreamsReachThePageAsAsyncIterators...` (real web view: 200 items through a
  window of 8, early stop, error, abort).
- **RPC: interceptors.** `rpc.before(call -> ...)` and `rpc.around((call, next) -> ...)` (`RpcInterceptor`) run around every call to a
  method that exists, in registration order, first outermost. They see the value of a `CompletionStage`, not the stage; what they
  throw goes through the exception handlers. Tested: `RpcInterceptorTest` (7).
- **RPC: TypeScript declarations.** `rpc.typeScript()` / `rpc.writeTypeScript(path)` write an interface per record, a type per enum
  and a typed `window.jolt` (`call`, `stream`) from the declared types of `register`ed methods (a `CompletionStage` is unwrapped,
  a `Publisher<T>` / `RpcStream<T>` result is a stream); `rpc.on(name, paramsType, resultType, handler)` tells the generator about a
  lambda. Shapes follow `JsonCodec.basic()`; nullable record components are `name?: T | null` unless primitive or `@NonNull`.
  Checked with the real TypeScript compiler (strict) by `RpcTypeScriptTest` when `JOLT_TSC` points at `tsc`.
- **Spring starter:** `RpcInterceptor` beans (ordered), `RpcExceptionHandler<E>` beans (the exception type comes from the declared
  generic), `jolt.rpc.stream-window`, and `jolt.rpc.typescript=<file>` to write the declarations at startup. `@JoltRpc` methods are
  registered with their types, so they appear typed in the generated file.
- `RpcOptions.streamWindow`, `RpcStream`, `RpcCall.stream()`, `RpcException.STREAM_REQUIRED`, `Rpc.around/before/typeScript/writeTypeScript`.
- **RPC: `Rpc.register(Object controller)`, with `@JoltRpc` and `@JoltRpcExceptionHandler` in core.** Registers the annotated
  methods of an object (a class-level `@JoltRpc("notes")` is the prefix; superclasses are scanned; an annotated override is
  registered once) and the exception handlers. Documented as the alternative to `rpc.on(...)`, not the preferred way: it is
  reflection, so mistakes show up when `register` is called instead of at compile time, native images and `jlink`-trimmed module
  sets need configuration, and names are strings. For apps with very many methods. A name that already has a handler, a
  controller without annotated methods, a static method, a `jolt.` name or a method of the wrong shape is an
  `IllegalStateException`, and nothing of the controller is registered. Tested: `RpcRegisterTest` (6).
- The binding logic (which argument gets the parameters, the `RpcCall`, the window) and the shape checks moved to
  `internal/RpcControllers`, used by both `Rpc.register` and the Spring starter, so they behave alike.
- **RPC: `Rpc.onException(Class<E>, RpcExceptionHandler<E>)`.** Chooses what the page is told when a handler throws something that
  is not an `RpcException`, per exception type. Until now the page got a generic `internal` error for everything, or, with
  `RpcOptions.withExposeErrorMessages(true)`, every exception as `ClassName: message`. An app whose messages are meant for the user
  (a database client shows the database's complaint, a form shows "name is required") now registers
  `rpc.onException(SQLException.class, (call, e) -> new RpcException("sql", e.getMessage()))`. The most specific type wins (as `catch`
  clauses and Spring's `@ExceptionHandler` do), `Throwable.class` catches the rest, the handler gets the call and the exception
  (unwrapped from `ExecutionException` / `CompletionException`; also an `Error` such as a `LinkageError`) and always answers with an
  `RpcException`. Anything without a handler stays a generic `internal` error.
- **An exception with a handler is an expected failure: it is logged at `DEBUG`, not as a warning, and is not given to `onError`.**
  One that falls through to the default, or whose handler answers `internal`, is a bug and is logged and reported as before. A handler
  that throws or returns `null` is logged and the exception is treated as unhandled. Handlers never see `RpcException`s, cancelled
  calls or a `VirtualMachineError` (answered as `internal` and rethrown, as before).
- `RpcException.exposing(error)`: `internal` with the real class and message, for development:
  `rpc.onException(Throwable.class, (call, e) -> RpcException.exposing(e))`.
- The message the page receives in an error is cut to `RpcException.MAX_MESSAGE_CHARS` (4096) characters.
- Spring Boot starter: `@JoltRpcExceptionHandler` methods on beans (`RpcException sql(SQLException e)`, optionally also an `RpcCall`),
  checked at startup (one exception parameter, returns `RpcException`, no two handlers for one type).

### Changed
- **Breaking: `Router` handles errors like `Rpc`.** `Router.onError(ErrorHandler)` (one catch-all handler returning a response, or `null`)
  is gone. `router.onException(Type.class, (request, error) -> response)` is type-routed, the most specific type wins, and a handled
  exception is an expected failure (logged at `DEBUG` only, not given to the listener), unless the response is a 5xx. An unhandled one
  still gets a bare 500 and is logged. `router.onError(BiConsumer<AppRequest, Throwable>)` is now what it is in `Rpc`: a listener for the
  unexpected ones (unhandled, or handled with a 5xx). A handler that throws or returns `null` is logged and the exception is treated
  as unhandled (it used to be rethrown with the handler's own failure on top). The routing rule is shared with `Rpc.onException`
  (`internal/TypeRouted`). Old `onError((r, e) -> response)` becomes `onException(Exception.class, (r, e) -> response)`.
- **Breaking: `RpcOptions`** lost `exposeErrorMessages` / `withExposeErrorMessages` and gained `streamWindow`: it is now
  `RpcOptions(codec, maxMessageChars, maxConcurrentCalls, streamWindow, executor)`. For development use `RpcException.exposing` as above
  (`rpc.onException(Throwable.class, ...)`); in the Spring starter the property `jolt.rpc.expose-error-messages=true` is unchanged and now
  registers that catch-all handler (an app's own handler for `Throwable` replaces it).
- **Breaking, Spring starter:** `@JoltRpc` moved from `io.github.b077as.jolt.spring` to `io.github.b077as.jolt` (core), so only the import
  changes. Beans are still found by the starter (through proxies, with composed annotations).
- A `bad_params` answer no longer carries the codec's message, even in development (it can name the app's classes and fields); it is
  in the log and in the `RpcException`'s cause.

### Verified
- The RPC changes (streaming, interceptors, `register`, exception handlers, TypeScript declarations), the `Router` error handling and the
  Spring starter changes pass their tests on Windows 11 and on Linux, on X11 and on Wayland. The TypeScript output is also compiled with the
  real TypeScript compiler (strict) by a test that runs when `JOLT_TSC` points at `tsc`.

## 0.4.2 - 2026-11-19

### Added
- **Spring Boot: the new module `jolt-spring-boot-starter`** (Spring Boot 4). `JoltSpringApplication.run(App.class, args)` runs a
  Spring Boot application in a Jolt window. **rpc mode** (no web server): the page's files come from `src/main/resources/ui` and bean methods
  marked `@JoltRpc` answer `jolt.call` (one parameter decoded into its type, plus optionally `RpcCall` and `WebWindow`). RPC uses the
  application's own JSON library (its Jackson 3, Jackson 2 or Gson bean, else `JsonCodec.basic()`). **web mode** (Spring MVC): the window shows
  the application's own server on a free `127.0.0.1` port. A guard lets only the window in: a one-time entry token, then an `HttpOnly`,
  `SameSite=Strict` session cookie; requests without it, with a non-loopback `Host` or a foreign `Origin` on a state-changing request get 403.
  Spring starts on another thread while the window and its web view are created; the window is shown once the page has loaded; a failed
  start is shown in the window. Closing the window closes the context and the other way round. `JoltRuntime`, `Application` and `WebWindow`
  can be injected; settings are `jolt.*` properties. Tested: 16 unit tests and 3 tests with real windows on **Windows**, and on **Linux** (X11 and Wayland, headless).
- **RPC: `Rpc`, `jolt.call` and `jolt.onEvent`.** Request/response between the page and Java is now built in, so an app no longer copies
  its own `Rpc` class and page module. `Rpc.create().on(method, Params.class, handler).attach(window)`; the page runs
  `await jolt.call(method, params, { signal, timeout, onProgress })`, and Java pushes events with `rpc.emit(name, data)` that the page
  receives with `jolt.onEvent`. Handlers run on virtual threads and may return a `CompletionStage`. `RpcCall` gives handlers progress,
  cancellation and the calling window. **JSON is pluggable:** the built-in `JsonCodec.basic()` has no dependency (records, enums,
  collections, maps, arrays, `Optional`, `UUID`, `java.time`), and `JsonCodec.of(...)` plugs in Gson, Jackson or anything else.
  **Errors:** an `RpcException(code, message, data)` reaches the page as a `JoltRpcError` with those fields. Any other exception reaches it
  only as `internal` with a generic message, and it is logged and given to `onError` (`RpcOptions.withExposeErrorMessages` while you develop).
  **Cancellation:** an `AbortSignal`, a timeout, a reload or navigation, closing the window or `detach` interrupts the handler's thread.
  **Security and limits:** only trusted origins may call, and only from the top-level document. By default a window can have 64 calls
  running at once, and a request can be up to 8 million characters (`RpcOptions`). RPC messages never reach `onMessage` on either side. One `Rpc` can
  serve several windows. Tested: 45 unit tests (codec, protocol, engine) and 4 contract tests with real windows on **Windows** and **Linux** (X11 and Wayland, headless).
- **Menu bar: `WebWindow.setMenuBar(Menu)`.** A native `File / Edit / View` bar built in Java. `Menu` is immutable like `TrayMenu` and has
  actions, checkboxes, separators and submenus, each with an optional **accelerator** (`Shortcut`, such as `Ctrl+Shift+N`) and `&` mnemonics.
  The window grows by the height of the bar so the page area keeps its size; a frameless window has no bar (`supportsMenuBar()` says so). While
  the web view has the focus the accelerators are handled before the page sees the key (Windows: `AcceleratorKeyPressed`; Linux: a GTK
  accelerator group). Windows: tested on real windows (the menu is read back with the Win32 menu functions, commands and check marks, the page
  area before, with and after the bar, and the accelerators with real key presses). The bar is drawn by Windows, so it stays light in a dark app,
  and Jolt does not hide it in full screen (not tested).
- **Context menu: `WebWindow.setContextMenu(ContextMenuProvider)`** shows a menu of your own instead of the web view's, told by the web view what
  was clicked (`ContextMenuInfo`: position, link, image or media address, editable, selection). Windows: WebView2 `ContextMenuRequested`, tested
  with a synthesized right click on a link, a selection and a text field. WebView2 raises that event only while its default menus are enabled, so
  Jolt enables them while a provider is set and the provider always replaces the web view's menu. **`WebWindow.edit(EditCommand)`** runs cut, copy,
  paste, undo, redo and select all on what has the focus (Windows: the DevTools `Input.dispatchKeyEvent` editing commands, tested against the real
  clipboard).
- **Global hotkeys: `Application.registerHotkey(Shortcut, Runnable)`** returns a `Hotkey` to close; it fails if another program holds the keys
  and refuses a combination without Ctrl, Alt or Meta (function keys excepted). **Windows only**: `RegisterHotKey`, tested including a real key
  press. On Linux `supportsGlobalHotkeys()` is `false` and `registerHotkey` throws `UnsupportedOperationException`.
- **PDF: `WebWindow.printToPdf(PrintOptions)`** returns the bytes of a PDF of the shown page (`PrintOptions`: landscape, scale, `Paper` or a size in
  millimetres, margins, backgrounds, header and footer), and **`WebWindow.print()`** opens the web view's print dialog (it runs `window.print()`).
  Windows: `PrintToPdf`, tested for A4, Letter, landscape, scale and several pages. `print()` opens a dialog and is not covered by a test.
- Internals: `WebView2Abi` was regenerated from the same SDK (1.0.4314.35) with the print, accelerator and context-menu interfaces added.
- **Linux for the four features above is tested**: the contract tests (`printToPdf*`, `editCommands*`, menu bar, context menu) and `LinuxMenusTest` pass
  on X11 (Xvfb) and on Wayland (a headless KWin). Not verified: how the Windows menu looks, `print()`, and a context menu chosen with the mouse
  (the tests open the menu and close it from code).
- **Fixed-size windows: `WindowOptions.withResizable(false)`.** The window keeps the size it was created with: no sizing border, no
  maximize box, `maximized` and `minWidth`/`minHeight` are ignored, `WebWindow.maximize()` does nothing, and Size/Maximize from the system
  menu (Alt+Space) are refused. Minimize and full screen still work. A frameless window gets no resize handles, the title bar kit leaves out
  the maximize button, and `<html>` gets `data-jolt-not-resizable` so a page can hide a maximize button of its own. `WindowOptions` gained
  the component `resizable` (last, default `true`), so code that calls its canonical constructor directly must pass it; the `with...`
  methods are unaffected. Windows: tested on real windows (style bits, system commands). Linux (`gtk_window_set_resizable`) is tested on X11 and Wayland (headless KWin);
  not verified: how a fixed-size window looks on Windows 10.
- **Strict file drops.** Put `data-jolt-drop-strict` on `<html>` and a file drag over anything outside a `data-jolt-drop` element gets
  `dropEffect = 'none'` (the system's not-allowed cursor), and a drop there is not delivered to `onFileDrop`. Without the attribute the
  whole page accepts drops, as before. Windows (WebView2): done in the page script. Linux: only the delivery is refused; the cursor still
  shows "copy" outside zones because the host window reports the drag natively. Not yet verified: that WebKitGTK/WebView2 render
  `dropEffect = 'none'` as the not-allowed cursor.

## 0.4.1 - 2026-11-08

### Added
- **Dropping files onto a window: `WebWindow.onFileDrop(listener)`.** The listener gets a `FileDrop`: the absolute local paths of the
  dropped files and folders, the `zone` (the `data-jolt-drop` value of the element they landed on, so one window can have several drop
  areas) and the pointer position in page pixels. While files are dragged over the page, `<html>` gets `data-jolt-drop-active` and the
  area under the pointer `data-jolt-drop-over`, for CSS. Once it is used the web view never navigates to a dropped file. A page is never
  told a file's location, so the path comes from the platform (WebView2 attaches the dropped `File` objects to the page's message;
  WebKitGTK reports the drag to the window) and the page only adds the names and the zone; a message whose names do not match the
  platform's files is ignored, and paths must be absolute and local (no `\\server\share`), so a page cannot make up a file.
- **Dragging files out of a window: `WebWindow.setFileDragSource(FileDragSource)`.** A `draggable` element with `data-jolt-drag-file="token"`
  starts an operating-system drag of the files your `FileDragSource.filesFor(token)` returns (null or empty refuses); the page never names a
  file. Targets can only copy, so the original is never moved. `finished(token, dropped)` tells you how it ended (to delete a temporary file).
  Windows uses the shell's drag loop and data object; Linux offers a `text/uri-list` through GTK.

- **Buttons in the taskbar preview (Windows): `WebWindow.setTaskbarButtons(List<TaskbarButton>)`.** Up to 7 buttons under the window's preview
  when the pointer rests on its taskbar icon (the strip Discord uses for mute and leave-call), each with a PNG/ICO icon, a tooltip, an
  enabled state and a callback on the UI thread. Windows lets the buttons be added only once, so the first call fixes their number; later
  calls update them and may use fewer (the rest are hidden). They are added when the window's taskbar button exists and again after Explorer
  restarts. `supportsTaskbarButtons()` is `false` elsewhere and the call does nothing (the `WebWindow` methods are defaults, so existing
  implementations still compile). Tested on Windows: adding and updating return S_OK and presses reach the right callback (simulated with the
  `WM_COMMAND` Explorer sends).

- **Progress on the taskbar icon (Windows): `WebWindow.setTaskbarProgress(TaskbarProgress)`.** A green bar along the window's taskbar icon
  (`TaskbarProgress.normal(0.4)`), a red one (`error`), a yellow one (`paused`), a moving marquee for work of unknown length
  (`indeterminate()`), or `none()` to clear it. Any thread; the value is kept and shown once the window has a taskbar button, and again
  after Explorer restarts. On Linux it is best effort: Jolt sends the Unity launcher `com.canonical.Unity.LauncherEntry` `Update` signal, which KDE
  Plasma's task manager, Ubuntu's dock and Dash to Dock/Panel draw and other desktops (plain GNOME Shell, XFCE) ignore; the application needs an
  installed `<appId>.desktop` file, it is one bar per application, and error/paused look like a normal bar. `supportsTaskbarProgress()` is
  `true` on Linux when there is a session bus. Tested on Windows: every state is accepted (S_OK); how the bar looks is not.

- **Extra entries on the taskbar / launcher icon menu: `Application.setJumpList(JumpList)`.** The menu that opens when the user
  right-clicks the application's icon can offer **tasks** ("New incognito window") and, on Windows, your own **categories** ("Recent
  projects"). Each entry has a title and the arguments the program is started with when it is chosen (optional tooltip and icon on
  Windows), so use `SingleInstance` to hand them to the running copy. `JumpList.builder().task(...).category(...).build()`;
  `JumpList.empty()` removes them; `supportsJumpList()`. Windows: `ICustomDestinationList` with one shell link per entry; the windows
  get `AppOptions.appId` as their AppUserModelID (from the first call on) so the list sits on this application's icon and not on
  `javaw.exe`'s; an id with spaces or over 128 characters gets no list. The command that starts the program is the process's own
  (rebuilt as `-jar app.jar` or `-cp ... Main` for a Java launch, where Windows tells no arguments) unless `builder().command(...)` is
  given. Linux: the tasks are written as freedesktop **desktop actions** into the generated `$XDG_DATA_HOME/applications/<appId>.desktop`
  (the same file that carries the Wayland icon; one that Jolt did not write is never changed, and actions of a copied system entry are
  replaced); categories are left out. Not included: the "Recent" list of files (that needs a registered file type).
  Tested on Windows: Windows accepts the list (S_OK) and the windows take the id; the Linux entry text is unit tested.

### Fixed
- **Linux, Wayland: `isMinimized()` stayed `false` after `minimize()`.** xdg-shell never tells a client that its window was minimized, so
  GDK sends no iconified state. The window now records the minimize itself and takes it back when it gets the keyboard focus again.
- **Linux, Wayland: `Clipboard.onChange` never fired, not even for the application's own writes.** GTK 3 does not report clipboard
  owner changes on Wayland (`gdk_display_supports_selection_notification` is false). The application's own writes and clears are now
  announced; what other programs copy still cannot be seen on such a display.
- **Binary channels could stop delivering a large message part way, on Windows.** The connection's reader and writer were both
  virtual threads on the same socket, and with JDK 25.0.1 on Windows the writer's "socket can take more" wakeup is sometimes lost
  in that situation (the JDK's read and write pollers are separate WEPoll instances); the page then waited forever for the rest of
  the message. About 40% of 2 MB messages were affected in tests. The writer is now a platform thread. Reproduced without Jolt
  on Windows; not tried on Linux (which uses a different poller), where the change is harmless either way.
- **Closing a channel (or the window) could hang** when the page had stopped reading: `close` waited for the lock held by a write that
  could never finish. The close frame is now sent on the side and given 250 ms; the connection is then closed regardless.

### Changed
- Windows: the UI thread is now initialised with `OleInitialize` instead of `CoInitializeEx` (it does the same and also sets up what
  drag and drop needs).
- `WebView2Abi` was regenerated with three more interfaces (`ICoreWebView2WebMessageReceivedEventArgs2`, `ICoreWebView2ObjectCollectionView`,
  `ICoreWebView2File`); nothing else in it changed.

## 0.4.0 - 2026-11-07

### Added
- **Custom URL schemes: `Application.urlSchemes()`** (`register(scheme, displayName, command)`, `unregister`, `isRegistered`, and `UrlSchemes.findUrl(args, scheme)`).
  Makes the operating system start your application for links such as `myapp://invite/ABC`; you choose the scheme. Windows writes `HKCUSoftwareClasses<scheme>`;
  Linux writes a `.desktop` entry handling `x-scheme-handler/<scheme>` and runs `xdg-mime default`. The link arrives as the last command-line argument, and with
  `SingleInstance` a running copy receives it from the new launch. Web, mail and file schemes (`http`, `mailto`, ...) are refused. Windows registry round trip and the
  Linux entry file are tested on both systems; **not tried: a real browser click.**
- **Microphone and camera for your own pages: `SecurityPolicy.withGrantedPermissions(Permission.MICROPHONE, Permission.CAMERA)`.** Pages
  of the window's own content (and trusted origins) can then use `getUserMedia`, `enumerateDevices` and the rest of WebRTC while every other
  permission and every other page stays refused. Before, `getUserMedia` always failed with `NotAllowedError` unless you turned
  `denyPermissions` off, and on Linux it failed even then. Windows answers the request itself and tells WebView2 not to remember the answer, so
  changing the policy takes effect; Linux turns on WebKitGTK's `enable-media-stream` and allows the request (a system without those symbols
  just keeps refusing). Screen capture (`getDisplayMedia`) is not covered. Tested on Windows and Linux (`microphoneAccess*`, `grantedMicrophone*`).
- **Full screen: `WebWindow.setFullscreen(boolean)` and `isFullscreen()`.** The window covers the whole screen it is on, without title bar,
  border or taskbar; leaving it brings back the size, position and maximized state it had. The browser's F11 stays disabled, this is the
  way to do it. A window that is still hidden is full screen when first shown. A frameless page can do the same with
  `jolt.frame.setFullscreen(true)`, `toggleFullscreen()` and `isFullscreen()`, and sees `data-jolt-fullscreen` on `<html>` (the resize
  handles hide); `onChange` reports `fullscreen` too. Windows places a frameless-style window over the monitor (taskbar included); Linux
  uses `gtk_window_fullscreen`, which needs a window manager or compositor that honours it. `WebWindow` gained two abstract methods.
- **Ready-made title bar for frameless windows.** Put `data-jolt-titlebar` on an element and it becomes a title bar: it moves the window,
  and the minimize, maximize/restore and close buttons are added at its right end (`data-jolt-titlebar="close"` for just a close button,
  for dialogs). Their colours are CSS custom properties, so a theme is a few lines of CSS: `--jolt-caption-fg`, `--jolt-caption-bg`,
  `--jolt-caption-hover-bg`, `--jolt-caption-hover-fg`, `--jolt-caption-active-bg`, `--jolt-caption-active-fg`, `--jolt-caption-width`,
  `--jolt-caption-icon`, `--jolt-caption-inactive-opacity`, and for one button `--jolt-minimize-*`, `--jolt-maximize-*`,
  `--jolt-close-*` (the close button is red on hover by default). The buttons live in a shadow root, so page CSS cannot break them.
  Your own markup with `jolt.frame.minimize()` and friends keeps working as before.
- **The page now learns its window's state.** `<html>` gets `data-jolt-maximized` while the window is maximized, `data-jolt-inactive`
  while it is not the window in front, and `data-jolt-platform="windows"` or `"linux"`; `jolt.frame.isMaximized()`,
  `jolt.frame.isFocused()` and `jolt.frame.onChange(callback)` (returns a function that stops listening) report the same. The kit swaps its
  maximize icon for restore and dims its buttons while the window is inactive.
- **Windows 11 snap layouts over your own maximize button.** The maximize button (the kit's, or any element with `data-jolt-maximize`)
  is reported to the window, which puts a nearly invisible child window over it that answers `HTMAXBUTTON`; that is what makes
  Windows 11 show its snap layouts when the pointer rests on the button. Because the page then no longer gets the pointer, the window
  feeds hover and press back as `data-jolt-hover` / `data-jolt-pressed` on your element (the kit styles itself). Windows 10 and Linux
  ignore this; the button simply works as a button.
- **Windows: right-clicking a title bar** (`data-jolt-drag` or `data-jolt-titlebar`) opens the system window menu (Restore, Move, Size,
  Minimize, Maximize, Close); `jolt.frame.menu()` opens it from code. Frameless windows are also rounded explicitly on Windows 11.

## 0.3.3 - 2026-11-06

### Added
- **Clipboard: `Application.clipboard()`** returns a `Clipboard` for Java code, with no AWT (on Linux AWT would load a second toolkit next
  to GTK). It reads and writes text, an HTML fragment, a PNG image and a list of files; `formats()` says what is there, `clear()` empties
  it, and `onChange` reports changes (the formats only, never the content). `ClipboardContent` combines several formats in one copy, for
  example text plus HTML. Every call is asynchronous (a `CompletableFuture` completed on the UI thread), so never block the UI thread on
  one. Windows writes `CF_UNICODETEXT`, "HTML Format", "PNG" plus `CF_DIBV5` (programs that only know bitmaps still work) and
  `CF_HDROP`; Linux offers the text targets, `text/html`, `image/png`, and `text/uri-list` with `x-special/gnome-copied-files`.
- **`ClipboardContent.secret(text)`** for passwords and tokens: the value is marked so Windows clipboard history, the cloud clipboard and
  clipboard monitors skip it (Linux: `x-kde-passwordManagerHint`, honoured by Klipper and other managers), and it is taken off the
  clipboard after 30 seconds (`secret(text, Duration)` to choose) unless something else was copied meanwhile. A secret still on the
  clipboard is also removed when the application ends. Other programs can still read it while it is there.

### Security
- **The clipboard is treated as hostile input.** Content over 32 MB or more than 4096 files is refused; every length and offset in
  data from another program is checked against the data actually present; images are validated and handed out as the PNG bytes, not
  decoded by Jolt on read; text stops at the first NUL; file paths must be absolute and local (a network path such as
  `\\server\share\x`, which would make Windows send the user's credentials to that server, is dropped). Contents are never logged and
  `ClipboardContent.toString()` does not show them. Web pages get no access through Jolt: a page's own `navigator.clipboard` stays under
  `SecurityPolicy` (the default denies permission requests).

### Changed
- **Windows: browser shortcuts are disabled in the web view** (`AreBrowserAcceleratorKeysEnabled` off): Ctrl+F no longer opens the
  browser's find bar, and Ctrl+P, F5, Ctrl+R, zoom keys, F12 and Ctrl+Shift+I do nothing either. With `devTools` on, "Inspect" in the
  context menu still opens the developer tools. Not changed on Linux, where WebKitGTK has no such shortcuts. Runtimes that lack the
  setting keep the old behaviour.
- **API addition that can break code that implements `Application`** (0.x): it has the new method `clipboard()`, which by default
  throws `UnsupportedOperationException`, so only code that implements `Application` and calls it is affected.

### Not yet verified
- The Linux clipboard compiles but its tests have not been run. Still open: change events for our own writes, reads while another
  program owns the clipboard and does not answer, Wayland focus rules, and the fallback for pictures that are not PNG.

## 0.3.2 - 2026-11-02

### Fixed
- **Linux (Wayland): the window icon was the compositor's placeholder (KDE: the Wayland "W") and `setIcon` had no effect.** A Wayland
  window cannot set its own icon: the compositor shows the `Icon=` of `<appId>.desktop`. Now the icon given with `withIcon` or
  `setIcon` is also written to the user's icon theme (`$XDG_DATA_HOME/icons/hicolor/<size>/apps/<appId>-<hash>.png`, one file per size
  of an `.ico`) and `$XDG_DATA_HOME/applications/<appId>.desktop` points at it: a copy of the system's entry of that id with only the
  icon replaced, or, with none (AppImage, archive, development run), a hidden entry that starts the running program. So the title bar,
  task bar and alt-tab show the icon, it follows `setIcon` (an accent colour, say) in the task bar of a running window, and an
  AppImage gets an icon without a desktop-integration tool. An entry in that folder that Jolt did not write is left alone. Not done
  on X11, where the window icon property works.

## 0.3.1 - 2026-10-31

### Fixed
- **Windows: no notification was shown when Windows could not read the app's notification setting.** Windows keeps a settings entry for
  an app, and reading it (`get_Setting`) can fail with `ERROR_NOT_FOUND` (0x80070490). Jolt treated that as an error, so
  `Application.notify` failed with "Reading the notification setting failed" and the toast was never tried. Now a setting that cannot be
  read is treated as unknown and the toast is attempted anyway (`Show` still reports a real failure). A setting that Windows does report
  (off for the app, off for the user, policy) is still respected and still completes the future with `false`.

### Added
- **`WebWindow.isFocused()`**: whether the window is the one the user is typing into (shown, not minimized, and the active window of the
  system). Windows: the foreground window (`GetForegroundWindow`). Linux: GDK's `FOCUSED` window state, kept up to date from the
  window-state signal. Use it to decide, for example, whether new mail needs a notification or can just appear in the list. It is `false`
  while a dialog of the application is in front.

### Changed
- **API change that can break code that implements `WebWindow`** (0.x): `WebWindow` has the new abstract method `isFocused`.

## 0.3.0 - 2026-10-31

### Added
- **System notifications**: `Application.notify(Notification)` shows a toast (WinRT `Windows.UI.Notifications` on Windows, the
  `org.freedesktop.Notifications` D-Bus service on Linux). On Windows the first call registers `appId` as a display name under
  `HKCU\Software\Classes\AppUserModelId`; nothing is installed. It completes with `false` when Windows has notifications turned
  off for the user or the app. `Notification.withOnClick`, `withButton` (up to 5) and `withReply` (a text field with a send button,
  Windows only: the Linux specification has no text input) run on the UI thread while the application is running.
  `WebWindow.enableNotifications(app)` lets trusted pages call `jolt.notify(title, body)` (a promise of whether the system showed it;
  at most 5 per 10 seconds per window). The page can pass `{ onclick, buttons: [{ label, onclick }], reply: { label,
  placeholder, onreply } }` as a third argument; the callbacks run in the page when the user uses the notification.

- **More than one window (pop-outs)**: `WebWindow.enableOpenWindow(app, WindowOpener)` lets trusted pages call
  `jolt.openWindow(path, { key, title, width, height })`. The page never opens anything itself: the app's `WindowOpener` receives an
  `OpenWindowRequest`, creates the window (with `request.createWindow(app)`, which enables the new window before it can load a page) or
  refuses, and the promise resolves with whether a window opened. `path` must be an address inside the app (one leading `/`), a window
  may make at most 10 requests per 10 seconds, and asking again for the same `key` brings the existing window to the front instead of
  opening another. `ResourceOptions.withStartPath("/message/42")` makes a window open on its own page. `jolt.broadcast(text)` and
  `jolt.onBroadcast(callback)` send short text between the windows of an application (never back to the sender).
- **Owner windows**: `WindowOptions.withOwner(window)`: the new window stays in front of its owner, minimizes with it and closes with it
  (Win32 owner window; `gtk_window_set_transient_for` on Linux). `Application.windows()` lists the open windows.
- **Window state**: `WebWindow.focus()` (shows, restores and raises the window), `minimize()`, `isMinimized()`, `isVisible()`.
- **Close to tray**: `WebWindow.setCloseBehavior(CloseBehavior.HIDE)` makes the close button (and Alt+F4) only hide the window, and can be
  changed at any time. `close()`, `Application.quit()` and the end of the user's session still close it.
- **Tray icon**: `Application.isTraySupported()` and `createTray(icon, tooltip)` return a `Tray` with `setIcon`, `setTooltip`, `onClick` and
  `setMenu(TrayMenu)`; a `TrayMenu` holds actions, checkboxes, separators and submenus and is rebuilt to change it. Windows: a notification-area
  icon with a native menu (dark when the system is dark, through an undocumented call that is skipped if missing); the icon comes back if
  Explorer restarts. Linux: a StatusNotifierItem with a `dbusmenu` menu, shown by KDE Plasma, XFCE, Cinnamon, MATE, Budgie and others; stock
  GNOME needs its AppIndicator extension, and without a tray host `isTraySupported()` is `false` and `createTray` throws
  `UnsupportedOperationException`. A Linux icon is not registered again if the tray host restarts while the application runs.
- **Start with the computer**: `Application.autostart()` returns an `Autostart` (`enable(command)`, `disable()`, `isEnabled()`,
  `Autostart.currentCommand(extraArgs)`): a value under `HKCU\...\Run` on Windows, a `~/.config/autostart/<appId>.desktop` file on Linux; no
  administrator rights. Add an argument such as `--minimized` to the command and read it at launch to start hidden in the tray.
- **`SingleInstance.acquire(options, args, onOtherLaunch)`**: keeps one copy of the application per user. A second copy hands its arguments
  to the first (a lock file in the data directory and a Unix domain socket only the same user can reach) and learns it is not the primary.
- **Frameless windows**: `WindowOptions.withFrameless(true)` removes the system title bar and border. In the page, `data-jolt-drag` marks the
  area that moves the window (a double click maximizes or restores it), thin invisible handles resize it, and `jolt.frame.minimize()`,
  `toggleMaximize()` and `close()` are the window buttons. The commands travel over the normal message bridge, work with `loadHtml`, and never
  reach the application's `onMessage` listeners. Windows keeps the sizing frame, so the system should still draw the shadow and snap the
  window; Linux draws no shadow.

### Changed
- **API changes that can break code that implements Jolt's interfaces or builds its records with the long constructors** (0.x): `WebWindow`
  has the new abstract methods `focus`, `minimize`, `isMinimized`, `isVisible`, `setCloseBehavior` and `closeBehavior`; `Application` has the new
  abstract method `windows()`; the `WindowOptions` record gained the components `owner` and `frameless` (use `defaults()` and the `with...`
  methods), and `ResourceOptions` gained `startPath` (`new ResourceOptions(maxBytes)` still works).
- The README documents notifications, pop-outs, the tray, autostart, single instance and frameless windows.
- README, Linux uploads: Jolt's workaround for the WebKitGTK crash on `Blob` request bodies does not reach Web Workers. A worker must send
  strings or `ArrayBuffer`s (`await blob.arrayBuffer()`), never a `Blob` or a `FormData` holding one, because WebKitGTK aborts the whole
  process. A new Linux test checks that strings and bytes from a worker work over the in-process transport.

### Not verified
- How the new window and tray features look: the Windows shadow, snapping and dark tray menu; and a tray on a real KDE, XFCE or GNOME
  (with the extension) desktop. On Linux, minimizing and dragging need a window manager and were not run in the test containers.

## 0.2.5 - 2026-10-30

### Added
- **`Application.openExternal(URI)`**: opens an `http`, `https` or `mailto` address in the user's default browser or mail program
  (`ShellExecuteW` on Windows, `g_app_info_launch_default_for_uri` on Linux). Any other scheme, such as `file:`, throws
  `IllegalArgumentException`, because handing it to the shell could start a program. The future says whether the system accepted the
  request, not whether the page loaded. Useful from `onBlocked` to send a blocked link to the browser.
- **`AppOptions.withQuietNativeLogs(boolean)`** (Linux, off by default): hides a short list of known harmless GTK warnings, such as
  `GFileInfo created without standard::size` from the file chooser. Every other native message is still printed.
  `AppOptions` gained the component `quietNativeLogs`; the old three-argument constructor still works.

### Changed
- Linux: the process is named after the app id (`g_set_prgname`) before GTK starts, so on Wayland the window's `app_id` is your app id
  instead of `java` and the compositor can find the icon through `<appId>.desktop`.
- The README is shorter and simpler.


## 0.2.4 - 2026-10-29

### Added
- **File dialogs**: `WebWindow.dialogs()` returns `Dialogs`, the operating system's own open, save and choose-folder dialogs
  (`openFile`, `openFiles`, `saveFile`, `chooseFolder`), owned by the window. Each returns a `CompletableFuture` that completes with the
  real path the user chose, or with an empty result when they cancel. `FileDialogOptions` sets the title, the starting folder, a
  proposed or preselected file name and `FileFilter`s. Use them to read a file by its path, or to let the user pick where Java
  saves one. Windows uses the common item dialogs; Linux uses `GtkFileChooserNative`, which goes through the desktop portal
  when the app is sandboxed. `FileDialogOptions.withSize(width, height)` asks for a bigger dialog (Windows resizes it after it opens;
  on Linux a dialog with a size is GTK's own chooser instead of the portal's). Tested with the real dialogs on Windows and on Linux (X11
  and Wayland, in Docker).

- **`jolt.saveAs(data, options)`** in the page, after `window.enableSaveAs()` (optionally with the starting folder) in Java: opens the
  save dialog, then writes the string, bytes or `Blob` the page hands over to the file the user chose. The page learns only the file
  name. The data goes to a temporary file that replaces the target when complete, so a failed transfer leaves nothing half written.
  Channel names starting with `jolt.` are now reserved.

## 0.2.3 - 2026-10-28

### Added
- **Binary channels**: `WebWindow.openChannel(name[, ChannelOptions])` returns a `BinaryChannel`, a named two-way pipe for raw bytes
  between Java and the page (`jolt.channel(name)` in the page, with `onMessage`, `send`, `onOpen`, `onClose`). For video frames,
  audio, images, files and other data that is too big or too binary for `postMessage`. `ChannelOptions.newestOnly()` makes a slow
  page get only the newest message instead of a backlog. The transport is a loopback WebSocket that accepts only origins the
  window's `SecurityPolicy` trusts and a per-run secret. Tested against a plain WebSocket client and in real windows on Windows and on Linux (X11 and Wayland).
  On Linux the page must be shown with `loadResources`: WebKitGTK blocks the connection from a `loadHtml` page.
- `WindowOptions.withMinSize(width, height)`: the smallest size the user can resize the window to (Windows `WM_GETMINMAXINFO`,
  GTK geometry hints). `WindowOptions` gained the components `minWidth` and `minHeight`, so code that calls its constructor
  directly (rather than `defaults()` and the `with` methods) needs two more arguments. Checked on Windows and on Linux under X11.

## 0.2.2 - 2026-10-27

### Added
- `WindowOptions.withMaximized(boolean)` and `withCentered(boolean)`, and `WebWindow.maximize()`, `restore()` and `isMaximized()`.
  **New windows are now centered on the screen by default** (before, Windows cascaded them from the top-left). Use
  `withCentered(false)` to get the operating system's own placement back. Centering is ignored on Wayland, where the
  compositor decides, and when the window starts maximized.
- On Windows the native window is painted with `backgroundRgb` behind the web view, so a window no longer starts out white
  while the web view is still starting.
- Contract tests for a hidden window that is shown later, and for maximizing; `WindowPlacementTest` (Windows) reads back the
  window position, maximized state and painted background; an X11 test reads the centered position from GTK.

### Fixed
- **A window created hidden (`withVisible(false)`) and shown later stayed blank on Windows**: the web view was never told
  that its window had become visible. It is now, including when the window is shown maximized.

### Changed
- `WindowOptions` has two more record components (`maximized`, `centered`). Code that uses `WindowOptions.defaults()` and the
  `with...` methods is unaffected; code that calls the record's constructor directly has to pass them.
- `WebWindow` has three more methods; custom implementations of the interface (there are none in Jolt besides the two
  backends) have to add them.

## 0.2.1 - 2026-10-27

### Added
- **`jolt-credentials`**, a new optional module: `CredentialStore.open(service)` with `put`, `get` and `delete` keeps passwords and
  tokens in the operating system's keystore, through the FFM API (no JNI, no native code to build).
  - Windows: Credential Manager (`CredWriteW`, `CredReadW`, `CredDeleteW`). A secret is at most 2560 bytes in UTF-8.
  - Linux: the Secret Service through `libsecret` (GNOME Keyring, KWallet, KeePassXC).
  - `CredentialStore.open` throws `CredentialStoreUnavailableException` when the machine has no usable keystore (unsupported
    OS, no `libsecret`, no Secret Service, or no default keyring), so an application can fall back.
  - It does not depend on `jolt-core`.
  - Verified: Windows 11 against the real Credential Manager, and Linux (Ubuntu 24.04 in Docker) against gnome-keyring. Not verified: KWallet, KeePassXC, a locked keyring that prompts the user, other distributions.

### Changed
- README: new section on saving passwords and tokens, and the Maven and Gradle snippets use 0.2.1.

`jolt-core`, `jolt-win32` and `jolt-linux` have no code changes in this version; they are republished so all modules share a version.

## 0.2.0 - 2026-10-27

### Added
- `loadResources`: a page made of separate HTML, CSS and JS files (or a bundler's output) served from inside the web view with no
  socket, with a stable origin so `localStorage` survives restarts. `AppResources.classpath(...)` and `AppResources.directory(...)`.
- Java request handlers for the page's own requests (`fetch`, forms, htmx, JSON APIs).
- `Router`: method and path routing with path parameters, groups, filters and error handling.
- `multipart/form-data` uploads with a configurable size limit (`ResourceOptions`).
- On Linux, a page-side shim that rewrites `Blob` request bodies to bytes, because WebKitGTK aborts the process on them.

## 0.1.0 - 2026-10-26

First release: native windows with a web view on Windows (WebView2) and Linux (WebKitGTK 4.1), `loadUrl`, `loadHtml`, `eval`,
`addInitScript`, string messages between Java and the page, window icon, native title bar and background colours, and a
per-window security policy.
