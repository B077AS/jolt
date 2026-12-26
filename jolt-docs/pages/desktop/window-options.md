---
title: Window look and placement
group: Desktop
position: 360
description: Set size, icon, theme and start position of a window, then draw your own title bar, go full screen and get Windows 11 snap layouts.
updated: 2026-12-08
---

The operating system draws the window's frame, title bar and icon, so you set them from Java, either when you create the window or later. This page
goes from the options every app sets, to controlling where and when the window appears, to drawing your own title bar, either from scratch or with the
ready-made one, and finally to full screen and Windows 11 snap layouts.

<a id="basics"></a>

## 1. The basics

`WindowOptions` is immutable: start from `defaults()` (title "Jolt", 1024 by 720) and chain `with...` calls, each of which returns a changed copy.

```java
WebWindow window = app.createWindow(WindowOptions.defaults()
        .withTitle("Parsel")
        .withSize(1200, 780)
        .withMinSize(600, 400)               // smallest size the user can drag to
        .withIcon(iconBytes));               // multi-size .ico (best) or PNG
```

Most of these can also be changed on a live window: `window.setTitle(...)`, `setSize(w, h)`, `setIcon(bytes)`.

Load the icon from your resources, for example:

```java
byte[] iconBytes;
try (InputStream in = MyApp.class.getResourceAsStream("/icon.ico")) {
    iconBytes = in.readAllBytes();
}
```

- Use an `.ico` with 16, 24, 32, 48 and 256 px images: Windows picks the matching size instead of scaling one bitmap. On Linux the largest image is
  used.

<a id="options"></a>

## 2. Colours and theme

If your app is dark, tell the window, so its title bar matches and nothing flashes white while the page loads:

```java
WindowOptions options = WindowOptions.defaults()
        .withTitleBarScheme(ColorScheme.DARK)    // or LIGHT
        .withBackgroundColor(0x0F1117);          // behind the page until it paints: no white flash

window.setTitleBarColors(0xF4F5FA, 0x1A1D29);    // exact colours (background, text), Windows 11 only
```

<a id="placement"></a>

## 3. Where and when the window appears

```java
WindowOptions options = WindowOptions.defaults()
        .withMaximized(false)
        .withCentered(true)                      // the default
        .withVisible(false);                     // call window.show() when the page is ready

window.maximize(); window.restore(); window.isMaximized();
window.hide(); window.show(); window.minimize(); window.isMinimized();
```

