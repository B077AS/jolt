package io.github.b077as.jolt;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

/**
 * The terminals of one window, returned by {@link WebWindow#enableTerminals()}. The page opens its own with
 * {@code jolt.terminal.open()}; Java uses this to start one itself, for example for a Run button.
 *
 * <pre>{@code
 * Terminals terminals = window.enableTerminals();
 * Terminal build = terminals.open(Shell.of("build", "Build", "mvn", "test"));   // the page hears of it in jolt.terminal.onOpen
 * build.exit().thenAccept(code -> System.out.println("finished with " + code));
 * }</pre>
 */
public interface Terminals {

    /** The shells on offer, the default one first. */
    List<Shell> shells();

    /** Starts the default shell. */
    Terminal open();

    /**
     * Starts {@code shell} and shows it in the page, now or when the page starts listening with
     * {@code jolt.terminal.onOpen}. It need not be one of {@link #shells()}.
     *
     * @throws JoltException if the program cannot be started
     */
    Terminal open(Shell shell);

    /**
     * Like {@link #open(Shell)}, starting in {@code directory} instead of the window's folder.
     *
     * @throws JoltException if there is no such folder or the program cannot be started
     */
    Terminal open(Shell shell, Path directory);

    /**
     * Calls {@code listener} with every terminal that starts from now on, whether the page or Java opened it. It runs on the
     * thread that starts the terminal, before any of the program's output is read, so a listener added there with
     * {@link Terminal#onOutput} gets all of it. It should return quickly.
     */
    void onOpen(Consumer<Terminal> listener);

    /** The terminals that are running, whoever opened them. */
    List<Terminal> running();

    /** Where terminals opened from now on start. */
    void setDirectory(Path directory);
}
