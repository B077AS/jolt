package io.github.b077as.jolt.internal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DownloadFilesTest {

    @TempDir
    Path folder;

    private List<String> names(Path directory) throws IOException {
        try (var files = Files.list(directory)) {
            return files.map(file -> file.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void replaceOverwritesAndLeavesNothingElseBehind() throws IOException {
        Path file = folder.resolve("a.txt");
        Files.writeString(file, "something older and longer");
        DownloadFiles.replace(file, "new".getBytes());
        assertEquals("new", Files.readString(file));
        assertEquals(List.of("a.txt"), names(folder));
    }

    @Test
    void replaceFailsWithoutTheFolder() {
        assertThrows(IOException.class, () -> DownloadFiles.replace(folder.resolve("missing/a.txt"), new byte[1]));
    }

    @Test
    void addToNeverReplaces() throws IOException {
        Path into = folder.resolve("downloads");
        DownloadFiles.addTo(into, "a.txt", "1".getBytes());
        DownloadFiles.addTo(into, "a.txt", "2".getBytes());
        DownloadFiles.addTo(into, "plain", "3".getBytes());
        Path last = DownloadFiles.addTo(into, "plain", "4".getBytes());
        assertEquals("plain (1)", last.getFileName().toString());
        assertEquals(List.of("a (1).txt", "a.txt", "plain", "plain (1)"), names(into));
        assertEquals("1", Files.readString(into.resolve("a.txt")));
    }
}
