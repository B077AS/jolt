package io.github.b077as.jolt.javafx.internal;

import io.github.b077as.jolt.spi.Platform;
import javafx.scene.Scene;
import javafx.stage.Window;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Finds the native window ({@code HWND} on Windows) a JavaFX window is. JavaFX has no public way to ask. Two ways are tried:
 *
 * <ol>
 *   <li>JavaFX's own window object, reached by reflection ({@code WindowHelper.getPeer(window).getPlatformWindow().getNativeWindow()}).
 *       It is exact, but those packages are not exported, so it only works when the application starts the JVM with
 *       {@code --add-exports javafx.graphics/com.sun.javafx.stage=ALL-UNNAMED --add-exports javafx.graphics/com.sun.glass.ui=ALL-UNNAMED
 *       --add-exports javafx.graphics/com.sun.javafx.tk=ALL-UNNAMED} (or has JavaFX on the class path, where nothing is restricted).</li>
 *   <li>Otherwise the platform backend looks for the window of this process whose client area is where the scene is on the screen.</li>
 * </ol>
 */
public final class NativeWindows {

    private static final System.Logger LOG = System.getLogger("io.github.b077as.jolt.javafx");

    private static volatile boolean reflectionFailed;
    private static MethodHandle getPeer;
    private static MethodHandle getPlatformWindow;
    private static MethodHandle getNativeWindow;

    private NativeWindows() {}

    /** The handle of {@code window}, or 0 if it cannot be found. JavaFX application thread. */
    public static long of(Window window, Scene scene, Platform platform) {
        long exact = viaJavaFx(window);
        if (exact != 0) {
            return exact;
        }
        double scale = window.getOutputScaleX();
        int x = (int) Math.round((window.getX() + scene.getX()) * scale);
        int y = (int) Math.round((window.getY() + scene.getY()) * scale);
        int width = (int) Math.round(scene.getWidth() * scale);
        int height = (int) Math.round(scene.getHeight() * scale);
        return platform.findNativeWindow(x, y, width, height);
    }

    private static long viaJavaFx(Window window) {
        if (reflectionFailed || Boolean.getBoolean("jolt.javafx.noInternalAccess")) { // the property lets the tests prove the other way
            return 0;
        }
        try {
            if (getPeer == null) {
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                Class<?> helper = Class.forName("com.sun.javafx.stage.WindowHelper");
                Class<?> stage = Class.forName("com.sun.javafx.tk.quantum.WindowStage");
                Class<?> glass = Class.forName("com.sun.glass.ui.Window");
                getPlatformWindow = lookup.findVirtual(stage, "getPlatformWindow", MethodType.methodType(glass));
                getNativeWindow = lookup.findVirtual(glass, "getNativeWindow", MethodType.methodType(long.class));
                getPeer = lookup.findStatic(helper, "getPeer", MethodType.methodType(Class.forName("com.sun.javafx.tk.TKStage"), Window.class));
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            // not exported, or another JavaFX toolkit: the geometry search is the way then, for good
            reflectionFailed = true;
            LOG.log(System.Logger.Level.DEBUG, "JavaFX's window handle is not reachable ({0}); looking for windows by their place", e.toString());
            return 0;
        }
        try {
            Object peer = getPeer.invoke(window);
            if (peer == null || !getPlatformWindow.type().parameterType(0).isInstance(peer)) {
                return 0; // this window is not a stage (a pop-up): this one time, the geometry search
            }
            Object platformWindow = getPlatformWindow.invoke(peer);
            return platformWindow == null ? 0 : (long) getNativeWindow.invoke(platformWindow);
        } catch (Throwable t) {
            LOG.log(System.Logger.Level.DEBUG, "JavaFX's window handle of one window was not reachable: {0}", t.toString());
            return 0;
        }
    }
}
