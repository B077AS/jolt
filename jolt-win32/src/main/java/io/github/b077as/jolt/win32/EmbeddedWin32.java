package io.github.b077as.jolt.win32;

import io.github.b077as.jolt.internal.ffi.Native;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.FunctionDescriptor;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/** The few Win32 calls the embedded web view needs on top of {@link Win32}: keyboard focus between a toolkit's window and the web view. */
final class EmbeddedWin32 {

    private static final SymbolLookup USER32 = SymbolLookup.libraryLookup("user32.dll", Arena.global());
    private static final MethodHandle GET_FOCUS = Native.downcall(USER32, "GetFocus", FunctionDescriptor.of(ADDRESS));
    private static final MethodHandle SET_FOCUS = Native.downcall(USER32, "SetFocus", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle IS_CHILD = Native.downcall(USER32, "IsChild", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));

    private EmbeddedWin32() {}

    /** The window that has the keyboard focus in this thread's queue, or NULL. */
    static MemorySegment focus() {
        try {
            return (MemorySegment) GET_FOCUS.invokeExact();
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    static void setFocus(MemorySegment window) {
        try {
            MemorySegment ignored = (MemorySegment) SET_FOCUS.invokeExact(window);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** Whether {@code child} is {@code parent} or one of its descendants. */
    static boolean isSameOrChild(MemorySegment parent, MemorySegment child) {
        if (child.equals(MemorySegment.NULL)) {
            return false;
        }
        if (child.equals(parent)) {
            return true;
        }
        try {
            return (int) IS_CHILD.invokeExact(parent, child) != 0;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    private static final MethodHandle ENUM_WINDOWS = Native.downcall(USER32, "EnumWindows", FunctionDescriptor.of(JAVA_INT, ADDRESS, java.lang.foreign.ValueLayout.JAVA_LONG));
    private static final MethodHandle IS_VISIBLE = Native.downcall(USER32, "IsWindowVisible", FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle GET_CLIENT_RECT = Native.downcall(USER32, "GetClientRect", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    private static final MethodHandle CLIENT_TO_SCREEN = Native.downcall(USER32, "ClientToScreen", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    private static final MethodHandle GET_WINDOW_PROCESS = Native.downcall(USER32, "GetWindowThreadProcessId", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));

    /** Collects the windows {@link #enumProc} sees; {@link #findClient} holds the lock while it runs. */
    private static final List<MemorySegment> FOUND = new ArrayList<>();

    @SuppressWarnings("unused") // called by EnumWindows
    private static int enumProc(MemorySegment window, long parameter) {
        FOUND.add(window);
        return 1;
    }

    /**
     * The visible top-level window of this process whose client area starts at {@code (x, y)} on the screen and is {@code width} by
     * {@code height} pixels, give or take {@code tolerance}; the handle's address, or 0.
     */
    static synchronized long findClient(int x, int y, int width, int height, int tolerance) {
        try (Arena arena = Arena.ofConfined()) {
            MethodHandle callback = MethodHandles.lookup().findStatic(EmbeddedWin32.class, "enumProc",
                    MethodType.methodType(int.class, MemorySegment.class, long.class));
            MemorySegment stub = Native.LINKER.upcallStub(callback, FunctionDescriptor.of(JAVA_INT, ADDRESS, java.lang.foreign.ValueLayout.JAVA_LONG), arena);
            FOUND.clear();
            int ignored = (int) ENUM_WINDOWS.invokeExact(stub, 0L);
            long pid = ProcessHandle.current().pid();
            MemorySegment processId = arena.allocate(JAVA_INT);
            MemorySegment rect = arena.allocate(16, 4);
            MemorySegment origin = arena.allocate(8, 4);
            for (MemorySegment window : FOUND) {
                if ((int) IS_VISIBLE.invokeExact(window) == 0) {
                    continue;
                }
                int thread = (int) GET_WINDOW_PROCESS.invokeExact(window, processId);
                if (processId.get(JAVA_INT, 0) != pid) {
                    continue;
                }
                int ok = (int) GET_CLIENT_RECT.invokeExact(window, rect);
                origin.set(JAVA_INT, 0, 0);
                origin.set(JAVA_INT, 4, 0);
                int ok2 = (int) CLIENT_TO_SCREEN.invokeExact(window, origin);
                if (Math.abs(origin.get(JAVA_INT, 0) - x) <= tolerance && Math.abs(origin.get(JAVA_INT, 4) - y) <= tolerance
                        && Math.abs(rect.get(JAVA_INT, 8) - width) <= tolerance && Math.abs(rect.get(JAVA_INT, 12) - height) <= tolerance) {
                    return window.address();
                }
            }
            return 0;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        } finally {
            FOUND.clear();
        }
    }
}
