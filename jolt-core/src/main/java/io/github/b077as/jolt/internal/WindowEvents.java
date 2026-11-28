package io.github.b077as.jolt.internal;

import io.github.b077as.jolt.CloseDecision;
import io.github.b077as.jolt.CrashEvent;
import io.github.b077as.jolt.DownloadDecision;
import io.github.b077as.jolt.DownloadRequest;
import io.github.b077as.jolt.LoadFailure;
import io.github.b077as.jolt.PageLoad;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * A window's load, crash, download and close handlers, and the rules for them. Shared by the backends so both behave the
 * same; the backends only turn native events into these calls and carry out the answers.
 *
 * <p>Handlers may be registered from any thread. Everything else is called on the UI thread, and no application code runs
 * inside the call: it is queued through the {@code poster}, because calling back into a web view from inside one of its
 * own native events is not safe.
 */
public final class WindowEvents {

    private static final System.Logger LOG = System.getLogger("io.github.b077as.jolt");

    /** Automatic reloads allowed within {@link #RELOAD_PERIOD_NANOS}; a page that crashes as it loads must not loop. */
    static final int MAX_RELOADS = 3;
    static final long RELOAD_PERIOD_NANOS = 60_000_000_000L;
    /** How long a page has to say it got a close question; generous, because a busy page must not lose work to it. */
    static final long ACKNOWLEDGE_MILLIS = 5_000;

    private final Consumer<Runnable> poster;
    private final SecurityGuard guard;
    private final LongSupplier clock;
    private final long acknowledgeMillis;

    private final CopyOnWriteArrayList<Consumer<PageLoad>> loadListeners = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Consumer<LoadFailure>> failureListeners = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Consumer<CrashEvent>> crashListeners = new CopyOnWriteArrayList<>();
    private volatile boolean reloadOnCrash;
    private volatile Function<DownloadRequest, DownloadDecision> downloadHandler;
    private volatile Supplier<CloseDecision> closeHandler;

    // UI thread only
    private final ArrayDeque<Long> reloads = new ArrayDeque<>();
    private boolean closePending;
    private Question question;
    private long questions;
    private boolean gone;

    /** A close question the page has been asked. */
    private static final class Question {
        private final long id;
        private final CompletableFuture<Boolean> answer = new CompletableFuture<>();
        private boolean acknowledged;

        private Question(long id) {
            this.id = id;
        }
    }

    public WindowEvents(Consumer<Runnable> poster, SecurityGuard guard) {
        this(poster, guard, System::nanoTime);
    }

    WindowEvents(Consumer<Runnable> poster, SecurityGuard guard, LongSupplier clock) {
        this(poster, guard, clock, ACKNOWLEDGE_MILLIS);
    }

    WindowEvents(Consumer<Runnable> poster, SecurityGuard guard, LongSupplier clock, long acknowledgeMillis) {
        this.poster = Objects.requireNonNull(poster, "poster");
        this.guard = Objects.requireNonNull(guard, "guard");
        this.clock = clock;
        this.acknowledgeMillis = acknowledgeMillis;
    }

    // ---- registration (any thread) ----

