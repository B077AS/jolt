---
title: Security
group: Reference
position: 400
description: How the SecurityPolicy keeps untrusted pages away from your Java code: navigation lock, message check, Content-Security-Policy, permissions and more.
updated: 2026-12-08
---

A window's page can call everything you register with `onMessage`, and can ask for files, downloads, windows and permissions. So each window has a
`SecurityPolicy` that decides which pages are trusted. The default, `SecurityPolicy.standard()`, trusts your own content plus origins you list, and
blocks the rest. For most apps that is exactly right and you never touch it.

<a id="idea"></a>

## 1. The idea in one minute

- An **origin** is the scheme, host and port of an address: `http://localhost:5173`, `https://example.com`.
- Content you show with `loadHtml` or `loadResources` is yours and is trusted automatically.
- Everything else is untrusted: a link to another website, a redirect, a frame, a page opened with `loadUrl`. It is blocked unless you add its origin to
  the trusted list.
- Only trusted pages can send messages to `onMessage`, and only trusted pages, from the top-level document, can make [RPC calls](../start/rpc.md#limits)
  with `jolt.call`.

That keeps the usual accident from happening: a link in some email or a bug sends your window to a web page you did not write, and that page starts
calling your Java functions.

<a id="protections"></a>

## 2. Protections

| Protection | When on | Switch |
|---|---|---|
| Navigation lock | Links, redirects, frames and `loadUrl` to an untrusted origin are cancelled | `withLockNavigation` |
| Message check | Messages from an untrusted page never reach `onMessage` | `withRestrictMessages` |
| New windows | `window.open` and `target=_blank` are refused | `withBlockNewWindows` |
| Permissions | Camera, microphone, location and similar are denied | `withDenyPermissions`; allow the microphone or camera for your own pages with `withGrantedPermissions` (section 4) |
| Bridge in frames | `window.jolt` exists only in the top-level page | `withBridgeInSubframes` |
| Terminals | No page can run a shell | [`enableTerminals`](../desktop/terminal.md#security) turns them on for one window |
| Downloads (0.5.1) | Refused unless the window has an [`onDownload`](../desktop/downloads.md) handler | `withBlockDownloads` |
| Content-Security-Policy (0.5.1) | Your pages load nothing from other hosts; with `loadResources`, no inline scripts either (section 5) | `withCspSource`, `withContentSecurityPolicy` |

<a id="configure"></a>

## 3. Configure it

The two things you will actually do are trust an origin (a dev server, a site you control) and react to blocked links:

```java
WindowOptions.defaults().withSecurity(SecurityPolicy.standard().withTrustedOrigins("http://localhost:5173"));
window.setSecurity(window.security().withLockNavigation(false));       // change it any time
window.onBlocked(event -> {                                            // called after something was blocked
    if (event.kind() == BlockedEvent.Kind.NAVIGATION) openInSystemBrowser(event.url());
});
```

A common one is a mail or chat app where clicking a link should open the user's browser, not navigate your window:

```java
window.onBlocked(event -> {
    if (event.kind() == BlockedEvent.Kind.NAVIGATION || event.kind() == BlockedEvent.Kind.NEW_WINDOW) {
        try {
            app.openExternal(URI.create(event.url()));   // only http, https and mailto are opened
        } catch (IllegalArgumentException ignored) { }
    }
});
```

`BlockedEvent.kind()` is one of `NAVIGATION`, `NEW_WINDOW`, `PERMISSION`, `MESSAGE` or (since 0.5.1) `DOWNLOAD`, and `url()` says what was blocked.
`SecurityPolicy.permissive()` turns every protection on this page off, including the download block and the Content-Security-Policy.

<a id="permissions"></a>

## 4. Letting your own pages use the microphone or camera

Available since **0.4.0**. By default every permission a page asks for is refused, so `getUserMedia` fails with `NotAllowedError`. A voice chat, a
recorder or a video call needs the opposite for *its own* pages and nothing else. Grant exactly that:

```java
SecurityPolicy policy = SecurityPolicy.standard()
        .withGrantedPermissions(Permission.MICROPHONE, Permission.CAMERA);

WindowOptions.defaults().withSecurity(policy);
```

- `Permission.MICROPHONE` covers `getUserMedia({ audio: true })`, and `Permission.CAMERA` covers `getUserMedia({ video: true })`. Both also let
  `enumerateDevices()` list device names, and the rest of WebRTC works from there.
- **Only your own content is granted** (what you show with `loadHtml` or `loadResources`), plus origins you trust. Every other permission, and every
  other page, stays refused.
- The operating system can still ask the user or refuse (Windows privacy settings, a Linux portal). Granting is your decision to allow the page; it does
  not bypass the user's.
- On Windows, Jolt answers the request itself and tells WebView2 not to remember the answer, so changing the policy takes effect right away. On Linux it
  turns on WebKitGTK's `enable-media-stream`; a system without the needed symbols keeps refusing.
- **Screen capture** (`getDisplayMedia`) is not covered by this.
- A page can open a [binary channel](../serving/channels.md) to move captured audio or video frames to Java without base64.

<a id="csp"></a>

## 5. Content-Security-Policy

Available since **0.5.1**. A page that can run script can call your Java handlers, so your own content is given a Content-Security-Policy that limits
what injected HTML or script could do. There are two, because the two ways of showing your content need different things:

| Content | Scripts | Everything else |
|---|---|---|
| `loadResources`<br>`SecurityPolicy.DEFAULT_APP_CSP` | Only from your own files: **no inline `<script>`, no `onclick="..."` attributes, no `eval`** | Your files, inline styles, `data:` and `blob:` images, fonts and media, binary channels, WebAssembly |
| `loadHtml`<br>`SecurityPolicy.DEFAULT_HTML_CSP` | Inline scripts and handlers run too; no `eval` | The same |

**Neither loads anything from another host:** CDN scripts, web fonts, remote images and `fetch` to another server are all refused. Pages shown with
`loadUrl`, such as a dev server, are not touched: their server sends their policy.

<a id="csp-write"></a>

### Writing a page that fits

Put scripts in files and attach handlers from there:

```html index.html
<!-- refused with loadResources -->
<button onclick="save()">Save</button>

<!-- works -->
<button id="save">Save</button>
<script type="module" src="app.js"></script>
```

```js app.js
document.getElementById('save').addEventListener('click', save);
```

The web view's console (see [developer tools](../start/frontend.md#devtools)) says what was blocked. `window.eval`, init scripts and Jolt's own page
scripts are not affected.

<a id="csp-loosen"></a>

### Loosen only what you need

Change the policy before loading the page. `withCspSource` and `withoutCspSource` (since **0.5.2**) change one directive of both policies and leave
the rest as it is:

```java
window.setSecurity(window.security().withCspSource("img-src", "https://images.example.com"));
window.setSecurity(window.security().withoutCspSource("script-src", "'wasm-unsafe-eval'"));
window.setSecurity(window.security().withContentSecurityPolicy(null));       // off, for both
```

- A directive the policy does not name starts from the one it falls back to (usually `default-src`). One left empty becomes `'none'`.
- To replace a whole policy, use `withContentSecurityPolicy` for both, or `withAppContentSecurityPolicy` and `withHtmlContentSecurityPolicy` for one.
- An answer from a [RequestHandler](../serving/router.md) that has its own `Content-Security-Policy` header keeps that one.
- A frame made with `srcdoc` inherits the page's policy: a mail body that may show remote images needs `img-src https:` on the page.
- Things that commonly need `'unsafe-eval'`: Vue's runtime template compiler (use a build step) and htmx's `hx-on` and `js:` values.

<a id="csp-local"></a>

### The 127.0.0.1 source

Both policies allow `ws://127.0.0.1:*`, which [binary channels](../serving/channels.md) need. Pop-out windows (`enableOpenWindow`, `jolt.broadcast`),
`jolt.saveAs` and `jolt.notify` are channels too, and so are terminals.

Once a window has a channel, the documents served to it name **that channel's port** instead of `*`, so the page cannot reach other servers on
this computer. A document loaded before the window's first channel keeps the `*`, so that a channel opened later still works: enable what you use
before loading the page. A local server of your own that the page connects to has to be named by its port:

```java
window.setSecurity(window.security().withCspSource("connect-src", "ws://127.0.0.1:8080"));
```

If your app uses none of these features, take the source out:

```java
window.setSecurity(window.security().withoutCspSource("connect-src", "ws://127.0.0.1:*"));
```

- Since 0.5.2, opening a channel under a policy that refuses it logs a warning.
- **On Linux** that source also lets a page send plain HTTP requests to the same address, because the CSP standard matches `http:` with a `ws:`
  source and WebKit follows it. WebView2 refuses them. With the `*` still in place that is every server on `127.0.0.1`.

<a id="rules"></a>

## 6. Rules of thumb

- `loadUrl` to another site is blocked unless you trust its origin.
- Trusting an origin gives that site your handlers. List only sites you control, and still validate every parameter.
- WebView2 reports which frame sent a message; WebKitGTK does not, so on Linux the check uses the top-level page. If you turn the navigation lock off on
  Linux, keep the bridge out of frames (the default).
- In the page, set user-supplied text with `textContent`, never `innerHTML`.
- In Java handlers, treat parameters as untrusted input: check types and ranges, and never build file paths or commands from them without validation.
- Treat data from outside the app the same way: the [clipboard](../desktop/clipboard.md#hostile), [dropped files](../desktop/file-drag-drop.md#safe) and
  [custom links](../desktop/url-schemes.md#safe) are all chosen by someone else.
