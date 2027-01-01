package io.github.b077as.jolt.linux;

import io.github.b077as.jolt.Shell;
import io.github.b077as.jolt.contract.TerminalContract;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The shared terminal contract with Linux pseudo-terminals, and how the shells are picked. */
@EnabledOnOs(OS.LINUX)
class LinuxTerminalTest extends TerminalContract {

    @Override
    protected Shell interactive() {
        return Shell.of("test", "bash", "bash", "--norc", "--noprofile");
    }

    @Override
    protected Shell flood() {
        return Shell.of("flood", "Flood", "yes", "0123456789012345678901234567890123456789012345678901234567890123456789");
    }

    @Override
    protected Shell printsAndExits(String text, int code) {
        return Shell.of("once", "Once", "sh", "-c", "echo " + text + "; exit " + code);
    }

    @Override
    protected String addCommand(int a, int b) {
        return "echo $((" + a + "+" + b + "))";
    }

    @Override
    protected String sizeCommand() {
        return "echo size=$(stty size)";
    }

    @Override
    protected String sizeAnswer(int columns, int rows) {
        return "size=" + rows + " " + columns;
    }

    @Override
    protected String endlessCommand() {
        return "while true; do echo tick=$((1+1)); sleep 0.2; done";
    }

    @Override
    protected String endlessMark() {
        return "tick=2";
    }

    @Override
    protected String listCommand() {
        return "ls";
    }

    @Test
    void theShellsOfThisMachineStartAndEnd() throws Exception {
        for (Shell shell : LinuxTerminals.backend().shells()) {
            var pty = LinuxTerminals.backend().start(shell.command(), Path.of(System.getProperty("user.home")),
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
                } catch (java.io.IOException e) {
                    throw new AssertionError(e);
                }
            });
            Thread.sleep(500); // some shells drop what is typed before they are ready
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
    void theUsersShellComesFirstAndOnlyRealShellsAreListed() {
        List<String> ids = LinuxTerminals.shells("/bin/bash",
                List.of("# comment", "/bin/sh", "/bin/bash", "/usr/bin/bash", "/usr/bin/tmux", "/bin/rbash", "/no/such/zsh"))
                .stream().map(Shell::id).toList();
        assertEquals(List.of("bash"), ids);
        assertEquals(List.of("sh"), LinuxTerminals.shells("/usr/sbin/nologin", List.of()).stream().map(Shell::id).toList());
    }

    @Test
    void theShellIsTheLeaderOfItsTerminal() throws Exception {
        var pty = LinuxTerminals.backend().start(
                List.of("/bin/sh", "-c", "tty; ps -o sid=,tpgid= -p $$; stty size"), Path.of("/"), Map.of("PATH", "/usr/bin:/bin"), 91, 17);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        Thread reader = Thread.ofPlatform().start(() -> {
            byte[] buffer = new byte[4096];
            try {
                for (int n; (n = pty.read(buffer)) >= 0; ) {
                    output.write(buffer, 0, n);
                }
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
        assertEquals(0, pty.waitFor());
        reader.join(10_000);
        pty.release();
        String text = output.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("/dev/pts/"), text);
        assertTrue(text.contains("17 91"), text);
        assertTrue(text.contains(Long.toString(pty.processId())), "not its own session and foreground: " + text);
    }
}
