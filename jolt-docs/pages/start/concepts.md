---
title: How Jolt works
group: Start
position: 110
description: The few ideas behind every Jolt app in plain terms: application, window, the UI thread, and the ways to show a page and talk to it.
updated: 2026-12-08
---

You can build a lot with Jolt knowing only five ideas. This page explains them in plain terms, with no code you have to type. Later pages go deep on
each one.

<a id="picture"></a>

## The big picture

```text
 one process (your Java app)
+---------------------------------------------------+
|  Your Java code                                   |
|    Application  ->  WebWindow  <---- messages ----+--+
|                        |                          |  |
|                  native window                    |  |
|                +----------------+                 |  |
|                |    web view    |  your page      |  |
|                | (WebView2 or   | (HTML/CSS/JS) <-+--+
|                |  WebKitGTK)    |                 |
|                +----------------+                 |
+---------------------------------------------------+
```

Your Java code, the window and the page all live in **one process**. There is no separate server to start and no ports to pick. The page is drawn by
the web view that comes with the operating system: WebView2 (Chromium) on Windows and WebKitGTK on Linux.

<a id="application"></a>

## Application: the program

An `Application` is your running program. You create one, call `run`, and it stays in that call until the app ends. Only one application can run per
process.

- `Application.create(AppOptions.of("com.example.app"))` builds it. The id should be unique to your app; Jolt uses it for the data folder, notifications
  and the autostart entry.
- `app.run(() -> { ... })` runs the event loop. The function runs once at the start: create your windows there.
- The app ends when the last window closes (the default) or when something calls `app.quit()`.

<a id="window"></a>

## WebWindow: one window with one page

Each `app.createWindow(options)` gives you a `WebWindow`. You configure it with `WindowOptions` (title, size, icon and more), tell it what to show,
and exchange messages with its page. You can open as many windows as you like.

<a id="show"></a>

## Three ways to show a page

| Method | Use it when |
|---|---|
| `loadHtml(String)` | You have a small page as a string. Good for first experiments and tiny tools. |
| `loadResources(AppResources)` | Your page is real files: `index.html`, CSS, JavaScript, images. This is the normal choice, both while developing (files from a folder) and when shipping (files inside your jar). |
| `loadUrl(String)` | You want to show a web address, most often your frontend's dev server (such as Vite) while you work. Other sites are blocked unless you trust them. |

A page shown with the first two may only load what ships with your app, and with `loadResources` its scripts must be in their own files. That is the
default [Content-Security-Policy](../reference/security.md#csp), which you can loosen.

<a id="talking"></a>

## Four ways for Java and the page to talk

| Way | What it is | Good for |
|---|---|---|
| **Messages** | `jolt.postMessage` / `window.onMessage` and back. Text in both directions, either side can start. | Simple notes between the two sides; the layer everything else is built on. |
| **RPC** | The page calls a Java function with `jolt.call` and gets a promise; Java pushes events with `rpc.emit`, and a method can stream many results. | Almost every app: "load the notes", "save this", "export with progress". |
| **Requests** | The page makes normal `fetch` calls, form posts or htmx requests; a Java handler answers them. | Apps built like a small website; server-style pages and JSON APIs. |
| **Channels** | A named two-way pipe for bytes. | Large or binary data: images, video frames, files. |

Start with messages to see how the two sides connect, then use RPC for the app itself. Requests and channels are there when you need them. If your
Java side is already a Spring Boot application, [the starter](../serving/spring-boot.md) wires RPC to your beans for you.

<a id="ui-thread"></a>

## The UI thread

A window system works on one thread, called the **UI thread**. `app.run` makes the thread that calls it the UI thread. Two rules cover nearly
everything:

1. **Every method of `Application` and `WebWindow` is safe to call from any thread.** Jolt moves the call to the UI thread for you.
2. **Never block the UI thread.** Message listeners and the `run` callback run on it. If one of them waits (a slow query, a network call, `.get()` on a
   future), the whole window freezes. Do slow work on another thread and send the answer when it is ready.

The listeners for a window's life run there too: a page that failed to load or crashed, a user closing the window, a download, a computer shutting
down. See [Loading, closing and crashes](../desktop/lifecycle.md).

When you need to run something on the UI thread yourself, use `app.dispatch(Runnable)`, or `app.submit(supplier)` to get the result back as a future.
`app.isUiThread()` tells you where you are.

## Trust

Whatever your page can do, it can ask your Java code to do through messages. So every window has a `SecurityPolicy`: by default the window only shows
your own content and origins you list, and only those can send messages to Java. You do not have to configure anything to be safe in the common case;
[the security page](../reference/security.md) explains the switches.

<a id="vocab"></a>

## Words used in these docs

| Term | Meaning |
|---|---|
| Web view | The part of the window that draws a web page, supplied by the operating system. |
| Backend | The Jolt module for one operating system (`jolt-win32`, `jolt-linux`). |
| Bridge | The `jolt` object in the page together with `onMessage`/`postMessage` in Java. |
| Origin | The scheme, host and port of a page address, such as `http://localhost:5173`. The security policy trusts origins. |
| Handler | Java code that answers a request the page makes to your app. |

Next: [messaging between Java and the page](messaging.md), and then [RPC](rpc.md).
