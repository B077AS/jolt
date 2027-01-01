package io.github.b077as.jolt.linux;

import io.github.b077as.jolt.internal.Pty;
import io.github.b077as.jolt.internal.ffi.Native;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.VarHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;

/**
 * A program in a Linux pseudo-terminal. The program is started with {@code posix_spawn}, never with {@code fork} or
 * {@code forkpty}, which leave a copy of the JVM that cannot safely run: the child is made the leader of a new session and opens
 * the terminal itself, which makes it its controlling terminal.
 */
final class LinuxPty implements Pty {

    private static final SymbolLookup LIBC = Native.LINKER.defaultLookup();
    private static final Linker.Option CAPTURE = Linker.Option.captureCallState("errno");
    private static final StructLayout CAPTURE_LAYOUT = Linker.Option.captureStateLayout();
    private static final VarHandle ERRNO = CAPTURE_LAYOUT.varHandle(MemoryLayout.PathElement.groupElement("errno"));

    private static final int O_RDWR = 0x2, O_NOCTTY = 0x100, O_NONBLOCK = 0x800, O_CLOEXEC = 0x80000;
    private static final int F_GETFL = 3, F_SETFL = 4;
    private static final long TIOCSWINSZ = 0x5414;
    private static final short POLLIN = 0x1, POLLOUT = 0x4;
    private static final int EINTR = 4, EIO = 5, EAGAIN = 11;
    private static final int SIGHUP = 1, SIGKILL = 9, SIGCONT = 18;
    private static final short SPAWN_SETSIGDEF = 0x04, SPAWN_SETSIGMASK = 0x08, SPAWN_SETSID = 0x80;
    /** Larger than glibc's posix_spawnattr_t (336), posix_spawn_file_actions_t (80) and sigset_t (128). */
    private static final long OPAQUE_BYTES = 1024;
    private static final int POLL_MILLIS = 50;
    /** Once the program has ended, output is read until none is left, but not for ever: something it left may keep printing. */
    private static final long MAX_BYTES_AFTER_EXIT = 4 * 1024 * 1024;
    private static final long QUIET_AFTER_EXIT_NANOS = 200_000_000L;

    /** Whether this C library has what is needed (glibc 2.29 or later). */
    static boolean available() {
        return LIBC.find("posix_openpt").isPresent() && LIBC.find("posix_spawn_file_actions_addchdir_np").isPresent();
    }

