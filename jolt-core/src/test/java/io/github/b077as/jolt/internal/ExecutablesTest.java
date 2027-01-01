package io.github.b077as.jolt.internal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExecutablesTest {

    private static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");

    private static Path program(Path folder) throws IOException {
        Path file = Files.createFile(folder.resolve(WINDOWS ? "tool.exe" : "tool"));
        file.toFile().setExecutable(true);
        return file;
    }

    @Test
    void aNameIsLookedUpInThePath(@TempDir Path folder) throws IOException {
        Path file = program(folder);
        assertEquals(file, Executables.find("tool", Map.of("PATH", folder.toString()), WINDOWS));
        assertEquals(file, Executables.find(file.toString(), Map.of(), WINDOWS));
    }

    /** A folder someone opens in an IDE must not be able to stand in for a program by holding a file of that name. */
    @Test
    void relativeAndEmptyPathEntriesAndRelativeProgramsAreNeverSearched() throws IOException {
        Path here = Files.createTempDirectory(Path.of("").toAbsolutePath().resolve("target"), "exe");
        Path file = program(here);
        try {
            Path relative = Path.of("").toAbsolutePath().relativize(here);
            String path = java.io.File.pathSeparator + "." + java.io.File.pathSeparator + relative;
            assertThrows(IOException.class, () -> Executables.find("tool", Map.of("PATH", path), WINDOWS));
            assertThrows(IOException.class,
                    () -> Executables.find(relative.resolve(file.getFileName()).toString(), Map.of("PATH", path), WINDOWS));
        } finally {
            Files.delete(file);
            Files.delete(here);
        }
    }
}
