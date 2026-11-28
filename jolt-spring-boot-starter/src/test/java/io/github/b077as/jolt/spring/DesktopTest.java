package io.github.b077as.jolt.spring;

import io.github.b077as.jolt.Application;
import io.github.b077as.jolt.CrashEvent;
import io.github.b077as.jolt.LoadFailure;
import io.github.b077as.jolt.PageLoad;
import io.github.b077as.jolt.WebWindow;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.support.GenericApplicationContext;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the starter does when the page or the session is in trouble, against a window and an application that record it. */
class DesktopTest {

    private final List<String> done = new ArrayList<>();
    private final List<Consumer<CrashEvent>> crash = new ArrayList<>();
    private final List<Consumer<PageLoad>> load = new ArrayList<>();
    private final List<Consumer<LoadFailure>> failure = new ArrayList<>();

    @SuppressWarnings("unchecked")
    private final WebWindow window = (WebWindow) Proxy.newProxyInstance(WebWindow.class.getClassLoader(), new Class<?>[]{WebWindow.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "onCrash" -> crash.add((Consumer<CrashEvent>) args[0]);
                    case "onLoad" -> load.add((Consumer<PageLoad>) args[0]);
                    case "onLoadFailed" -> failure.add((Consumer<LoadFailure>) args[0]);
                    case "setReloadOnCrash" -> done.add("reload on crash " + args[0]);
                    case "loadHtml" -> done.add(((String) args[0]).contains("could not be loaded") ? "report" : "html");
                    case "show" -> done.add("show");
                    case "hashCode" -> {
                        return System.identityHashCode(proxy);
                    }
                    case "equals" -> {
                        return proxy == args[0];
                    }
                    default -> { }
                }
                return null;
            });

    private final Application app = (Application) Proxy.newProxyInstance(Application.class.getClassLoader(), new Class<?>[]{Application.class},
            (proxy, method, args) -> {
                if (method.getName().equals("quit")) {
                    done.add("quit");
                }
                return null;
            });

    private Desktop desktop(JoltProperties properties) {
        Desktop desktop = new Desktop(app, new JoltRuntime(), properties);
        desktop.watch(window);
        return desktop;
    }

    @Test
    void reloadsACrashedPageAndEndsTheApplicationWithoutAWebView() {
        desktop(new JoltProperties());
        assertEquals(List.of("reload on crash true"), done);
        crash.forEach(c -> c.accept(new CrashEvent(CrashEvent.Reason.PROCESS_EXITED, true)));
        crash.forEach(c -> c.accept(new CrashEvent(CrashEvent.Reason.UNRESPONSIVE, false)));
        assertEquals(1, done.size());
        crash.forEach(c -> c.accept(new CrashEvent(CrashEvent.Reason.WEB_VIEW_LOST, false)));
        assertEquals("quit", done.getLast());
    }

    @Test
    void leavesCrashesAloneWhenToldTo() {
        JoltProperties properties = new JoltProperties();
        properties.getWindow().setRecoverFromCrashes(false);
        desktop(properties);
        assertTrue(done.isEmpty());
        assertTrue(crash.isEmpty());
    }

    @Test
    void reportsAFirstPageThatCannotBeLoadedOnce() {
        desktop(new JoltProperties());
        done.clear();
        LoadFailure refused = new LoadFailure("http://127.0.0.1:1/", LoadFailure.Reason.CONNECTION, 0, "refused");
        failure.forEach(f -> f.accept(refused));
        failure.forEach(f -> f.accept(refused));
        assertEquals(List.of("report", "show"), done);
    }

    @Test
    void showsTheServersOwnErrorPageAndIgnoresLaterFailures() {
        desktop(new JoltProperties());
        done.clear();
        failure.forEach(f -> f.accept(new LoadFailure("u", LoadFailure.Reason.HTTP_STATUS, 500, "HTTP 500")));
        assertEquals(List.of("show"), done);

        done.clear();
        load.clear();
        failure.clear();
        desktop(new JoltProperties());
        done.clear();
        load.forEach(l -> l.accept(new PageLoad("u", 200)));
        failure.forEach(f -> f.accept(new LoadFailure("v", LoadFailure.Reason.TIMEOUT, 0, "slow")));
        assertTrue(done.isEmpty(), done.toString());
    }

    @Test
    void closesAStartedContextWhenTheSessionEnds() {
        List<String> closed = new CopyOnWriteArrayList<>();
        GenericApplicationContext context = new GenericApplicationContext();
        context.addApplicationListener(event -> {
            if (event instanceof ContextClosedEvent) {
                closed.add("closed");
            }
        });
        context.refresh();

        CompletableFuture<ConfigurableApplicationContext> starting = new CompletableFuture<>();
        JoltSpringApplication.closeOnSessionEnd(starting, Duration.ofSeconds(5));
        JoltSpringApplication.closeOnSessionEnd(CompletableFuture.failedFuture(new IllegalStateException()), Duration.ofSeconds(5));
        assertTrue(context.isActive());

        JoltSpringApplication.closeOnSessionEnd(CompletableFuture.completedFuture(context), Duration.ofSeconds(5));
        assertTrue(!context.isActive());
        JoltSpringApplication.closeOnSessionEnd(CompletableFuture.completedFuture(context), Duration.ofSeconds(5));
        assertEquals(List.of("closed"), closed);
    }
}
