package io.github.b077as.jolt.mcp;

import java.io.FileInputStream;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.file.Path;

/**
 * The program an AI client starts: it copies standard input to the application's socket and the socket to standard output, and
 * nothing else. It needs the application to be running with agents enabled.
 *
 * <pre>java -cp app.jar io.github.b077as.jolt.mcp.McpBridge &lt;socket&gt;</pre>
 *
 * <p>This one starts a Java runtime per agent, which suits development. A packaged application is better served by a native
 * bridge (jpack's).
 */
public final class McpBridge {

    private McpBridge() {
    }

    public static void main(String[] args) {
        String socket = args.length > 0 ? args[0] : System.getenv(McpOptions.SOCKET_VARIABLE);
        if (socket == null || socket.isBlank() || args.length > 1) {
            System.err.println("usage: McpBridge <socket>");
            System.exit(2);
        }
        System.exit(run(Path.of(socket), new FileInputStream(FileDescriptor.in), new FileOutputStream(FileDescriptor.out)));
    }

    /** Copies both ways until the application closes the connection; returns the exit code. */
    static int run(Path socket, InputStream in, OutputStream out) {
        SocketChannel channel;
        try {
            channel = SocketChannel.open(StandardProtocolFamily.UNIX);
            channel.connect(UnixDomainSocketAddress.of(socket));
        } catch (IOException e) {
            System.err.println("Cannot reach the application at " + socket + ": is it running, with agents enabled? ("
                    + e.getMessage() + ")");
            return 1;
        }
        // platform threads, and the channel itself rather than a stream over it, so reading never holds up writing
        Thread.ofPlatform().daemon().name("jolt-mcp-bridge-send").start(() -> send(in, channel));
        ByteBuffer buffer = ByteBuffer.allocate(64 * 1024);
        try (channel) {
            while (channel.read(buffer) >= 0) {
                out.write(buffer.array(), 0, buffer.position());
                out.flush();
                buffer.clear();
            }
        } catch (IOException e) {
            System.err.println("The connection to the application ended: " + e.getMessage());
            return 1;
        }
        return 0;
    }

    private static void send(InputStream in, SocketChannel channel) {
        byte[] bytes = new byte[64 * 1024];
        try {
            for (int read = in.read(bytes); read >= 0; read = in.read(bytes)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes, 0, read);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
            }
            channel.shutdownOutput(); // the application answers what is left and closes
        } catch (IOException e) {
            try {
                channel.close();
            } catch (IOException ignored) {
                // the reading side reports the end
            }
        }
    }
}
