---
title: Loading, closing and crashes
group: Desktop
position: 390
description: Know when a page fails to load or crashes, ask before closing a window, and save work when the computer shuts down.
updated: 2026-12-08
---

Available since **0.5.1**. A window has a life: its page loads or fails to, the process drawing it can crash, the user closes it, and one day the
computer shuts down with unsaved work open. This page shows how Java hears about each of these. Asking the page before closing and replaceable
start-up scripts arrived in **0.5.2**.

All the listeners and handlers on this page run on the **UI thread**, so never block in them. Register them before you load the page.

<a id="load"></a>

## 1. Did the page load?

`onLoad` tells you the page is there, `onLoadFailed` that it is not:

```java
window.onLoad(page -> splash.close());                 // PageLoad: url, httpStatus
window.onLoadFailed(failure -> {                       // LoadFailure: url, reason, httpStatus, detail
    log.warn("{} could not be loaded: {} {}", failure.url(), failure.reason(), failure.detail());
    window.loadHtml(offlinePage);
});
window.loadUrl("http://localhost:5173");
```

- Only the **top-level page** is reported, not frames, `#anchors` or `history.pushState`.
- An answer with a status of 400 or more is a failure (`HTTP_STATUS`), also for your own files, so a wrong `withStartPath` is reported.
- The other reasons are `HOST_NOT_FOUND`, `CONNECTION`, `TIMEOUT`, `CERTIFICATE` and `OTHER`. They are as precise as the web view is: **on Windows a
  port nothing listens on is reported as `OTHER`**. `detail` is for logs.
- These are not failures: navigations the [SecurityPolicy](../reference/security.md) blocked (`onBlocked` hears of those), navigations that became
  [downloads](downloads.md), and loads abandoned for another one. On Windows an aborted connection is reported about a second late.

`window.reload()` loads the current page again.

<a id="crash"></a>

## 2. When the page's process dies

The page runs in a process of its own. If that process crashes, the window goes blank while your Java code carries on. Jolt can load the page again
for you, and tell you what happened:

```java
window.setReloadOnCrash(true);                         // load the page again by itself, at most 3 times a minute
window.onCrash(crash -> log.warn("web page: {}, reloading: {}", crash.reason(), crash.reloading()));
```

| `reason` | Meaning |
|---|---|
| `PROCESS_EXITED` | The page's process ended. Reloading brings it back. |
| `OUT_OF_MEMORY` | Linux: it was ended for using too much memory. Same as above. |
| `UNRESPONSIVE` | Windows: the page is stuck, for example in an endless loop. It may recover. It is never reloaded automatically, and is reported again while it lasts. |
| `WEB_VIEW_LOST` | Windows: the whole web view runtime ended. Close the window and create a new one. |

