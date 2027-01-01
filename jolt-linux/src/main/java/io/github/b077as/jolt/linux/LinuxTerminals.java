package io.github.b077as.jolt.linux;

import io.github.b077as.jolt.Shell;
import io.github.b077as.jolt.internal.Pty;
import io.github.b077as.jolt.internal.PtyBackend;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Terminals on Linux: pseudo-terminals, and the shells this machine has. */
final class LinuxTerminals implements PtyBackend {

    /** The interactive shells worth offering; {@code /etc/shells} also lists restricted ones and programs such as tmux. */
    private static final Set<String> KNOWN = Set.of("bash", "zsh", "fish", "nu", "pwsh", "ksh", "tcsh", "csh");

    static PtyBackend backend() {
        if (!LinuxPty.available()) {
            throw new UnsupportedOperationException("terminals need glibc 2.29 or later");
        }
        return new LinuxTerminals();
    }

    @Override
    public Pty start(List<String> command, Path directory, Map<String, String> environment, int columns, int rows)
            throws IOException {
        return LinuxPty.start(command, directory, environment, columns, rows);
    }

    @Override
    public List<Shell> shells() {
        List<String> listed = new ArrayList<>();
        try {
            listed.addAll(Files.readAllLines(Path.of("/etc/shells")));
        } catch (IOException e) {
            // no list: only the user's shell and sh
        }
        return shells(System.getenv("SHELL"), listed);
    }

    /** The user's own shell first, then the known ones of {@code /etc/shells}, each name once; {@code sh} if there is none. */
    static List<Shell> shells(String users, List<String> listed) {
        Map<String, Shell> shells = new LinkedHashMap<>();
        if (users != null) {
            add(shells, users.strip());
        }
        for (String line : listed) {
            String path = line.strip();
            int slash = path.lastIndexOf('/');
            if (path.startsWith("/") && KNOWN.contains(path.substring(slash + 1))) {
                add(shells, path);
            }
        }
        if (shells.isEmpty()) {
            add(shells, "/bin/sh");
        }
        return List.copyOf(shells.values());
    }

    private static void add(Map<String, Shell> shells, String path) {
        if (!path.startsWith("/") || !Files.isExecutable(Path.of(path))) {
            return;
        }
        String name = path.substring(path.lastIndexOf('/') + 1);
        if (name.equals("nologin") || name.equals("false")) {
            return; // the "shell" of an account that has none
        }
        String[] command = name.equals("pwsh") ? new String[] {path, "-NoLogo"} : new String[] {path};
        shells.putIfAbsent(name, Shell.of(name, name, command));
    }
}
