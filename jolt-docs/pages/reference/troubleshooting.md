---
title: Troubleshooting
group: Reference
position: 450
description: Common symptoms when running Jolt apps, such as a blank window or a missing web view, and what fixes them.
updated: 2026-12-08
---

Most start-up problems come from a missing system component, and most later problems from one of three habits: blocking the UI thread, using absolute
URLs, or loading a page the security policy does not trust. These are the common symptoms and what fixes them.

## Symptoms

| Symptom | Likely cause |
|---|---|
| `WebView2 Runtime is not installed` | Install the WebView2 Runtime (Windows). |
| `GTK 3 / WebKitGTK 4.1 could not be loaded` | Install `libgtk-3-0` and `libwebkit2gtk-4.1-0`. |
| `GTK could not open a display` | No `DISPLAY` or `WAYLAND_DISPLAY`: a server or container without a display. |
| Warning about native access at start | Add `--enable-native-access=ALL-UNNAMED`. |
| `Could not find or load main class .url=...` | PowerShell split `-Dui.url=...` at the dot. Quote it. |
| Window stays blank | Open developer tools and read the console. With `loadUrl`, check the dev server is running and that its origin is trusted. |
| Page loads but its CSS/JS/images are missing (404) | The folder name in `AppResources.classpath("ui")` does not match `src/main/resources/ui`, or the page uses absolute URLs. Use relative ones such as `style.css`. |
| `jolt is not defined` | The page is not running inside the Jolt window (for example it was opened in a normal browser through a fixed loopback port), or it runs in a frame, where the bridge is off by default. |
| `call(...)` never resolves | Your handler never replied, or the page was reloaded. |
| Nothing arrives in `onMessage` | The page's origin is not trusted by the [SecurityPolicy](security.md). Add a `window.onBlocked` listener and look for `MESSAGE` or `NAVIGATION` events. |
| The window freezes | Something slow ran in a message listener. Move it to a worker thread. |
| A link or `target=_blank` does nothing | The security policy blocks it. Handle it in `onBlocked`, for instance with `app.openExternal`. |
| The tray icon is missing on Linux | There is no tray host. `app.isTraySupported()` is `false` on stock GNOME without the AppIndicator extension. |
| No notification appears | The future from `app.notify` says `false`: notifications are turned off, or on Linux there is no notification service. |
| `getUserMedia` fails with `NotAllowedError` | Permissions are refused by default. Grant them for your own pages with `withGrantedPermissions(Permission.MICROPHONE, Permission.CAMERA)`. See [Security](security.md#permissions). `getDisplayMedia` is not covered. |
| `Clipboard.onChange` never fires for what the user copies in other programs (Linux) | On Wayland GTK 3 does not report clipboard changes made by other programs. Your own writes are still announced. See [Clipboard](../desktop/clipboard.md#change). |
| `readFiles()` is empty although `FILES` is reported (Linux) | The clipboard holds a `text/uri-list`, which browsers also offer for plain links. Check the result. |
| Dropping a file replaces the app with the file | No `onFileDrop` listener is registered. Register one before the page loads. See [Dragging files](../desktop/file-drag-drop.md). |
| `onFileDrop` never fires | The page is not trusted by the [SecurityPolicy](security.md), or on Windows the WebView2 Runtime is too old to support `postMessageWithAdditionalObjects`. |
| The `myapp://` link does nothing | The scheme was not registered (not from a development run, see [Custom links](../desktop/url-schemes.md#when)), or the link is only read in `main` and not in the `SingleInstance` callback. |
| The taskbar progress bar or buttons do not show | Buttons are Windows only, and appear once the window has been shown. On Linux progress needs KDE Plasma, Ubuntu's dock or Dash to Dock and an installed `<appId>.desktop` file. Check `supportsTaskbarProgress()` and `supportsTaskbarButtons()`. |
| `setTaskbarButtons` throws `IllegalArgumentException` | Windows fixes the number of buttons at the first call. Give the maximum up front and use fewer later. |
| The jump list is missing or sits on Java's icon (Windows) | The `appId` has spaces or is over 128 characters, so no list is made. Categories are also hidden if the user turned off "Show recently opened items". |
| The snap layouts do not show over my maximize button | Windows 11 only. Mark the element `data-jolt-maximize` or use `data-jolt-titlebar`, and the window must be frameless. |
| My maximize button looks unpressed on Windows 11 | The page does not get the pointer there. Style `[data-jolt-hover]` and `[data-jolt-pressed]` as well as `:hover`. |
| Ctrl+F, F5 or zoom keys do nothing (Windows) | Browser shortcuts are disabled in the web view. Build the feature in the page. |
| Buttons or scripts do nothing, and the console mentions `Content Security Policy` | Files served with `loadResources` cannot use inline `<script>`, `onclick` attributes or `eval`. Move the code into a script file. See [Content-Security-Policy](security.md#csp). |
| Web fonts, CDN scripts, remote images or `fetch` to another server fail | The default policy loads nothing from other hosts. Bundle the files, or allow the host with [`withCspSource`](security.md#csp-loosen). |
| The page works with the dev server and breaks in the release build | A dev server sends its own policy. `loadResources` applies Jolt's. |
| Pop-out windows, `jolt.saveAs`, `jolt.notify` or a channel stopped working after changing the policy | Keep `ws://127.0.0.1:*` in `connect-src`. Since 0.5.2 a warning is logged. |
| A download does nothing | Downloads are refused without a handler. Register [`onDownload`](../desktop/downloads.md). |
| The window will not close | An [`onCloseRequest`](../desktop/lifecycle.md#close) handler cancelled or threw, or its future has not completed with `true`. |
| The window goes blank while the app runs | The page's process may have crashed. Use [`onCrash` and `setReloadOnCrash`](../desktop/lifecycle.md#crash). |
| The placeholder stays up for 10 seconds, then the page appears | Nothing revealed the page, so the reveal timeout did. Call `jolt.ready()` in the page or `window.show()` from Java. See [Placeholder](../desktop/window-options.md#placeholder). |
| The placeholder never appears | The window was created visible. A placeholder only shows for `withVisible(false)`. |
| `withImage` throws `IllegalArgumentException` | The placeholder picture is a palette, 16-bit or interlaced PNG. Save it as an ordinary 8-bit RGB or RGBA PNG. |
| A frameless window has a title bar and border on KDE Plasma (Wayland) | Fixed in 0.5.3. Upgrade. |
| A `JoltView` cannot be created, or files cannot be dropped on it | See [JavaFX troubleshooting](javafx.md#trouble) and [what is not supported yet](javafx.md#limits). |
| Old icon in the taskbar | Windows caches it. Unpin and re-pin, or restart Explorer. |

<a id="upgrading"></a>

## After upgrading from 0.5.0

Version **0.5.1** made these changes that can affect a working app:

- **Content-Security-Policy:** `loadResources` pages lose inline scripts, `onclick` attributes and `eval`, and neither `loadResources` nor `loadHtml`
  pages load anything from other hosts. See [Security](security.md#csp).
- **Downloads** are refused unless the window has an [`onDownload`](../desktop/downloads.md) handler, or `blockDownloads` is off.
- The page's `window.close()` behaves like the close button, so with `CloseBehavior.HIDE` it hides the window.
- `SecurityPolicy` has three more record components and lost its six-argument constructor. The `with...` methods are unaffected.
- `WebWindow` and `Application` have new methods that an implementation of your own must provide.
- On Windows, form autofill and password-save suggestions are off.

In **0.5.2**, a [Spring Boot](../serving/spring-boot.md#trouble) app reloads a crashed page and ends if the web view is lost. Set
`jolt.window.recover-from-crashes=false` for the earlier behaviour.

**0.5.3** changes nothing that works today. `WindowOptions` gained a `placeholder` component, but the constructor without it is kept.
`WebWindow.isShowingPlaceholder()` is a default method, so your own `WebWindow` implementations still compile.

<a id="slow"></a>

## Slow start-up

<a id="slow-timers"></a>

### Waiting while the window is hidden

A page in a hidden window gets no `requestAnimationFrame` and its timers tick once a second. Tell Java you are
[ready](../start/frontend.md#background) as soon as the content is rendered, not from inside `setTimeout` or `requestAnimationFrame`.

<a id="slow-blank"></a>

### Nothing on screen for a second or more

The web view itself takes that long to start. Since **0.5.3** a [placeholder](../desktop/window-options.md#placeholder) puts the window on screen at
once with a skeleton of the page, and the page behind it runs at full speed. On Windows 11 this brought QueryExe's window up after 1.3 s instead of
4.2 s.

<a id="injected"></a>

### Software that injects DLLs (Windows)

Some audio, lighting and overlay programs load their DLL into every process, which can delay start-up considerably. Since **0.5.2** you can keep them
out where Windows allows it:

```java
AppOptions options = AppOptions.of("com.example.app").withRefuseInjectedCode(true);
```

| Process | With the option |
|---|---|
| Java | Refuses global window hooks, AppInit DLLs, Winsock layered service providers and legacy input method editors. |
| WebView2 network service | Runs in its sandbox. |
| WebView2 browser process | Unchanged: an application cannot restrict it. |

- **Off by default.** Tools that work by hooking into applications (some accessibility, translation and input tools) can no longer load into the Java
  process.
- All processes that share one data directory must use the same setting while they run at the same time, or WebView2 cannot create the second one's
  window.
- The gain depends on what is installed. On one PC with such a DLL, the first window took 53 ms to create instead of 840 ms; a PC without injected code
  should not expect that.
- No effect on Linux.

<a id="debug"></a>

## Looking inside

- Create the window with `.withDevTools(true)` and use Inspect for the console, network and elements of the page.
- Handler exceptions never reach the page by default, only a bare 500 from a `Router` and `code: "internal"` from an `Rpc`; the details are in your
  application log. To show the real message while you develop, use `rpc.onException(Throwable.class, (call, e) -> RpcException.exposing(e))`. For errors
  your app expects, register `rpc.onException` or `router.onException` handlers for them. See [RPC errors](../start/rpc.md#errors).
- A `jolt.call` that is rejected with `not_enabled` means no `Rpc` is attached to that window. Call `rpc.attach(window)` before `loadResources`, so the
  page has it from its first line.
- A rejection with `unknown_method` is a name that no `on(...)` registered: check the spelling, and that the handler is registered on the `Rpc` you
  attached.
- On Linux, `AppOptions.of(id).withQuietNativeLogs(true)` hides GTK's known harmless warnings so real ones stand out.

Still stuck? [Open an issue on GitHub](https://github.com/B077AS/jolt/issues).
