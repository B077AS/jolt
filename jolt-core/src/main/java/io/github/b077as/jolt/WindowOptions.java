package io.github.b077as.jolt;

import java.util.Objects;

/**
 * Settings for a new window.
 *
 * @param title          initial window title
 * @param width          initial client-area width in logical pixels
 * @param height         initial client-area height in logical pixels
 * @param devTools       whether the browser developer tools and context menu are available
 * @param visible        whether the window is shown as soon as it is created. Start hidden and call
 *                       {@link WebWindow#show()} once the page has loaded to avoid showing an empty window while the web
 *                       view starts. With a {@link #placeholder()}, a window created hidden appears at once anyway, showing
 *                       the placeholder until {@link WebWindow#show()}
 * @param icon           the window icon, or {@code null} for the platform default. Either PNG data (a square image of at
 *                       least 256x256 pixels with a transparent background) or the bytes of a Windows {@code .ico} file
 *                       holding the icon pre-drawn at several sizes. Prefer the {@code .ico}: Windows then uses the image
 *                       that matches the title bar or taskbar size instead of shrinking one big image, which looks
 *                       grainy. On Linux the largest PNG image inside the {@code .ico} is used
 * @param titleBarScheme whether the operating system draws the title bar light or dark, or {@code null} to follow
 *                       the system. Setting it here means the window never flashes the wrong colour at startup
 * @param backgroundRgb  colour ({@code 0xRRGGBB}) shown in the window and in the web view before the page has painted, or
 *                       {@code null} for the platform default (white). Match your page's background to avoid a flash at
 *                       startup
 * @param security       what pages in this window may do; {@code null} means {@link SecurityPolicy#standard()}
 * @param maximized      whether the window starts maximized. A window created hidden is maximized when it is first shown.
 *                       Linux needs a window manager (or compositor) that honours it
 * @param centered       whether the window is placed in the middle of the screen's usable area when it is created, instead
 *                       of wherever the operating system puts a new window (Windows cascades them). The default is
 *                       {@code true}. Ignored while {@code maximized}. On Wayland an application cannot choose its
 *                       position, so the compositor decides
 * @param minWidth       smallest client-area width in logical pixels the user can resize the window to, or {@code 0} for no
 *                       minimum
 * @param minHeight      smallest client-area height in logical pixels the user can resize the window to, or {@code 0} for no
 *                       minimum
 * @param owner          the window this one belongs to, or {@code null} for an independent window. An owned window (a pop-out,
 *                       a tool window) stays in front of its owner, is minimized and restored with it, and is closed when the
 *                       owner closes. If the owner is already closed when the window is created, the window is simply
 *                       independent. The owner must belong to the same {@link Application}
 * @param frameless      whether the window has no title bar and no border of the operating system: the page draws its own
 *                       (see {@code data-jolt-drag} and {@code jolt.frame} in the guide). The window can still be moved, resized
 *                       from its edges, minimized and maximized, and keeps the system's shadow and snapping where there is one
 * @param resizable      whether the user can change the window's size. The default is {@code true}. A window that is not
 *                       resizable keeps the size it was created with: it has no sizing border, cannot be maximized (the
 *                       maximize button is gone or disabled, {@link #maximized()} is ignored and
 *                       {@link WebWindow#maximize()} does nothing), and {@link #minWidth()}/{@link #minHeight()} do not apply. It
 *                       can still be minimized and shown full screen. For a {@link #frameless()} window the page's resize
 *                       handles and maximize button stop working too. On Linux the window manager has the last word
 * @param placeholder    what a window created hidden shows at once while its web view starts, or {@code null} for nothing
 *                       (the window stays hidden until {@link WebWindow#show()}). See {@link Placeholder}
 */
