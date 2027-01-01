package io.github.b077as.jolt.internal;

import io.github.b077as.jolt.BinaryChannel;
import io.github.b077as.jolt.Shell;
import io.github.b077as.jolt.TerminalOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PageTerminalsTest {

    @TempDir
    Path folder;

    /** The environment a program gets on Windows, with no real program started. */
    private Map<String, String> environmentOf(String program, TerminalOptions options, Shell shell) throws Exception {
        List<Map<String, String>> started = new ArrayList<>();
        PtyBackend backend = new PtyBackend() {
            @Override
            public List<Shell> shells() {
                return List.of();
            }

            @Override
            public Pty start(List<String> command, Path directory, Map<String, String> environment, int columns, int rows) {
                started.add(environment);
                return new Pty() {
                    public long processId() { return 1; }
                    public int read(byte[] buffer) { return -1; }
                    public void write(byte[] data) { }
                    public void resize(int c, int r) { }
                    public int waitFor() { return 0; }
                    public void kill() { }
                    public void release() { }
                };
            }
        };
        BinaryChannel channel = (BinaryChannel) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {BinaryChannel.class}, (proxy, method, args) -> null);
        new PageTerminals(channel, backend, options, true, 10).open(new Shell(shell.id(), shell.name(),
                List.of(program(program).toString()), shell.environment())).exit().join();
        return started.getFirst();
    }

    private Path program(String name) throws IOException {
        Path file = folder.resolve(name);
        if (!Files.exists(file)) {
            Files.createFile(file);
            file.toFile().setExecutable(true);
        }
        return file;
    }

    @Test
    void wslIsToldWhichVariablesToTakeOver() throws Exception {
        TerminalOptions options = TerminalOptions.defaults()
                .withEnvironment("APP_HOME", "x")
                .withEnvironment("Path", "C:\\tools")
                .withEnvironment("WSLENV", "MINE/p:APP_HOME/l");
        Map<String, String> environment = environmentOf("wsl.exe", options, Shell.of("w", "W", "wsl.exe").withEnvironment("ONE", "1"));
        // what was listed already keeps its flags, and the Windows PATH is never handed over
        assertEquals("MINE/p:APP_HOME/l:COLORTERM/u:ONE/u", environment.get("WSLENV"));
    }

    @Test
    void otherProgramsGetNoWslList() throws Exception {
        TerminalOptions options = TerminalOptions.defaults().withEnvironment("APP_HOME", "x");
        Map<String, String> environment = environmentOf("cmd.exe", options, Shell.of("c", "C", "cmd.exe"));
        assertEquals(System.getenv("WSLENV"), environment.get("WSLENV"));
        assertTrue(environment.containsKey("APP_HOME"));
    }
}
