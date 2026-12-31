package io.github.b077as.jolt.mcp;

/** One call of a tool, while it runs. */
public interface McpCall {

    /** The name of the tool that was called. */
    String tool();

    /** Who is calling. */
    McpClient client();

    /** Whether the client gave up, the call ran out of time or the connection closed. */
    boolean isCancelled();

    /**
     * Runs {@code action} if the call is cancelled, to stop work that interrupting the thread does not stop (such as
     * {@code statement::cancel}). Runs it at once if the call is cancelled already. It runs on another thread.
     */
    void onCancel(Runnable action);

    /** Throws {@link java.util.concurrent.CancellationException} if the call is cancelled. */
    default void throwIfCancelled() {
        if (isCancelled()) {
            throw new java.util.concurrent.CancellationException("the call was cancelled");
        }
    }
}
