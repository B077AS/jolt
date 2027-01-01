package io.github.b077as.jolt.contract;

import io.github.b077as.jolt.AppResources;
import io.github.b077as.jolt.Application;
import io.github.b077as.jolt.JoltException;
import io.github.b077as.jolt.Shell;
import io.github.b077as.jolt.Terminal;
import io.github.b077as.jolt.TerminalOptions;
import io.github.b077as.jolt.Terminals;
import io.github.b077as.jolt.WebWindow;
import io.github.b077as.jolt.WindowOptions;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What terminals do on every platform, with real shells in real windows. The page draws into a stand-in for xterm.js that only
 * keeps the text, which is all {@code attach} needs of it.
 */
public abstract class TerminalContract {

    /** An interactive shell with the id {@code test}. */
    protected abstract Shell interactive();

    /** A program with the id {@code flood} that prints without end. */
    protected abstract Shell flood();

    /** A program that prints {@code text} and exits with {@code code}. */
    protected abstract Shell printsAndExits(String text, int code);

    /** A command whose output holds the sum and whose own text does not. */
    protected abstract String addCommand(int a, int b);

    /** A command that prints something {@link #sizeAnswer} recognises and its own text does not. */
    protected abstract String sizeCommand();

    protected abstract String sizeAnswer(int columns, int rows);

    /** A command that keeps printing {@link #endlessMark()} until Ctrl+C. */
    protected abstract String endlessCommand();

    protected abstract String endlessMark();

/** A command that lists the files of the folder the shell is in. */
protected abstract String listCommand();

    private static final String PAGE = """
            <!DOCTYPE html><meta charset="utf-8"><title>terminals</title><script src="test.js"></script>
            """;

    private static final String SCRIPT = """
            window.fake = (cols, rows) => {
              const decoder = new TextDecoder();
              const t = {
                cols, rows, text: '', asked: [],
                onData: (cb) => { t.type = cb; return { dispose() { t.type = null; } }; },
                onResize: (cb) => { t.sized = cb; return { dispose() {} }; },
                // like xterm.js, one piece after the other and later; "ASKED" stands for a question it answers if it is listening
                write: (data, done) => setTimeout(() => {
                  if (typeof data !== 'string') {
                    const piece = decoder.decode(data, { stream: true });
                    t.text += piece;
                    if (piece.includes('ASKED')) t.asked.push(!!t.type);
                  }
                  if (done) done();
                }, 0),
              };
              return t;
            };
            window.exits = [];
            window.failures = [];
            window.show = (session, cols, rows) => {
              window.term = fake(cols || 100, rows || 30);
              window.session = session.attach(term);
              session.onExit((code) => exits.push(code));
            };
            """;

    /** What a test does, on a thread of its own, while the application runs. */
    private interface Script {
        void run(Driver driver) throws Exception;
    }

    private static final class Driver {
        final Application app;
        final WebWindow window;
        final Terminals terminals;

        Driver(Application app, WebWindow window, Terminals terminals) {
            this.app = app;
            this.window = window;
            this.terminals = terminals;
        }

        /** Runs statements. WebKitGTK refuses a result such as a promise, so every script here ends in a plain value. */
        void eval(String js) throws Exception {
            value(js + "\n;0");
        }

        /** The JSON of what the expression is worth. */
        String value(String js) throws Exception {
            CompletableFuture<String> result = new CompletableFuture<>();
            app.dispatch(() -> window.eval(js).whenComplete((value, failure) -> {
                if (failure != null) {
                    result.completeExceptionally(failure);
                } else {
                    result.complete(value);
                }
            }));
            try {
                return result.get(20, TimeUnit.SECONDS);
            } catch (java.util.concurrent.ExecutionException e) {
                throw new AssertionError("eval failed: " + js, e);
            }
        }

        /** Waits until the JavaScript expression is true. */
        void await(String expression) throws Exception {
            long end = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (!"true".equals(value("!!(" + expression + ")"))) {
                if (System.nanoTime() > end) {
                    throw new AssertionError("never true: " + expression + "; the terminal shows: "
                            + value("window.term ? term.text.slice(-2000) : null") + "; failures: " + value("window.failures"));
                }
                Thread.sleep(50);
            }
        }

