package io.github.b077as.jolt.mcp;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** The state of one running call. Its connection cancels it; the thread that runs the tool reads it. */
final class Call implements McpCall {

    /** How long a tool's own way of stopping is given before its thread is interrupted as well. */
    private static final long INTERRUPT_DELAY_MILLIS = 250;

    enum Stop { CANCELLED, TIMED_OUT }

    private final McpClient client;
    final Object id;
    /** What was sent, with exact numbers. */
    final Map<?, ?> arguments;
    /** Whether the client has been sent its answer, or is not to get one. */
    final AtomicBoolean answered = new AtomicBoolean();
    private final List<Runnable> actions = new ArrayList<>();
    private volatile String tool = "";
    private volatile Stop stopped;
    private Thread thread;

    Call(McpClient client, Object id, Map<?, ?> arguments) {
        this.client = client;
        this.id = id;
        this.arguments = arguments;
    }

    @Override
    public String tool() {
        return tool;
    }

    void tool(String name) {
        tool = name;
    }

    @Override
    public McpClient client() {
        return client;
    }

    @Override
    public boolean isCancelled() {
        return stopped != null;
    }

    Stop stopped() {
        return stopped;
    }

    @Override
    public void onCancel(Runnable action) {
        synchronized (this) {
            if (stopped == null) {
                actions.add(action);
                return;
            }
        }
        Thread.ofVirtual().name("jolt-mcp-cancel").start(action);
    }

    /** The calling thread starts running the tool. */
    synchronized void running() {
        thread = Thread.currentThread();
        if (stopped != null) {
            thread.interrupt();
        }
    }

    /** The calling thread is done with the tool; no interrupt meant for it is left behind. */
    synchronized void done() {
        thread = null;
        actions.clear();
        Thread.interrupted();
    }

    void stop(Stop reason) {
        List<Runnable> run;
        synchronized (this) {
            if (stopped != null) {
                return;
            }
            stopped = reason;
            run = List.copyOf(actions);
            if (run.isEmpty()) {
                interrupt();
                return;
            }
        }
        // Interrupting a thread that reads from a socket closes it (a database connection, say), so the tool's own way goes first.
        Thread.ofVirtual().name("jolt-mcp-cancel").start(() -> {
            for (Runnable action : run) {
                try {
                    action.run();
                } catch (RuntimeException e) {
                    System.getLogger("io.github.b077as.jolt.mcp").log(System.Logger.Level.WARNING, "cancelling a call failed", e);
                }
            }
            try {
                Thread.sleep(INTERRUPT_DELAY_MILLIS);
            } catch (InterruptedException e) {
                return;
            }
            interrupt();
        });
    }

    private synchronized void interrupt() {
        if (thread != null) {
            thread.interrupt();
        }
    }
}
