package io.github.b077as.jolt;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Settings for {@link WebWindow#enableTerminals(TerminalOptions)}.
 *
 * @param shells       the shells on offer; empty means the ones Jolt finds on this machine
 * @param extraShells  offered after {@code shells}
 * @param directory    where new terminals start, or {@code null} for the user's home folder
 * @param environment  variables every terminal gets on top of the application's own
 * @param maxTerminals how many terminals the page may have running at once
 * @param directoriesFromPage whether the page may name the folder a terminal starts in
 */
public record TerminalOptions(List<Shell> shells, List<Shell> extraShells, Path directory, Map<String, String> environment,
                              int maxTerminals, boolean directoriesFromPage) {

    public TerminalOptions {
        shells = List.copyOf(shells);
        extraShells = List.copyOf(extraShells);
        environment = Map.copyOf(environment);
        if (maxTerminals < 1) {
            throw new IllegalArgumentException("maxTerminals must be positive: " + maxTerminals);
        }
    }

    public static TerminalOptions defaults() {
        return new TerminalOptions(List.of(), List.of(), null, Map.of(), 16, false);
    }

    /** Offers exactly these shells instead of the ones found on the machine. */
    public TerminalOptions withShells(Shell... only) {
        return new TerminalOptions(List.of(only), extraShells, directory, environment, maxTerminals, directoriesFromPage);
    }

    /** Offers these besides the shells found on the machine. */
    public TerminalOptions withExtraShells(Shell... extra) {
        return new TerminalOptions(shells, List.of(extra), directory, environment, maxTerminals, directoriesFromPage);
    }

    public TerminalOptions withDirectory(Path start) {
        return new TerminalOptions(shells, extraShells, Objects.requireNonNull(start, "directory"), environment, maxTerminals,
                directoriesFromPage);
    }

    public TerminalOptions withEnvironment(String variable, String value) {
        Map<String, String> copy = new LinkedHashMap<>(environment);
        copy.put(variable, value);
        return new TerminalOptions(shells, extraShells, directory, copy, maxTerminals, directoriesFromPage);
    }

    public TerminalOptions withMaxTerminals(int max) {
        return new TerminalOptions(shells, extraShells, directory, environment, max, directoriesFromPage);
    }

    /**
     * Lets the page say where a terminal starts, with {@code jolt.terminal.open(id, { directory })}: any existing folder of this
     * computer, not a network share. Without this, only Java chooses ({@link Terminals#open(Shell, Path)}).
     */
    public TerminalOptions withDirectoriesFromPage() {
        return new TerminalOptions(shells, extraShells, directory, environment, maxTerminals, true);
    }
}