    public void onLoad(Consumer<PageLoad> listener) {
        loadListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    public void onLoadFailed(Consumer<LoadFailure> listener) {
        failureListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    public void onCrash(Consumer<CrashEvent> listener) {
        crashListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    public void setReloadOnCrash(boolean reload) {
        reloadOnCrash = reload;
    }

    public void onDownload(Function<DownloadRequest, DownloadDecision> handler) {
        downloadHandler = handler;
    }

    public void onCloseRequest(Supplier<CloseDecision> handler) {
        closeHandler = handler;
    }

    // ---- events (UI thread) ----

    /** A top-level document finished, with an HTTP status of {@code status} (0 if unknown). */
    public void loaded(String url, int status) {
        if (status >= 400) {
            failed(new LoadFailure(url, LoadFailure.Reason.HTTP_STATUS, status, "HTTP " + status));
            return;
        }
        pageReplaced();
        notify(loadListeners, new PageLoad(url, status), "onLoad");
    }

    public void failed(LoadFailure failure) {
        LOG.log(System.Logger.Level.DEBUG, "loading " + failure.url() + " failed: " + failure.reason() + " (" + failure.detail() + ")");
        pageReplaced();
        notify(failureListeners, failure, "onLoadFailed");
    }

    /**
     * The page's process is in trouble. Reports it and says whether the backend should now reload the page (after this
     * call; the listeners are queued).
     */
    public boolean crashed(CrashEvent.Reason reason) {
        boolean reload = false;
        boolean recoverable = reason == CrashEvent.Reason.PROCESS_EXITED || reason == CrashEvent.Reason.OUT_OF_MEMORY;
        if (recoverable && reloadOnCrash) {
            long now = clock.getAsLong();
            while (!reloads.isEmpty() && now - reloads.peekFirst() > RELOAD_PERIOD_NANOS) {
                reloads.removeFirst();
            }
            if (reloads.size() < MAX_RELOADS) {
                reloads.addLast(now);
                reload = true;
            } else {
                LOG.log(System.Logger.Level.WARNING, "the page crashed " + (MAX_RELOADS + 1) + " times within a minute; not reloading it again");
            }
        }
        if (reason != CrashEvent.Reason.UNRESPONSIVE) {
            pageReplaced();
        }
        // an unresponsive page is reported again and again while it lasts
        LOG.log(reason == CrashEvent.Reason.UNRESPONSIVE ? System.Logger.Level.DEBUG : System.Logger.Level.WARNING,
                "the web page process reported " + reason + (reload ? "; reloading" : ""));
        notify(crashListeners, new CrashEvent(reason, reload), "onCrash");
        return reload;
    }

    /** What a backend does with a download. */
    public enum DownloadAction {
        /** Nothing to do with Jolt: let the web view do what it does by itself. */
        WEB_VIEW_DEFAULT,
        /** Refuse it now. */
        DENY,
        /** Hold it; {@code answer} given to {@link #download} is called later on the UI thread. */
        ASK
    }

    /**
     * Whether {@link #download} decides each download itself, rather than leaving it to the web view. A web view's own
     * limits on how many downloads a page may start then have nothing left to protect.
     */
    public boolean judgesDownloads() {
        return downloadHandler != null || guard.policy().blockDownloads();
    }

    /**
     * A download is about to start. With a handler it decides ({@link DownloadAction#ASK}: {@code answer} then receives the
     * destination, or empty to refuse); without one the {@link io.github.b077as.jolt.SecurityPolicy} does.
     */
    public DownloadAction download(DownloadRequest request, Consumer<Optional<Path>> answer) {
        Function<DownloadRequest, DownloadDecision> handler = downloadHandler;
        if (handler == null) {
            return guard.allowDownload(request.url()) ? DownloadAction.WEB_VIEW_DEFAULT : DownloadAction.DENY;
        }
        poster.accept(() -> {
            DownloadDecision decision;
            try {
                decision = Objects.requireNonNull(handler.apply(request), "the download handler returned null");
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.ERROR, "onDownload handler failed; the download is refused", e);
                answer.accept(Optional.empty());
                return;
            }
            decision.destination().whenComplete((destination, failure) -> poster.accept(() -> {
                Optional<Path> chosen = destination == null ? Optional.empty() : destination;
                if (failure != null) {
                    LOG.log(System.Logger.Level.ERROR, "choosing a download destination failed; the download is refused", failure);
                    chosen = Optional.empty();
                } else if (chosen.isPresent() && !chosen.get().isAbsolute()) {
                    LOG.log(System.Logger.Level.ERROR, "the download destination is not an absolute path; refused: " + chosen.get());
                    chosen = Optional.empty();
                }
                answer.accept(chosen);
            }));
        });
        return DownloadAction.ASK;
    }

    /**
     * The user (or the page's {@code window.close()}) wants to close the window.
     *
     * @return false if there is no handler, so the backend closes the window as usual; true if the request is taken care of
     *         here, and {@code close} runs later if the handler allows it
     */
    public boolean interceptClose(Runnable close) {
        Supplier<CloseDecision> handler = closeHandler;
        if (handler == null) {
            return false;
        }
        if (closePending) {
            return true; // one question at a time
        }
        closePending = true;
        poster.accept(() -> {
            CloseDecision decision;
            try {
                decision = Objects.requireNonNull(handler.get(), "the close handler returned null");
            } catch (RuntimeException e) {
                closePending = false;
                LOG.log(System.Logger.Level.ERROR, "onCloseRequest handler failed; the window stays open", e);
                return;
            }
            decision.allowed().whenComplete((allowed, failure) -> poster.accept(() -> {
                closePending = false;
                if (failure != null) {
                    LOG.log(System.Logger.Level.ERROR, "the close decision failed; the window stays open", failure);
                } else if (Boolean.TRUE.equals(allowed)) {
                    close.run();
                }
            }));
        });
        return true;
    }

    // ---- asking the page whether to close ----

    /**
     * Puts a close question to the page (see {@code WebWindow.askPageToClose}). While one is waiting, asking again gives its
     * answer. The result completes on the UI thread. Any thread.
     *
     * @param eval the window's {@code eval}
     */
    public CompletableFuture<Boolean> askPage(Function<String, CompletableFuture<String>> eval) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        poster.accept(() -> {
            if (gone) {
                result.complete(true);
                return;
            }
            Question asked = question;
            if (asked == null) {
                asked = new Question(++questions);
                question = asked;
                put(asked, eval);
            }
            asked.answer.thenAccept(result::complete);
        });
        return result;
    }

    private void put(Question asked, Function<String, CompletableFuture<String>> eval) {
        eval.apply(PageCloseProtocol.ask(asked.id)).whenComplete((reached, failure) -> {
            if (failure != null || !"true".equals(reached)) {
                poster.accept(() -> settle(asked, true)); // there is no page that could be asked
            }
        });
        CompletableFuture.delayedExecutor(acknowledgeMillis, TimeUnit.MILLISECONDS).execute(() -> poster.accept(() -> {
            if (question == asked && !asked.acknowledged) {
                LOG.log(System.Logger.Level.WARNING, "the page did not respond to a close request within " + acknowledgeMillis + " ms");
                settle(asked, true);
            }
        }));
    }

    /**
     * A message of {@link PageCloseProtocol} from the page at {@code source}. Only trusted pages are heard, whatever
     * {@code restrictMessages} says: an answer can keep the window open. UI thread.
     *
     * @param bringForward shows the window and gives it the focus
     */
    public void pageAnswered(String message, String source, Runnable bringForward) {
        Question asked = question;
        if (asked == null || !guard.policy().trusts(source)) {
            return;
        }
        String[] parts = message.substring(PageCloseProtocol.PREFIX.length()).split(":", -1);
        if (parts.length != 2 || !parts[0].equals(Long.toString(asked.id))) {
            return;
        }
        switch (parts[1]) {
            case "ack" -> asked.acknowledged = true;
            case "front" -> poster.accept(bringForward);
            case "yes" -> settle(asked, true);
            case "no" -> settle(asked, false);
            default -> { }
        }
    }

    /** The window is being destroyed: nobody is left to answer, and nothing is left to keep open. UI thread. */
    public void windowGone() {
        gone = true;
        if (question != null) {
            settle(question, true);
        }
    }

    /**
     * Another document is there now, or none. A page that was deciding cannot answer any more, so the window stays. A
     * question no handler has taken yet is left to its own checks: it may be on its way to the new page.
     */
    private void pageReplaced() {
        if (question != null && question.acknowledged) {
            settle(question, false);
        }
    }

    /** The answer is queued, so that nothing waiting for it runs inside a native event. */
    private void settle(Question asked, boolean close) {
        if (question == asked) {
            question = null;
            poster.accept(() -> asked.answer.complete(close));
        }
    }

    private <T> void notify(CopyOnWriteArrayList<Consumer<T>> listeners, T event, String name) {
        if (listeners.isEmpty()) {
            return;
        }
        poster.accept(() -> {
            for (Consumer<T> listener : listeners) {
                try {
                    listener.accept(event);
                } catch (RuntimeException e) {
                    LOG.log(System.Logger.Level.ERROR, name + " listener failed", e);
                }
            }
        });
    }
}
