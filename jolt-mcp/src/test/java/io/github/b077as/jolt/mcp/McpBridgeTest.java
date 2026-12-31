package io.github.b077as.jolt.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

/** The whole path an agent takes: the SDK's own client starts the bridge and talks to the endpoint through it. */
class McpBridgeTest {

    record Echo(String text) {
    }

    @TempDir
    Path folder;

    @Test
    void theSdksOwnClientWorksThroughTheBridge() throws Exception {
        try (McpEndpoint endpoint = McpEndpoint.create(McpOptions.of("Bridged", "1.0", folder.resolve("m.sock")))) {
            endpoint.tool("echo", Echo.class, (call, p) -> p.text() + " from " + call.client().name()).readOnly();
            endpoint.start();

            String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            ServerParameters bridge = ServerParameters.builder(java)
                    .args("-cp", System.getProperty("java.class.path"), McpBridge.class.getName(), endpoint.options().socket().toString())
                    .build();
            var client = McpClient.sync(new StdioClientTransport(bridge, new JacksonMcpJsonMapper(JsonMapper.builder().build())))
                    .clientInfo(McpSchema.Implementation.builder("sdk-client", "1").build())
                    .jsonSchemaValidator(new NoSchemaValidator())
                    .requestTimeout(Duration.ofSeconds(20))
                    .build();
            try {
                assertEquals("Bridged", client.initialize().serverInfo().name());
                assertEquals("echo", client.listTools().tools().getFirst().name());
                String text = "héllo ✓ ".repeat(20_000);
                var result = client.callTool(McpSchema.CallToolRequest.builder("echo").arguments(Map.of("text", text)).build());
                // over the default result limit: an error that says so, not a cut answer
                assertEquals(Boolean.TRUE, result.isError());
                var small = client.callTool(McpSchema.CallToolRequest.builder("echo").arguments(Map.of("text", "héllo ✓")).build());
                assertEquals("héllo ✓ from sdk-client", ((McpSchema.TextContent) small.content().getFirst()).text());
            } finally {
                client.closeGracefully();
            }
        }
    }

    @Test
    void theBridgeSaysSoWhenNothingListens() {
        var out = new ByteArrayOutputStream();
        assertTrue(McpBridge.run(folder.resolve("nobody.sock"), InputStream.nullInputStream(), out) != 0);
        assertEquals(0, out.size(), "standard output carries the protocol only");
    }
}
