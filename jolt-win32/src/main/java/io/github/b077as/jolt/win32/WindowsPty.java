package io.github.b077as.jolt.win32;

import io.github.b077as.jolt.internal.CommandLines;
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
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;

/**
 * A program in a Windows pseudo console (ConPTY, Windows 10 1809 and later). The program and everything it starts are in a job
 * object that is ended with the terminal, and by Windows itself if this process dies.
 */
final class WindowsPty implements Pty {

    private static final SymbolLookup KERNEL32 = SymbolLookup.libraryLookup("kernel32.dll", Arena.global());
    private static final Linker.Option CAPTURE = Linker.Option.captureCallState("GetLastError");
    private static final StructLayout CAPTURE_LAYOUT = Linker.Option.captureStateLayout();
    private static final VarHandle LAST_ERROR = CAPTURE_LAYOUT.varHandle(MemoryLayout.PathElement.groupElement("GetLastError"));
    private static final StructLayout COORD = MemoryLayout.structLayout(JAVA_SHORT.withName("x"), JAVA_SHORT.withName("y"));

    private static final int EXTENDED_STARTUPINFO_PRESENT = 0x00080000;
    private static final int CREATE_UNICODE_ENVIRONMENT = 0x00000400;
    private static final int STARTF_USESTDHANDLES = 0x00000100;
    private static final long ATTRIBUTE_PSEUDOCONSOLE = 0x00020016L;
    private static final long ATTRIBUTE_JOB_LIST = 0x0002000DL;
    private static final int JOB_EXTENDED_LIMITS = 9;
    private static final int JOB_KILL_ON_CLOSE = 0x2000;
    private static final long JOB_LIMITS_BYTES = 144;
    private static final long JOB_LIMIT_FLAGS_OFFSET = 16;
    private static final long STARTUPINFOEX_BYTES = 112;
    private static final long STARTUPINFO_FLAGS_OFFSET = 60;
    private static final long STARTUPINFO_ATTRIBUTES_OFFSET = 104;
    private static final int INFINITE = -1;

    static boolean available() {
        return KERNEL32.find("CreatePseudoConsole").isPresent();
    }

