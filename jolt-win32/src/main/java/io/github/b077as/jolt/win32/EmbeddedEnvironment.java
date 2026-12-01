package io.github.b077as.jolt.win32;

import io.github.b077as.jolt.AppOptions;
import io.github.b077as.jolt.JoltException;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * The WebView2 environment shared by the embedded views of one data directory (what {@link WindowsApplication#environment} is for
 * windows): one browser process serves them all.
 */
final class EmbeddedEnvironment {

    private static final Map<Path, CompletableFuture<MemorySegment>> BY_DIRECTORY = new HashMap<>();

    private EmbeddedEnvironment() {}

    /** The environment for {@code options}, created on first use. Call on the UI thread; the future completes on it. */
    static synchronized CompletableFuture<MemorySegment> get(AppOptions options, Consumer<Runnable> deferFree) {
        Path userData = options.dataDirectory().resolve("WebView2");
        CompletableFuture<MemorySegment> existing = BY_DIRECTORY.get(userData);
        if (existing != null) {
            return existing;
        }
        CompletableFuture<MemorySegment> result = new CompletableFuture<>();
        BY_DIRECTORY.put(userData, result);
        try {
            Files.createDirectories(userData);
            ComHandler[] handler = new ComHandler[1];
            handler[0] = ComHandler.hrPtr(WebView2Abi.ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler.IID, (hr, environment) -> {
                if (hr < 0 || environment.equals(MemorySegment.NULL)) {
                    synchronized (EmbeddedEnvironment.class) {
                        BY_DIRECTORY.remove(userData, result); // the next view tries again
                    }
                    result.completeExceptionally(new JoltException("Creating the WebView2 environment failed: " + Com.hex(hr)));
                } else {
                    Com.addRef(environment); // the callback's reference ends when it returns
                    result.complete(environment);
                }
                handler[0].release();
            }, deferFree);
            WebView2Loader loader = WebView2Loader.get();
            int hr = options.refuseInjectedCode()
                    ? InjectedCode.withSandboxArgument(() -> loader.createEnvironment(userData, handler[0].object))
                    : loader.createEnvironment(userData, handler[0].object);
            if (hr < 0) {
                handler[0].release();
                BY_DIRECTORY.remove(userData, result);
                result.completeExceptionally(new JoltException("CreateCoreWebView2EnvironmentWithOptions failed: " + Com.hex(hr)));
            }
        } catch (IOException e) {
            BY_DIRECTORY.remove(userData, result);
            result.completeExceptionally(new JoltException("Cannot create data directory " + userData, e));
        } catch (RuntimeException e) {
            BY_DIRECTORY.remove(userData, result);
            result.completeExceptionally(e);
        }
        return result;
    }

    /** The browser process behind {@code lost} is gone: the next view makes a new environment. */
    static synchronized void lost(MemorySegment lost) {
        BY_DIRECTORY.values().removeIf(future -> future.isDone() && !future.isCompletedExceptionally() && future.join().equals(lost));
    }
}