    /** Bound only when a terminal is started. */
    private static final class Api {
        static final MethodHandle OPENPT = errno("posix_openpt", FunctionDescriptor.of(JAVA_INT, JAVA_INT));
        static final MethodHandle GRANTPT = bind("grantpt", FunctionDescriptor.of(JAVA_INT, JAVA_INT));
        static final MethodHandle UNLOCKPT = bind("unlockpt", FunctionDescriptor.of(JAVA_INT, JAVA_INT));
        static final MethodHandle PTSNAME = bind("ptsname_r", FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, JAVA_LONG));
        static final MethodHandle IOCTL = Native.downcall(LIBC, "ioctl",
                FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_LONG, ADDRESS), Linker.Option.firstVariadicArg(2));
        static final MethodHandle FCNTL = Native.downcall(LIBC, "fcntl",
                FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT), Linker.Option.firstVariadicArg(2));
        static final MethodHandle READ = errno("read", FunctionDescriptor.of(JAVA_LONG, JAVA_INT, ADDRESS, JAVA_LONG));
        static final MethodHandle WRITE = errno("write", FunctionDescriptor.of(JAVA_LONG, JAVA_INT, ADDRESS, JAVA_LONG));
        static final MethodHandle POLL = bind("poll", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG, JAVA_INT));
        static final MethodHandle CLOSE = bind("close", FunctionDescriptor.of(JAVA_INT, JAVA_INT));
        static final MethodHandle KILL = bind("kill", FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT));
        static final MethodHandle WAITPID = errno("waitpid", FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT));
        static final MethodHandle SPAWN = bind("posix_spawn",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        static final MethodHandle ACTIONS_INIT = bind("posix_spawn_file_actions_init", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        static final MethodHandle ACTIONS_DESTROY = bind("posix_spawn_file_actions_destroy",
                FunctionDescriptor.of(JAVA_INT, ADDRESS));
        static final MethodHandle ACTIONS_OPEN = bind("posix_spawn_file_actions_addopen",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT));
        static final MethodHandle ACTIONS_DUP = bind("posix_spawn_file_actions_adddup2",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT));
        static final MethodHandle ACTIONS_CHDIR = bind("posix_spawn_file_actions_addchdir_np",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        static final java.util.Optional<MethodHandle> ACTIONS_CLOSEFROM = Native.optionalDowncall(LIBC,
                "posix_spawn_file_actions_addclosefrom_np", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
        static final MethodHandle ATTR_INIT = bind("posix_spawnattr_init", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        static final MethodHandle ATTR_DESTROY = bind("posix_spawnattr_destroy", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        static final MethodHandle ATTR_FLAGS = bind("posix_spawnattr_setflags",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_SHORT));
        static final MethodHandle ATTR_DEFAULTS = bind("posix_spawnattr_setsigdefault",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        static final MethodHandle ATTR_MASK = bind("posix_spawnattr_setsigmask",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        static final MethodHandle SIGEMPTY = bind("sigemptyset", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        static final MethodHandle SIGFILL = bind("sigfillset", FunctionDescriptor.of(JAVA_INT, ADDRESS));

        private static MethodHandle bind(String name, FunctionDescriptor descriptor) {
            return Native.downcall(LIBC, name, descriptor);
        }

        private static MethodHandle errno(String name, FunctionDescriptor descriptor) {
            return Native.downcall(LIBC, name, descriptor, CAPTURE);
        }
    }

    private final int master;
    private final int pid;
    private final Arena arena = Arena.ofShared();
    private final MemorySegment readBuffer = arena.allocate(64 * 1024);
    private final MemorySegment readState = arena.allocate(CAPTURE_LAYOUT);
    private volatile boolean exited;
    private long bytesAfterExit;

    // guarded by this
    private boolean closed;
    private boolean released;

    private LinuxPty(int master, int pid) {
        this.master = master;
        this.pid = pid;
    }

    static LinuxPty start(List<String> command, Path directory, Map<String, String> environment, int columns, int rows)
            throws IOException {
        try (Arena call = Arena.ofConfined()) {
            MemorySegment captured = call.allocate(CAPTURE_LAYOUT);
            int master = (int) Api.OPENPT.invokeExact(captured, O_RDWR | O_NOCTTY | O_CLOEXEC);
            if (master < 0) {
                throw new IOException("posix_openpt failed: errno " + (int) ERRNO.get(captured, 0L));
            }
            boolean started = false;
            try {
                MemorySegment name = call.allocate(256);
                if ((int) Api.GRANTPT.invokeExact(master) != 0 || (int) Api.UNLOCKPT.invokeExact(master) != 0
                        || (int) Api.PTSNAME.invokeExact(master, name, name.byteSize()) != 0) {
                    throw new IOException("cannot set up a pseudo-terminal");
                }
                setSize(call, master, columns, rows);
                int flags = (int) Api.FCNTL.invokeExact(master, F_GETFL, 0);
                if (flags < 0 || (int) Api.FCNTL.invokeExact(master, F_SETFL, flags | O_NONBLOCK) != 0) {
                    throw new IOException("cannot set up a pseudo-terminal");
                }
                int pid = spawn(call, command, directory, environment, name);
                started = true;
                return new LinuxPty(master, pid);
            } finally {
                if (!started) {
                    int ignored = (int) Api.CLOSE.invokeExact(master);
                }
            }
        } catch (IOException | RuntimeException e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    private static int spawn(Arena call, List<String> command, Path directory, Map<String, String> environment,
                             MemorySegment terminal) throws Throwable {
        MemorySegment actions = call.allocate(OPAQUE_BYTES, 16);
        MemorySegment attributes = call.allocate(OPAQUE_BYTES, 16);
        check((int) Api.ACTIONS_INIT.invokeExact(actions), "posix_spawn_file_actions_init");
        check((int) Api.ATTR_INIT.invokeExact(attributes), "posix_spawnattr_init");
        try {
            // opened by the child after it became a session leader, so it becomes its controlling terminal
            check((int) Api.ACTIONS_OPEN.invokeExact(actions, 0, terminal, O_RDWR, 0), "addopen");
            check((int) Api.ACTIONS_DUP.invokeExact(actions, 0, 1), "adddup2");
            check((int) Api.ACTIONS_DUP.invokeExact(actions, 0, 2), "adddup2");
            check((int) Api.ACTIONS_CHDIR.invokeExact(actions, call.allocateFrom(directory.toString())), "addchdir");
            if (Api.ACTIONS_CLOSEFROM.isPresent()) {
                check((int) Api.ACTIONS_CLOSEFROM.get().invokeExact(actions, 3), "addclosefrom");
            }
            // the JVM ignores and blocks signals a shell expects to get
            MemorySegment all = call.allocate(OPAQUE_BYTES, 16);
            MemorySegment none = call.allocate(OPAQUE_BYTES, 16);
            int ignoredFill = (int) Api.SIGFILL.invokeExact(all);
            int ignoredEmpty = (int) Api.SIGEMPTY.invokeExact(none);
            check((int) Api.ATTR_DEFAULTS.invokeExact(attributes, all), "setsigdefault");
            check((int) Api.ATTR_MASK.invokeExact(attributes, none), "setsigmask");
            check((int) Api.ATTR_FLAGS.invokeExact(attributes, (short) (SPAWN_SETSID | SPAWN_SETSIGDEF | SPAWN_SETSIGMASK)),
                    "setflags");

            MemorySegment child = call.allocate(JAVA_INT);
            List<String> variables = new ArrayList<>();
            environment.forEach((k, v) -> variables.add(k + "=" + v));
            int error = (int) Api.SPAWN.invokeExact(child, call.allocateFrom(command.getFirst()), actions, attributes,
                    strings(call, command), strings(call, variables));
            if (error != 0) {
                throw new IOException("posix_spawn failed: errno " + error);
            }
            return child.get(JAVA_INT, 0);
        } finally {
            int ignoredActions = (int) Api.ACTIONS_DESTROY.invokeExact(actions);
            int ignoredAttributes = (int) Api.ATTR_DESTROY.invokeExact(attributes);
        }
    }

    /** A NULL-ended array of C strings. */
    private static MemorySegment strings(Arena call, List<String> values) {
        MemorySegment array = call.allocate(ADDRESS, values.size() + 1L);
        for (int i = 0; i < values.size(); i++) {
            array.setAtIndex(ADDRESS, i, call.allocateFrom(values.get(i), StandardCharsets.UTF_8));
        }
        array.setAtIndex(ADDRESS, values.size(), MemorySegment.NULL);
        return array;
    }

    private static void check(int error, String what) throws IOException {
        if (error != 0) {
            throw new IOException(what + " failed: errno " + error);
        }
    }

    @Override
    public long processId() {
        return pid;
    }

    @Override
    public int read(byte[] buffer) throws IOException {
        long quietSince = 0;
        try {
            while (true) {
                long n;
                int error;
                synchronized (this) {
                    if (closed) {
                        return -1;
                    }
                    n = (long) Api.READ.invokeExact(readState, master, readBuffer,
                            Math.min(readBuffer.byteSize(), buffer.length));
                    error = n < 0 ? (int) ERRNO.get(readState, 0L) : 0;
                }
                if (n > 0) {
                    if (exited && (bytesAfterExit += n) > MAX_BYTES_AFTER_EXIT) {
                        return -1;
                    }
                    MemorySegment.copy(readBuffer, JAVA_BYTE, 0, buffer, 0, (int) n);
                    return (int) n;
                }
                if (n == 0 || error == EIO) {
                    return -1; // nothing has the terminal open any more
                }
                if (error != EAGAIN && error != EINTR) {
                    throw new IOException("reading the terminal failed: errno " + error);
                }
                if (exited) {
                    if (quietSince == 0) {
                        quietSince = System.nanoTime();
                    } else if (System.nanoTime() - quietSince > QUIET_AFTER_EXIT_NANOS) {
                        return -1;
                    }
                }
                await(POLLIN);
            }
        } catch (IOException e) {
            throw e;
        } catch (Throwable t) {
            throw new IOException("reading the terminal failed", t);
        }
    }

    @Override
    public void write(byte[] data) throws IOException {
        try (Arena call = Arena.ofConfined()) {
            MemorySegment bytes = call.allocateFrom(JAVA_BYTE, data);
            MemorySegment state = call.allocate(CAPTURE_LAYOUT);
            long done = 0;
            while (done < data.length) {
                long n;
                int error;
                synchronized (this) {
                    if (closed || exited) {
                        throw new IOException("the terminal no longer takes input");
                    }
                    n = (long) Api.WRITE.invokeExact(state, master, bytes.asSlice(done), data.length - done);
                    error = n < 0 ? (int) ERRNO.get(state, 0L) : 0;
                }
                if (n >= 0) {
                    done += n;
                } else if (error == EAGAIN || error == EINTR) {
                    await(POLLOUT);
                } else {
                    throw new IOException("writing to the terminal failed: errno " + error);
                }
            }
        } catch (IOException e) {
            throw e;
        } catch (Throwable t) {
            throw new IOException("writing to the terminal failed", t);
        }
    }

    /** Waits a moment for the terminal to be ready. Outside the lock: a closed descriptor only makes this return early. */
    private void await(short events) throws Throwable {
        try (Arena call = Arena.ofConfined()) {
            MemorySegment poll = call.allocate(8, 4); // struct pollfd { int fd; short events; short revents; }
            poll.set(JAVA_INT, 0, master);
            poll.set(JAVA_SHORT, 4, events);
            int ignored = (int) Api.POLL.invokeExact(poll, 1L, POLL_MILLIS);
        }
    }

    @Override
    public synchronized void resize(int columns, int rows) {
        if (closed) {
            return;
        }
        try (Arena call = Arena.ofConfined()) {
            setSize(call, master, columns, rows); // the kernel sends SIGWINCH to the program in front
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    private static void setSize(Arena call, int descriptor, int columns, int rows) throws Throwable {
        MemorySegment size = call.allocate(8, 2); // struct winsize { u16 row, col, xpixel, ypixel }
        size.set(JAVA_SHORT, 0, (short) rows);
        size.set(JAVA_SHORT, 2, (short) columns);
        int ignored = (int) Api.IOCTL.invokeExact(descriptor, TIOCSWINSZ, size);
    }

    @Override
    public int waitFor() {
        try (Arena call = Arena.ofConfined()) {
            MemorySegment status = call.allocate(JAVA_INT);
            MemorySegment state = call.allocate(CAPTURE_LAYOUT);
            while (true) {
                int result = (int) Api.WAITPID.invokeExact(state, pid, status, 0);
                if (result == pid) {
                    int value = status.get(JAVA_INT, 0);
                    // as a shell reports it: the exit code, or 128 plus the signal that ended it
                    return (value & 0x7f) == 0 ? (value >> 8) & 0xff : 128 + (value & 0x7f);
                }
                if (result < 0 && (int) ERRNO.get(state, 0L) != EINTR) {
                    return -1;
                }
            }
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        } finally {
            exited = true;
        }
    }

    /**
     * Hangs up, as closing a terminal window does, on everything in the program's session (background jobs included), and kills
     * what is still there half a second later. Something that made a session of its own, as a daemon does, is left alone.
     */
    @Override
    public void kill() {
        synchronized (this) {
            if (closed) {
                return;
            }
        }
        List<Integer> members = session();
        members.forEach(member -> {
            signal(member, SIGHUP);
            signal(member, SIGCONT); // a stopped job only sees the hangup once it runs again
        });
        hangUp();
        if (!members.isEmpty()) {
            Thread.ofPlatform().daemon(false).name("jolt-terminal-end").start(() -> {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                session().forEach(member -> signal(member, SIGKILL));
            });
        }
    }

    @Override
    public synchronized void release() {
        if (released) {
            return;
        }
        released = true;
        hangUp();
        arena.close();
    }

    private synchronized void hangUp() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            int ignored = (int) Api.CLOSE.invokeExact(master);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** The processes of the session the program leads, from {@code /proc}. */
    private List<Integer> session() {
        List<Integer> members = new ArrayList<>();
        try (DirectoryStream<Path> processes = Files.newDirectoryStream(Path.of("/proc"), "[0-9]*")) {
            for (Path process : processes) {
                try {
                    String stat = Files.readString(process.resolve("stat"), StandardCharsets.ISO_8859_1);
                    // "pid (name) state ppid pgrp session ...": the name may hold spaces and parentheses
                    String[] fields = stat.substring(stat.lastIndexOf(')') + 2).split(" ");
                    if (Integer.parseInt(fields[3]) == pid && !fields[0].equals("Z")) {
                        members.add(Integer.parseInt(process.getFileName().toString()));
                    }
                } catch (IOException | RuntimeException e) {
                    // it ended while we looked
                }
            }
        } catch (IOException e) {
            members.add(pid);
        }
        return members;
    }

    private static void signal(int process, int signal) {
        try {
            int ignored = (int) Api.KILL.invokeExact(process, signal);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }
}
