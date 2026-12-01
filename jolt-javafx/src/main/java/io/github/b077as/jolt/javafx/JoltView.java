package io.github.b077as.jolt.javafx;

import io.github.b077as.jolt.Menu;
import io.github.b077as.jolt.WebWindow;
import io.github.b077as.jolt.WindowOptions;
import io.github.b077as.jolt.javafx.internal.KeyNames;
import io.github.b077as.jolt.javafx.internal.Menus;
import io.github.b077as.jolt.javafx.internal.NativeWindows;
import io.github.b077as.jolt.javafx.internal.Surface;
import io.github.b077as.jolt.spi.EmbeddedView;
import io.github.b077as.jolt.spi.EmbeddingHost;
import io.github.b077as.jolt.spi.PointerCursor;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.event.Event;
import javafx.geometry.BoundingBox;
import javafx.geometry.Bounds;
import javafx.scene.Cursor;
import javafx.scene.Scene;
import javafx.scene.TraversalDirection;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tooltip;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A web page as a JavaFX node. It is an ordinary {@link Region}: put it in a layout, give it a size, clip it, fade it, put other nodes
 * over it. JavaFX menus, modals, tooltips and drag handles work over a page exactly as over any other node, because the page is not in a
 * window of its own: the browser draws off-screen, and its pixels are shown by JavaFX like an image. Mouse, wheel, keyboard and focus
 * go to the page as they would in a browser.
 *
 * <pre>{@code
 * JoltView chat = new JoltView();
 * chat.page().loadResources(AppResources.fromClasspath("/ui"), router);   // everything of Jolt's WebWindow works
 * Rpc rpc = Rpc.create(); rpc.on("send", ...); rpc.attach(chat.page());
 * root.setCenter(chat);
 * }</pre>
 *
 * <p>The {@linkplain #page() page} is a {@link WebWindow} for what concerns the page: {@code loadResources}, {@code loadHtml},
 * {@code eval}, scripts, messages, {@code Rpc}, the security policy, downloads, load and crash events. Calls made before the view is in a
 * shown window are queued and applied once it is. What only a window has (title, icon, size, full screen) is not there: use the
 * {@link Stage} the view is in.
 *
 * <p>A right click shows the browser's own context menu only in a view created with {@link WindowOptions#devTools()}; to show a menu of
 * the application's, give the page a {@code ContextMenuProvider}: its {@link Menu} is shown as a JavaFX {@link ContextMenu}. Drop-down
 * lists of the page are the browser's own pop-ups on Windows and JavaFX menus on Linux.
 *
 * <p>The view must be created and used on the JavaFX Application Thread (the page's methods may be called from any thread). Call
 * {@link JoltFx#configure} before the first one. It needs JavaFX 24 or later.
 */
public class JoltView extends Region {

    private final EmbeddedView view;
    private final ImageView image = new ImageView();
    private final Surface surface = new Surface(image);
    private final Host host = new Host();
    private final AtomicBoolean framePending = new AtomicBoolean();
    private final AtomicBoolean layoutPending = new AtomicBoolean();
    private final ChangeListener<Object> refresh = (observable, before, after) -> scheduleRefresh();
    private Window window;
    private long attachedHandle;
    private Window handleWindow;
    private int attempts;
    /** The pointer went out of the view while a button was held (a drag that carries on outside). */
    private boolean leftWhileHeld;
    private static final int MAX_ATTEMPTS = 100;
    private static final System.Logger LOG = System.getLogger("io.github.b077as.jolt.javafx");
    private double scale = 1;
    private ContextMenu popup;
    private Tooltip tooltip;
    private boolean disposed;

    /** A view with the default {@link WindowOptions}: no developer tools, the default security policy. */
    public JoltView() {
        this(WindowOptions.defaults());
    }

    /**
     * A view with these options; of them the {@linkplain WindowOptions#devTools() developer tools}, the
     * {@linkplain WindowOptions#security() security policy} and the {@linkplain WindowOptions#backgroundRgb() background colour} count.
     *
     * @throws IllegalStateException if not called on the JavaFX Application Thread
     * @throws io.github.b077as.jolt.JoltException if no backend fits this system (the web engine is not installed)
     * @throws UnsupportedOperationException if the backend cannot show a web view inside a JavaFX window; see {@link JoltFx#isSupported()}
     */
    public JoltView(WindowOptions options) {
        java.util.Objects.requireNonNull(options, "options");
        if (!Platform.isFxApplicationThread()) {
            throw new IllegalStateException("a JoltView must be created on the JavaFX Application Thread");
        }
        this.view = JoltFx.platform().createEmbeddedView(JoltFx.options(), options, host);
        this.view.setActive(false); // until it is in a shown window
        image.setManaged(false);
        image.setSmooth(false);
        image.setMouseTransparent(true);
        getChildren().add(image);
        setFocusTraversable(true);
        surface.resize(1, 1, 1);

        sceneProperty().addListener((o, before, after) -> sceneChanged(after));
        visibleProperty().addListener(refresh);
        localToSceneTransformProperty().addListener(refresh);
        focusedProperty().addListener((o, was, is) -> view.focusChanged(is));
        installInput();
        view.onClosed(() -> Platform.runLater(this::released));
    }

    /**
     * The web page of this view, as a {@link WebWindow}: load content, run scripts, exchange messages, attach an {@code Rpc}. It is the same
     * object for the life of the view, so it can be used before the view is shown.
     */
    public WebWindow page() {
        return view;
    }

    /**
     * Makes the page's own background transparent, so whatever is behind the view in the scene shows through the parts of the page that
     * have no background of their own (and through semi-transparent ones). Opaque is the default.
     */
    public void makeBackgroundTransparent() {
        view.makeBackgroundTransparent();
    }

    /** Closes the page and frees what it holds. The view stays in the scene, empty; take it out of the layout yourself. */
    public void dispose() {
        if (!disposed) {
            view.close();
        }
    }

    /** Whether {@link #dispose()} has taken effect, or the page closed itself. */
    public boolean isDisposed() {
        return disposed;
    }

    private void released() {
        disposed = true;
        hidePopup();
        if (window != null) {
            unwatch(window);
            window = null;
        }
    }

    /** The backend view, for the tests of this module. */
    EmbeddedView backend() {
        return view;
    }

    /** The pixels, for the tests of this module. */
    Surface surface() {
        return surface;
    }

    // ---- scene, window, where the view is ----

    private void sceneChanged(Scene scene) {
        if (window != null) {
            unwatch(window);
            window = null;
        }
        if (scene != null) {
            scene.windowProperty().addListener((o, before, after) -> windowChanged(after));
            windowChanged(scene.getWindow());
        } else {
            refreshNow();
        }
    }

    private void windowChanged(Window next) {
        if (window != null) {
            unwatch(window);
        }
        window = next;
        if (next != null) {
            next.showingProperty().addListener(refresh);
            next.xProperty().addListener(refresh);
            next.yProperty().addListener(refresh);
            next.widthProperty().addListener(refresh);
            next.heightProperty().addListener(refresh);
            next.outputScaleXProperty().addListener(refresh);
            if (next instanceof Stage stage) {
                stage.iconifiedProperty().addListener(refresh);
            }
        }
        refreshNow();
    }

    private void unwatch(Window old) {
        old.showingProperty().removeListener(refresh);
        old.xProperty().removeListener(refresh);
        old.yProperty().removeListener(refresh);
        old.widthProperty().removeListener(refresh);
        old.heightProperty().removeListener(refresh);
        old.outputScaleXProperty().removeListener(refresh);
        if (old instanceof Stage stage) {
            stage.iconifiedProperty().removeListener(refresh);
        }
    }

    /** A native window moves after the property that says so changes: the view is told on the next turn, when it has. */
    private void scheduleRefresh() {
        if (layoutPending.compareAndSet(false, true)) {
            Platform.runLater(() -> {
                layoutPending.set(false);
                refreshNow();
            });
        }
    }

    private void refreshNow() {
        if (disposed) {
            return;
        }
        Scene scene = getScene();
        boolean shown = scene != null && window != null && window.isShowing() && isVisible()
                && !(window instanceof Stage stage && stage.isIconified());
        scale = window == null ? 1.0 : window.getOutputScaleX();
        if (shown && (attachedHandle == 0 || handleWindow != window)) { // the handle of a window does not change while it is open
            long handle = NativeWindows.of(window, scene, JoltFx.platform());
            if (handle != 0) {
                handleWindow = window;
                attempts = 0;
                if (handle != attachedHandle) {
                    attachedHandle = handle;
                    host.handle = handle;
                    view.attach();
                }
            } else if (attempts++ < MAX_ATTEMPTS) {
                // the native window may not be there yet in the instant the stage shows: look again shortly
                PauseTransition wait = new PauseTransition(Duration.millis(100));
                wait.setOnFinished(e -> scheduleRefresh());
                wait.play();
            } else if (attempts == MAX_ATTEMPTS + 1) {
                LOG.log(System.Logger.Level.WARNING, "the native window of this JavaFX window was not found: the view cannot start");
            }
        }
        updateLayout();
        view.setActive(shown);
    }

    @Override
    protected void layoutChildren() {
        image.relocate(0, 0);
        updateLayout();
    }

    private void updateLayout() {
        if (disposed || getScene() == null) {
            return;
        }
        Bounds bounds = localToScene(new BoundingBox(0, 0, getWidth(), getHeight()));
        int x = (int) Math.round(bounds.getMinX() * scale), y = (int) Math.round(bounds.getMinY() * scale);
        int width = Math.max(1, (int) Math.round(getWidth() * scale)), height = Math.max(1, (int) Math.round(getHeight() * scale));
        surface.resize(width, height, scale);
        view.layout(x, y, width, height, scale);
    }

    private void present() {
        framePending.set(false);
        if (!disposed) {
            surface.present(view);
        }
    }

    // ---- input ----

    private double px(double logical) {
        return logical * scale;
    }

    private int modifiers(MouseEvent e) {
        return (e.isShiftDown() ? EmbeddedView.SHIFT : 0) | (e.isControlDown() ? EmbeddedView.CTRL : 0) | (e.isAltDown() ? EmbeddedView.ALT : 0)
                | (e.isMetaDown() ? EmbeddedView.META : 0) | (e.isPrimaryButtonDown() ? EmbeddedView.BUTTON_PRIMARY : 0)
                | (e.isMiddleButtonDown() ? EmbeddedView.BUTTON_MIDDLE : 0) | (e.isSecondaryButtonDown() ? EmbeddedView.BUTTON_SECONDARY : 0);
    }

    private static int modifiers(KeyEvent e) {
        return (e.isShiftDown() ? EmbeddedView.SHIFT : 0) | (e.isControlDown() ? EmbeddedView.CTRL : 0) | (e.isAltDown() ? EmbeddedView.ALT : 0)
                | (e.isMetaDown() ? EmbeddedView.META : 0);
    }

    private void installInput() {
        addEventHandler(MouseEvent.MOUSE_MOVED, e -> view.pointerMoved((int) Math.round(px(e.getX())), (int) Math.round(px(e.getY())), modifiers(e)));
        addEventHandler(MouseEvent.MOUSE_DRAGGED, e -> view.pointerMoved((int) Math.round(px(e.getX())), (int) Math.round(px(e.getY())), modifiers(e)));
        addEventHandler(MouseEvent.MOUSE_ENTERED, e -> leftWhileHeld = false);
        addEventHandler(MouseEvent.MOUSE_EXITED, e -> {
            if (e.isPrimaryButtonDown() || e.isSecondaryButtonDown() || e.isMiddleButtonDown()) {
                // A drag (selecting text, dragging a scrollbar) that goes out of the view goes on: JavaFX keeps sending the drags to the node
                // that was pressed, and the page must not be told the pointer left, or it ends the drag. It hears of it on release.
                leftWhileHeld = true;
                return;
            }
            view.pointerExited();
        });
        addEventHandler(MouseEvent.MOUSE_PRESSED, e -> {
            requestFocus();
            EmbeddedView.Button button = buttonOf(e.getButton());
            if (button != null) {
                view.pointerButton(button, true, e.getClickCount(), (int) Math.round(px(e.getX())), (int) Math.round(px(e.getY())), modifiers(e));
            }
            e.consume();
        });
        addEventHandler(MouseEvent.MOUSE_RELEASED, e -> {
            EmbeddedView.Button button = buttonOf(e.getButton());
            if (button != null) {
                view.pointerButton(button, false, 1, (int) Math.round(px(e.getX())), (int) Math.round(px(e.getY())), modifiers(e));
            }
            if (leftWhileHeld || e.getX() < 0 || e.getY() < 0 || e.getX() > getWidth() || e.getY() > getHeight()) {
                leftWhileHeld = false;
                view.pointerExited(); // the button went up outside the view: now the pointer has left
            }
            e.consume();
        });
        addEventHandler(ScrollEvent.SCROLL, e -> {
            int mods = (e.isShiftDown() ? EmbeddedView.SHIFT : 0) | (e.isControlDown() ? EmbeddedView.CTRL : 0);
            // JavaFX measures a wheel notch as 40; a positive deltaX moves the content right, which is the page scrolling left
            view.wheel((int) Math.round(px(e.getX())), (int) Math.round(px(e.getY())), -e.getDeltaX() / 40.0, e.getDeltaY() / 40.0, mods);
            e.consume();
        });
        // Where the web view is not a native window that gets the keyboard itself, the keys come through JavaFX
        addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (!view.forwardsKeys()) {
                return;
            }
            String name = KeyNames.nameOf(e.getCode());
            if (name != null && KeyNames.sendsAsKey(e.getCode(), e.isControlDown(), e.isAltDown(), e.isMetaDown())) {
                view.key(true, name, modifiers(e));
                // a combination may also be one of the application's shortcuts: leave it to travel on
                if (!e.isControlDown() && !e.isAltDown() && !e.isMetaDown()) {
                    e.consume();
                }
            } else if (KeyNames.makesText(e.getCode())) {
                e.consume(); // the text comes as a KEY_TYPED
            }
        });
        addEventHandler(KeyEvent.KEY_RELEASED, e -> {
            if (!view.forwardsKeys()) {
                return;
            }
            String name = KeyNames.nameOf(e.getCode());
            if (name != null && KeyNames.sendsAsKey(e.getCode(), e.isControlDown(), e.isAltDown(), e.isMetaDown())) {
                view.key(false, name, modifiers(e));
            }
        });
        addEventHandler(KeyEvent.KEY_TYPED, e -> {
            if (!view.forwardsKeys()) {
                return;
            }
            String text = e.getCharacter();
            if (!text.isEmpty() && !e.isControlDown() && !e.isAltDown() && !e.isMetaDown() && text.codePointAt(0) >= 32 && text.codePointAt(0) != 127) {
                view.text(text);
                e.consume();
            }
        });
    }

    private static EmbeddedView.Button buttonOf(MouseButton button) {
        return switch (button) {
            case PRIMARY -> EmbeddedView.Button.PRIMARY;
            case SECONDARY -> EmbeddedView.Button.SECONDARY;
            case MIDDLE -> EmbeddedView.Button.MIDDLE;
            default -> null;
        };
    }

    // ---- pop-ups ----

    private void hidePopup() {
        if (popup != null) {
            popup.hide();
            popup = null;
        }
    }

    private void show(ContextMenu menu, double logicalX, double logicalY) {
        hidePopup();
        popup = menu;
        var at = localToScreen(logicalX, logicalY);
        if (at != null) {
            menu.show(this, at.getX(), at.getY());
        }
    }

    private static Cursor cursorOf(PointerCursor cursor) {
        return switch (cursor) {
            case TEXT -> Cursor.TEXT;
            case HAND -> Cursor.HAND;
            case WAIT, PROGRESS -> Cursor.WAIT;
            case CROSSHAIR -> Cursor.CROSSHAIR;
            case MOVE -> Cursor.MOVE;
            case RESIZE_EW -> Cursor.H_RESIZE;
            case RESIZE_NS -> Cursor.V_RESIZE;
            case RESIZE_NESW -> Cursor.NE_RESIZE;
            case RESIZE_NWSE -> Cursor.NW_RESIZE;
            case NONE -> Cursor.NONE;
            default -> Cursor.DEFAULT; // JavaFX has no help or not-allowed cursor
        };
    }

    /** What the backend asks of JavaFX. */
    private final class Host implements EmbeddingHost {

        volatile long handle;

        @Override
        public void runOnUiThread(Runnable task) {
            Platform.runLater(task);
        }

        @Override
        public boolean isUiThread() {
            return Platform.isFxApplicationThread();
        }

        @Override
        public long nativeWindow() {
            return handle;
        }

        @Override
        public double scale() {
            return scale;
        }

        @Override
        public void frameReady() {
            if (framePending.compareAndSet(false, true)) {
                Platform.runLater(JoltView.this::present);
            }
        }

        @Override
        public void cursorChanged(PointerCursor cursor) {
            setCursor(cursorOf(cursor));
        }

        @Override
        public void tooltipChanged(String text) {
            if (tooltip != null) {
                Tooltip.uninstall(JoltView.this, tooltip);
                tooltip.hide();
                tooltip = null;
            }
            if (text != null && !text.isEmpty()) {
                tooltip = new Tooltip(text);
                Tooltip.install(JoltView.this, tooltip);
            }
        }

        @Override
        public void focusLeaving(boolean forward) {
            requestFocusTraversal(forward ? TraversalDirection.NEXT : TraversalDirection.PREVIOUS);
        }

        @Override
        public void shortcut(String key, int modifiers) {
            var code = KeyNames.codeOf(key);
            if (code == null) {
                return;
            }
            // Where the page has the keyboard the scene would never see this key: it gets it from here, so accelerators still work
            Event.fireEvent(JoltView.this, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, (modifiers & EmbeddedView.SHIFT) != 0,
                    (modifiers & EmbeddedView.CTRL) != 0, (modifiers & EmbeddedView.ALT) != 0, (modifiers & EmbeddedView.META) != 0));
        }

        @Override
        public void showMenu(Menu menu, int x, int y) {
            show(Menus.toContextMenu(menu), x, y);
        }

        @Override
        public void optionMenu(OptionMenu options) {
            ContextMenu menu = new ContextMenu();
            boolean[] chosen = {false};
            for (int i = 0; i < options.labels().size(); i++) {
                int index = i;
                CheckMenuItem item = new CheckMenuItem(options.labels().get(i));
                item.setMnemonicParsing(false);
                item.setSelected(i == options.selected());
                item.setDisable(options.disabled().get(i));
                item.setOnAction(e -> {
                    chosen[0] = true;
                    options.choose().accept(index);
                });
                menu.getItems().add(item);
            }
            menu.setOnHidden(e -> {
                if (!chosen[0]) {
                    options.dismissed().run();
                }
            });
            show(menu, options.x(), options.y() + options.height());
        }
    }
}
