package io.github.b077as.jolt.mcp;

import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpServerSession;
import io.modelcontextprotocol.spec.McpServerTransport;
import io.modelcontextprotocol.spec.McpServerTransportProvider;
import reactor.core.publisher.Mono;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One agent on the socket: the SDK's transport for it, and the parts of the protocol that are handled here rather than by the SDK.
 * The SDK's own stdio transport ends the session on one bad line and it ignores cancellation, so neither is used.
 *
 * <p>The socket has one reader and one writer, both platform threads (a virtual thread writing next to a reading one on the same
 * socket can stall on Windows). Tool calls run on virtual threads of their own.
 */
final class Connection implements McpServerTransportProvider, McpServerTransport {

    static final String CALL = "jolt.call";
    /** What the SDK speaks; named here because the description for a closed application needs it without a connection. */
    static final java.util.List<String> PROTOCOL_VERSIONS = java.util.List.of("2024-11-05", "2025-03-26", "2025-06-18", "2025-11-25");

    private static final System.Logger LOG = System.getLogger("io.github.b077as.jolt.mcp");
    /** Answers a client has not read yet; more means it stopped reading. */
    private static final long MAX_QUEUED_BYTES = 32 * 1024 * 1024;
    private static final byte[] END = new byte[0];
    private static final int PARSE_ERROR = -32700;
    private static final int INVALID_REQUEST = -32600;
    private static final int METHOD_NOT_FOUND = -32601;
    private static final int INVALID_PARAMS = -32602;
    private static final int INTERNAL_ERROR = -32603;
    private static final int BUSY = -32000;

    private final McpEndpoint endpoint;
    private final McpOptions options;
    private final SocketChannel channel;
    private final McpJsonMapper json;
    private final int number;
    private final Instant connectedAt = Instant.now();
    private final LinkedBlockingQueue<byte[]> outbox = new LinkedBlockingQueue<>();
    private final AtomicLong queued = new AtomicLong();
    private final Map<String, Call> calls = new ConcurrentHashMap<>();
    private final Semaphore permits;
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile McpServerSession session;
    private volatile McpSyncServer server;
    private volatile McpClient client;
    private Thread writer;
    /** Whether the handshake finished; read and written by the reader thread only. */
    private boolean ready;

    Connection(McpEndpoint endpoint, SocketChannel channel, McpJsonMapper json, int number) {
        this.endpoint = endpoint;
        this.options = endpoint.options();
        this.channel = channel;
        this.json = json;
        this.number = number;
        this.permits = new Semaphore(options.maxConcurrentCalls());
    }

    void start() {
        writer = Thread.ofPlatform().daemon().name("jolt-mcp-write-" + number).start(this::writeLoop);
        Thread.ofPlatform().daemon().name("jolt-mcp-read-" + number).start(this::readLoop);
    }

    /** Who this is, or {@code null} before the handshake. */
    McpClient client() {
        return client;
    }

    // ---------------------------------------------------------------- reading

    private void readLoop() {
        ByteBuffer buffer = ByteBuffer.allocate(64 * 1024);
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        boolean tooLong = false;
        try {
            while (!closed.get() && channel.read(buffer) >= 0) {
                byte[] bytes = buffer.array();
                int from = 0;
                for (int i = 0; i < buffer.position(); i++) {
                    if (bytes[i] != '\n') {
                        continue;
                    }
                    if (!tooLong && line.size() + (i - from) <= options.maxMessageBytes()) {
                        line.write(bytes, from, i - from);
                        receive(line.toString(StandardCharsets.UTF_8).strip());
                    } else {
                        sendError(null, PARSE_ERROR, "the message is too long");
                    }
                    line.reset();
                    tooLong = false;
                    from = i + 1;
                }
                if (!tooLong) {
                    line.write(bytes, from, buffer.position() - from);
                    if (line.size() > options.maxMessageBytes()) {
                        tooLong = true; // skip to the end of this line
                        line.reset();
                    }
                }
                buffer.clear();
            }
            // the client closed its side: what is running may still answer, for a moment
            permits.tryAcquire(options.maxConcurrentCalls(), 1, java.util.concurrent.TimeUnit.SECONDS);
        } catch (IOException e) {
            LOG.log(System.Logger.Level.DEBUG, "an agent's connection ended", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR, "an agent's connection failed", e);
        } finally {
            close();
        }
    }

