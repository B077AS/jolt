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
 */
public record TerminalOptions(List<Shell> shells, List<Shell> extraShells, Path directory, Map<String, String> environment,
                              int maxTerminals) {

    public TerminalOptions {
        shells = List.copyOf(shells);
        extraShells = List.copyOf(extraShells);
        environment = Map.copyOf(environment);
        if (maxTerminals < 1) {
            throw new IllegalArgumentException("maxTerminals must be positive: " + maxTerminals);
        }
    }

    public static TerminalOptions defaults() {
        return new TerminalOptions(List.of(), List.of(), null, Map.of(), 16);
    }

    /** Offers exactly these shells instead of the ones found on the machine. */
    public TerminalOptions withShells(Shell... only) {
        return new TerminalOptions(List.of(only), extraShells, directory, environment, maxTerminals);
    }

    /** Offers these besides the shells found on the machine. */
    public TerminalOptions withExtraShells(Shell... extra) {
        return new TerminalOptions(shells, List.of(extra), directory, environment, maxTerminals);
    }

    public TerminalOptions withDirectory(Path start) {
        return new TerminalOptions(shells, extraShells, Objects.requireNonNull(start, "directory"), environment, maxTerminals);
    }

    public TerminalOptions withEnvironment(String variable, String value) {
        Map<String, String> copy = new LinkedHashMap<>(environment);
        copy.put(variable, value);
        return new TerminalOptions(shells, extraShells, directory, copy, maxTerminals);
    }

    public TerminalOptions withMaxTerminals(int max) {
        return new TerminalOptions(shells, extraShells, directory, environment, max);
    }
}
