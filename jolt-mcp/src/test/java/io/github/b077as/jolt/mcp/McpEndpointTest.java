package io.github.b077as.jolt.mcp;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.b077as.jolt.internal.BasicJson;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** The endpoint as a client sees it: JSON lines over its socket. */
class McpEndpointTest {

    @Retention(RetentionPolicy.RUNTIME)
    @interface Nullable {
    }

    enum Order { NEWEST, OLDEST }

    record Page(int size, @Nullable Integer offset) {
    }

    record Find(@Describe("Part of the title") String text, @Nullable Integer limit, Optional<Order> order, @Nullable Page page,
                @Nullable List<String> tags) {
    }

    record Checked(int count) {
        Checked {
            if (count < 0) {
                throw new IllegalArgumentException("count must not be negative");
            }
        }
    }

    record Found(String title, int size) {
    }

    /** A raw client: what goes over the wire. */
    static final class Wire implements AutoCloseable {

        private final SocketChannel channel;
        private final LinkedBlockingQueue<Map<?, ?>> received = new LinkedBlockingQueue<>();
        private static final Map<?, ?> END = Map.of("end", true);

        Wire(Path socket) throws IOException {
            channel = SocketChannel.open(StandardProtocolFamily.UNIX);
            channel.connect(UnixDomainSocketAddress.of(socket));
            Thread.ofPlatform().daemon().start(() -> {
                StringBuilder line = new StringBuilder();
                ByteBuffer buffer = ByteBuffer.allocate(1 << 16);
                var bytes = new java.io.ByteArrayOutputStream();
                try {
                    while (channel.read(buffer) >= 0) {
                        for (int i = 0; i < buffer.position(); i++) {
                            byte b = buffer.array()[i];
                            if (b == '\n') {
                                received.add((Map<?, ?>) BasicJson.parse(bytes.toString(StandardCharsets.UTF_8)));
                                bytes.reset();
                            } else {
                                bytes.write(b);
                            }
                        }
                        buffer.clear();
                    }
                } catch (IOException e) {
                    // closed
                }
                received.add(END);
            });
        }

