package io.github.b077as.jolt.internal;

import java.io.IOException;

/**
 * One program in a pseudo-terminal of the operating system. One thread reads, one writes and one waits, all platform threads
 * because the calls block; {@link #resize} and {@link #kill} may come from anywhere.
 */
public interface Pty {

    long processId();

    /** Blocks until there is output; returns -1 when there will be no more. */
    int read(byte[] buffer) throws IOException;

    /** Blocks until all of {@code data} is on its way to the program. */
    void write(byte[] data) throws IOException;

    void resize(int columns, int rows);

    /** Blocks until the program ends and returns its exit code. Reading must go on meanwhile. */
    int waitFor() throws InterruptedException;

    /** Ends the program and what it started. Safe to call at any time, also more than once. */
    void kill();

    /** Frees the handles. Called once, after reading and waiting have returned. */
    void release();
}
