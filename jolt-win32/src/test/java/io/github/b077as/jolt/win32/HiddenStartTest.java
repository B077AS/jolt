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

/**
 * A process started with a "hidden" show command in its STARTUPINFO (as launchers do to hide {@code java.exe}'s console) gets that
 * command applied by Windows to its first {@code ShowWindow} call, whatever the call asked for. Jolt's windows must still appear.
 */
@EnabledOnOs(OS.WINDOWS)
class HiddenStartTest {

    @Test
    void aWindowShownByAProcessStartedHiddenAppears() throws Exception {
        assertEquals("created=true shown=true", runHidden("created"));
    }

    @Test
    void aWindowCreatedHiddenAndShownLaterByAProcessStartedHiddenAppears() throws Exception {
        assertEquals("created=false shown=true", runHidden("later"));
    }

    private static String runHidden(String mode) throws Exception {
        // under target/ rather than a temporary folder: the browser holds its files for a moment after the process ends
        Path directory = Files.createDirectories(Path.of("target", "hidden-start-test", mode).toAbsolutePath());
        Path output = directory.resolve("child.out");
        Path errors = directory.resolve("child.err");
        Files.deleteIfExists(output);
        String java = Path.of(System.getProperty("java.home"), "bin", "java.exe").toString();
        String[] arguments = {"--enable-native-access=ALL-UNNAMED", "-cp", System.getProperty("java.class.path"),
                Child.class.getName(), mode, directory.resolve("data").toString()};
        StringBuilder list = new StringBuilder();
        for (String argument : arguments) {
            list.append(list.isEmpty() ? "" : ",").append(quote(quote(argument, '"'), '\''));
        }
        // Start-Process -WindowStyle Hidden puts SW_HIDE in the child's STARTUPINFO (STARTF_USESHOWWINDOW).
        String command = "Start-Process -Wait -WindowStyle Hidden -FilePath " + quote(java, '\'') + " -ArgumentList " + list
                + " -RedirectStandardOutput " + quote(output.toString(), '\'') + " -RedirectStandardError " + quote(errors.toString(), '\'');
        Process powershell = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", command)
                .redirectErrorStream(true).redirectOutput(directory.resolve("powershell.log").toFile()).start();
        boolean ended = powershell.waitFor(90, TimeUnit.SECONDS);
        if (!ended) {
            powershell.destroyForcibly().waitFor();
        }
        String said = Files.exists(output) ? Files.readString(output, StandardCharsets.UTF_8).strip() : "";
        String problems = Files.exists(errors) ? Files.readString(errors, StandardCharsets.UTF_8) : "";
        assertTrue(ended, "the child did not end; output: " + said + "\n" + problems);
        return said.isEmpty() ? problems : said;
    }

    /** Quotes for PowerShell ({@code '}) or for the child's command line ({@code "}, Start-Process joins the list with spaces). */
    private static String quote(String text, char mark) {
        return mark == '\'' ? "'" + text.replace("'", "''") + "'" : "\"" + text + "\"";
    }

    public static final class Child {
        public static void main(String[] args) {
            boolean later = args[0].equals("later");
            String[] result = new String[1];
            AppOptions options = AppOptions.of("io.github.b077as.jolt.test").withDataDirectory(Path.of(args[1]));
            try (Application app = Application.create(options)) {
                app.run(() -> {
                    WebWindow window = app.createWindow(WindowOptions.defaults().withSize(300, 200).withVisible(!later));
                    boolean created = window.isVisible();
                    if (later) {
                        window.show();
                    }
                    app.dispatch(() -> { // after show()'s own task
                        result[0] = "created=" + created + " shown=" + window.isVisible();
                        window.close();
                    });
                });
            }
            System.out.println(result[0]);
            System.exit(0);
        }
    }
}
