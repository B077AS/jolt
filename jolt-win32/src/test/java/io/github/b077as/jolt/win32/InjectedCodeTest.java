package io.github.b077as.jolt.win32;

import io.github.b077as.jolt.AppOptions;
import io.github.b077as.jolt.Application;
import io.github.b077as.jolt.WebWindow;
import io.github.b077as.jolt.WindowOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledOnOs(OS.WINDOWS)
class InjectedCodeTest {

    @Test
    void theSandboxFeatureIsAddedToArgumentsThatHaveNone() {
        assertEquals("--enable-features=NetworkServiceSandbox", InjectedCode.browserArguments(null));
        assertEquals("--enable-features=NetworkServiceSandbox", InjectedCode.browserArguments("  "));
        assertEquals("--remote-debugging-port=9222 --enable-features=NetworkServiceSandbox",
                InjectedCode.browserArguments("--remote-debugging-port=9222"));
    }

    @Test
    void theSandboxFeatureJoinsTheLastListOfFeatures() {
        // Chromium reads only the last --enable-features, so a second switch would drop the first one's features.
        assertEquals("--enable-features=A,B,NetworkServiceSandbox --x",
                InjectedCode.browserArguments("--enable-features=A,B --x"));
        assertEquals("--enable-features=A --enable-features=B,NetworkServiceSandbox",
                InjectedCode.browserArguments("--enable-features=A --enable-features=B"));
        assertEquals("--enable-features=\"A,B,NetworkServiceSandbox\"",
                InjectedCode.browserArguments("--enable-features=\"A,B\""));
        assertEquals("--enable-features=NetworkServiceSandbox", InjectedCode.browserArguments("--enable-features="));
    }

    @Test
    void theSandboxFeatureIsNotAddedTwice() {
        assertEquals("--enable-features=NetworkServiceSandbox,A",
                InjectedCode.browserArguments("--enable-features=NetworkServiceSandbox,A"));
    }

    @Test
    void theArgumentsVariableIsPutBackAfterTheEnvironmentIsAskedFor() {
        String name = InjectedCode.ARGUMENTS_VARIABLE;
        String original = InjectedCode.variable(name);
        try {
            InjectedCode.setVariable(name, "--x");
            assertEquals("--x --enable-features=NetworkServiceSandbox",
                    InjectedCode.withSandboxArgument(() -> InjectedCode.variable(name)));
            assertEquals("--x", InjectedCode.variable(name));
            InjectedCode.setVariable(name, null);
            InjectedCode.withSandboxArgument(() -> null);
            assertEquals(null, InjectedCode.variable(name));
        } finally {
            InjectedCode.setVariable(name, original);
        }
    }

    /** The refusal cannot be undone, so it is tried in a Java process of its own, which also has to show a page. */
    @Test
    void anApplicationRefusingInjectedCodeStillShowsItsPage() throws Exception {
        // under target/ rather than a temporary folder: the browser holds its files for a moment after the process ends
        Path directory = Files.createDirectories(Path.of("target", "injected-code-test").toAbsolutePath());
        Path output = directory.resolve("child.log");
        Process child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(),
                "--enable-native-access=ALL-UNNAMED", "-cp", System.getProperty("java.class.path"),
                Child.class.getName(), directory.resolve("data").toString())
                .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        boolean ended = child.waitFor(60, TimeUnit.SECONDS);
        if (!ended) {
            child.destroyForcibly().waitFor();
        }
        String said = Files.readString(output, StandardCharsets.UTF_8);
        assertTrue(ended, said);
        assertEquals(0, child.exitValue(), said);
        assertTrue(said.contains("refused=true page=hello"), said);
    }

    public static final class Child {
        public static void main(String[] args) {
            String[] heard = new String[1];
            boolean[] refused = new boolean[1];
            AppOptions options = AppOptions.of("io.github.b077as.jolt.test").withDataDirectory(Path.of(args[0]))
                    .withRefuseInjectedCode(true);
            try (Application app = Application.create(options)) {
                app.run(() -> {
                    refused[0] = InjectedCode.refusedInThisProcess();
                    WebWindow window = app.createWindow(WindowOptions.defaults().withSize(400, 300));
                    window.onMessage(message -> {
                        heard[0] = message;
                        window.close();
                    });
                    window.loadHtml("<!doctype html><script>jolt.postMessage('hello')</script>");
                });
            }
            System.out.println("refused=" + refused[0] + " page=" + heard[0]);
            System.exit(heard[0] == null ? 1 : 0);
        }
    }
}
