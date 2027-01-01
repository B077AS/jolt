package io.github.b077as.jolt.internal;

import io.github.b077as.jolt.Shell;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** What a platform provides for terminals. */
public interface PtyBackend {

    /** The shells on this machine, the default one first. */
    List<Shell> shells();

    /**
     * Starts a program in a new pseudo-terminal.
     *
     * @param command     the program (an absolute path) and its arguments
     * @param environment the complete environment
     */
    Pty start(List<String> command, Path directory, Map<String, String> environment, int columns, int rows) throws IOException;
}