    /** Bound only when a terminal is started, so that an older Windows loses only terminals. */
    private static final class Api {
        static final MethodHandle CREATE_PIPE = bind("CreatePipe", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT));
        static final MethodHandle CREATE_CONSOLE = bind("CreatePseudoConsole",
                FunctionDescriptor.of(JAVA_INT, COORD, ADDRESS, ADDRESS, JAVA_INT, ADDRESS));
        static final MethodHandle RESIZE_CONSOLE = bind("ResizePseudoConsole", FunctionDescriptor.of(JAVA_INT, ADDRESS, COORD));
        static final MethodHandle CLOSE_CONSOLE = bind("ClosePseudoConsole", FunctionDescriptor.ofVoid(ADDRESS));
        static final MethodHandle INIT_ATTRIBUTES = bind("InitializeProcThreadAttributeList",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
        static final MethodHandle UPDATE_ATTRIBUTE = bind("UpdateProcThreadAttribute",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_LONG, ADDRESS, JAVA_LONG, ADDRESS, ADDRESS));
        static final MethodHandle DELETE_ATTRIBUTES = bind("DeleteProcThreadAttributeList", FunctionDescriptor.ofVoid(ADDRESS));
        static final MethodHandle CREATE_PROCESS = Native.downcall(KERNEL32, "CreateProcessW", FunctionDescriptor.of(JAVA_INT,
                ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS), CAPTURE);
        static final MethodHandle CREATE_JOB = bind("CreateJobObjectW", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS));
        static final MethodHandle SET_JOB = bind("SetInformationJobObject",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));
        static final MethodHandle END_JOB = bind("TerminateJobObject", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
        static final MethodHandle READ_FILE = bind("ReadFile",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
        static final MethodHandle WRITE_FILE = bind("WriteFile",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
        static final MethodHandle WAIT = bind("WaitForSingleObject", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
        static final MethodHandle EXIT_CODE = bind("GetExitCodeProcess", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        static final MethodHandle CONSOLE_CTRL_HANDLER = bind("SetConsoleCtrlHandler",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
        static final MethodHandle CLOSE_HANDLE = bind("CloseHandle", FunctionDescriptor.of(JAVA_INT, ADDRESS));

        private static MethodHandle bind(String name, FunctionDescriptor descriptor) {
            return Native.downcall(KERNEL32, name, descriptor);
        }
    }

    private final Arena arena = Arena.ofShared();
    private final MemorySegment readBuffer = arena.allocate(64 * 1024);
    private final MemorySegment readCount = arena.allocate(JAVA_INT);
    private final MemorySegment console;
    private final MemorySegment toProgram;
    private final MemorySegment fromProgram;
    private final MemorySegment process;
    private final MemorySegment job;
    private final long processId;

    // guarded by this
    private boolean consoleClosed;
    private boolean killed;
    private boolean released;

    private WindowsPty(MemorySegment console, MemorySegment toProgram, MemorySegment fromProgram, MemorySegment process,
                       MemorySegment job, long processId) {
        this.console = console;
        this.toProgram = toProgram;
        this.fromProgram = fromProgram;
        this.process = process;
        this.job = job;
        this.processId = processId;
    }

    static WindowsPty start(List<String> command, Path directory, Map<String, String> environment, int columns, int rows)
            throws IOException {
        String program = command.getFirst();
        String line = CommandLines.windows(command);
        String lower = program.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".cmd") || lower.endsWith(".bat")) {
            // a batch file is run by cmd, which only keeps the quotes of the line when told to with /s and an outer pair
            program = System.getenv().getOrDefault("ComSpec", "C:\\Windows\\System32\\cmd.exe");
            line = CommandLines.windows(List.of(program)) + " /d /s /c \"" + line + "\"";
        }
        MemorySegment console = null, job = null, toProgram = null, fromProgram = null, programIn = null, programOut = null;
        boolean started = false;
        try (Arena call = Arena.ofConfined()) {
            // "ignore Ctrl+C" is inherited: a process started that way (some launchers and build tools do it) would hand
            // it to the shell, where Ctrl+C would then do nothing
            int restored = (int) Api.CONSOLE_CTRL_HANDLER.invokeExact(MemorySegment.NULL, 0);
            MemorySegment handles = call.allocate(ADDRESS, 4);
            check((int) Api.CREATE_PIPE.invokeExact(handles.asSlice(0), handles.asSlice(8), MemorySegment.NULL, 0), "CreatePipe");
            programIn = handles.getAtIndex(ADDRESS, 0);
            toProgram = handles.getAtIndex(ADDRESS, 1);
            check((int) Api.CREATE_PIPE.invokeExact(handles.asSlice(16), handles.asSlice(24), MemorySegment.NULL, 0), "CreatePipe");
            fromProgram = handles.getAtIndex(ADDRESS, 2);
            programOut = handles.getAtIndex(ADDRESS, 3);

            MemorySegment out = call.allocate(ADDRESS);
            int hr = (int) Api.CREATE_CONSOLE.invokeExact(coord(call, columns, rows), programIn, programOut, 0, out);
            if (hr != 0) {
                throw new IOException("CreatePseudoConsole failed: 0x" + Integer.toHexString(hr));
            }
            console = out.get(ADDRESS, 0);

            job = (MemorySegment) Api.CREATE_JOB.invokeExact(MemorySegment.NULL, MemorySegment.NULL);
            check(job.equals(MemorySegment.NULL) ? 0 : 1, "CreateJobObjectW");
            setKillOnClose(call, job, true);

            MemorySegment size = call.allocate(JAVA_LONG);
            int ignored = (int) Api.INIT_ATTRIBUTES.invokeExact(MemorySegment.NULL, 2, 0, size); // asks for the size
            MemorySegment attributes = call.allocate(size.get(JAVA_LONG, 0), 16);
            check((int) Api.INIT_ATTRIBUTES.invokeExact(attributes, 2, 0, size), "InitializeProcThreadAttributeList");
            try {
                check((int) Api.UPDATE_ATTRIBUTE.invokeExact(attributes, 0, ATTRIBUTE_PSEUDOCONSOLE, console,
                        ADDRESS.byteSize(), MemorySegment.NULL, MemorySegment.NULL), "UpdateProcThreadAttribute(console)");
                MemorySegment jobs = call.allocate(ADDRESS);
                jobs.set(ADDRESS, 0, job);
                check((int) Api.UPDATE_ATTRIBUTE.invokeExact(attributes, 0, ATTRIBUTE_JOB_LIST, jobs, ADDRESS.byteSize(),
                        MemorySegment.NULL, MemorySegment.NULL), "UpdateProcThreadAttribute(job)");

                MemorySegment startup = call.allocate(STARTUPINFOEX_BYTES, 8);
                startup.set(JAVA_INT, 0, (int) STARTUPINFOEX_BYTES);
                // no standard handles of ours: without this the program writes where this process's output is redirected
                startup.set(JAVA_INT, STARTUPINFO_FLAGS_OFFSET, STARTF_USESTDHANDLES);
                startup.set(ADDRESS, STARTUPINFO_ATTRIBUTES_OFFSET, attributes);
                MemorySegment info = call.allocate(24, 8);
                MemorySegment captured = call.allocate(CAPTURE_LAYOUT);
                int ok = (int) Api.CREATE_PROCESS.invokeExact(captured, Native.allocWide(call, program),
                        Native.allocWide(call, line), MemorySegment.NULL, MemorySegment.NULL, 0,
                        EXTENDED_STARTUPINFO_PRESENT | CREATE_UNICODE_ENVIRONMENT, environmentBlock(call, environment),
                        Native.allocWide(call, directory.toString()), startup, info);
                if (ok == 0) {
                    throw new IOException("CreateProcessW failed: Win32 error " + (int) LAST_ERROR.get(captured, 0L));
                }
                close(info.get(ADDRESS, 8)); // the thread
                WindowsPty pty = new WindowsPty(console, toProgram, fromProgram, info.get(ADDRESS, 0), job,
                        Integer.toUnsignedLong(info.get(JAVA_INT, 16)));
                started = true;
                return pty;
            } finally {
                Api.DELETE_ATTRIBUTES.invokeExact(attributes);
            }
        } catch (IOException | RuntimeException e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        } finally {
            close(programIn);
            close(programOut);
            if (!started) {
                close(toProgram);
                close(fromProgram);
                closeConsole(console);
                close(job);
            }
        }
    }

    @Override
    public long processId() {
        return processId;
    }

    @Override
    public int read(byte[] buffer) throws IOException {
        try {
            int ok = (int) Api.READ_FILE.invokeExact(fromProgram, readBuffer,
                    (int) Math.min(readBuffer.byteSize(), buffer.length), readCount, MemorySegment.NULL);
            int n = readCount.get(JAVA_INT, 0);
            if (ok == 0 || n == 0) {
                return -1; // the console is gone, so is the other end of the pipe
            }
            MemorySegment.copy(readBuffer, JAVA_BYTE, 0, buffer, 0, n);
            return n;
        } catch (Throwable t) {
            throw new IOException("ReadFile failed", t);
        }
    }

    @Override
    public void write(byte[] data) throws IOException {
        try (Arena call = Arena.ofConfined()) {
            MemorySegment bytes = call.allocateFrom(JAVA_BYTE, data);
            MemorySegment count = call.allocate(JAVA_INT);
            for (int done = 0; done < data.length; done += count.get(JAVA_INT, 0)) {
                int ok = (int) Api.WRITE_FILE.invokeExact(toProgram, bytes.asSlice(done), data.length - done, count,
                        MemorySegment.NULL);
                if (ok == 0) {
                    throw new IOException("the terminal no longer takes input");
                }
            }
        } catch (IOException e) {
            throw e;
        } catch (Throwable t) {
            throw new IOException("WriteFile failed", t);
        }
    }

    @Override
    public synchronized void resize(int columns, int rows) {
        if (consoleClosed) {
            return;
        }
        try (Arena call = Arena.ofConfined()) {
            int ignored = (int) Api.RESIZE_CONSOLE.invokeExact(console, coord(call, columns, rows));
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** Closing the console is what ends the output, so this does it once the program has ended. */
    @Override
    public int waitFor() {
        try (Arena call = Arena.ofConfined()) {
            int ignored = (int) Api.WAIT.invokeExact(process, INFINITE);
            MemorySegment code = call.allocate(JAVA_INT);
            int ok = (int) Api.EXIT_CODE.invokeExact(process, code);
            synchronized (this) {
                consoleClosed = true;
            }
            // outside the lock: before Windows 11 24H2 this waits until the remaining output has been read
            closeConsole(console);
            return ok == 0 ? -1 : code.get(JAVA_INT, 0);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    @Override
    public synchronized void kill() {
        if (released) {
            return;
        }
        killed = true;
        try {
            int ignored = (int) Api.END_JOB.invokeExact(job, 1);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    @Override
    public synchronized void release() {
        if (released) {
            return;
        }
        released = true;
        try (Arena call = Arena.ofConfined()) {
            if (!killed) {
                setKillOnClose(call, job, false); // it ended by itself: what it left running stays, as in any terminal
            }
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
        close(job);
        close(process);
        close(toProgram);
        close(fromProgram);
        arena.close();
    }

    private static void setKillOnClose(Arena call, MemorySegment job, boolean kill) throws Throwable {
        MemorySegment limits = call.allocate(JOB_LIMITS_BYTES, 8);
        limits.set(JAVA_INT, JOB_LIMIT_FLAGS_OFFSET, kill ? JOB_KILL_ON_CLOSE : 0);
        check((int) Api.SET_JOB.invokeExact(job, JOB_EXTENDED_LIMITS, limits, (int) JOB_LIMITS_BYTES), "SetInformationJobObject");
    }

    private static MemorySegment coord(Arena call, int columns, int rows) {
        MemorySegment coord = call.allocate(COORD);
        coord.set(JAVA_SHORT, 0, (short) columns);
        coord.set(JAVA_SHORT, 2, (short) rows);
        return coord;
    }

    /** {@code NAME=value} strings, sorted by name without regard to case, each ended by a NUL, and one more at the end. */
    private static MemorySegment environmentBlock(Arena call, Map<String, String> environment) {
        Map<String, String> sorted = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        sorted.putAll(environment);
        StringBuilder block = new StringBuilder();
        sorted.forEach((name, value) -> block.append(name).append('=').append(value).append('\0'));
        block.append('\0');
        byte[] utf16 = block.toString().getBytes(StandardCharsets.UTF_16LE);
        return call.allocateFrom(JAVA_BYTE, utf16);
    }

    private static void check(int ok, String what) throws IOException {
        if (ok == 0) {
            throw new IOException(what + " failed");
        }
    }

    private static void close(MemorySegment handle) {
        if (handle == null || handle.equals(MemorySegment.NULL)) {
            return;
        }
        try {
            int ignored = (int) Api.CLOSE_HANDLE.invokeExact(handle);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    private static void closeConsole(MemorySegment console) {
        if (console == null) {
            return;
        }
        try {
            Api.CLOSE_CONSOLE.invokeExact(console);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }
}
