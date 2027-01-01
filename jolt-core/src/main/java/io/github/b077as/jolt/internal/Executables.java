package io.github.b077as.jolt.internal;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Finding a program the way a shell would, except that the current folder is never searched. */
public final class Executables {

    private static final List<String> WINDOWS_EXTENSIONS = List.of("", ".exe", ".com", ".cmd", ".bat");

    private Executables() {}

    /**
     * @param program an absolute path, or a file name to look for in {@code PATH}
     * @throws IOException if there is no such program
     */
    public static Path find(String program, Map<String, String> environment, boolean windows) throws IOException {
        try {
            Path given = Path.of(program);
            if (given.isAbsolute()) {
                Path found = withExtension(given, windows);
                if (found != null) {
                    return found;
                }
            } else if (given.getNameCount() == 1) {
                for (String folder : path(environment, windows).split(Pattern.quote(File.pathSeparator))) {
                    if (folder.isBlank()) {
                        continue;
                    }
                    Path candidate = Path.of(folder.replace("\"", "")).resolve(program);
                    Path found = candidate.isAbsolute() ? withExtension(candidate, windows) : null;
                    if (found != null) {
                        return found;
                    }
                }
            }
        } catch (InvalidPathException e) {
            // falls through: a program with such a name does not exist
        }
        throw new IOException("program not found: " + program);
    }

    /** Windows names its variables without regard to case, and calls this one "Path" more often than not. */
    private static String path(Map<String, String> environment, boolean windows) {
        for (Map.Entry<String, String> variable : environment.entrySet()) {
            if (windows ? variable.getKey().equalsIgnoreCase("PATH") : variable.getKey().equals("PATH")) {
                return variable.getValue();
            }
        }
        return "";
    }

    private static Path withExtension(Path candidate, boolean windows) {
        if (!windows) {
            return Files.isRegularFile(candidate) && Files.isExecutable(candidate) ? candidate : null;
        }
        String name = candidate.getFileName().toString();
        for (String extension : WINDOWS_EXTENSIONS) {
            if (extension.isEmpty() && name.indexOf('.') < 0) {
                continue; // "git" is not a program on Windows, "git.exe" is
            }
            Path file = candidate.resolveSibling(name + extension);
            // a Store alias is a link Java cannot follow, yet it starts
            if (Files.exists(file, java.nio.file.LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(file)) {
                return file;
            }
        }
        return null;
    }
}
