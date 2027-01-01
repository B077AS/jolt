package io.github.b077as.jolt;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * A program running in a pseudo-terminal, as Java sees it: see {@link Terminals#open(Shell)}. All methods may be called from any
 * thread.
 */
public interface Terminal extends AutoCloseable {

    /** What is running. */
    Shell shell();

    /** The operating system's id of the process. */
    long processId();

    /**
     * Types {@code text} into the terminal. The Enter key is {@code "\r"}. Never blocks.
     *
     * @throws IllegalStateException if the program is so far behind that 8 MB of input are waiting
     */
    default void write(String text) {
        write(text.getBytes(StandardCharsets.UTF_8));
    }

    /** Like {@link #write(String)} with bytes, which are copied. */
    void write(byte[] data);

    /** Tells the program the terminal has a new size. A page that shows the terminal sets the size itself. */
    void resize(int columns, int rows);

    /**
     * Calls {@code listener} with what the program prints, as the terminal's raw bytes (UTF-8 text mixed with escape sequences; a
     * character may be split between two calls). It first gets what was printed so far, up to the last 256 KB. It runs on the
     * terminal's own thread and should return quickly.
     */
    void onOutput(Consumer<byte[]> listener);

    /** Completes with the program's exit code once it has ended and all its output has been delivered. */
    CompletableFuture<Integer> exit();

    /** Ends the program and what it started. */
    @Override
    void close();
}
