---
title: A web page inside JavaFX
group: Reference
position: 420
description: Show a web page as an ordinary JavaFX node with the optional jolt-javafx module, with JavaFX menus and modals over it.
updated: 2026-12-08
---

Available since **0.5.3**. If your application is already written in JavaFX, you can write one part of it (a chat, a dashboard, a rich text area) as a
web page and keep the rest in JavaFX. The optional module `jolt-javafx` gives you `JoltView`, an ordinary JavaFX `Region` that shows a web page.

The page is not in a window of its own. The browser draws off-screen and JavaFX shows its pixels like an image. That is what makes this different from
a web view in a native window, which always draws on top of everything: JavaFX menus, modals, tooltips and animations can sit **over** the page, and
the page can be clipped, faded, rotated or given a transparent background over a JavaFX gradient.

<a id="setup"></a>

## 1. Add it

Add `io.github.b077as:jolt-javafx:{{version}}`. It brings `jolt-core` and both backends; only the one for the current system starts.

```xml pom.xml
<dependency>
  <groupId>io.github.b077as</groupId>
  <artifactId>jolt-javafx</artifactId>
  <version>${jolt.version}</version>
</dependency>
```

- JavaFX itself you add yourself, as in any JavaFX application. It must be **JavaFX 24 or later**.
- Run Java with `--enable-native-access=ALL-UNNAMED`, like any Jolt app.

| System | Needs |
|---|---|
| Windows | Windows 10 1903 or later and the WebView2 Runtime (Windows 11 has it). |
| Linux | GTK 3 and WebKitGTK 4.1 (`libwebkit2gtk-4.1-0`). JavaFX runs on X11, or on XWayland under Wayland. |

<a id="first"></a>

## 2. A first view

Call `JoltFx.configure` once, before the first view. It sets your app id and the folder where the browser keeps cookies, local storage and caches.
Without it the data goes to a `jolt-javafx` folder that every other app that skips this step shares.

```java ChatApp.java
public class ChatApp extends javafx.application.Application {
    @Override
    public void start(Stage stage) {
        JoltFx.configure(AppOptions.of("com.example.chat"));      // once, before the first view

        JoltView chat = new JoltView();
        Rpc rpc = Rpc.create().on("send", Message.class, this::send);
        rpc.attach(chat.page());                                   // page() is a WebWindow
        chat.page().loadResources(AppResources.classpath("ui"), router);

        BorderPane root = new BorderPane(chat);                    // an ordinary node
        stage.setScene(new Scene(root, 1000, 700));
        stage.show();
    }
}
```

- Create and use the view on the JavaFX Application Thread. Its page's methods can be called from any thread.
- `JoltFx.isSupported()` says whether a view can be made on this system. Without a web engine the constructor throws.
- `new JoltView(WindowOptions)` takes options. Only the developer tools, the [security policy](security.md) and the background colour apply to a view.

<a id="page"></a>

## 3. The page is a WebWindow

`view.page()` returns the same `WebWindow` type a window gives you, and it is the same object for the life of the view. What concerns the page works
as it does in a window:

- `loadResources` with a [`Router`](../serving/router.md), `loadHtml`, `eval`, start-up scripts and [messages](../start/messaging.md);
- [`Rpc`](../start/rpc.md) (attach it to `page()`), the [`SecurityPolicy`](security.md) and `onBlocked`;
- [downloads](../desktop/downloads.md), and [load and crash events](../desktop/lifecycle.md);
- `setContextMenu` and `edit(EditCommand)`;
- [terminals](../desktop/terminal.md).

Calls made before the view is in a shown window are queued and applied once it is. What only a window has (title, icon, size, full screen, taskbar,
menu bar, native dialogs) is not there: use the `Stage` the view is in, and JavaFX's `FileChooser`.

```java
chat.makeBackgroundTransparent();   // what is behind the view shows through the page
chat.dispose();                     // closes the page; the node stays in the scene, empty
```

<a id="menus"></a>

## 4. Menus, keyboard and pointer

A right click shows the browser's own menu only in a view created with developer tools. For a menu of your own, give the page a [context menu
provider](../desktop/menus.md#context): its `Menu` is shown as a JavaFX `ContextMenu`, so it looks like the rest of your app.

```java
chat.page().setContextMenu(info -> Menu.of(
        Menu.action("Reply", () -> reply(info.linkUrl())),
        Menu.separator(),
        Menu.action("Copy", () -> chat.page().edit(EditCommand.COPY))));
```

- Pointer, wheel, keyboard and focus go to the page. Clicking the view gives it the keyboard; clicking another JavaFX control takes it away.
- The page's cursor (`cursor: pointer`, text, resize) becomes the view's cursor.
- **Windows:** the system handles typing, so input methods and dead keys work. Shortcut keys the page does not use reach your scene's accelerators, and
  <kbd>Tab</kbd> past the end of the page moves on to the JavaFX controls. A `<select>` list opens as the browser's own drop-down, in the right place.
- **Linux:** `<select>` lists become JavaFX menus, and the page's `title` tooltips become JavaFX tooltips. <kbd>Tab</kbd> stays in the page.

<a id="cost"></a>

## 5. What it costs

- **Memory:** what the browser costs in any window, plus buffers the size of the view.
- **CPU:** every part of the page that changes is copied to JavaFX. A still page costs almost nothing, and a view that is hidden, not in a scene or in a
  minimized window stops drawing and keeps its last pixels.
- **Frame rate:** JavaFX renders at 60 frames a second by default. For a smoother page on a faster screen, run with `-Djavafx.animation.pulse=144` (your
  screen's rate). On Windows 11 the page matched the browser's own pixels at 100%, 125% and 150% scaling, and reached JavaFX at 145 frames a second at
  1920 by 1009.
- **Start:** the first view in a process starts the browser, which takes about a second; later views are quick.

<a id="limits"></a>

## 6. Not supported yet

- Screen readers cannot see the page on Windows (only the JavaFX controls). Linux was not tested.
- Files cannot be dragged into or out of the page: `onFileDrop` and `setFileDragSource` do nothing. Handle drops in JavaFX (`setOnDragDropped`) and pass
  the files to the page through Java.
- Input methods for Chinese, Japanese and Korean are not forwarded on Linux.
- Not yet tried: Windows 10, and on Linux several monitors or fractional scaling.

<a id="how"></a>

## 7. How it works

|  | Windows | Linux |
|---|---|---|
| **The browser** | WebView2 in visual hosting mode | WebKitGTK in a `GtkOffscreenWindow`, on JavaFX's own GTK thread |
| **Pixels** | Captured with `Windows.Graphics.Capture` | The off-screen window's Cairo surface |
| **Into JavaFX** | Only the rectangle that changed is copied into a JavaFX `PixelBuffer` | Only the rectangle that changed is copied into a JavaFX `PixelBuffer` |

Like the rest of Jolt, it is plain Java over the FFM API, with no native code to compile.

<a id="trouble"></a>

## 8. Troubleshooting

| Problem | Try |
|---|---|
| `UnsupportedOperationException` or `JoltException` when creating a view | Check `JoltFx.isSupported()`. Install the WebView2 Runtime on Windows, or `libwebkit2gtk-4.1-0` on Linux. |
| `IllegalStateException` from `JoltFx.configure` | A view was made before it. Call it first, for example at the top of `start`. |
| `IllegalStateException` creating a view | Create views on the JavaFX Application Thread. |
| The page seems stuck at about 60 frames a second | Run with `-Djavafx.animation.pulse=` and your screen's rate. |