- Automatic reloading is **off by default** (the [Spring Boot starter](../serving/spring-boot.md#trouble) turns it on).
- Pending `eval` results fail when the process ends.
- A reload shows the document again, but whatever the page held in memory is gone.

<a id="close"></a>

## 3. Asking before closing

`onCloseRequest` lets Java keep a window open. It answers with a `CloseDecision`:

```java
window.onCloseRequest(() -> editor.isSaved() ? CloseDecision.allow() : CloseDecision.cancel());
```

To decide later, hand it a future. The window stays open until the future completes with `true`:

```java
window.onCloseRequest(() -> CloseDecision.when(
        window.eval("!window.hasUnsavedChanges").thenApply("true"::equals)));
```

- It is asked when the **user** closes the window (close button, <kbd>Alt</kbd>+<kbd>F4</kbd>, `jolt.frame.close()`), when the page calls
  `window.close()`, and for `window.requestClose()` from Java.
- `window.close()` and `app.quit()` in Java do **not** ask: they are your own decision. A "Quit" menu entry has to check for unsaved work itself.
- With [`CloseBehavior.HIDE`](tray.md#close-to-tray) the window is only hidden, so nothing is asked.
- A handler that throws, or a future that fails, keeps the window open. Requests made while one is waiting are ignored.
- There is one handler per window. `onCloseRequest(null)` removes it.
- A page that calls `window.close()` while it is still being parsed is sometimes ignored by WebView2.

<a id="ask-page"></a>

## 4. Letting the page decide

Available since **0.5.2**. Usually only the page knows what would be lost. The page registers a handler, and Java asks it:

```js
jolt.onCloseRequest(async (request) => {
  if (!editor.isDirty()) return true;
  request.bringToFront();                       // the window may be hidden (tray) or behind others
  return await askTheUser('Discard changes?');  // only true closes
});
```

```java
window.onCloseRequest(() -> CloseDecision.when(window.askPageToClose()));     // the close button
window.askPageToClose().thenAccept(close -> { if (close) app.quit(); });      // your own "Quit"
```

> [!NOTE]
> Registering the handler in the page is not enough on its own. The close button only reaches it through the `window.onCloseRequest` line in Java.

| The page | `askPageToClose` answers |
|---|---|
| Has no handler, is not trusted, is gone or still loading | `true` |
| Does not respond within 5 seconds, for example an endless loop | `true` |
| Answers `true` | `true` |
| Answers anything else, or the handler throws | `false` |
| Is reloaded, navigates away or crashes while deciding | `false` |

- Once the handler has the question it may take as long as the user needs. A page that hangs cannot keep the window open.
- Asking again while one question is open gives the same answer.
- A page has one handler. Registering another replaces it, and the function `onCloseRequest` returns removes it.

With several windows, ask each of them before quitting:

```java
void quit() {
    var answers = app.windows().stream().map(WebWindow::askPageToClose).toList();
    CompletableFuture.allOf(answers.toArray(CompletableFuture[]::new)).thenRun(() -> {
        if (answers.stream().allMatch(CompletableFuture::join)) app.quit();     // all are done: join does not wait
    });
}
```

<a id="replaced"></a>

## 5. When a page is replaced

A reload, a reloaded crash or a navigation gives the window a new page. If Java keeps things between calls for a page (open files, transactions,
subscriptions), drop them with [`rpc.onPageReplaced`](../start/rpc.md#replaced).

<a id="init-scripts"></a>

## 6. Settings a page reads at start-up

Available since **0.5.2**. `window.addInitScript(script)` runs a script before the page's own, but it cannot be undone. For a script that changes,
such as settings the page reads before its first paint, give it a name. Setting the same name again replaces it, so a reloaded page starts from the
current values:

```java
window.setInitScript("settings", "window.settings = " + gson.toJson(settings) + ";");   // again after every change
window.setInitScript("settings", null);                                                 // remove it
```

- It applies to documents loaded afterwards. The page that is showing is not touched.
- It runs after the scripts registered before it was last set, so do not rely on its place among other init scripts.
- Build the value with a JSON library, never by pasting user text into the script.
- On Linux it needs WebKitGTK 2.32 or newer.

<a id="session-end"></a>

## 7. Sign-out, shutdown and termination

Your app can be ended from outside. `onSessionEnd` is the moment to save recovery copies:

```java
app.onSessionEnd(reason -> documents.saveRecoveryCopies());
```

The listener runs once, on the UI thread, and the process may end **as soon as it returns**. Do the saving right there, quickly, without waiting for
the page, another thread or the user. It cannot stop the ending.

| How the app ends | Reported as |
|---|---|
| Windows sign-out, shutdown or restart | `SIGN_OUT_OR_SHUTDOWN` |
| `SIGTERM`, `SIGINT`, `SIGHUP` (Linux), a console closing, `System.exit` from another thread | `TERMINATION`, then Jolt quits the app |
| `app.quit()`, last window closed | Not reported. Run your own code after `run` returns. |
| `System.exit` on the UI thread, `SIGKILL`, "End process" in Task Manager | Not reported |

On Linux a desktop sign-out is only seen if the desktop ends the process with a signal. In a [Spring Boot](../serving/spring-boot.md#trouble) app the
starter closes the context at this point, so your beans are destroyed as usual.
