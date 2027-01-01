package io.github.b077as.jolt.win32;

import io.github.b077as.jolt.Shell;
import io.github.b077as.jolt.contract.TerminalContract;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The shared terminal contract with ConPTY, and what only Windows has: its shells, found in the registry and on disk. */
@EnabledOnOs(OS.WINDOWS)
class WindowsTerminalTest extends TerminalContract {

    @Override
    protected Shell interactive() {
        return Shell.of("test", "Command Prompt", "cmd.exe", "/d");
    }

    @Override
    protected Shell flood() {
        return Shell.of("flood", "Flood", "cmd.exe", "/d", "/c",
                "for /l %i in (1,0,2) do @echo 0123456789012345678901234567890123456789012345678901234567890123456789");
    }

    @Override
    protected Shell printsAndExits(String text, int code) {
        return Shell.of("once", "Once", "cmd.exe", "/d", "/c", "echo " + text + "& exit " + code);
    }

    @Override
    protected String addCommand(int a, int b) {
        return "set /a " + a + "+" + b;
    }

    @Override
    protected String sizeCommand() {
        return "powershell -NoProfile -Command \"'size=' + [Console]::WindowWidth + 'x' + [Console]::WindowHeight\"";
    }

    @Override
    protected String sizeAnswer(int columns, int rows) {
        return "size=" + columns + "x" + rows;
    }

    @Override
    protected String endlessCommand() {
        return "ping -t 127.0.0.1";
    }

    @Override
    protected String endlessMark() {
        return "TTL=";
    }

    @Override
    protected String listCommand() {
        return "dir /b";
    }

    @Test
    void theShellsOfThisMachineStartAndEnd() throws Exception {
        List<Shell> shells = WindowsTerminals.backend().shells();
        List<String> ids = shells.stream().map(Shell::id).toList();
        assertTrue(ids.contains("cmd") && ids.contains("powershell"), ids.toString());
        System.out.println("shells found: " + ids);
        for (Shell shell : shells) {
            if (shell.id().startsWith("wsl-")) {
                continue; // starting a distribution boots its virtual machine
            }
            var pty = WindowsTerminals.backend().start(shell.command(), Path.of(System.getProperty("user.home")),
                    System.getenv(), 80, 24);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            Thread reader = Thread.ofPlatform().start(() -> {
                byte[] buffer = new byte[4096];
                try {
                    for (int n; (n = pty.read(buffer)) >= 0; ) {
                        output.write(buffer, 0, n);
                        if (new String(buffer, 0, n, StandardCharsets.UTF_8).contains("\u001b[c")) {
                            pty.write("\u001b[?1;2c".getBytes(StandardCharsets.US_ASCII)); // what xterm.js answers
                        }
                    }
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
            });
            pty.write("exit 4\r".getBytes(StandardCharsets.UTF_8));
            Thread timeout = Thread.ofPlatform().daemon().start(() -> {
                try {
                    Thread.sleep(30_000);
                    pty.kill();
                } catch (InterruptedException e) {
                    // it ended in time
                }
            });
            int code = pty.waitFor();
            timeout.interrupt();
            reader.join(10_000);
            pty.release();
            assertEquals(4, code, shell.id() + " printed: " + output.toString(StandardCharsets.UTF_8));
        }
    }

    @Test
    void aProgramThatDoesNotExistIsAnError() {
        Map<String, String> environment = System.getenv();
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
                () -> WindowsTerminals.backend().start(List.of("C:\\no\\such\\program.exe"), Path.of("C:\\"), environment, 80, 24));
    }
}
