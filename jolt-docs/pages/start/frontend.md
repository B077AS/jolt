---
title: Building the frontend
group: Start
position: 140
description: Put your page in HTML, CSS and JS files and show it: from a folder or a dev server with hot reload while you work, from the jar for release.
updated: 2026-12-08
---

Your page is normal HTML, CSS and JavaScript. The web view is Chromium (WebView2) on Windows and WebKit (WebKitGTK) on Linux, so write for both and,
if you ship on both systems, try your app on both.

The `loadHtml` string from the first page is fine for experiments. Real apps keep the page as separate files, and this page shows how to serve them
while you develop and when you ship.

<a id="files"></a>

## Put the page in files

Create a folder of web files under `src/main/resources`, called `ui` here:

```text
src/main/
  java/com/example/app/MyApp.java
  resources/
    ui/
      index.html
      style.css
      app.js
```

Then serve the folder from the jar:

```java
window.loadResources(AppResources.classpath("ui"));
```

Jolt shows `ui/index.html`. Inside it, use ordinary **relative** links; they just work:

```html index.html
<link rel="stylesheet" href="style.css">
<script type="module" src="app.js"></script>
```

- Separate CSS and JS files, images, fonts and ES modules (`import`) all work.
- Use relative URLs (`style.css`, `img/logo.png`), not ones starting with a host name. Files are served from the web view itself under an address that
  is the same on every run (`https://jolt.localhost` on Windows, `jolt://app` on Linux), and relative URLs are the way to stay independent of it.
- Because that address is stable, `localStorage` and IndexedDB keep their contents between runs.
- No server and no port are involved. Files are read from your jar and handed to the web view.

<a id="development"></a>

## While you develop

You do not want to rebuild a jar to see a CSS change. There are two ways to avoid that.

### Serve a folder from disk

Files are re-read on every request, so reload the page (or restart the window) after you edit:

```java
window.loadResources(AppResources.directory(Path.of("src/main/resources/ui")));
```

### Use your frontend's dev server

If you use a tool such as Vite, point the window at its dev server to get hot reload. The server's address is an origin Jolt does not know yet, so
trust it first; otherwise the navigation is blocked:

```java
window.setSecurity(window.security().withTrustedOrigins("http://localhost:5173"));
window.loadUrl("http://localhost:5173");
```

A convenient pattern is to choose by a system property, so the same code does both:

```java
String devUrl = System.getProperty("ui.url");        // run with -Dui.url=http://localhost:5173
if (devUrl != null) {
    window.setSecurity(window.security().withTrustedOrigins(devUrl));
    window.loadUrl(devUrl);
} else {
    window.loadResources(AppResources.classpath("ui"));
}
```

> [!NOTE]
> PowerShell splits `-Dui.url=...` at the dot. Put the whole argument in quotes: `"-Dui.url=http://localhost:5173"`.

<a id="release"></a>

## For release

Put the built page in `src/main/resources/ui` and serve it from the jar:

```java
window.loadResources(AppResources.classpath("ui"));
```

- If you use a bundler such as Vite, make it emit relative asset URLs (in Vite that is `base: './'`) and send its output folder to
  `src/main/resources/ui`.
- A single self-contained HTML file (Vite with `vite-plugin-singlefile`) can use `loadHtml` instead.

<a id="framework"></a>

## Any framework

React, Vue, Svelte and htmx all work, because to Jolt the page is just a page. For calling Java, `jolt.call` from the [RPC page](rpc.md) is already a
promise-returning function in every page. With TypeScript, `rpc.writeTypeScript(...)` writes the types of your Java methods so the rest of the
frontend gets autocomplete and compile errors for them, with no hand-written wrapper. [Parsel](https://jolt.williamsolari.com/projects#parsel) is a
complete app built this way: a Vue page for the interface, with Java behind it for IMAP and SMTP.

<a id="csp"></a>

## What your page may load

Since **0.5.1**, files shown with `loadResources` run under a [Content-Security-Policy](../reference/security.md#csp):

- Scripts come from your own files. **Inline `<script>`, `onclick="..."` attributes and `eval` do not run.**
- Nothing is loaded from other hosts: bundle your fonts, libraries and images with the app, or [allow the one host you
  need](../reference/security.md#csp-loosen).
- A self-contained file shown with `loadHtml` may use inline scripts, but not `eval` or other hosts.

> [!NOTE]
> A dev server shown with `loadUrl` sends its own policy, so a page can work while you develop and break in the release build. Try the release way of
> loading before you ship, and read the console.

<a id="background"></a>

## Avoiding the white flash

A new window shows its background colour until the page paints. Match your page's colour so there is no white flash on a dark app, and optionally
start the window hidden and show it when the page says it is ready:

```java
WindowOptions options = WindowOptions.defaults()
        .withBackgroundColor(0x0F1117)      // same as your page's background
        .withVisible(false);                // do not show until the page is ready
WebWindow window = app.createWindow(options);
window.onMessage(m -> { if (m.equals("ready")) window.show(); });
```

```js
// last line of your start-up code
jolt.postMessage("ready");
```

Send "ready" as soon as the content is in the page. A page in a hidden window gets no `requestAnimationFrame` at all and its timers tick once a
second, so waiting inside `setTimeout` delays the window by up to a second.

Since **0.5.3** the window does not have to stay empty while the web view starts. Give it a [placeholder](../desktop/window-options.md#placeholder), a
skeleton of your page drawn by the operating system, and the window appears at once. The page then loads at full speed behind it, and can reveal
itself without a message of your own:

```java
WindowOptions options = WindowOptions.defaults()
        .withVisible(false)
        .withPlaceholder(Placeholder.create().withBackgroundColor(0x0F1117));
```

```js
jolt.ready();   // replaces the placeholder with the page
```

If you use [`Rpc`](rpc.md), you could also call `show()` from the handler of your first call. (In a [Spring Boot](../serving/spring-boot.md) app the
starter does this for you: the window stays hidden until the page has loaded.)

<a id="devtools"></a>

## Developer tools

`WindowOptions.defaults().withDevTools(true)`, then right-click and choose Inspect, or call `window.openDevTools()`. You get the console, network and
elements panels of the underlying browser. Turn them off for release builds if you do not want users poking around.

Your page is an app, not a browser tab, so on Windows the browser's own shortcuts are switched off (since 0.3.3): <kbd>Ctrl</kbd>+<kbd>F</kbd> does
not open the find bar, and <kbd>Ctrl</kbd>+<kbd>P</kbd>, <kbd>F5</kbd>, <kbd>Ctrl</kbd>+<kbd>R</kbd>, zoom keys, <kbd>F12</kbd> and
<kbd>Ctrl</kbd>+<kbd>Shift</kbd>+<kbd>I</kbd> do nothing. With developer tools on, Inspect in the context menu still works. If you want a find box or
a reload key, build it in the page. Zooming was removed in 0.3.3 as well.

Since 0.5.1 the Windows web view also no longer offers saved addresses, emails or card data in form fields, and no longer offers to save passwords.
Linux has no such feature. To keep a login, see [Saving passwords and tokens](../reference/credentials.md).

Next: [a small app that puts it all together](tutorial.md).
