package io.github.b077as.jolt.mcp;

import java.time.Instant;

/**
 * A connected agent.
 *
 * @param id      a number of this run of the application, one per connection
 * @param name    what the client calls itself, such as {@code claude-code}. The client says this itself: show it, never trust it
 * @param version the version it gives, likewise its own claim
 */
public record McpClient(int id, String name, String version, Instant connectedAt) {
}
