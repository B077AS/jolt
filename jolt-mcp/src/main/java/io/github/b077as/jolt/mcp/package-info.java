/**
 * Lets AI agents use a running application through the Model Context Protocol (MCP).
 *
 * <p>The application declares tools on an {@link io.github.b077as.jolt.mcp.McpEndpoint} and switches it on. It then listens on a
 * socket that only programs of the same user can open. An AI client speaks MCP over standard input and output to a small bridge
 * program ({@link io.github.b077as.jolt.mcp.McpBridge}, or a native one) that copies the bytes to that socket.
 *
 * <p>A tool is something an agent may do on its own, possibly while following instructions it read in data. Offer only what that
 * makes safe, and never expose a handler written for the application's own page: the page is trusted, an agent is not.
 */
package io.github.b077as.jolt.mcp;
