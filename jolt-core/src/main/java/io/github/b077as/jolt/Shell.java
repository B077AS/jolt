package io.github.b077as.jolt;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A program a terminal can run: usually a shell of the system, which Jolt finds by itself ({@link Terminals#shells()}), but any
 * console program will do.
 *
 * <pre>{@code
 * Shell python = Shell.of("python", "Python", "python", "-i");
 * window.enableTerminals(TerminalOptions.defaults().withExtraShells(python));
 * }</pre>
 *
 * @param id          what the page passes to {@code jolt.terminal.open}
 * @param name        what a person reads in a menu
 * @param command     the program and its arguments; a program without a folder is looked up in {@code PATH}
 * @param environment variables this program gets on top of the terminal's
 */
public record Shell(String id, String name, List<String> command, Map<String, String> environment) {

    public Shell {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        command = List.copyOf(command);
        environment = Map.copyOf(environment);
        if (id.isEmpty() || command.isEmpty() || command.getFirst().isBlank()) {
            throw new IllegalArgumentException("a shell needs an id and a program");
        }
    }

    public static Shell of(String id, String name, String... command) {
        return new Shell(id, name, Arrays.asList(command), Map.of());
    }

    /** This shell with one more environment variable. */
    public Shell withEnvironment(String variable, String value) {
        Map<String, String> copy = new LinkedHashMap<>(environment);
        copy.put(variable, value);
        return new Shell(id, name, command, copy);
    }
}