        void loaded() throws Exception {
            await("window.show && window.jolt");
        }

        void open(String shell) throws Exception {
            eval("window.term = null; jolt.terminal.open('" + shell + "').then(show, (e) => failures.push(e.message))");
            await("window.term");
        }

        void type(String line) throws Exception {
            eval("term.type(" + quote(line) + ")");
        }

        void sees(String text) throws Exception {
            await("term.text.includes(" + quote(text) + ")");
        }

        static String quote(String s) {
            return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r").replace("\u0003", "\\u0003") + "\"";
        }
    }

    private static void waitFor(String what, BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > end) {
                throw new AssertionError("timed out waiting for " + what);
            }
            Thread.sleep(50);
        }
    }

    private static boolean alive(long pid) {
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    private static Path site() {
        try {
            Path folder = Files.createTempDirectory("jolt-terminal-");
            Files.writeString(folder.resolve("index.html"), PAGE);
            Files.writeString(folder.resolve("test.js"), SCRIPT);
            return folder;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private void withTerminals(TerminalOptions options, Script script) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Path site = site();
        WebWindowContract.runApp(90, app -> {
            WebWindow window = app.createWindow(WindowOptions.defaults().withSize(500, 300));
            Terminals terminals = options == null ? null : window.enableTerminals(options);
            window.loadResources(AppResources.directory(site));
            Thread.ofPlatform().daemon().name("terminal-test").start(() -> {
                try {
                    script.run(new Driver(app, window, terminals));
                } catch (Throwable t) {
                    failure.set(t);
                } finally {
                    app.dispatch(window::close);
                }
            });
        });
        if (failure.get() != null) {
            throw new AssertionError(failure.get().getMessage(), failure.get());
        }
    }

    private TerminalOptions options() {
        return TerminalOptions.defaults().withShells(interactive(), flood());
    }

    @Test
    public void javaRunsAProgramAndGetsItsOutputAndExitCode() {
        withTerminals(options(), driver -> {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            Terminal terminal = driver.terminals.open(printsAndExits("jolt-from-java", 5));
            terminal.onOutput(bytes -> {
                synchronized (output) {
                    output.writeBytes(bytes);
                }
            });
            assertEquals(5, terminal.exit().get(30, TimeUnit.SECONDS));
            synchronized (output) {
                String text = output.toString(StandardCharsets.UTF_8);
                assertTrue(text.contains("jolt-from-java"), text);
            }
            assertTrue(driver.terminals.running().isEmpty());
        });
    }

    @Test
    public void thePageRunsAShellTypesResizesInterruptsAndExits() {
        withTerminals(options(), driver -> {
            driver.loaded();
            driver.eval("jolt.terminal.shells().then((s) => window.shells = s.map((x) => x.id + ':' + Object.keys(x).join()).join('|'))");
            driver.await("window.shells === 'test:id,name|flood:id,name'");
            driver.open("test");
            driver.type(addCommand(123456, 654321) + "\r");
            driver.sees("777777");

            driver.eval("term.sized({ cols: 111, rows: 33 })");
            driver.type(sizeCommand() + "\r");
            driver.sees(sizeAnswer(111, 33));

            driver.type(endlessCommand() + "\r");
            driver.sees(endlessMark());
            Thread.sleep(300);
            driver.type("\u0003");
            Thread.sleep(500);
            driver.type(addCommand(111111, 222222) + "\r");
            driver.sees("333333");

            driver.type("exit 3\r");
            driver.await("exits.length === 1 && exits[0] === 3");
            waitFor("the terminal to be forgotten", () -> driver.terminals.running().isEmpty());
        });
    }

    @Test
    public void aTerminalJavaOpensAppearsInThePageWithWhatItPrintedBefore() {
        withTerminals(options(), driver -> {
            driver.loaded();
            Terminal before = driver.terminals.open(interactive());
            CompletableFuture<Void> printed = new CompletableFuture<>();
            before.onOutput(bytes -> printed.complete(null));
            printed.get(20, TimeUnit.SECONDS);
            before.write(addCommand(123456, 654321) + "\r");

            driver.eval("jolt.terminal.onOpen((session) => { window.shellName = session.shell.name; show(session); })");
            driver.await("window.term");
            driver.sees("777777");
            driver.type(addCommand(111111, 222222) + "\r");
            driver.sees("333333");
            driver.await("window.shellName === '" + interactive().name() + "'");

            before.close();
            driver.await("exits.length === 1");
            before.exit().get(20, TimeUnit.SECONDS);
        });
    }

    @Test
    public void outputThePageDoesNotTakeMakesTheProgramWait() {
        withTerminals(options(), driver -> {
            driver.loaded();
            driver.eval("jolt.terminal.open('flood').then((s) => window.flooding = s)");
            driver.await("window.flooding");
            Terminal terminal = driver.terminals.running().getFirst();
            AtomicLong bytes = new AtomicLong();
            terminal.onOutput(data -> bytes.addAndGet(data.length));
            // what was printed before the listener arrived counts up to 256 KB only, and that may be all there is
            waitFor("the first output", () -> bytes.get() >= 200_000);
            Thread.sleep(1500);
            long stalled = bytes.get();
            Thread.sleep(1000);
            assertEquals(stalled, bytes.get(), "the program was not held back");
            assertTrue(stalled < 1_000_000, "too much was read ahead: " + stalled);

            driver.eval("show(flooding)");
            waitFor("the program to go on", () -> bytes.get() > stalled + 1_000_000);
            driver.eval("flooding.close()");
            terminal.exit().get(20, TimeUnit.SECONDS);
        });
    }

    @Test
    public void thePageGetsNothingThatWasNotOffered() {
        withTerminals(options().withMaxTerminals(1), driver -> {
            driver.loaded();
            driver.eval("jolt.terminal.open('cmd.exe /c calc').catch((e) => failures.push(e.message))");
            driver.await("failures[0] === 'there is no such shell'");
            driver.open("test");
            driver.eval("jolt.terminal.open('test').catch((e) => failures.push(e.message))");
            driver.await("failures[1] === 'too many terminals are open'");
            assertEquals(1, driver.terminals.running().size());
        });
    }

    @Test
    public void withoutEnableTerminalsThePageHasNone() {
        withTerminals(null, driver -> {
            driver.loaded();
            driver.eval("jolt.terminal.shells().catch((e) => failures.push(e.message))");
            driver.await("failures.length === 1 && failures[0].includes('enableTerminals')");
        });
    }

    @Test
    public void reloadingThePageEndsItsTerminals() {
        withTerminals(options(), driver -> {
            driver.loaded();
            driver.open("test");
            driver.type(addCommand(123456, 654321) + "\r");
            driver.sees("777777");
            long pid = driver.terminals.running().getFirst().processId();
            assertTrue(alive(pid));

            driver.eval("window.old = true; location.reload()");
            waitFor("the shell to end", () -> !alive(pid));
            driver.await("window.show && !window.old");
            driver.open("test");
            driver.type(addCommand(111111, 222222) + "\r");
            driver.sees("333333");
        });
    }

    @Test
    public void aTerminalCanMoveToAnotherView() {
        withTerminals(options(), driver -> {
            driver.loaded();
            driver.open("test");
            driver.type("echo ASKED\r");
            driver.await("term.asked.includes(true)");
// twice: the line as typed and what it prints, both shown to this view before it lets go
driver.await("term.text.split('ASKED').length > 2");
Thread.sleep(500);
            driver.eval("try { session.attach(fake(80, 24)); } catch (e) { failures.push(e.message); }");
            driver.await("failures.length === 1 && failures[0].includes('detach()')");

            driver.eval("window.first = term; session.detach()");
            driver.terminals.running().getFirst().write(addCommand(123456, 654321) + "\r");
            Thread.sleep(500);
            driver.eval("window.term = fake(100, 30); session.attach(term)");
            driver.sees("ASKED"); // what was shown before
            driver.sees("777777"); // what was printed while there was no view
            // the pieces shown again came before this view was listening; what is printed from then on, it hears
driver.await("term.asked.length >= first.asked.length");
assertEquals("false", driver.value("term.asked.slice(0, first.asked.length).includes(true)"),
        "an old question would have been answered again");
            assertEquals("false", driver.value("first.text.includes('777777')"));

            driver.await("term.type");
            driver.type(addCommand(111111, 222222) + "\r");
            driver.sees("333333");
            driver.type("exit 0\r");
            driver.await("exits.length === 1");
        });
    }

    @Test
    public void aTerminalStartsInTheFolderItIsGiven() throws Exception {
        Path folder = Files.createTempDirectory("jolt-here-");
        Files.writeString(folder.resolve("marker-of-here.txt"), "");
        String open = "jolt.terminal.open('test', { directory: %s }).then(show, (e) => failures.push(e.message))";
        String here = Driver.quote(folder.toString());

        withTerminals(options(), driver -> {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            Terminal terminal = driver.terminals.open(interactive(), folder);
            terminal.onOutput(bytes -> {
                synchronized (output) {
                    output.writeBytes(bytes);
                }
            });
            terminal.write(listCommand() + "\r");
            waitFor("the marker file in the list", () -> {
                synchronized (output) {
                    return output.toString(StandardCharsets.UTF_8).contains("marker-of-here");
                }
            });
            assertThrows(JoltException.class, () -> driver.terminals.open(interactive(), folder.resolve("missing")));

            driver.loaded();
            driver.eval(open.formatted(here));
            driver.await("failures[0] === 'this window does not let the page choose the folder'");
        });

        withTerminals(options().withDirectoriesFromPage(), driver -> {
            driver.loaded();
            driver.eval("window.term = null; " + open.formatted(here));
            driver.await("window.term");
            driver.type(listCommand() + "\r");
            driver.sees("marker-of-here");

            int expected = 0;
            for (String refused : List.of(folder.resolve("missing").toString(), ".", "//server/share")) {
                driver.eval(open.formatted(Driver.quote(refused)));
                driver.await("failures[" + expected++ + "] === 'there is no such folder'");
            }
            assertEquals(1, driver.terminals.running().size());
        });
    }

    @Test
    public void javaHearsOfEveryTerminal() {
        withTerminals(options(), driver -> {
            List<Terminal> heard = new CopyOnWriteArrayList<>();
            ByteArrayOutputStream first = new ByteArrayOutputStream();
            driver.terminals.onOpen(terminal -> {
                throw new IllegalStateException("a listener that fails does not stop the others");
            });
            driver.terminals.onOpen(terminal -> {
                heard.add(terminal);
                if (heard.size() == 1) {
                    terminal.onOutput(bytes -> {
                        synchronized (first) {
                            first.writeBytes(bytes);
                        }
                    });
                }
            });
            Terminal mine = driver.terminals.open(printsAndExits("jolt-heard", 0));
            assertSame(mine, heard.getFirst());
            mine.exit().get(30, TimeUnit.SECONDS);
            synchronized (first) {
                assertTrue(first.toString(StandardCharsets.UTF_8).contains("jolt-heard"));
            }

            driver.loaded();
            driver.eval("jolt.terminal.open('test')");
            waitFor("the terminal the page opened", () -> heard.size() == 2);
            assertEquals("test", heard.get(1).shell().id());
        });
    }

    @Test
    public void closingTheWindowEndsTheShellsAndWhatTheyStarted() throws Exception {
        List<ProcessHandle> processes = new ArrayList<>();
        withTerminals(options(), driver -> {
            driver.loaded();
            driver.open("test");
            driver.type(endlessCommand() + "\r");
            driver.sees(endlessMark());
            ProcessHandle shell = ProcessHandle.of(driver.terminals.running().getFirst().processId()).orElseThrow();
            processes.add(shell);
            shell.descendants().forEach(processes::add);
        });
        assertTrue(processes.size() >= 1);
        waitFor("every process to end", () -> processes.stream().noneMatch(ProcessHandle::isAlive));
    }
}