    private void receive(String text) {
        if (text.isEmpty()) {
            return;
        }
        McpSchema.JSONRPCMessage message;
        try {
            message = McpSchema.deserializeJsonRpcMessage(json, text);
        } catch (Exception e) {
            sendError(null, PARSE_ERROR, "not a JSON-RPC message");
            return;
        }
        if (server == null) {
            server = endpoint.newServer(this); // calls setSessionFactory
        }
        switch (message) {
            case McpSchema.JSONRPCNotification notification -> notified(notification);
            case McpSchema.JSONRPCRequest request -> requested(request, text);
            default -> {
                // an answer to a question this server never asks
            }
        }
    }

    private void notified(McpSchema.JSONRPCNotification notification) {
        switch (notification.method()) {
            case "notifications/initialized" -> {
                if (client != null && !ready) {
                    ready = true;
                    session.handle(notification).block();
                }
            }
            case "notifications/cancelled" -> {
                if (notification.params() instanceof Map<?, ?> params && params.get("requestId") != null) {
                    Call call = calls.get(key(params.get("requestId")));
                    if (call != null) {
                        call.answered.set(true); // a cancelled request is not answered
                        call.stop(Call.Stop.CANCELLED);
                    }
                }
            }
            default -> {
                // nothing else concerns a server that only has tools
            }
        }
    }

    private void requested(McpSchema.JSONRPCRequest request, String text) {
        Object id = request.id();
        if (id == null) {
            sendError(null, INVALID_REQUEST, "a request needs an id");
            return;
        }
        switch (request.method()) {
            case "initialize" -> initialize(request);
            case "ping" -> sendMessage(McpSchema.JSONRPCResponse.result(id, Map.of())).block();
            case "tools/list", "tools/call" -> {
                if (!ready) {
                    sendError(id, INVALID_REQUEST, "initialize first");
                } else if (request.method().equals("tools/list")) {
                    session.handle(request).block();
                } else if (request.params() instanceof Map<?, ?> params && params.get("arguments") != null
                        && !(params.get("arguments") instanceof Map<?, ?>)) {
                    sendError(id, INVALID_PARAMS, "arguments must be an object");
                } else {
                    call(request, text);
                }
            }
            // also what makes a client of a newer protocol fall back to this one
            default -> sendError(id, METHOD_NOT_FOUND, "Method not found: " + request.method());
        }
    }

    private void initialize(McpSchema.JSONRPCRequest request) {
        if (client != null) {
            sendError(request.id(), INVALID_REQUEST, "already initialized");
            return;
        }
        String name = "unknown";
        String version = "";
        if (request.params() instanceof Map<?, ?> params && params.get("clientInfo") instanceof Map<?, ?> info) {
            name = shortened(info.get("name"), name);
            version = shortened(info.get("version"), version);
        }
        client = new McpClient(number, name, version, connectedAt);
        session.handle(request).block();
        endpoint.clientsChanged();
    }

    private static String shortened(Object value, String otherwise) {
        if (!(value instanceof String text) || text.isBlank()) {
            return otherwise;
        }
        StringBuilder clean = new StringBuilder();
        text.codePoints().filter(c -> !Character.isISOControl(c)).limit(80).forEach(clean::appendCodePoint);
        return clean.toString();
    }

    private void call(McpSchema.JSONRPCRequest request, String text) {
        String key = key(request.id());
        if (calls.containsKey(key)) {
            sendError(request.id(), INVALID_REQUEST, "a call with this id is still running");
            return;
        }
        Map<?, ?> arguments;
        try {
            arguments = exactArguments(text);
        } catch (IllegalArgumentException e) {
            sendError(request.id(), INVALID_PARAMS, "the arguments hold a number that is too large");
            return;
        }
        if (!permits.tryAcquire()) {
            sendError(request.id(), BUSY,
                    "Too many calls at once (the limit is " + options.maxConcurrentCalls() + "). Wait for one to finish.");
            return;
        }
        Call call = new Call(client, request.id(), arguments);
        calls.put(key, call);
        Thread.ofVirtual().name("jolt-mcp-call").start(() -> {
            try {
                McpTransportContext context = McpTransportContext.create(Map.of(CALL, call));
                session.handle(request).contextWrite(c -> c.put(McpTransportContext.KEY, context)).block();
            } catch (RuntimeException e) {
                if (!call.answered.get()) {
                    LOG.log(System.Logger.Level.ERROR, "a tool call could not be answered", e);
                    sendError(request.id(), INTERNAL_ERROR, "Internal error");
                }
            } finally {
                calls.remove(key);
                permits.release();
            }
        });
    }

