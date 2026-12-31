package io.github.b077as.jolt.mcp;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/**
 * A tool an agent can call, as returned by {@link McpEndpoint#tool}. A tool is taken to change or destroy something unless it is
 * marked {@link #readOnly()} or {@link #additive()}. Set it up before the endpoint is switched on: connected clients do not see later changes.
 */
public final class McpTool {

    private final String name;
    private final Class<? extends Record> params;
    private final McpHandler.WithParams<Record> handler;
    private final Map<String, Object> inputSchema;
    private volatile String description = "";
    private volatile String title;
    private volatile boolean readOnly;
    private volatile boolean additive;
    private volatile boolean idempotent;
    private volatile boolean openWorld;
    private volatile boolean confirmed;
    private volatile Duration timeout;

    McpTool(String name, Class<? extends Record> params, Map<String, Object> inputSchema, McpHandler.WithParams<Record> handler) {
        this.name = name;
        this.params = params;
        this.inputSchema = inputSchema;
        this.handler = handler;
    }

    /** What the tool does and when to use it. The agent chooses tools by this text. */
    public McpTool description(String description) {
        this.description = Objects.requireNonNull(description, "description");
        return this;
    }

    /** A name for people. */
    public McpTool title(String title) {
        this.title = Objects.requireNonNull(title, "title");
        return this;
    }

    /** The tool changes nothing. This is a statement to the client: the application has to keep it true. */
    public McpTool readOnly() {
        this.readOnly = true;
        return this;
    }

    /** The tool changes things only by adding to them: it never overwrites or deletes. */
    public McpTool additive() {
        this.additive = true;
        return this;
    }

    /** Calling it twice with the same arguments does no more than calling it once. */
    public McpTool idempotent() {
        this.idempotent = true;
        return this;
    }

    /** The tool reaches things outside the application, such as the web. */
    public McpTool openWorld() {
        this.openWorld = true;
        return this;
    }

    /**
     * Asks the client to show the call to the user before making it, even if tools are otherwise approved automatically. Only some
     * clients do this, so it never replaces the application asking the user itself.
     */
    public McpTool confirmedByClient() {
        this.confirmed = true;
        return this;
    }

    /** How long a call may run, instead of {@link McpOptions#callTimeout()}. */
    public McpTool timeout(Duration timeout) {
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        this.timeout = timeout;
        return this;
    }

    public String name() {
        return name;
    }

    /** The JSON Schema of the arguments, made from the record. */
    public Map<String, Object> inputSchema() {
        return inputSchema;
    }

    Class<? extends Record> params() {
        return params;
    }

    McpHandler.WithParams<Record> handler() {
        return handler;
    }

    String description() {
        return description;
    }

    String title() {
        return title;
    }

    boolean isReadOnly() {
        return readOnly;
    }

    boolean isDestructive() {
        return !readOnly && !additive;
    }

    boolean isIdempotent() {
        return idempotent;
    }

    boolean isOpenWorld() {
        return openWorld;
    }

    boolean isConfirmedByClient() {
        return confirmed;
    }

    Duration timeout() {
        return timeout;
    }
}
