package io.github.b077as.jolt.internal;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** Writes the downloads that Jolt saves itself, because the web view cannot. */
public final class DownloadFiles {

    private DownloadFiles() {}

    /**
     * Writes {@code content} to {@code file}, replacing it. The content is written next to it first and then moved into
     * place, so the file never holds half of it. The folder must exist.
     */
    public static void replace(Path file, byte[] content) throws IOException {
        Path part = file.resolveSibling(".jolt-" + UUID.randomUUID() + ".part");
        try {
            Files.write(part, content, StandardOpenOption.CREATE_NEW);
            try {
                Files.move(part, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(part);
        }
    }

    /**
     * Writes {@code content} into {@code folder} (created if missing) as {@code name}, replacing nothing: a name that is
     * taken gets a number, as in {@code report (1).txt}.
     *
     * @param name a plain file name, see {@link FileNames#safe}
     * @return the file written
     */
    public static Path addTo(Path folder, String name, byte[] content) throws IOException {
        Files.createDirectories(folder);
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        for (int number = 0; ; number++) {
            Path file = folder.resolve(number == 0 ? name : stem + " (" + number + ")" + extension);
            try {
                Files.write(file, content, StandardOpenOption.CREATE_NEW);
                return file;
            } catch (FileAlreadyExistsException e) {
                // the next number
            }
        }
    }
}