- Start hidden and call `show()` when the page sends "ready", so the window appears with its content already drawn (see [Building the
  frontend](../start/frontend.md)). To show something while the page loads, add a [placeholder](#placeholder).
- On Wayland the compositor decides placement, so `withCentered` is ignored and the icon comes from the app's `.desktop` file. Jolt names the process
  after your app id, which is what lets the compositor find it.
- On Wayland there is no signal when a window is minimized, so Jolt records the minimize itself: `isMinimized()` is `true` after `minimize()` and goes
  back to `false` when the window gets the keyboard focus again (fixed in 0.4.1).
- `AppOptions.of(id).withQuietNativeLogs(true)` hides GTK's known harmless warnings on Linux.
- On Windows a window opens in front even if you clicked into another program while your app was starting (fixed in 0.5.1).

<a id="placeholder"></a>

### A placeholder while the page starts

Available since **0.5.3**. The web view takes a second or more to start, and a hidden window shows nothing until then. A `Placeholder` is drawn by the
operating system instead, so the window appears a fraction of a second after the program starts, showing a skeleton of your page while the real one
loads behind it:

```java
int panel = 0x2B2D30;
Placeholder skeleton = Placeholder.create()
        .withBackgroundColor(0x1E1F22)
        .withBlock(Placeholder.Block.of(panel).left(0).top(0).right(0).height(48))               // title bar
        .withBlock(Placeholder.Block.of(panel).left(0).top(48).bottom(0).width(240))             // side bar
        .withBlock(Placeholder.Block.of(panel).left(264).top(72).right(24).height(32).radius(6)) // a row
        .withImage(logoPng, Placeholder.ImageFit.CENTER);

WebWindow window = app.createWindow(WindowOptions.defaults()
        .withVisible(false)                  // a placeholder needs a window created hidden
        .withPlaceholder(skeleton));
```

The page takes the placeholder's place at the first of these:

- `window.show()` from Java, so code that already shows a hidden window when its page is ready keeps working unchanged;
- `jolt.ready()` from the page, as soon as its content is drawn;
- the reveal timeout, 10 seconds unless changed with `withRevealTimeout(Duration)` (`Duration.ZERO` for no limit), so a page that fails to load is not
  hidden for ever.

```js
// last line of your start-up code
jolt.ready();
```

What a placeholder is made of:

- **A background colour**, `withBackgroundColor(0xRRGGBB)`. Without one, the window's `withBackgroundColor` is used, or white.
- **Blocks**, placed like absolutely positioned CSS boxes: give the distances from the edges it is tied to and, along an axis tied to one edge only, its
  size. `left` and `right` stretch it, `left` and `width` pin it to the left, only `width` centres it. So the same skeleton fits a maximized window and
  a small one. `Block.at(x, y, width, height, rgb)` is a fixed box, and `radius` rounds the corners. Later blocks are drawn over earlier ones.
- **A picture** over the blocks, such as a logo or a screenshot of the page: `withImage(png, fit)` with `CENTER`, `CONTAIN`, `COVER` or `STRETCH`. For a
  picture drawn for 200% displays, use `withImage(png, ImageFit.CENTER, 2)`. It must be an ordinary 8-bit RGB or RGBA PNG, not interlaced (what editors
  save by default); others are refused with an `IllegalArgumentException`.
- **A gentle pulse** of the blocks and the "starting" pointer, both on by default: `withPulse(false)`, `withBusyCursor(false)`.

Sizes are logical pixels, like CSS pixels, so the blocks can mirror the page's layout.

- The page loads as if it were already shown: its timers and animation frames run at full speed, unlike in a hidden window.
- While the placeholder is up, `window.isVisible()` is `false` and `window.isShowingPlaceholder()` is `true`. The page cannot be clicked or typed into
  yet. `show()` does not pull the window to the front a second time.
- A window created visible ignores its placeholder.
- On Windows a [frameless](#frameless) window can be moved by dragging its placeholder.
- Measured on Windows 11, from the program's start: a test page's first pixels after 0.35 s instead of 1.5 s, and QueryExe's window after 1.3 s instead
  of 4.2 s.
- Tested on Windows 11 and on Linux (KDE Plasma, Wayland and X11). Not yet checked on Windows 10.
- `WindowOptions` gained a component `placeholder` (last). The constructor without it is kept, so existing code compiles unchanged.

<a id="fixed-size"></a>

### A window that cannot be resized

Available since **0.4.2**. A login box, a small tool or a dialog looks wrong when the user can stretch it. `withResizable(false)` keeps the window at
the size it was created with:

```java
WebWindow window = app.createWindow(WindowOptions.defaults()
        .withSize(420, 560)
        .withResizable(false));
```

- There is no sizing border and no maximize box. `maximized`, `minWidth` and `minHeight` are ignored, `window.maximize()` does nothing, and Size and
  Maximize in the system menu (<kbd>Alt</kbd>+<kbd>Space</kbd>) are refused. Minimize and [full screen](#fullscreen) still work.
- A [frameless](#frameless) window gets no resize handles, and the [title bar kit](#titlebar) leaves out its maximize button. `<html>` gets a
  `data-jolt-not-resizable` attribute, so a title bar of your own can hide its maximize button with CSS.
- `WindowOptions` gained a component `resizable` (last, default `true`). Only code that calls its canonical constructor directly must pass it. The
  `with...` methods are unaffected. In a [Spring Boot](../serving/spring-boot.md) app the setting is `jolt.window.resizable=false`.
- Tested on Windows, and on Linux under X11 and Wayland. Not checked: how a fixed-size window looks on Windows 10.

<a id="frameless"></a>

## 4. Frameless windows

Available since **0.3.0**. `WindowOptions.defaults().withFrameless(true)` removes the operating system's title bar and border, so the page draws its
own. That gives you full control of the look, at the price of providing the title bar's behaviour yourself:

```html
<header data-jolt-drag>                       <!-- drag here to move the window; double-click maximizes or restores -->
  <span>Parsel</span>
  <button id="minimize">–</button>
  <button id="maximize">☐</button>
  <button id="quit">✕</button>
</header>
<script type="module" src="titlebar.js"></script>
```

```js titlebar.js
const on = (id, action) => document.getElementById(id).addEventListener('click', action);
on('minimize', () => jolt.frame.minimize());
on('maximize', () => jolt.frame.toggleMaximize());
on('quit',     () => jolt.frame.close());
```

- `data-jolt-drag` marks the draggable area. Buttons, links and form fields inside it keep working; add `data-jolt-no-drag` to exclude anything else.
  (CSS `app-region: drag` is not used, because WebKitGTK does not support it.)
- The window can be resized from thin invisible handles along its edges and corners, which Jolt adds to the page.
- `jolt.frame.close()` closes the window as the close button would, so `setCloseBehavior(HIDE)` and [`onCloseRequest`](lifecycle.md#close) apply to it
  too. Before 0.5.1 it destroyed a window set to `HIDE`.
- On Windows the window keeps its sizing frame, which lets Windows draw the shadow and snap it (Win+arrows). Linux snaps as your window manager does.
- On KDE Plasma under Wayland, frameless windows got a title bar and border from the compositor before 0.5.3. GNOME was never affected.
- Frame commands only work on windows created `frameless`, and only for pages the [SecurityPolicy](../reference/security.md) trusts.
- This works with `loadHtml` and `loadResources` alike. Attach click handlers from a script file as above: `onclick` attributes only run with `loadHtml`
  ([Content-Security-Policy](../reference/security.md#csp)).

<a id="titlebar"></a>

## 5. A ready-made title bar

Available since **0.4.0**. Writing the buttons yourself (section 4) gives total control, but most apps just want working minimize, maximize and close
buttons in their own colours. Mark any element with `data-jolt-titlebar` and Jolt does the rest:

```html
<style>
  header { display: flex; align-items: center; height: 32px; padding-left: 12px;
           background: #161616; color: #ddd;
           --jolt-caption-hover-bg: #2a2a2a;      /* hover colour of minimize and maximize */
           --jolt-close-hover-bg: #e5484d;        /* the close button; red by default */
           --jolt-maximize-fg: #7aa2f7; }         /* one button on its own */
</style>
<header data-jolt-titlebar><span>Parsel</span></header>
```

- The bar **moves the window**, and the **minimize, maximize/restore and close** buttons are added at its right end. Make the bar `display: flex` so
  your own content and the buttons sit side by side.
- For a dialog that should only have a close button, use `data-jolt-titlebar="close"`.
- The buttons live in a **shadow root**, so your page CSS cannot break them by accident. You style them through the custom properties below.
- Your own markup with `jolt.frame.minimize()` and friends keeps working as before; the kit is optional.

| Custom property | Sets |
|---|---|
| `--jolt-caption-fg`, `--jolt-caption-bg` | Icon and background colour of all buttons. |
| `--jolt-caption-hover-fg`, `--jolt-caption-hover-bg` | Colours while the pointer is over a button. |
| `--jolt-caption-active-fg`, `--jolt-caption-active-bg` | Colours while a button is pressed. |
| `--jolt-caption-width` | Width of each button (default 46px). |
| `--jolt-caption-icon` | Size of the icon (default 10px). |
| `--jolt-caption-inactive-opacity` | How faded the buttons are while the window is not in front (default .55). |
| `--jolt-minimize-*`, `--jolt-maximize-*`, `--jolt-close-*` | The same fg, bg, hover and active set for one button. The specific one wins over `--jolt-caption-*`. |

Because these are ordinary custom properties, a light and a dark theme is a few lines in a `prefers-color-scheme` rule.

<a id="state"></a>

## 6. The page knows its window's state

Available since **0.4.0**. A custom title bar has to look different when the window is maximized (no rounded corners) or not in front (dimmed). Jolt
keeps these attributes on `<html>` up to date, with or without the kit:

| Attribute | Present when |
|---|---|
| `data-jolt-maximized` | The window is maximized. |
| `data-jolt-inactive` | The window is not the one in front. |
| `data-jolt-fullscreen` | The window is full screen (next section). |
| `data-jolt-platform="windows"` or `"linux"` | Always, so you can style per system. |

```html
<style>
  header { border-radius: 8px 8px 0 0; }
  html[data-jolt-maximized] header { border-radius: 0; }       /* square corners when maximized */
  html[data-jolt-inactive] header { opacity: .7; }             /* dim when not in front */
</style>
```

From script, ask or subscribe:

```js
jolt.frame.isMaximized();                    // true or false
jolt.frame.isFocused();
const stop = jolt.frame.onChange(({ maximized, focused, fullscreen }) => {
  maximizeIcon.textContent = maximized ? 'restore' : 'maximize';
});
// stop();   // stop listening
```

<a id="fullscreen"></a>

## 7. Full screen

Available since **0.4.0**. A video player, a presentation or a game wants the whole screen, with no title bar, border or taskbar. The browser's
<kbd>F11</kbd> stays disabled in a Jolt window, so this is how you do it:

```java
window.setFullscreen(true);
window.isFullscreen();            // updated on the UI thread: right after setFullscreen it may still say the old value
window.setFullscreen(false);      // back to the size, position and maximized state it had
```

A frameless page can do the same itself:

```js
jolt.frame.setFullscreen(true);
jolt.frame.toggleFullscreen();
jolt.frame.isFullscreen();
```

- While it is on, `<html>` has `data-jolt-fullscreen` and the resize handles are hidden. Use the attribute to hide your own title bar:
  `html[data-jolt-fullscreen] header { display: none }`.
- A window that is still hidden (`withVisible(false)`) is full screen when first shown.
- **Windows** places the window over the monitor, taskbar included. **Linux** uses `gtk_window_fullscreen`, which needs a window manager or compositor
  that honours it.
- Give the user a way out, for example a key such as <kbd>Esc</kbd> that leaves full screen.
- **Interface change in 0.4.0:** `WebWindow` gained two abstract methods, `setFullscreen` and `isFullscreen`. Only code that implements `WebWindow`
  itself is affected.

<a id="snap"></a>

## 8. Windows 11 snap layouts and the window menu

Available since **0.4.0**. On Windows 11, resting the pointer on a maximize button shows the *snap layouts* flyout. A web page cannot do that on its
own, because Windows only shows it over a native maximize button. Jolt makes it work for yours:

```html
<button id="maximize" data-jolt-maximize>☐</button>     <!-- click handler as in section 4 -->

<style>
  [data-jolt-maximize]:hover,
  [data-jolt-maximize][data-jolt-hover] { background: #2a2a2a; }     /* style hover both ways */
  [data-jolt-maximize][data-jolt-pressed] { background: #3a3a3a; }
</style>
```

- The kit's maximize button does all this by itself. For your own button, mark the element with `data-jolt-maximize`.
- Jolt reports the button's position to the window, which puts a nearly invisible child window over it that answers like a native maximize button. The
  page then no longer receives the pointer over that spot, so Jolt sets `data-jolt-hover` and `data-jolt-pressed` on your element instead. **Style
  both** `:hover` and `[data-jolt-hover]`, or the button looks dead on Windows 11.
- Clicks still maximize through the window itself.
- On **Windows 10 and Linux** nothing is added and the button is an ordinary button. Linux has no snap layouts.

Also on Windows, **right-clicking a title bar** (a `data-jolt-drag` or `data-jolt-titlebar` area) opens the system window menu: Restore, Move, Size,
Minimize, Maximize, Close. `jolt.frame.menu()` opens it from code, for example from an icon in the corner. Frameless windows are also rounded
explicitly on Windows 11. Linux has no window menu on right click, and whether frameless windows get a shadow or rounded corners there depends on the
window manager.
