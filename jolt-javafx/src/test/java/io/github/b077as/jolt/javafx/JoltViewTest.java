package io.github.b077as.jolt.javafx;

import io.github.b077as.jolt.AppOptions;
import io.github.b077as.jolt.AppResponse;
import io.github.b077as.jolt.BlockedEvent;
import io.github.b077as.jolt.Menu;
import io.github.b077as.jolt.Router;
import io.github.b077as.jolt.Rpc;
import io.github.b077as.jolt.Shell;
import io.github.b077as.jolt.Terminal;
import io.github.b077as.jolt.TerminalOptions;
import io.github.b077as.jolt.Terminals;
import io.github.b077as.jolt.WindowClosedException;
import io.github.b077as.jolt.WindowOptions;
import javafx.event.Event;
import javafx.event.EventType;
import javafx.geometry.Point2D;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.ContextMenu;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static io.github.b077as.jolt.javafx.FxTestSupport.fx;
import static io.github.b077as.jolt.javafx.FxTestSupport.waitFor;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Real JavaFX windows with real web views. The pointer is never moved: pointer and key input is made up as JavaFX events and fired at the
 * view, which is what JavaFX itself would deliver. Needs a desktop and the web engine of the system (WebView2, or WebKitGTK 4.1).
 */
class JoltViewTest {

    private static final boolean LINUX = System.getProperty("os.name", "").toLowerCase().contains("linux");

    private Stage stage;
    private JoltView view;
    private Pane root;
    private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
    /** Every cursor the view took, in order: a pointer resting over the window can make JavaFX send moves of its own between two looks. */
    private final List<Cursor> cursors = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void toolkit() throws Exception {
        FxTestSupport.start();
        JoltFx.configure(AppOptions.of("jolt-javafx-test").withDataDirectory(Files.createTempDirectory("jolt-javafx-test")));
    }

    @AfterEach
    void closeWindow() {
        if (stage != null) {
            fx(() -> {
                if (view != null) {
                    view.dispose();
                }
                stage.close();
            });
        }
    }

    // ---- fixtures ----

    /** A window with a dark 100 px strip on the left and the view filling the rest, 500 by 360 logical pixels in all. */
    private void open(WindowOptions options) {
        fx(() -> {
            view = new JoltView(options);
            view.page().onMessage(messages::add);
            view.cursorProperty().addListener((o, was, now) -> cursors.add(now));
            Region strip = new Region();
            strip.setPrefWidth(100);
            strip.setStyle("-fx-background-color: #21222c");
            BorderPane layout = new BorderPane(view);
            layout.setLeft(strip);
            root = new StackPane(layout);
            root.setStyle("-fx-background-color: #282a36");
            stage = new Stage();
            stage.setScene(new Scene(root, 500, 360, Color.web("#282a36")));
            stage.setX(60);
            stage.setY(60);
            stage.show();
        });
    }

    private void open() {
        open(WindowOptions.defaults());
    }