        void line(String text) {
            try {
                ByteBuffer buffer = ByteBuffer.wrap((text + "\n").getBytes(StandardCharsets.UTF_8));
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        void send(Object id, String method, Map<String, Object> params) {
            line("{\"jsonrpc\":\"2.0\"," + (id == null ? "" : "\"id\":" + BasicJson.encode(id) + ",") + "\"method\":\"" + method
                    + "\",\"params\":" + BasicJson.encode(params) + "}");
        }

        Map<?, ?> next() throws InterruptedException {
            Map<?, ?> message = received.poll(10, TimeUnit.SECONDS);
            assertNotNull(message, "no answer");
            return message;
        }

        boolean silentFor(long millis) throws InterruptedException {
            return received.poll(millis, TimeUnit.MILLISECONDS) == null;
        }

        boolean ended() throws InterruptedException {
            return next() == END;
        }

        Wire handshake() throws InterruptedException {
            send(0, "initialize", Map.of("protocolVersion", "2025-11-25", "capabilities", Map.of(),
                    "clientInfo", Map.of("name", "test-agent", "version", "1")));
            next();
            send(null, "notifications/initialized", Map.of());
            return this;
        }

        void call(Object id, String tool, Map<String, Object> arguments) {
            send(id, "tools/call", Map.of("name", tool, "arguments", arguments));
        }

        /** The result of one call: whether it failed, and its text. */
        Answer answer() throws InterruptedException {
            Map<?, ?> message = next();
            Map<?, ?> result = (Map<?, ?>) message.get("result");
            assertNotNull(result, "not a result: " + message);
            Map<?, ?> content = (Map<?, ?>) ((List<?>) result.get("content")).getFirst();
            return new Answer(Boolean.TRUE.equals(result.get("isError")), (String) content.get("text"));
        }

        Answer call(String tool, Map<String, Object> arguments) throws InterruptedException {
            call(1, tool, arguments);
            return answer();
        }

        @Override
        public void close() throws IOException {
            channel.close();
        }
    }

    record Answer(boolean failed, String text) {
    }

    @TempDir
    Path folder;

    private McpEndpoint endpoint;
    private final List<McpActivity> activity = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() {
        endpoint = McpEndpoint.create(McpOptions.of("Test", "1.0", folder.resolve("m.sock"))
                .withInstructions("Be careful.").withMaxResultChars(1000).withMaxConcurrentCalls(2).withMaxMessageBytes(10_000));
        endpoint.tool("find", Find.class, (call, p) -> List.of(new Found(p.text(), p.limit() == null ? -1 : p.limit())))
                .description("Finds things").readOnly();
        endpoint.tool("checked", Checked.class, (call, p) -> "count " + p.count());
        endpoint.tool("nothing", call -> null).additive();
        endpoint.tool("refuse", call -> {
            throw new McpToolException("there is no such note");
        });
        endpoint.tool("leak", call -> {
            throw new IllegalStateException("password=hunter2 at C:\\secret");
        });
        endpoint.tool("big", call -> "x".repeat(2000));
        endpoint.onActivity(activity::add);
        endpoint.start();
    }

    @AfterEach
    void stop() {
        endpoint.close();
    }

    private Wire connect() throws Exception {
        return new Wire(endpoint.options().socket()).handshake();
    }

    @Test
    void whatItAnswersIsAlsoLeftNextToTheSocketForTheTimeItIsClosed() throws Exception {
        Path socket = folder.resolve("d.sock");
        McpEndpoint described = McpEndpoint.create(McpOptions.of("Notes", "1.0", socket).withInstructions("Ask first."));
        described.tool("find_notes", Find.class, (call, p) -> List.of()).description("Finds notes by title").readOnly();
        described.start();
        Map<?, ?> answered;
        Map<?, ?> listed;
        try (Wire wire = new Wire(socket)) {
            wire.send(1, "initialize", Map.of("protocolVersion", "2025-11-25", "capabilities", Map.of(),
                    "clientInfo", Map.of("name", "test-agent", "version", "1")));
            answered = (Map<?, ?>) wire.next().get("result");
            wire.send(null, "notifications/initialized", Map.of());
            wire.send(2, "tools/list", Map.of());
            listed = (Map<?, ?>) wire.next().get("result");
        }
        described.close();

        Map<?, ?> left = (Map<?, ?>) BasicJson.parse(Files.readString(Path.of(socket + ".mcp")));
        Map<Object, Object> initialize = new java.util.HashMap<>((Map<?, ?>) left.get("initialize"));
        initialize.put("protocolVersion", "2025-11-25");
        assertEquals(answered, initialize);
        assertEquals(listed, left.get("tools"));
        assertEquals(Connection.PROTOCOL_VERSIONS, left.get("protocolVersions"));
    }

    @Test
    void introducesItselfAndListsItsTools() throws Exception {
        try (Wire wire = new Wire(endpoint.options().socket())) {
            wire.send(0, "initialize", Map.of("protocolVersion", "2025-11-25", "capabilities", Map.of(),
                    "clientInfo", Map.of("name", "test-agent", "version", "1")));
            Map<?, ?> result = (Map<?, ?>) wire.next().get("result");
            assertEquals("2025-11-25", result.get("protocolVersion"));
            assertEquals("Test", ((Map<?, ?>) result.get("serverInfo")).get("name"));
            assertEquals("Be careful.", result.get("instructions"));
            wire.send(null, "notifications/initialized", Map.of());

            wire.send(1, "tools/list", Map.of());
            List<?> tools = (List<?>) ((Map<?, ?>) wire.next().get("result")).get("tools");
            assertEquals(6, tools.size());
            Map<?, ?> find = (Map<?, ?>) tools.getFirst();
            assertEquals("Finds things", find.get("description"));
            assertEquals(true, ((Map<?, ?>) find.get("annotations")).get("readOnlyHint"));
            Map<?, ?> schema = (Map<?, ?>) find.get("inputSchema");
            assertEquals(List.of("text"), schema.get("required"));
            Map<?, ?> properties = (Map<?, ?>) schema.get("properties");
            assertEquals("Part of the title", ((Map<?, ?>) properties.get("text")).get("description"));
            assertEquals("integer", ((Map<?, ?>) properties.get("limit")).get("type"));
            assertEquals(List.of("NEWEST", "OLDEST"), ((Map<?, ?>) properties.get("order")).get("enum"));
            // a tool that says nothing is taken to destroy; one that only adds is not
            assertEquals(true, ((Map<?, ?>) ((Map<?, ?>) tools.get(1)).get("annotations")).get("destructiveHint"));
            assertEquals(false, ((Map<?, ?>) ((Map<?, ?>) tools.get(2)).get("annotations")).get("destructiveHint"));
            assertEquals(false, ((Map<?, ?>) ((Map<?, ?>) tools.get(2)).get("annotations")).get("readOnlyHint"));
        }
    }

    @Test
    void passesTheArgumentsAsTheRecordAndAnswersJson() throws Exception {
        try (Wire wire = connect()) {
            Answer answer = wire.call("find", Map.of("text", "milk", "limit", 3, "order", "OLDEST",
                    "page", Map.of("size", 5), "tags", List.of("a")));
            assertFalse(answer.failed(), answer.text());
            assertEquals("[{\"title\":\"milk\",\"size\":3}]", answer.text());
            assertEquals("count 2", wire.call("checked", Map.of("count", 2)).text());
            assertEquals("done", wire.call("nothing", Map.of()).text());
        }
    }

    @Test
    void saysWhatIsWrongWithTheArguments() throws Exception {
        try (Wire wire = connect()) {
            assertEquals("Invalid arguments: missing argument 'text'", wire.call("find", Map.of()).text());
            assertTrue(wire.call("find", Map.of("text", "a", "max", 1)).text().startsWith("Invalid arguments: unknown argument 'max'"));
            assertEquals("Invalid arguments: 'limit' must be a whole number", wire.call("find", Map.of("text", "a", "limit", "3")).text());
            assertEquals("Invalid arguments: 'text' must be text", wire.call("find", Map.of("text", 5)).text());
            assertEquals("Invalid arguments: missing argument 'page.size'", wire.call("find", Map.of("text", "a", "page", Map.of())).text());
            assertEquals("Invalid arguments: 'order' must be one of [NEWEST, OLDEST]",
                    wire.call("find", Map.of("text", "a", "order", "BEST")).text());
            assertEquals("Invalid arguments: count must not be negative", wire.call("checked", Map.of("count", -1)).text());
            assertEquals("Invalid arguments: 'count' is not a valid value", wire.call("checked", Map.of("count", 1e20)).text());
            Answer unexpected = wire.call("nothing", Map.of("a", 1));
            assertTrue(unexpected.failed());
        }
    }

    record Amounts(@Nullable Integer whole, @Nullable Double fraction, @Nullable Map<String, Integer> named) {
    }

    @Test
    void valuesThatCannotBeHeldAreRefusedAndNotReplaced() throws Exception {
        endpoint.tool("amounts", Amounts.class, (call, p) -> "ran with " + p);
        try (Wire wire = connect()) {
            for (String argument : List.of("\"whole\":1e400", "\"fraction\":-1e400", "\"named\":{\"a\":null}")) {
                wire.line("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"amounts\",\"arguments\":{"
                        + argument + "}}}");
                Answer answer = wire.answer();
                assertTrue(answer.failed() && answer.text().startsWith("Invalid arguments: "), answer.text());
            }
        }
    }

    record Exact(java.math.BigDecimal amount, List<java.math.BigDecimal> more, @Nullable Integer whole) {
    }

    @Test
    void aDecimalArrivesWithEveryDigitItWasSentWith() throws Exception {
        endpoint.tool("exact", Exact.class, (call, p) -> p.amount().toPlainString() + " " + p.more() + " " + p.whole());
        try (Wire wire = connect()) {
            wire.line("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"exact\",\"arguments\":{"
                    + "\"amount\":12345678901234567.89,\"more\":[0.1234567890123456789],\"whole\":1e2}}}");
            assertEquals(new Answer(false, "12345678901234567.89 [0.1234567890123456789] 100"), wire.answer());
            wire.line("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"exact\",\"arguments\":{"
                    + "\"amount\":1,\"more\":[],\"whole\":1.0000000000000000001}}}");
            assertTrue(wire.answer().failed(), "not a whole number, though a double says so");
        }
    }

    @Test
    void neitherAnExceptionNorAMalformedRequestTellsWhatIsInside() throws Exception {
        endpoint.tool("silent", call -> {
            throw new McpToolException(null);
        });
        try (Wire wire = connect()) {
            assertEquals(new Answer(true, "The tool failed."), wire.call("silent", Map.of()));
            for (String params : List.of("{\"name\":\"nothing\",\"arguments\":[1]}", "{\"name\":5}", "\"x\"", "{}")) {
                wire.line("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":" + params + "}");
                String answer = String.valueOf(wire.next());
                assertFalse(answer.contains("Exception") || answer.contains("java."), answer);
            }
            wire.line("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/list\",\"params\":\"x\"}");
            String listed = String.valueOf(wire.next());
            assertFalse(listed.contains("Exception") || listed.contains("java."), listed);
        }
    }

    @Test
    void onlyAToolExceptionsMessageReachesTheAgent() throws Exception {
        try (Wire wire = connect()) {
            assertEquals(new Answer(true, "there is no such note"), wire.call("refuse", Map.of()));
            Answer leak = wire.call("leak", Map.of());
            assertTrue(leak.failed());
            assertFalse(leak.text().contains("hunter2"), leak.text());
            Answer big = wire.call("big", Map.of());
            assertTrue(big.failed());
            assertTrue(big.text().startsWith("The result is too large"), big.text());
        }
        assertEquals(List.of(McpActivity.Outcome.FAILED, McpActivity.Outcome.FAILED, McpActivity.Outcome.FAILED),
                activity.stream().map(McpActivity::outcome).toList());
        assertEquals("test-agent", activity.getFirst().client().name());
    }

    @Test
    void aBadLineDoesNotEndTheSession() throws Exception {
        try (Wire wire = connect()) {
            wire.line("this is not JSON");
            assertEquals(-32700, ((Number) ((Map<?, ?>) wire.next().get("error")).get("code")).intValue());
            wire.line("x".repeat(30_000));
            assertEquals("the message is too long", ((Map<?, ?>) wire.next().get("error")).get("message"));
            wire.line("");
            assertEquals("done", wire.call("nothing", Map.of()).text());
        }
    }

    @Test
    void anUnknownMethodIsNotFoundBeforeAndAfterTheHandshake() throws Exception {
        try (Wire wire = new Wire(endpoint.options().socket())) {
            // how a client of the newer protocol probes: "method not found" sends it back to initialize
            wire.send(1, "server/discover", Map.of());
            assertEquals(-32601, ((Number) ((Map<?, ?>) wire.next().get("error")).get("code")).intValue());
            wire.send(2, "ping", Map.of());
            assertNotNull(wire.next().get("result"));
            wire.send(3, "tools/list", Map.of());
            assertNotNull(wire.next().get("error"), "nothing is listed before the handshake");
            wire.handshake();
            wire.send(4, "resources/list", Map.of());
            assertNotNull(wire.next().get("error"));
            wire.send("five", "tools/call", Map.of("name", "no_such_tool"));
            Map<?, ?> unknown = wire.next();
            assertEquals("five", unknown.get("id"));
            assertNotNull(unknown.get("error"));
        }
    }

    @Test
    void aCancelledCallIsStoppedAndNotAnswered() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch told = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        endpoint.tool("slow", call -> {
            call.onCancel(told::countDown);
            started.countDown();
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                interrupted.countDown();
                throw e;
            }
            return "late";
        });
        try (Wire wire = connect()) {
            wire.call(7, "slow", Map.of());
            assertTrue(started.await(5, TimeUnit.SECONDS));
            wire.send(null, "notifications/cancelled", Map.of("requestId", 7));
            assertTrue(told.await(5, TimeUnit.SECONDS), "the tool's own cancel action");
            assertTrue(interrupted.await(5, TimeUnit.SECONDS), "the thread");
            assertTrue(wire.silentFor(300), "a cancelled request gets no answer");
            assertEquals("done", wire.call("nothing", Map.of()).text());
        }
        assertEquals(McpActivity.Outcome.CANCELLED, activity.getFirst().outcome());
    }

