package io.github.b077as.jolt.mcp;

/**
 * A failure the agent should be told about, such as "no connection with that id". Its message is sent to the client as written, so
 * put nothing secret in it. Messages of other exceptions never leave the application.
 */
public class McpToolException extends RuntimeException {

    public McpToolException(String message) {
        super(message);
    }

    public McpToolException(String message, Throwable cause) {
        super(message, cause);
    }
}
