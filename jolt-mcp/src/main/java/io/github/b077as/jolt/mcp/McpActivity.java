package io.github.b077as.jolt.mcp;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * A finished call of a tool, for the application's own log. The arguments are what the agent sent and may hold data.
 *
 * @param error what the agent was told when the outcome is not {@link Outcome#OK}, otherwise {@code null}
 */
public record McpActivity(McpClient client, String tool, Map<String, Object> arguments, Instant startedAt, Duration took,
                          Outcome outcome, String error) {

    public enum Outcome {
        OK,
        /** The tool threw, or the arguments were wrong. */
        FAILED,
        CANCELLED,
        TIMED_OUT
    }
}