    /** The arguments with their numbers as written: the SDK's reader rounds a decimal to a double. */
    private static Map<?, ?> exactArguments(String text) {
        return io.github.b077as.jolt.internal.BasicJson.parse(text) instanceof Map<?, ?> message
                && message.get("params") instanceof Map<?, ?> params
                && params.get("arguments") instanceof Map<?, ?> arguments ? arguments : Map.of();
    }

    /** Ids are text or numbers, and {@code 1} is not {@code "1"}. */
    private static String key(Object id) {
        return (id instanceof String ? "s" : "n") + id;
    }

    // ---------------------------------------------------------------- writing

    @Override
    public Mono<Void> sendMessage(McpSchema.JSONRPCMessage message) {
        return Mono.fromRunnable(() -> {
            if (message instanceof McpSchema.JSONRPCResponse response && response.id() != null) {
                Call call = calls.get(key(response.id()));
                if (call != null && !call.answered.compareAndSet(false, true)) {
                    return; // cancelled or timed out meanwhile
                }
            }
            write(withoutDetails(message));
        });
    }

    /** The SDK answers a request it cannot handle with the exception's own text, which is not for the client to see. */
    private static McpSchema.JSONRPCMessage withoutDetails(McpSchema.JSONRPCMessage message) {
        if (message instanceof McpSchema.JSONRPCResponse response && response.error() != null
                && response.error().code() == INTERNAL_ERROR) {
            LOG.log(System.Logger.Level.DEBUG, "a request failed: " + response.error().message());
            return McpSchema.JSONRPCResponse.error(response.id(),
                    new McpSchema.JSONRPCResponse.JSONRPCError(INTERNAL_ERROR, "Internal error"));
        }
        return message;
    }

    /** Sends without asking whether the call has been answered: the caller has taken that over. */
    void write(McpSchema.JSONRPCMessage message) {
        try {
            enqueue((json.writeValueAsString(message) + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            LOG.log(System.Logger.Level.ERROR, "an answer could not be written", e);
        }
    }

    private void sendError(Object id, int code, String message) {
        // written by hand: the id of an unreadable message is null, which the SDK's record does not allow
        String text = "{\"jsonrpc\":\"2.0\",\"id\":" + io.github.b077as.jolt.internal.BasicJson.encode(id)
                + ",\"error\":{\"code\":" + code + ",\"message\":" + io.github.b077as.jolt.internal.BasicJson.quote(message) + "}}\n";
        enqueue(text.getBytes(StandardCharsets.UTF_8));
    }

    private void enqueue(byte[] bytes) {
        if (closed.get()) {
            return;
        }
        if (queued.addAndGet(bytes.length) > MAX_QUEUED_BYTES) {
            LOG.log(System.Logger.Level.WARNING, "an agent stopped reading; its connection is closed");
            close();
            return;
        }
        outbox.add(bytes);
    }

    private void writeLoop() {
        try {
            for (byte[] bytes = outbox.take(); bytes != END; bytes = outbox.take()) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                queued.addAndGet(-bytes.length);
            }
        } catch (IOException e) {
            LOG.log(System.Logger.Level.DEBUG, "writing to an agent failed", e);
            close();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------------------------------------------------------------- ending

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        for (Call call : calls.values()) {
            call.answered.set(true);
            call.stop(Call.Stop.CANCELLED);
        }
        outbox.add(END);
        if (writer != null && writer != Thread.currentThread()) {
            try {
                writer.join(500); // what is queued goes out, unless the client stopped reading
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            channel.close();
        } catch (IOException e) {
            LOG.log(System.Logger.Level.DEBUG, "closing an agent's connection", e);
        }
        McpSyncServer built = server;
        if (built != null) {
            built.close();
        }
        endpoint.closed(this);
    }

    // ---------------------------------------------------------------- the rest of what the SDK asks of a transport

    @Override
    public void setSessionFactory(McpServerSession.Factory factory) {
        session = factory.create(this);
    }

    @Override
    public <T> T unmarshalFrom(Object data, TypeRef<T> type) {
        return json.convertValue(data, type);
    }

    @Override
    public Mono<Void> notifyClients(String method, Object params) {
        return Mono.empty();
    }

    @Override
    public java.util.List<String> protocolVersions() {
        return PROTOCOL_VERSIONS;
    }

    @Override
    public Mono<Void> closeGracefully() {
        return Mono.empty(); // the endpoint and the reader close connections
    }
}