    private String next(String prefix) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < end) {
            String message = messages.poll(50, TimeUnit.MILLISECONDS);
            if (message != null && message.startsWith(prefix)) {
                return message;
            }
        }
        throw new AssertionError("no message starting with \"" + prefix + "\"");
    }

    private double scale() {
        return fx(() -> stage.getOutputScaleX());
    }

    /** The pixel of the page at the logical position, as the view shows it ({@code 0xAARRGGBB}). */
    private int pixel(double x, double y) {
        double scale = scale();
        return fx(() -> view.surface().pixel((int) Math.round(x * scale), (int) Math.round(y * scale)));
    }

    private static final String SWATCH_PAGE = """
            <body style="margin:0;background:#282a36">
            <div style="position:absolute;left:10px;top:10px;width:60px;height:40px;background:#ff79c6"></div>
            <script>addEventListener('load', () => jolt.postMessage('loaded'))</script></body>""";

    private void showSwatchPage() throws InterruptedException {
        view.page().loadHtml(SWATCH_PAGE);
        next("loaded");
        waitFor("the page to reach the pixels", 20_000, () -> view.surface().pixel((int) (30 * stage.getOutputScaleX()), (int) (30 * stage.getOutputScaleX())) == 0xFFFF79C6);
    }

    private void mouse(EventType<MouseEvent> type, double x, double y, MouseButton button) {
        fx(() -> {
            Point2D scene = view.localToScene(x, y), screen = view.localToScreen(x, y);
            boolean down = type == MouseEvent.MOUSE_PRESSED || type == MouseEvent.MOUSE_DRAGGED || type == MouseEvent.MOUSE_EXITED; // exited while held: pass the button
            // a made-up event takes scene coordinates, and works out the local ones itself
            Event.fireEvent(view, new MouseEvent(type, scene.getX(), scene.getY(), screen.getX(), screen.getY(), button, 1, false, false, false,
                    false, down && button == MouseButton.PRIMARY, down && button == MouseButton.MIDDLE, down && button == MouseButton.SECONDARY,
                    false, false, true, null));
        });
    }

    private void click(double x, double y, MouseButton button) throws InterruptedException {
        mouse(MouseEvent.MOUSE_MOVED, x, y, MouseButton.NONE);
        mouse(MouseEvent.MOUSE_PRESSED, x, y, button);
        Thread.sleep(40);
        mouse(MouseEvent.MOUSE_RELEASED, x, y, button);
    }

    // ---- tests ----

    @Test
    void aPageIsDrawnAsPixelsOfTheNodeExactly() throws Exception {
        open();
        showSwatchPage();
        assertEquals(0xFFFF79C6, pixel(30, 30), "the swatch");
        assertEquals(0xFF282A36, pixel(300, 300), "the page background");
        assertEquals(scale() > 0 ? (int) Math.round(400 * scale()) : 0, fx(() -> view.surface().width()), "the view is the size of its space");
    }

    @Test
    void javaFxNodesDrawOverThePageBecauseThePageIsNotAWindow() throws Exception {
        open();
        showSwatchPage();
        fx(() -> {
            Rectangle cover = new Rectangle(60, 60, Color.web("#ff0000", 1.0));
            Rectangle half = new Rectangle(60, 60, Color.web("#0000ff", 0.5));
            ((StackPane) root).getChildren().addAll(cover, half);
            cover.setManaged(false);
            half.setManaged(false);
            cover.relocate(120, 100); // scene x 120..180, which is over the page, whose left edge is at 100
            half.relocate(140, 100);
        });
        Thread.sleep(300);
        WritableImage snapshot = fx(() -> root.getScene().snapshot(null));
        int covered = snapshot.getPixelReader().getArgb(125, 105);
        int blended = snapshot.getPixelReader().getArgb(175, 105);
        int bare = snapshot.getPixelReader().getArgb(300, 300);
        assertEquals(0xFFFF0000, covered, "an opaque JavaFX node hides the page");
        assertNotEquals(0xFF282A36, blended, "a half transparent node blends with the page under it");
        assertTrue((blended & 0xFF) > 0x40, "the blue of the node is in the blend: " + Integer.toHexString(blended));
        assertEquals(0xFF282A36, bare, "where nothing covers it, the page");
    }

    @Test
    void aClipAndAnOpacityApplyToThePageLikeToAnyNode() throws Exception {
        open();
        showSwatchPage();
        fx(() -> {
            Rectangle clip = new Rectangle(0, 0, 40, 40);
            view.setClip(clip);
            view.setOpacity(0.5);
        });
        Thread.sleep(300);
        WritableImage snapshot = fx(() -> root.getScene().snapshot(null));
        int inside = snapshot.getPixelReader().getArgb(100 + 30, 30); // the swatch, clipped to the first 40 px
        int outside = snapshot.getPixelReader().getArgb(100 + 60, 30);
        assertNotEquals(0xFFFF79C6, inside, "the opacity changed the colour");
        assertEquals(0xFF, inside >>> 24, "over the opaque scene background");
        assertEquals(0xFF282A36, outside, "the clip hides what is outside it, and the scene's own background shows");
    }

    @Test
    void aClickReachesTheElementUnderThePointerAndTheCursorFollowsThePage() throws Exception {
        open();
        view.page().loadHtml("""
                <body style="margin:0;background:#282a36">
                <button id="b" style="position:absolute;left:20px;top:20px;width:120px;height:40px;cursor:pointer" onclick="jolt.postMessage('clicked')">Go</button>
                <input style="position:absolute;left:20px;top:100px;width:200px;height:30px">
                <script>addEventListener('load', () => jolt.postMessage('loaded'))</script></body>""");
        next("loaded");
        Thread.sleep(500);
        click(60, 40, MouseButton.PRIMARY);
        next("clicked");
        // The browser merges moves that arrive together and JavaFX may add moves of its own (a pointer resting over the window), so the
        // move is repeated until the page has answered
        hoverUntil(60, 112, Cursor.TEXT);
        hoverUntil(60, 40, Cursor.HAND);
    }

    private void hoverUntil(double x, double y, Cursor wanted) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        int shift = 0;
        cursors.clear();
        while (System.nanoTime() < end) {
            mouse(MouseEvent.MOUSE_MOVED, x + (shift++ % 2), y, MouseButton.NONE);
            Thread.sleep(120);
            if (cursors.contains(wanted)) {
                return;
            }
        }
        throw new AssertionError("the view never took the " + wanted + " cursor at " + x + "," + y + "; it took " + cursors);
    }

    @Test
    void aSelectionDragThatLeavesTheViewAndComesBackKeepsFollowingThePointer() throws Exception {
        open();
        view.page().loadHtml("""
                <body style="margin:0;background:#282a36;color:#f8f8f2">
                <p style="position:absolute;left:20px;top:20px;margin:0;font:20px monospace;white-space:nowrap">abcdefghijklmnopqrstuvwxyz0123456789</p>
                <script>document.addEventListener('selectionchange', () => jolt.postMessage('sel:' + getSelection().toString().length));
                addEventListener('load', () => jolt.postMessage('loaded'))</script></body>""");
        next("loaded");
        Thread.sleep(600);
        mouse(MouseEvent.MOUSE_MOVED, 21, 30, MouseButton.NONE);
        mouse(MouseEvent.MOUSE_PRESSED, 21, 30, MouseButton.PRIMARY);
        Thread.sleep(150);
        mouse(MouseEvent.MOUSE_DRAGGED, 110, 30, MouseButton.PRIMARY);
        Thread.sleep(300);
        int before = selected();
        assertTrue(before > 3, "the drag selected something: " + before);
        // out of the view with the button held (JavaFX says the pointer exited, and goes on sending drags to the node that was pressed)...
        mouse(MouseEvent.MOUSE_EXITED, -40, 30, MouseButton.PRIMARY);
        mouse(MouseEvent.MOUSE_DRAGGED, -60, 30, MouseButton.PRIMARY);
        Thread.sleep(300);
        // ...and back in, further along the line
        mouse(MouseEvent.MOUSE_DRAGGED, 130, 30, MouseButton.PRIMARY);
        Thread.sleep(150);
        mouse(MouseEvent.MOUSE_DRAGGED, 240, 30, MouseButton.PRIMARY);
        Thread.sleep(300);
        int after = selected();
        mouse(MouseEvent.MOUSE_RELEASED, 240, 30, MouseButton.PRIMARY);
        assertTrue(after >= before + 8, "the selection kept following the pointer after it came back: " + before + " then " + after);
    }

    private int selection;

    /** The length of the page's selection once it has stopped changing (it stays what it was if the page says nothing). */
    private int selected() throws InterruptedException {
        while (true) {
            String m = messages.poll(700, TimeUnit.MILLISECONDS);
            if (m == null) {
                return selection;
            }
            if (m.startsWith("sel:")) {
                selection = Integer.parseInt(m.substring(4));
            }
        }
    }

    @Test
    void theViewFollowsItsSpaceWhenTheWindowIsResized() throws Exception {
        open();
        view.page().loadHtml("""
                <body style="margin:0;background:#282a36">
                <script>function size() { jolt.postMessage('size:' + innerWidth + 'x' + innerHeight) }
                addEventListener('resize', size); addEventListener('load', size)</script></body>""");
        assertEquals("size:400x360", next("size:"));
        fx(() -> {
            stage.setWidth(stage.getWidth() + 120);
            stage.setHeight(stage.getHeight() + 70);
        });
        assertEquals("size:520x430", lastSize());
        double scale = scale();
        waitFor("the pixels to have the new size", 10_000, () -> view.surface().width() == (int) Math.round(520 * scale)
                && view.surface().height() == (int) Math.round(430 * scale));
    }

    /** The newest size the page reports once the messages have stopped coming. */
    private String lastSize() throws InterruptedException {
        String size = next("size:");
        while (true) {
            String more = messages.poll(1500, TimeUnit.MILLISECONDS);
            if (more == null) {
                return size;
            }
            if (more.startsWith("size:")) {
                size = more;
            }
        }
    }

    @Test
    void aContextMenuProviderShowsItsMenuAsAJavaFxMenuOverThePage() throws Exception {
        open();
        List<String> picked = new CopyOnWriteArrayList<>();
        List<Object> asked = new CopyOnWriteArrayList<>();
        view.page().setContextMenu(info -> {
            asked.add(info);
            return Menu.of(Menu.action("Reply", () -> picked.add("reply")), Menu.separator(), Menu.disabled("Delete"));
        });
        showSwatchPage();
        Thread.sleep(300);
        click(150, 120, MouseButton.SECONDARY);
        waitFor("the menu", 15_000, () -> shownMenu() != null);
        assertEquals(1, asked.size());
        ContextMenu menu = fx(this::shownMenu);
        assertEquals(List.of("Reply", "Delete"), fx(() -> menu.getItems().stream().filter(i -> i.getText() != null).map(i -> i.getText()).toList()));
        fx(() -> menu.getItems().get(0).fire());
        assertEquals(List.of("reply"), picked);
        io.github.b077as.jolt.ContextMenuInfo info = (io.github.b077as.jolt.ContextMenuInfo) asked.get(0);
        assertTrue(Math.abs(info.x() - 150) <= 2 && Math.abs(info.y() - 120) <= 2, "the click was at " + info.x() + "," + info.y());
    }

    private ContextMenu shownMenu() {
        for (Window window : Window.getWindows()) {
            if (window instanceof ContextMenu menu && menu.isShowing()) {
                return menu;
            }
        }
        return null;
    }

    @Test
    void theFullWebWindowApiWorksOnAViewLikeRpcAndAHandlerOverTheAppsOwnOrigin() throws Exception {
        open();
        Rpc rpc = Rpc.create().on("echo", call -> call.params(Object.class)).attach(view.page());
        Router router = Router.create().get("/hello/{name}", request -> AppResponse.text("hello " + request.param("name")));
        java.util.Map<String, String> files = java.util.Map.of(
                "index.html", "<script type=\"module\" src=\"app.js\"></script>",
                "app.js", "const text = await (await fetch('/hello/jolt')).text();"
                        + "const echoed = await jolt.call('echo', { text: 'hi' });"
                        + "jolt.postMessage('page:' + text + ':' + JSON.stringify(echoed));");
        view.page().loadResources(path -> files.containsKey(path) ? files.get(path).getBytes() : null, router);
        assertEquals("page:hello jolt:{\"text\":\"hi\"}", next("page:"));
        assertNotNull(rpc);
    }

    @Test
    void aTerminalRunsInAViewAsItDoesInAWindow() throws Exception {
        open();
        var files = java.util.Map.of(
                "index.html", "<!DOCTYPE html><meta charset=\"utf-8\"><script src=\"t.js\"></script>",
                "t.js", """
                        const decoder = new TextDecoder();
                        let all = '';
                        const show = (session) => session.onData((bytes) => {
                          all += decoder.decode(bytes, { stream: true });
                          if (all.includes('from-java') && all.includes('from-page')) jolt.postMessage('both');
                        });
                        jolt.terminal.onOpen(show);
                        jolt.terminal.open('test').then((session) => { show(session); jolt.postMessage('open'); },
                            (e) => jolt.postMessage('failed ' + e.message));
                        """);
        boolean windows = System.getProperty("os.name", "").startsWith("Windows");
        Shell fromPage = windows ? Shell.of("test", "Test", "cmd.exe", "/d", "/k", "echo from-page")
                : Shell.of("test", "Test", "sh", "-c", "echo from-page; sleep 60");
        Shell fromJava = windows ? Shell.of("java", "Java", "cmd.exe", "/d", "/k", "echo from-java")
                : Shell.of("java", "Java", "sh", "-c", "echo from-java; sleep 60");
        Terminals terminals = fx(() -> view.page().enableTerminals(TerminalOptions.defaults().withShells(fromPage)));
        fx(() -> view.page().loadResources(path -> files.containsKey(path) ? files.get(path).getBytes() : null));
        assertEquals("open", next("open"));
        Terminal terminal = terminals.open(fromJava);
        assertEquals("both", next("both"));

        fx(() -> view.dispose());
        terminal.exit().get(30, TimeUnit.SECONDS);
        waitFor("every terminal to end with its view", 20_000, () -> terminals.running().isEmpty());
    }

    @Test
    void theSecurityPolicyBlocksWhatItShouldAndTellsWho() throws Exception {
        open();
        BlockingQueue<BlockedEvent> blocked = new LinkedBlockingQueue<>();
        view.page().onBlocked(blocked::add);
        view.page().loadUrl("https://example.invalid/");
        BlockedEvent event = blocked.poll(30, TimeUnit.SECONDS);
        assertNotNull(event, "navigation to a foreign origin is blocked by default");
        assertEquals(BlockedEvent.Kind.NAVIGATION, event.kind());
    }

    @Test
    void aTransparentPageShowsWhatIsBehindTheView() throws Exception {
        open();
        fx(() -> {
            view.makeBackgroundTransparent();
            ((StackPane) root).setStyle("-fx-background-color: #0000ff");
        });
        view.page().loadHtml("""
                <body style="margin:0;background:transparent">
                <div style="position:absolute;left:10px;top:10px;width:50px;height:50px;background:rgba(0,255,0,0.5)"></div>
                <script>addEventListener('load', () => jolt.postMessage('loaded'))</script></body>""");
        next("loaded");
        Thread.sleep(800);
        WritableImage snapshot = fx(() -> root.getScene().snapshot(null));
        int behind = snapshot.getPixelReader().getArgb(100 + 200, 200);
        int mixed = snapshot.getPixelReader().getArgb(100 + 30, 30);
        assertEquals(0xFF0000FF, behind, "where the page is transparent the blue behind it shows");
        assertTrue(((mixed >> 8) & 0xFF) > 0x60 && (mixed & 0xFF) > 0x60, "half green over blue: " + Integer.toHexString(mixed));

        // what goes away leaves nothing behind: nothing paints under the page, so a stale pixel would stay
        view.page().eval("document.querySelector('div').remove(); requestAnimationFrame(() => requestAnimationFrame(() => jolt.postMessage('removed')))");
        next("removed");
        Thread.sleep(500);
        int cleared = fx(() -> root.getScene().snapshot(null)).getPixelReader().getArgb(100 + 30, 30);
        assertEquals(0xFF0000FF, cleared, "where the removed square was the blue shows again");
    }

    @Test
    void aViewThatIsNotShownDoesNotRenderAndPicksUpAgain() throws Exception {
        open();
        showSwatchPage();
        fx(() -> view.setVisible(false));
        waitFor("the view to be inactive", 5000, () -> !view.backend().isVisible());
        fx(() -> view.setVisible(true));
        waitFor("the view to be active", 5000, () -> view.backend().isVisible());
        Thread.sleep(500);
        assertEquals(0xFFFF79C6, pixel(30, 30), "the last pixels stay while the view is hidden and after it comes back");
    }

    @Test
    void aDisposedViewIsClosedAndItsPendingCallsFail() throws Exception {
        open();
        showSwatchPage();
        boolean[] closed = {false};
        view.page().onClosed(() -> closed[0] = true);
        fx(() -> view.dispose());
        waitFor("the view to be disposed", 10_000, () -> view.isDisposed() && closed[0]);
        ExecutionException failure = assertThrows(ExecutionException.class, () -> view.page().eval("1").get(10, TimeUnit.SECONDS));
        assertTrue(failure.getCause() instanceof WindowClosedException, String.valueOf(failure.getCause()));
    }

    @Test
    void whereKeysComeThroughJavaFxTypedTextAndActionKeysReachThePage() throws Exception {
        assumeTrue(LINUX, "on Windows the web view is a child window that gets the keyboard from the system itself");
        open();
        view.page().loadHtml("""
                <body style="margin:0;background:#282a36">
                <input id="f" style="position:absolute;left:10px;top:10px;width:300px;height:30px" autofocus>
                <script>f.addEventListener('input', () => jolt.postMessage('value:' + f.value));
                addEventListener('load', () => { f.focus(); jolt.postMessage('loaded') })</script></body>""");
        next("loaded");
        Thread.sleep(500);
        click(100, 25, MouseButton.PRIMARY);
        for (String letter : new String[] {"h", "é", "€"}) {
            fx(() -> Event.fireEvent(view, new KeyEvent(KeyEvent.KEY_TYPED, letter, "", KeyCode.UNDEFINED, false, false, false, false)));
        }
        assertEquals("value:hé€", lastValue());
        fx(() -> Event.fireEvent(view, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.BACK_SPACE, false, false, false, false)));
        assertEquals("value:hé", lastValue());
    }

    private String lastValue() throws InterruptedException {
        String value = next("value:");
        while (true) {
            String more = messages.poll(800, TimeUnit.MILLISECONDS);
            if (more == null) {
                return value;
            }
            if (more.startsWith("value:")) {
                value = more;
            }
        }
    }

    @Test
    void aViewCannotBeMadeOffTheJavaFxThread() {
        assertThrows(IllegalStateException.class, JoltView::new);
    }
}
