package io.github.b077as.jolt.javafx;

import javafx.application.Platform;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Starts the JavaFX toolkit once for the tests of this module and runs things on its thread. */
public final class FxTestSupport {

    private static boolean started;

    private FxTestSupport() {}

    public static synchronized void start() {
        if (started) {
            return;
        }
        // JavaFX draws through X11, also on Wayland (XWayland), and cannot be started a second time after it failed
        org.junit.jupiter.api.Assumptions.assumeFalse(
                System.getProperty("os.name", "").startsWith("Linux") && System.getenv("DISPLAY") == null,
                "JavaFX needs an X display");
        CountDownLatch up = new CountDownLatch(1);
        Platform.startup(up::countDown);
        try {
            if (!up.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the JavaFX toolkit did not start");
            }
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        Platform.setImplicitExit(false);
        started = true;
        // JavaFX queues more start-up work (loading the default stylesheet) behind the start-up callback. A test that touches
        // JavaFX classes on its own thread meanwhile can deadlock with it in class initialisation, so wait until that work is done.
        fx(() -> null);
    }

    /** Runs {@code task} on the JavaFX Application Thread and returns what it returns. */
    public static <T> T fx(Supplier<T> task) {
        CompletableFuture<T> result = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                result.complete(task.get());
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        try {
            return result.get(60, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof RuntimeException r) {
                throw r;
            }
            if (e.getCause() instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException(e.getCause());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static void fx(Runnable task) {
        fx(() -> {
            task.run();
            return null;
        });
    }

    /** Polls (off the UI thread, which has to stay free) until {@code condition} holds, or fails after {@code millis}. */
    public static void waitFor(String what, long millis, BooleanSupplier condition) {
        long end = System.nanoTime() + millis * 1_000_000;
        while (System.nanoTime() < end) {
            if (fx(() -> condition.getAsBoolean())) {
                return;
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("timed out waiting for " + what);
    }
}
