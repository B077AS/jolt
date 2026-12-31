package io.github.b077as.jolt.mcp;

import io.github.b077as.jolt.AppOptions;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Objects;

/**
 * What an {@link McpEndpoint} is and its limits.
 *
 * @param name               the server name the client sees
 * @param version            the application's version
 * @param instructions       what an agent should know before using the tools, or empty
 * @param socket             the socket file to listen on (see {@link #defaultSocket})
 * @param maxClients         agents connected at once
 * @param maxConcurrentCalls calls running at once per agent
 * @param callTimeout        how long a call may run, unless the tool says otherwise
 * @param maxResultChars     the largest result an agent is sent; a longer one is an error that asks for less
 * @param maxMessageBytes    the largest message accepted from a client
 */
public record McpOptions(String name, String version, String instructions, Path socket, int maxClients, int maxConcurrentCalls,
                         Duration callTimeout, int maxResultChars, int maxMessageBytes) {

    /** A Unix socket's path must fit in about 100 bytes. */
    private static final int MAX_SOCKET_PATH = 100;

    /** Set by a launcher that starts the bridge and the application, so both use the same socket. */
    public static final String SOCKET_VARIABLE = "JPACK_BRIDGE_SOCKET";

    public McpOptions {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(instructions, "instructions");
        Objects.requireNonNull(socket, "socket");
        Objects.requireNonNull(callTimeout, "callTimeout");
        if (name.isBlank() || version.isBlank()) {
            throw new IllegalArgumentException("name and version must not be blank");
        }
        if (maxClients < 1 || maxConcurrentCalls < 1 || maxResultChars < 1 || maxMessageBytes < 1024
                || callTimeout.isNegative() || callTimeout.isZero()) {
            throw new IllegalArgumentException("limits must be positive");
        }
    }

    /** Options with the default socket in the application's data directory. */
    public static McpOptions of(AppOptions app, String name, String version) {
        return of(name, version, defaultSocket(app.dataDirectory()));
    }

    public static McpOptions of(String name, String version, Path socket) {
        return new McpOptions(name, version, "", socket, 8, 8, Duration.ofSeconds(60), 100_000, 4 * 1024 * 1024);
    }

    public McpOptions withInstructions(String instructions) {
        return new McpOptions(name, version, instructions, socket, maxClients, maxConcurrentCalls, callTimeout, maxResultChars,
                maxMessageBytes);
    }

    public McpOptions withSocket(Path socket) {
        return new McpOptions(name, version, instructions, socket, maxClients, maxConcurrentCalls, callTimeout, maxResultChars,
                maxMessageBytes);
    }

    public McpOptions withMaxClients(int maxClients) {
        return new McpOptions(name, version, instructions, socket, maxClients, maxConcurrentCalls, callTimeout, maxResultChars,
                maxMessageBytes);
    }

    public McpOptions withMaxConcurrentCalls(int maxConcurrentCalls) {
        return new McpOptions(name, version, instructions, socket, maxClients, maxConcurrentCalls, callTimeout, maxResultChars,
                maxMessageBytes);
    }

    public McpOptions withCallTimeout(Duration callTimeout) {
        return new McpOptions(name, version, instructions, socket, maxClients, maxConcurrentCalls, callTimeout, maxResultChars,
                maxMessageBytes);
    }

    public McpOptions withMaxResultChars(int maxResultChars) {
        return new McpOptions(name, version, instructions, socket, maxClients, maxConcurrentCalls, callTimeout, maxResultChars,
                maxMessageBytes);
    }

    public McpOptions withMaxMessageBytes(int maxMessageBytes) {
        return new McpOptions(name, version, instructions, socket, maxClients, maxConcurrentCalls, callTimeout, maxResultChars,
                maxMessageBytes);
    }

    /**
     * The socket a launcher named ({@value #SOCKET_VARIABLE}), otherwise {@code mcp.sock} in {@code dataDirectory}, or in a private
     * folder under the temporary directory when that path is too long for a socket.
     */
    public static Path defaultSocket(Path dataDirectory) {
        String given = System.getenv(SOCKET_VARIABLE);
        if (given != null && !given.isBlank()) {
            return Path.of(given);
        }
        Path inData = dataDirectory.toAbsolutePath().resolve("mcp.sock");
        if (inData.toString().getBytes(StandardCharsets.UTF_8).length <= MAX_SOCKET_PATH) {
            return inData;
        }
        String runtime = System.getenv("XDG_RUNTIME_DIR");
        Path root = Path.of(runtime != null && !runtime.isBlank() ? runtime : System.getProperty("java.io.tmpdir"));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((dataDirectory.toAbsolutePath() + "|" + System.getProperty("user.name")).getBytes(StandardCharsets.UTF_8));
            Path directory = root.resolve("jolt-mcp-" + HexFormat.of().formatHex(hash, 0, 8));
            if (!Files.isDirectory(directory)) {
                try {
                    Files.createDirectories(directory,
                            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
                } catch (UnsupportedOperationException notPosix) {
                    Files.createDirectories(directory); // the temporary directory is per user already
                }
            }
            return directory.resolve("s.sock");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot make a folder for the socket", e);
        }
    }
}
