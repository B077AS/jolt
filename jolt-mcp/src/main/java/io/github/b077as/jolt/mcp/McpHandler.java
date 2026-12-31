package io.github.b077as.jolt.mcp;

/**
 * Answers a call of a tool that takes no arguments. It runs on a thread of its own, so it may block.
 *
 * <p>What it returns is what the agent reads: a {@code String} as it is, anything else (records, maps, lists) as JSON, and
 * {@code null} as "done". Throw {@link McpToolException} to tell the agent what was wrong; any other exception is logged and the
 * agent only learns that the call failed.
 */
@FunctionalInterface
public interface McpHandler {

    Object handle(McpCall call) throws Exception;

    /** Answers a call of a tool whose arguments are the components of the record {@code P}. */
    @FunctionalInterface
    interface WithParams<P extends Record> {

        Object handle(McpCall call, P params) throws Exception;
    }
}