public record WindowOptions(String title, int width, int height, boolean devTools, boolean visible,
                            byte[] icon, ColorScheme titleBarScheme, Integer backgroundRgb,
                            SecurityPolicy security, boolean maximized, boolean centered,
                            int minWidth, int minHeight, WebWindow owner, boolean frameless, boolean resizable,
                            Placeholder placeholder) {

    public WindowOptions {
        Objects.requireNonNull(title, "title");
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("size must be positive: " + width + "x" + height);
        }
        if (minWidth < 0 || minHeight < 0) {
            throw new IllegalArgumentException("minimum size must not be negative: " + minWidth + "x" + minHeight);
        }
        icon = icon == null ? null : icon.clone();
        security = security == null ? SecurityPolicy.standard() : security;
        if (backgroundRgb != null && (backgroundRgb < 0 || backgroundRgb > 0xFFFFFF)) {
            throw new IllegalArgumentException("backgroundRgb must be 0xRRGGBB: " + backgroundRgb);
        }
    }

    /** The settings without a {@link #placeholder()}; kept for code written before there was one. */
    public WindowOptions(String title, int width, int height, boolean devTools, boolean visible,
                         byte[] icon, ColorScheme titleBarScheme, Integer backgroundRgb,
                         SecurityPolicy security, boolean maximized, boolean centered,
                         int minWidth, int minHeight, WebWindow owner, boolean frameless, boolean resizable) {
        this(title, width, height, devTools, visible, icon, titleBarScheme, backgroundRgb, security, maximized, centered, minWidth, minHeight, owner, frameless, resizable, null);
    }

    public static WindowOptions defaults() {
        return new WindowOptions("Jolt", 1024, 720, false, true, null, null, null, null, false, true, 0, 0, null, false, true, null);
    }

    public WindowOptions withTitle(String title) {
        return new WindowOptions(title, width, height, devTools, visible, icon, titleBarScheme, backgroundRgb, security, maximized, centered, minWidth, minHeight, owner, frameless, resizable, placeholder);
    }

    public WindowOptions withSize(int width, int height) {
        return new WindowOptions(title, width, height, devTools, visible, icon, titleBarScheme, backgroundRgb, security, maximized, centered, minWidth, minHeight, owner, frameless, resizable, placeholder);
    }

    public WindowOptions withDevTools(boolean devTools) {
        return new WindowOptions(title, width, height, devTools, visible, icon, titleBarScheme, backgroundRgb, security, maximized, centered, minWidth, minHeight, owner, frameless, resizable, placeholder);
    }

    public WindowOptions withVisible(boolean visible) {
        return new WindowOptions(title, width, height, devTools, visible, icon, titleBarScheme, backgroundRgb, security, maximized, centered, minWidth, minHeight, owner, frameless, resizable, placeholder);
    }

    /** @param png the icon as PNG or {@code .ico} data, see {@link #icon()} */
    public WindowOptions withIcon(byte[] png) {
        return new WindowOptions(title, width, height, devTools, visible, png, titleBarScheme, backgroundRgb, security, maximized, centered, minWidth, minHeight, owner, frameless, resizable, placeholder);
    }

    public WindowOptions withTitleBarScheme(ColorScheme scheme) {
        return new WindowOptions(title, width, height, devTools, visible, icon, scheme, backgroundRgb, security, maximized, centered, minWidth, minHeight, owner, frameless, resizable, placeholder);
    }

    /** @param rgb {@code 0xRRGGBB} */
    public WindowOptions withBackgroundColor(int rgb) {
        return new WindowOptions(title, width, height, devTools, visible, icon, titleBarScheme, rgb, security, maximized, centered, minWidth, minHeight, owner, frameless, resizable, placeholder);
    }

    /** What pages in this window may do; can also be changed later with {@link WebWindow#setSecurity}. */
    public WindowOptions withSecurity(SecurityPolicy policy) {
        return new WindowOptions(title, width, height, devTools, visible, icon, titleBarScheme, backgroundRgb, policy, maximized, centered, minWidth, minHeight, owner, frameless, resizable, placeholder);
    }

    /** Whether the window starts maximized, see {@link #maximized()}. */
    public WindowOptions withMaximized(boolean maximized) {
        return new WindowOptions(title, width, height, devTools, visible, icon, titleBarScheme, backgroundRgb, security, maximized, centered, minWidth, minHeight, owner, frameless, resizable, placeholder);
    }

    /** The smallest size the user can resize the window to, see {@link #minWidth()}; {@code 0} means no minimum. */
    public WindowOptions withMinSize(int minWidth, int minHeight) {
        return new WindowOptions(title, width, height, devTools, visible, icon, titleBarScheme, backgroundRgb, security, maximized, centered, minWidth, minHeight, owner, frameless, resizable, placeholder);
    }

    /** Whether the window has no operating-system title bar and border, see {@link #frameless()}. */
    public WindowOptions withFrameless(boolean frameless) {
        return new WindowOptions(title, width, height, devTools, visible, icon, titleBarScheme, backgroundRgb, security, maximized, centered, minWidth, minHeight, owner, frameless, resizable, placeholder);
    }

    /** Whether the user can resize the window, see {@link #resizable()}. */
    public WindowOptions withResizable(boolean resizable) {
        return new WindowOptions(title, width, height, devTools, visible, icon, titleBarScheme, backgroundRgb, security, maximized, centered, minWidth, minHeight, owner, frameless, resizable, placeholder);
    }

    /** Makes the window belong to {@code owner} (stays in front of it, closes with it), see {@link #owner()}; {@code null}: independent. */
    public WindowOptions withOwner(WebWindow owner) {
        return new WindowOptions(title, width, height, devTools, visible, icon, titleBarScheme, backgroundRgb, security, maximized, centered, minWidth, minHeight, owner, frameless, resizable, placeholder);
    }

    /** Whether the window is centered on the screen when created, see {@link #centered()}. */
    public WindowOptions withCentered(boolean centered) {
        return new WindowOptions(title, width, height, devTools, visible, icon, titleBarScheme, backgroundRgb, security, maximized, centered, minWidth, minHeight, owner, frameless, resizable, placeholder);
    }

    /**
     * What the window shows at once, while its web view starts, when it is created hidden; {@code null} for nothing. See
     * {@link Placeholder}.
     */
    public WindowOptions withPlaceholder(Placeholder placeholder) {
        return new WindowOptions(title, width, height, devTools, visible, icon, titleBarScheme, backgroundRgb, security, maximized, centered, minWidth, minHeight, owner, frameless, resizable, placeholder);
    }
}
