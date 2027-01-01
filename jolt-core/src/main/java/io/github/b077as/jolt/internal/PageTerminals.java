package io.github.b077as.jolt.internal;

import io.github.b077as.jolt.BinaryChannel;
import io.github.b077as.jolt.ChannelOptions;
import io.github.b077as.jolt.JoltException;
import io.github.b077as.jolt.Shell;
import io.github.b077as.jolt.Terminal;
import io.github.b077as.jolt.TerminalOptions;
import io.github.b077as.jolt.Terminals;
import io.github.b077as.jolt.WebWindow;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * The terminals of one window and the Java half of {@code jolt.terminal}. They talk over a {@link BinaryChannel} (so the
 * window's {@code SecurityPolicy} decides which pages may) with frames of a type byte, a {@code u32} id and a payload:
 *
 * <pre>
 * page to Java   HELLO (1)  the document's random id          LISTEN (2)  it wants the terminals Java opens
 *                SHELLS (3) id = request                      OPEN (4)    id = request; u16 columns, u16 rows, shell id
 *                INPUT (5)  bytes typed                       RESIZE (6)  u16 columns, u16 rows
 *                CLOSE (7)                                    ACK (8)     u32 bytes of output the page has drawn
 * Java to page   SHELLS (11) id = request; JSON               OPENED (12) id = request; u32 terminal, JSON shell
 *                FAILED (13) id = request; message            ATTACH (14) id = terminal; JSON shell
 *                OUTPUT (15) bytes printed                    EXIT (16)   i32 exit code
 * </pre>
 * The page names a shell by id and never sends a command. A terminal belongs to the document that shows it: when that document
 * is replaced or goes away, its terminals are ended. Output the page has not drawn yet is limited: past the limit Java stops
 * reading, which makes the program wait.
 */
public final class PageTerminals implements Terminals {

    private static final System.Logger LOG = System.getLogger("io.github.b077as.jolt.terminal");

    public static final String CHANNEL = "jolt.terminal";

    static final int HELLO = 1, LISTEN = 2, SHELLS = 3, OPEN = 4, INPUT = 5, RESIZE = 6, CLOSE = 7, ACK = 8;
    static final int SHELL_LIST = 11, OPENED = 12, FAILED = 13, ATTACH = 14, OUTPUT = 15, EXIT = 16;

    static final int UNACKNOWLEDGED_LIMIT = 512 * 1024;
    static final int HISTORY_LIMIT = 256 * 1024;
    static final int MAX_QUEUED_INPUT = 8 * 1024 * 1024;
    static final int MAX_UNSHOWN_ENDED = 16;
    private static final int MAX_MESSAGE_BYTES = 128 * 1024;
    private static final int READ_BYTES = 64 * 1024;

    private static final Map<WebWindow, PageTerminals> ENABLED = new IdentityHashMap<>();

    private final BinaryChannel channel;
    private final PtyBackend backend;
    private final TerminalOptions options;
    private final boolean windows;
    private final long goneMillis;
    private final AtomicInteger ids = new AtomicInteger();

    // guarded by this
    private final Map<Integer, Session> sessions = new LinkedHashMap<>();
    private String document;
    private boolean listening;
    private long connection;
    private boolean closed;
    private List<Shell> shells;
    private volatile Path directory;
    private final CopyOnWriteArrayList<Consumer<Terminal>> openListeners = new CopyOnWriteArrayList<>();

    PageTerminals(BinaryChannel channel, PtyBackend backend, TerminalOptions options, boolean windows, long goneMillis) {
        this.channel = channel;
        this.backend = backend;
        this.options = options;
        this.windows = windows;
        this.goneMillis = goneMillis;
        this.directory = options.directory();
        channel.onMessage(this::handle);
        channel.onOpen(this::connected);
        channel.onClose(this::disconnected);
    }

    /** Lets the pages of {@code window} use {@code jolt.terminal}. Enabled already: the first call's options stay. */
    public static Terminals enable(WebWindow window, TerminalOptions options) {
        Objects.requireNonNull(options, "options");
        if (!(window instanceof NativeTerminalHost host)) {
            throw new UnsupportedOperationException("this window cannot run terminals");
        }
        PageTerminals created;
        synchronized (ENABLED) {
            PageTerminals existing = ENABLED.get(window);
            if (existing != null) {
                return existing;
            }
            PtyBackend backend = host.ptyBackend();
            BinaryChannel channel = ChannelServers.of(window).open(CHANNEL, ChannelOptions.defaults()
                    .withMaxMessageBytes(MAX_MESSAGE_BYTES).withMaxQueuedBytes(32 * 1024 * 1024));
            created = new PageTerminals(channel, backend, options, System.getProperty("os.name").startsWith("Windows"), 5_000);
            ENABLED.put(window, created);
            window.onClosed(() -> {
                synchronized (ENABLED) {
                    ENABLED.remove(window);
                }
                created.shutdown();
            });
        }
        String script = TerminalScript.build();
        window.addInitScript(script);
        window.eval(script).exceptionally(t -> null);
        return created;
    }

    // ---- what Java sees ----

    @Override
    public synchronized List<Shell> shells() {
        if (shells == null) {
            List<Shell> all = new ArrayList<>(options.shells().isEmpty() ? backend.shells() : options.shells());
            all.addAll(options.extraShells());
            shells = List.copyOf(all);
        }
        return shells;
    }

    @Override
    public Terminal open() {
        List<Shell> all = shells();
        if (all.isEmpty()) {
            throw new JoltException("no shell was found on this system");
        }
        return open(all.getFirst());
    }

    @Override
    public Terminal open(Shell shell) {
        Objects.requireNonNull(shell, "shell");
        return openForJava(shell, null);
    }

    @Override
    public Terminal open(Shell shell, Path start) {
        Objects.requireNonNull(shell, "shell");
        Objects.requireNonNull(start, "directory");
        return openForJava(shell, start);
    }

    @Override
    public void onOpen(Consumer<Terminal> listener) {
        openListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    private Terminal openForJava(Shell shell, Path start) {
        Session session;
        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("the window is closed");
            }
            session = start(shell, 80, 24, start);
            if (listening) {
                session.show(frame(ATTACH, session.id, describe(shell)));
            }
        }
        run(session);
        return session;
    }

    /** Tells Java about a new terminal, then starts reading it. */
    private void run(Session session) {
        for (Consumer<Terminal> listener : openListeners) {
            try {
                listener.accept(session);
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.ERROR, "a terminal listener failed", e);
            }
        }
        session.run();
    }

    @Override
    public synchronized List<Terminal> running() {
        return sessions.values().stream().filter(s -> !s.exit.isDone()).map(s -> (Terminal) s).toList();
    }

    @Override
    public void setDirectory(Path start) {
        directory = Objects.requireNonNull(start, "directory");
    }

    /** The window is gone: everything ends. */
    void shutdown() {
        List<Session> all;
        synchronized (this) {
            closed = true;
            all = new ArrayList<>(sessions.values());
        }
        all.forEach(Session::close);
    }

    /**
     * Starts the program; the caller sends what it has to send and then calls {@link #run(Session)}.
     *
     * @param requested the folder this terminal was asked to start in, or {@code null} for the window's
     */
    private Session start(Shell shell, int columns, int rows, Path requested) {
        Map<String, String> environment = new LinkedHashMap<>(System.getenv());
        put(environment, "TERM", "xterm-256color");
        put(environment, "COLORTERM", "truecolor");
        options.environment().forEach((k, v) -> put(environment, k, v));
        shell.environment().forEach((k, v) -> put(environment, k, v));
        Path start = requested != null ? requested : directory;
        if (start == null || !Files.isDirectory(start)) {
            if (requested != null) {
                throw new JoltException("cannot start " + shell.name() + ": there is no folder " + requested);
            }
            start = Path.of(System.getProperty("user.home"));
        }
        try {
            List<String> command = new ArrayList<>(shell.command());
            Path program = Executables.find(command.getFirst(), environment, windows);
            command.set(0, program.toString());
            if (windows && program.getFileName().toString().equalsIgnoreCase("wsl.exe")) {
                Set<String> added = new LinkedHashSet<>();
                added.add("COLORTERM");
                added.addAll(options.environment().keySet());
                added.addAll(shell.environment().keySet());
                shareWithWsl(environment, added);
            }
            Pty pty = backend.start(command, start.toAbsolutePath(), environment, columns, rows);
            Session session = new Session(ids.incrementAndGet(), shell, pty);
            sessions.put(session.id, session);
            return session;
        } catch (IOException e) {
            throw new JoltException("cannot start " + shell.name() + ": " + e.getMessage(), e);
        }
    }

    /** A distribution of WSL gets the Windows variables that {@code WSLENV} names, and no others. */
    private void shareWithWsl(Map<String, String> environment, Set<String> names) {
        List<String> entries = new ArrayList<>();
        environment.forEach((name, value) -> {
            if (name.equalsIgnoreCase("WSLENV") && !value.isEmpty()) {
                entries.addAll(List.of(value.split(":")));
            }
        });
        Set<String> listed = entries.stream().map(e -> e.split("/", 2)[0]).collect(Collectors.toSet());
        for (String name : names) {
            // a Windows PATH would replace the one of Linux; the flag /u means "from Windows into WSL"
            if (!name.equalsIgnoreCase("PATH") && !name.equalsIgnoreCase("WSLENV") && !listed.contains(name)
                    && name.indexOf(':') < 0 && name.indexOf('/') < 0) {
                entries.add(name + "/u");
            }
        }
        put(environment, "WSLENV", String.join(":", entries));
    }

    /** Sets a variable; on Windows the name's case does not matter, so an existing one is replaced whatever its case. */
    private void put(Map<String, String> environment, String name, String value) {
        if (windows) {
            environment.keySet().removeIf(k -> k.equalsIgnoreCase(name));
        }
        environment.put(name, value);
    }

    // ---- what the page says ----

    void handle(ByteBuffer message) {
        if (message.remaining() < 5) {
            return;
        }
        int type = message.get();
        int id = message.getInt();
        switch (type) {
            case HELLO -> hello(text(message));
            case LISTEN -> listen();
            case SHELLS -> channel.send(frame(SHELL_LIST, id, list()));
            case OPEN -> openForPage(id, message);
            case INPUT -> shown(id, s -> {
                byte[] data = new byte[message.remaining()];
                message.get(data);
                if (!s.offer(data)) {
                    LOG.log(System.Logger.Level.WARNING, "input for a terminal was dropped: the program is not reading");
                }
            });
            case RESIZE -> {
                if (message.remaining() >= 4) {
                    int columns = message.getShort() & 0xFFFF;
                    int rows = message.getShort() & 0xFFFF;
                    shown(id, s -> s.resize(columns, rows));
                }
            }
            case CLOSE -> shown(id, Session::close);
            case ACK -> {
                if (message.remaining() >= 4) {
                    long bytes = message.getInt() & 0xFFFFFFFFL;
                    shown(id, s -> s.acknowledged(bytes));
                }
            }
            default -> {
                // unknown: ignored
            }
        }
    }

    /** Runs {@code action} on a terminal the current page shows; the page can reach no other. */
    private void shown(int id, Consumer<Session> action) {
        Session session;
        synchronized (this) {
            session = sessions.get(id);
        }
        if (session != null && session.isShown()) {
            action.accept(session);
        }
    }

    private synchronized void connected() {
        connection++;
    }

    /** The page went away. If it does not come back soon, its terminals are ended. */
    private void disconnected() {
        long seen;
        synchronized (this) {
            seen = ++connection;
            listening = false;
        }
        Thread.ofVirtual().name("jolt-terminal-gone").start(() -> {
            try {
                Thread.sleep(goneMillis);
            } catch (InterruptedException e) {
                return;
            }
            List<Session> orphans;
            synchronized (this) {
                if (connection != seen) {
                    return;
                }
                document = null;
                orphans = sessions.values().stream().filter(Session::isShown).toList();
            }
            orphans.forEach(Session::close);
        });
    }

    private void hello(String from) {
        List<Session> old = List.of();
        List<Session> same = List.of();
        synchronized (this) {
            listening = false;
            if (document != null && !document.equals(from)) {
                old = sessions.values().stream().filter(Session::isShown).toList();
            } else {
                same = sessions.values().stream().filter(Session::isShown).toList();
            }
            document = from;
        }
        old.forEach(Session::close);
        same.forEach(Session::resumed);
    }

    private void listen() {
        List<Session> ended = new ArrayList<>();
        synchronized (this) {
            listening = true;
            for (Session session : sessions.values()) {
                if (!session.isShown()) {
                    session.show(frame(ATTACH, session.id, describe(session.shell)));
                    if (session.exit.isDone()) {
                        ended.add(session);
                    }
                }
            }
            ended.forEach(s -> sessions.remove(s.id));
        }
    }

    private void openForPage(int request, ByteBuffer message) {
        if (message.remaining() < 6) {
            return;
        }
        int columns = message.getShort() & 0xFFFF;
        int rows = message.getShort() & 0xFFFF;
        int nameLength = message.getShort() & 0xFFFF;
        if (nameLength > message.remaining()) {
            return;
        }
        byte[] nameBytes = new byte[nameLength];
        message.get(nameBytes);
        String name = new String(nameBytes, StandardCharsets.UTF_8);
        String folder = text(message);
        Path requested = null;
        if (!folder.isEmpty()) {
            if (!options.directoriesFromPage()) {
                fail(request, "this window does not let the page choose the folder");
                return;
            }
            requested = localFolder(folder);
            if (requested == null) {
                fail(request, "there is no such folder");
                return;
            }
        }
        Session session;
        try {
            synchronized (this) {
                if (closed) {
                    return;
                }
                Shell shell = shells().stream().filter(s -> name.isEmpty() || s.id().equals(name)).findFirst().orElse(null);
                if (shell == null) {
                    fail(request, "there is no such shell");
                    return;
                }
                if (sessions.values().stream().filter(s -> s.isShown() && !s.exit.isDone()).count() >= options.maxTerminals()) {
                    fail(request, "too many terminals are open");
                    return;
                }
                session = start(shell, clamp(columns), clamp(rows), requested);
                byte[] json = describe(shell);
                session.show(frame(OPENED, request, ByteBuffer.allocate(4 + json.length).putInt(session.id).put(json).array()));
            }
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "a terminal could not be started", e);
            fail(request, "the shell could not be started");
            return;
        }
        run(session);
    }

    /** The folder the page named, or {@code null} if it is not one of this computer. */
    private static Path localFolder(String name) {
        try {
            Path folder = Path.of(name);
            // checked before the file system is asked: a network path would send the user's credentials to its server
            return ClipboardData.isLocalAbsolutePath(folder) && Files.isDirectory(folder) ? folder : null;
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private void fail(int request, String why) {
        channel.send(frame(FAILED, request, why.getBytes(StandardCharsets.UTF_8)));
    }

    private byte[] list() {
        StringBuilder json = new StringBuilder("[");
        for (Shell shell : shells()) {
            if (json.length() > 1) {
                json.append(',');
            }
            json.append(new String(describe(shell), StandardCharsets.UTF_8));
        }
        return json.append(']').toString().getBytes(StandardCharsets.UTF_8);
    }

    /** Only id and name: the page has no use for paths. */
    private static byte[] describe(Shell shell) {
        return ("{\"id\":" + JsLiteral.quote(shell.id()) + ",\"name\":" + JsLiteral.quote(shell.name()) + "}")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static String text(ByteBuffer message) {
        return StandardCharsets.UTF_8.decode(message).toString();
    }

    private static int clamp(int size) {
        return Math.max(1, Math.min(1000, size));
    }

    private static byte[] frame(int type, int id, byte[] payload) {
        return ByteBuffer.allocate(5 + payload.length).put((byte) type).putInt(id).put(payload).array();
    }

    /** A session ended by itself or was closed: forget it, unless its output still waits for a page. */
    private synchronized void ended(Session session) {
        if (session.isShown() || session.discarded()) {
            sessions.remove(session.id);
            return;
        }
        List<Session> unshown = sessions.values().stream().filter(s -> !s.isShown() && s.exit.isDone()).toList();
        for (int i = 0; i < unshown.size() - MAX_UNSHOWN_ENDED; i++) {
            sessions.remove(unshown.get(i).id);
        }
    }

    // ---- one terminal ----

    private final class Session implements Terminal {

        private static final byte[] STOP = new byte[0];

        final int id;
        final Shell shell;
        final CompletableFuture<Integer> exit = new CompletableFuture<>();
        private final Pty pty;
        private final LinkedBlockingQueue<byte[]> input = new LinkedBlockingQueue<>();
        private final AtomicInteger queuedInput = new AtomicInteger();
        private final CopyOnWriteArrayList<Consumer<byte[]>> listeners = new CopyOnWriteArrayList<>();

        /** Orders what the listeners get. Taken before the session's own lock, never while holding another. */
        private final Object outputLock = new Object();

        // guarded by this session
        private final ArrayDeque<byte[]> history = new ArrayDeque<>();
        private int historyBytes;
        private long unacknowledged;
        private boolean closing;
        private boolean finished;
        private volatile boolean shown;

        Session(int id, Shell shell, Pty pty) {
            this.id = id;
            this.shell = shell;
            this.pty = pty;
        }

        void run() {
            Thread reader = Thread.ofPlatform().daemon().name("jolt-terminal-" + id + "-read").start(this::read);
            Thread writer = Thread.ofPlatform().daemon().name("jolt-terminal-" + id + "-write").start(this::write);
            Thread.ofPlatform().daemon().name("jolt-terminal-" + id + "-wait").start(() -> await(reader, writer));
        }

        private void read() {
            byte[] buffer = new byte[READ_BYTES];
            try {
                while (true) {
                    synchronized (this) {
                        while (shown && !closing && unacknowledged >= UNACKNOWLEDGED_LIMIT) {
                            wait();
                        }
                    }
                    int n = pty.read(buffer);
                    if (n < 0) {
                        return;
                    }
                    if (n > 0) {
                        printed(java.util.Arrays.copyOf(buffer, n));
                    }
                }
            } catch (IOException e) {
                LOG.log(System.Logger.Level.DEBUG, "reading a terminal ended", e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private void printed(byte[] data) {
            synchronized (outputLock) {
                if (keep(data)) {
                    for (Consumer<byte[]> listener : listeners) {
                        tell(listener, data);
                    }
                }
            }
        }

        private synchronized boolean keep(byte[] data) {
            if (closing) {
                return false; // it is being thrown away; it only has to be read so that the program can end
            }
            history.add(data);
            historyBytes += data.length;
            while (historyBytes > HISTORY_LIMIT && history.size() > 1) {
                historyBytes -= history.remove().length;
            }
            if (shown) {
                unacknowledged += data.length;
                channel.send(frame(OUTPUT, id, data));
            }
            return true;
        }

        private void tell(Consumer<byte[]> listener, byte[] data) {
            try {
                listener.accept(data.clone());
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.ERROR, "a terminal output listener failed", e);
            }
        }

        private void write() {
            try {
                while (true) {
                    byte[] data = input.take();
                    if (data == STOP) {
                        return;
                    }
                    queuedInput.addAndGet(-data.length);
                    pty.write(data);
                }
            } catch (IOException e) {
                LOG.log(System.Logger.Level.DEBUG, "writing to a terminal ended", e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private void await(Thread reader, Thread writer) {
            int code = -1;
            try {
                code = pty.waitFor();
                reader.join();
                input.add(STOP);
                writer.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            synchronized (this) {
                finished = true;
                pty.release();
                if (shown) {
                    channel.send(frame(EXIT, id, ByteBuffer.allocate(4).putInt(code).array()));
                }
            }
            exit.complete(code);
            ended(this);
        }

        /** The current page shows this terminal from now on: {@code announcement} tells it, then what was printed so far. */
        synchronized void show(byte[] announcement) {
            shown = true;
            channel.send(announcement);
            unacknowledged = historyBytes;
            for (byte[] data : history) {
                channel.send(frame(OUTPUT, id, data));
            }
            if (finished) {
                int code = exit.getNow(-1);
                channel.send(frame(EXIT, id, ByteBuffer.allocate(4).putInt(code).array()));
            }
        }

        boolean isShown() {
            return shown;
        }

        synchronized boolean discarded() {
            return closing;
        }

        synchronized void acknowledged(long bytes) {
            unacknowledged = Math.max(0, unacknowledged - bytes);
            notifyAll();
        }

        /** The page reconnected: what was on its way is not coming back, so stop waiting for it. */
        synchronized void resumed() {
            unacknowledged = 0;
            notifyAll();
        }

        boolean offer(byte[] data) {
            if (exit.isDone()) {
                return true;
            }
            if (queuedInput.get() + data.length > MAX_QUEUED_INPUT) {
                return false;
            }
            queuedInput.addAndGet(data.length);
            input.add(data);
            return true;
        }

        @Override
        public Shell shell() {
            return shell;
        }

        @Override
        public long processId() {
            return pty.processId();
        }

        @Override
        public void write(byte[] data) {
            if (!offer(data.clone())) {
                throw new IllegalStateException("the program is not reading its input");
            }
        }

        @Override
        public synchronized void resize(int columns, int rows) {
            if (!finished) {
                pty.resize(clamp(columns), clamp(rows));
            }
        }

        @Override
        public void onOutput(Consumer<byte[]> listener) {
            Objects.requireNonNull(listener, "listener");
            synchronized (outputLock) {
                List<byte[]> soFar;
                synchronized (this) {
                    soFar = List.copyOf(history);
                }
                soFar.forEach(data -> tell(listener, data));
                listeners.add(listener);
            }
        }

        @Override
        public CompletableFuture<Integer> exit() {
            return exit.copy();
        }

        @Override
        public void close() {
            synchronized (this) {
                closing = true;
                notifyAll();
                if (!finished) {
                    pty.kill();
                    return; // await() forgets the session once the program is gone
                }
            }
            ended(this);
        }
    }
}