    @Test
    void aCallThatRunsTooLongIsAnsweredEvenIfItIgnoresBeingStopped() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        endpoint.tool("stubborn", call -> {
            while (release.getCount() > 0) {
                try {
                    release.await();
                } catch (InterruptedException e) {
                    // ignores it
                }
            }
            return "late";
        }).timeout(Duration.ofMillis(200));
        try (Wire wire = connect()) {
            Answer answer = wire.call("stubborn", Map.of());
            assertTrue(answer.failed());
            assertTrue(answer.text().contains("took longer"), answer.text());
            release.countDown();
            assertTrue(wire.silentFor(300), "answered once only");
        }
    }

    @Test
    void refusesMoreCallsAtOnceThanAllowed() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        endpoint.tool("wait", call -> {
            release.await();
            return "released";
        });
        try (Wire wire = connect()) {
            wire.call(1, "wait", Map.of());
            wire.call(2, "wait", Map.of());
            wire.call(3, "wait", Map.of());
            Map<?, ?> refused = wire.next();
            assertEquals(3, ((Number) refused.get("id")).intValue());
            assertNotNull(refused.get("error"));
            release.countDown();
            assertEquals("released", wire.answer().text());
            assertEquals("released", wire.answer().text());
        }
    }

    @Test
    void knowsWhoIsConnectedAndCanSendThemAway() throws Exception {
        LinkedBlockingQueue<List<McpClient>> changes = new LinkedBlockingQueue<>();
        endpoint.onClientsChanged(changes::add);
        try (Wire wire = connect()) {
            assertEquals("test-agent", changes.poll(5, TimeUnit.SECONDS).getFirst().name());
            assertEquals(1, endpoint.clients().size());
            endpoint.disconnectAll();
            assertTrue(wire.ended());
            assertEquals(List.of(), changes.poll(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void stoppingRemovesTheSocketAndCancelsWhatRuns() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch stopped = new CountDownLatch(1);
        endpoint.tool("slow", call -> {
            call.onCancel(stopped::countDown);
            started.countDown();
            stopped.await();
            return "x";
        });
        Path socket = endpoint.options().socket();
        try (Wire wire = connect()) {
            wire.call(1, "slow", Map.of());
            assertTrue(started.await(5, TimeUnit.SECONDS));
            endpoint.setEnabled(false);
            assertTrue(stopped.await(5, TimeUnit.SECONDS));
            assertTrue(wire.ended());
        }
        assertFalse(endpoint.isRunning());
        assertThrows(IOException.class, () -> new Wire(socket));
        Path off = Path.of(socket + ".off");
        assertTrue(Files.exists(off), "the bridge is told not to start an app that refuses");
        endpoint.setEnabled(true);
        assertFalse(Files.exists(off));
        try (Wire wire = connect()) {
            assertEquals("done", wire.call("nothing", Map.of()).text());
        }
        endpoint.close();
        assertFalse(Files.exists(off), "closing the app is not turning agents off");
    }

    @Test
    void takesOverASocketLeftBehindButNotOneInUse() throws Exception {
        McpEndpoint second = McpEndpoint.create(McpOptions.of("Second", "1", endpoint.options().socket()));
        assertThrows(UncheckedIOException.class, second::start);
        try (Wire wire = connect()) {
            assertEquals("done", wire.call("nothing", Map.of()).text(), "the first is untouched");
        }
        Path left = folder.resolve("left.sock");
        Files.writeString(left, "");
        McpEndpoint third = McpEndpoint.create(McpOptions.of("Third", "1", left));
        assertDoesNotThrow(third::start);
        third.close();
        assertFalse(Files.deleteIfExists(left));
    }

    @Test
    void refusesToolsAnAgentCouldNotCall() {
        record Bad(Path file) {
        }
        record Loop(List<Loop> children) {
        }
        assertThrows(IllegalArgumentException.class, () -> endpoint.tool("bad", Bad.class, (call, p) -> null));
        assertThrows(IllegalArgumentException.class, () -> endpoint.tool("loop", Loop.class, (call, p) -> null));
        assertThrows(IllegalArgumentException.class, () -> endpoint.tool("find", call -> null));
        assertThrows(IllegalArgumentException.class, () -> endpoint.tool("has space", call -> null));
    }
}
