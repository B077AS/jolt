package io.github.b077as.jolt.mcp;

import io.github.b077as.jolt.internal.BasicJson;
import io.github.b077as.jolt.mcp.internal.ToolSchema;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * The application's side of MCP: the tools agents may call, and the socket they are served on.
 *
 * <pre>{@code
 * record Find(@Describe("Part of the title") String text, @Nullable Integer limit) {}
 *
 * var mcp = McpEndpoint.create(McpOptions.of(appOptions, "Notes", "1.0"));
 * mcp.tool("find_notes", Find.class, (call, p) -> notes.find(p.text(), p.limit()))
 *    .description("Finds notes by title")
 *    .readOnly();
 * mcp.setEnabled(settings.agentsAllowed());
 * }</pre>
 *
 * <p>Nothing listens until {@link #start()} or {@code setEnabled(true)}. Only programs of the same user can open the socket;
 * any of them can, so this is no protection against other software the user runs. All methods may be called from any thread.
 *
 * <p>While it listens it leaves a description of itself next to the socket ({@code <socket>.mcp}: the protocol versions, the
 * {@code initialize} result and the tools), which stays behind when the application ends. jpack's bridge answers an agent from
 * it while the application is closed, so that only a tool call has to start it.
 */
public final class McpEndpoint implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger("io.github.b077as.jolt.mcp");
    /** What every client accepts as a tool's name. */
    private static final Pattern TOOL_NAME = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final McpOptions options;
    private final Map<String, McpTool> tools = Collections.synchronizedMap(new LinkedHashMap<>());
    private final java.util.Set<Connection> connections = ConcurrentHashMap.newKeySet();
    private final List<Consumer<List<McpClient>>> clientListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<McpActivity>> activityListeners = new CopyOnWriteArrayList<>();
    private final AtomicInteger numbers = new AtomicInteger();
    private ServerSocketChannel server;
    private volatile ScheduledExecutorService timer;
    private McpJsonMapper json;
    private boolean closed;

    private McpEndpoint(McpOptions options) {
        this.options = options;
    }

    public static McpEndpoint create(McpOptions options) {
        return new McpEndpoint(Objects.requireNonNull(options, "options"));
    }

    public McpOptions options() {
        return options;
    }

    /** Declares a tool that takes no arguments. */
    public McpTool tool(String name, McpHandler handler) {
        Objects.requireNonNull(handler, "handler");
        return add(new McpTool(name, null, ToolSchema.empty(), (call, none) -> handler.handle(call)));
    }

    /**
     * Declares a tool whose arguments are the components of a record. A component is required unless it is {@code Optional} or
     * {@code @Nullable} (any library's annotation of that name that is kept at run time, such as JSpecify's);
     * {@link Describe} says what it means.
     *
     * @throws IllegalArgumentException if the record holds a type an agent cannot send, or the name is taken
     */
    @SuppressWarnings("unchecked")
    public <P extends Record> McpTool tool(String name, Class<P> params, McpHandler.WithParams<P> handler) {
        Objects.requireNonNull(handler, "handler");
        return add(new McpTool(name, params, ToolSchema.of(params), (McpHandler.WithParams<Record>) handler));
    }

    private McpTool add(McpTool tool) {
        if (!TOOL_NAME.matcher(tool.name()).matches()) {
            throw new IllegalArgumentException("a tool's name is 1 to 64 letters, digits, '_' or '-': " + tool.name());
        }
        if (tools.putIfAbsent(tool.name(), tool) != null) {
            throw new IllegalArgumentException("there is a tool called " + tool.name() + " already");
        }
        return tool;
    }

    /**
     * Writes {@code <socket>.mcp}. A tool is declared before what is said about it (its description, whether it only reads),
     * so this belongs to the moment listening starts, not to {@link #tool}.
     */
    private void writeDescription(Path socket) {
        Map<String, Object> initialize = new LinkedHashMap<>();
        initialize.put("capabilities", capabilities());
        initialize.put("serverInfo", serverInfo());
        if (!options.instructions().isEmpty()) {
            initialize.put("instructions", options.instructions());
        }
        Map<String, Object> description = new LinkedHashMap<>();
        description.put("protocolVersions", Connection.PROTOCOL_VERSIONS);
        description.put("initialize", initialize);
        description.put("tools", McpSchema.ListToolsResult.builder(declared().stream().map(McpEndpoint::declaration).toList()).build());
        Path file = socket.resolveSibling(socket.getFileName() + ".mcp");
        Path written = socket.resolveSibling(socket.getFileName() + ".mcp.new");
        try {
            Files.writeString(written, json().writeValueAsString(description));
            ownerOnly(written); // what it says about the tools is what an agent is told: nobody else may change it
            Files.move(written, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            // agents still connect to the running application; they only cannot list its tools while it is closed
            LOG.log(System.Logger.Level.WARNING, "could not describe the tools for the time the application is closed", e);
        }
    }

    private List<McpTool> declared() {
        synchronized (tools) {
            return new ArrayList<>(tools.values());
        }
    }

    private McpSchema.Implementation serverInfo() {
        return McpSchema.Implementation.builder(options.name(), options.version()).build();
    }

    private static McpSchema.ServerCapabilities capabilities() {
        // the SDK adds "logging" to what a server says when it is left out: named, so that the description says it too
        return McpSchema.ServerCapabilities.builder().logging().tools(false).build();
    }

    /**
     * What the user chose: {@link #start()}, or {@link #stop()} and a note next to the socket ({@code <socket>.off}) that
     * agents are turned away. jpack's bridge reads that note and does not start an application that would only refuse.
     */
    public void setEnabled(boolean enabled) {
        if (enabled) {
            start();
            return;
        }
        stop();
        Path marker = offMarker();
        try {
            Files.createDirectories(marker.getParent());
            Files.write(marker, new byte[0]);
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "could not note that agents are turned off", e);
        }
    }

    private Path offMarker() {
        Path socket = options.socket().toAbsolutePath();
        return socket.resolveSibling(socket.getFileName() + ".off");
    }

    /**
     * Starts listening; does nothing if it already is. Declare the tools first: they are described as they are now.
     *
     * @throws UncheckedIOException if the socket cannot be made, or another running program listens on it
     */
    public synchronized void start() {
        if (closed) {
            throw new IllegalStateException("closed");
        }
        if (server != null) {
            return;
        }
        Path socket = options.socket().toAbsolutePath();
        try {
            Files.createDirectories(socket.getParent());
            if (listening(socket)) {
                throw new IOException("another program is listening on " + socket);
            }
            Files.deleteIfExists(socket); // left by a run that ended without stopping
            Files.deleteIfExists(offMarker());
            ServerSocketChannel channel = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
            try {
                channel.bind(UnixDomainSocketAddress.of(socket));
                ownerOnly(socket);
            } catch (IOException e) {
                channel.close();
                throw e;
            }
            server = channel;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot listen for agents: " + e.getMessage(), e);
        }
        writeDescription(socket);
        ScheduledThreadPoolExecutor timeouts = new ScheduledThreadPoolExecutor(1,
                Thread.ofPlatform().daemon().name("jolt-mcp-timeouts").factory());
        timeouts.setRemoveOnCancelPolicy(true);
        timer = timeouts;
        ServerSocketChannel accepting = server;
        Thread.ofPlatform().daemon().name("jolt-mcp-accept").start(() -> accept(accepting));
    }

    /** Stops listening and disconnects every agent. */
    public void stop() {
        ServerSocketChannel stopping;
        synchronized (this) {
            stopping = server;
            server = null;
        }
        if (stopping == null) {
            return;
        }
        try {
            stopping.close();
            Files.deleteIfExists(options.socket());
        } catch (IOException e) {
            LOG.log(System.Logger.Level.DEBUG, "closing the socket", e);
        }
        disconnectAll();
        ScheduledExecutorService timeouts = timer;
        if (timeouts != null) {
            timeouts.shutdownNow();
        }
    }

    public synchronized boolean isRunning() {
        return server != null;
    }

    @Override
    public void close() {
        synchronized (this) {
            closed = true;
        }
        stop();
    }

    /** The agents connected now, the earliest first. */
    public List<McpClient> clients() {
        List<McpClient> clients = new ArrayList<>();
        for (Connection connection : connections) {
            if (connection.client() != null) {
                clients.add(connection.client());
            }
        }
        clients.sort(Comparator.comparingInt(McpClient::id));
        return List.copyOf(clients);
    }

    /** Disconnects every agent; they may connect again while this is running. */
    public void disconnectAll() {
        for (Connection connection : List.copyOf(connections)) {
            connection.close();
        }
    }

    /** Told whenever an agent connects or leaves, on a thread of the endpoint. */
    public void onClientsChanged(Consumer<List<McpClient>> listener) {
        clientListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /** Told after every tool call, on the thread that ran it. */
    public void onActivity(Consumer<McpActivity> listener) {
        activityListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    // ---------------------------------------------------------------- connections

    private static boolean listening(Path socket) {
        try (SocketChannel probe = SocketChannel.open(StandardProtocolFamily.UNIX)) {
            probe.connect(UnixDomainSocketAddress.of(socket));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static void ownerOnly(Path socket) throws IOException {
        try {
            Files.setPosixFilePermissions(socket, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException e) {
            // Windows: the file takes its folder's permissions, which under the user's profile are the user's only
        }
    }

    private void accept(ServerSocketChannel channel) {
        while (channel.isOpen()) {
            SocketChannel client;
            try {
                client = channel.accept();
            } catch (IOException e) {
                return; // stopped
            }
            synchronized (this) {
                if (server != channel || connections.size() >= options.maxClients()) {
                    try {
                        client.close();
                    } catch (IOException e) {
                        LOG.log(System.Logger.Level.DEBUG, "refusing a connection", e);
                    }
                    continue;
                }
                Connection connection = new Connection(this, client, json(), numbers.incrementAndGet());
                connections.add(connection);
                connection.start();
            }
        }
    }

    private synchronized McpJsonMapper json() {
        if (json == null) {
            json = new JacksonMcpJsonMapper(JsonMapper.builder().build());
        }
        return json;
    }

    void closed(Connection connection) {
        if (connections.remove(connection) && connection.client() != null) {
            clientsChanged();
        }
    }

    void clientsChanged() {
        List<McpClient> now = clients();
        for (Consumer<List<McpClient>> listener : clientListeners) {
            try {
                listener.accept(now);
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.ERROR, "a listener of the connected agents failed", e);
            }
        }
    }

    // ---------------------------------------------------------------- the SDK server of one connection

    McpSyncServer newServer(Connection connection) {
        var builder = McpServer.sync(connection)
                .serverInfo(serverInfo())
                .capabilities(capabilities())
                .jsonMapper(json())
                .jsonSchemaValidator(new NoSchemaValidator())
                .validateToolInputs(false)
                .immediateExecution(true); // on the thread that hands over the request
        if (!options.instructions().isEmpty()) {
            builder.instructions(options.instructions());
        }
        for (McpTool tool : declared()) {
            builder.toolCall(declaration(tool), (exchange, request) -> invoke(connection, tool, exchange, request));
        }
        return builder.build();
    }

    private static McpSchema.Tool declaration(McpTool tool) {
        var annotations = McpSchema.ToolAnnotations.builder()
                .readOnlyHint(tool.isReadOnly())
                .destructiveHint(tool.isDestructive())
                .idempotentHint(tool.isIdempotent())
                .openWorldHint(tool.isOpenWorld());
        var declaration = McpSchema.Tool.builder(tool.name(), tool.inputSchema())
                .description(tool.description())
                .annotations(annotations.build());
        if (tool.title() != null) {
            declaration.title(tool.title());
        }
        if (tool.isConfirmedByClient()) {
            declaration.meta(Map.of("anthropic/requiresUserInteraction", true));
        }
        return declaration.build();
    }

    // ---------------------------------------------------------------- calls

    private McpSchema.CallToolResult invoke(Connection connection, McpTool tool, McpSyncServerExchange exchange,
                                            McpSchema.CallToolRequest request) {
        Call call = (Call) exchange.transportContext().get(Connection.CALL);
        call.tool(tool.name());
        Map<String, Object> arguments = request.arguments() == null ? Map.of() : request.arguments();
        Duration limit = tool.timeout() != null ? tool.timeout() : options.callTimeout();
        Instant startedAt = Instant.now();
        long started = System.nanoTime();
        ScheduledFuture<?> expiry = timer.schedule(() -> expire(connection, call, limit), limit.toMillis(), TimeUnit.MILLISECONDS);

        String text = null;
        String error = null;
        call.running();
        try {
            call.throwIfCancelled();
            Record params = tool.params() == null ? null : read(tool, call.arguments);
            if (tool.params() == null) {
                check(tool, call.arguments);
            }
            text = render(tool.handler().handle(call, params));
            if (text.length() > options.maxResultChars()) {
                text = null;
                error = "The result is too large to send (the limit is " + options.maxResultChars()
                        + " characters). Ask for less, such as fewer rows or columns.";
            }
        } catch (McpToolException e) {
            error = e.getMessage() == null ? "The tool failed." : e.getMessage();
        } catch (VirtualMachineError e) {
            throw e;
        } catch (Throwable e) {
            if (!call.isCancelled()) {
                LOG.log(System.Logger.Level.WARNING, "the tool " + tool.name() + " failed", e);
                error = "Internal error. The application's log has the reason.";
            }
        } finally {
            expiry.cancel(false);
            call.done();
        }

        McpActivity.Outcome outcome;
        if (call.stopped() == Call.Stop.TIMED_OUT) {
            outcome = McpActivity.Outcome.TIMED_OUT;
            error = timedOut(limit);
        } else if (call.stopped() == Call.Stop.CANCELLED) {
            outcome = McpActivity.Outcome.CANCELLED;
            error = "cancelled";
        } else {
            outcome = error == null ? McpActivity.Outcome.OK : McpActivity.Outcome.FAILED;
        }
        report(new McpActivity(call.client(), tool.name(), arguments, startedAt, Duration.ofNanos(System.nanoTime() - started),
                outcome, error));
        return result(error == null ? text : error, error != null);
    }

    /** Answers for a call that ran out of time, whether or not its tool ever returns. */
    private void expire(Connection connection, Call call, Duration limit) {
        if (call.answered.compareAndSet(false, true)) {
            connection.write(McpSchema.JSONRPCResponse.result(call.id, result(timedOut(limit), true)));
            call.stop(Call.Stop.TIMED_OUT);
        }
    }

    private static String timedOut(Duration limit) {
        long seconds = Math.max(1, limit.toSeconds());
        return "The call took longer than " + seconds + (seconds == 1 ? " second" : " seconds") + " and was stopped.";
    }

    private static McpSchema.CallToolResult result(String text, boolean failed) {
        return McpSchema.CallToolResult.builder()
                .content(List.of(McpSchema.TextContent.builder(text).build()))
                .isError(failed)
                .build();
    }

    private static String render(Object value) {
        return switch (value) {
            case null -> "done";
            case String text -> text;
            default -> BasicJson.encode(value);
        };
    }

    private static void check(McpTool tool, Map<?, ?> arguments) {
        String problem = ToolSchema.problem(tool.inputSchema(), arguments, "");
        if (problem != null) {
            throw new McpToolException("Invalid arguments: " + problem);
        }
    }

    private static Record read(McpTool tool, Map<?, ?> arguments) throws ReflectiveOperationException {
        check(tool, arguments);
        RecordComponent[] components = tool.params().getRecordComponents();
        Class<?>[] types = new Class<?>[components.length];
        Object[] values = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            RecordComponent component = components[i];
            types[i] = component.getType();
            Object sent = arguments.get(component.getName());
            if (sent == null) {
                values[i] = types[i] == Optional.class ? Optional.empty() : null;
                continue;
            }
            try {
                values[i] = BasicJson.decode(BasicJson.encode(sent), component.getGenericType());
            } catch (IllegalArgumentException e) {
                // the shape is right (checked above), the text is not: a date, a number that does not fit
                throw new McpToolException("Invalid arguments: '" + component.getName() + "' is not a valid value");
            }
        }
        Constructor<? extends Record> constructor = tool.params().getDeclaredConstructor(types);
        constructor.trySetAccessible();
        try {
            return constructor.newInstance(values);
        } catch (InvocationTargetException e) {
            // a record that checks its own values says why it refuses them
            if (e.getCause() instanceof IllegalArgumentException refused) {
                throw new McpToolException("Invalid arguments: " + refused.getMessage());
            }
            throw e;
        }
    }

    private void report(McpActivity activity) {
        for (Consumer<McpActivity> listener : activityListeners) {
            try {
                listener.accept(activity);
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.ERROR, "a listener of agent activity failed", e);
            }
        }
    }
}
