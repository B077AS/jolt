package io.github.b077as.jolt.win32;

import io.github.b077as.jolt.internal.ffi.Native;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * What {@code AppOptions.refuseInjectedCode} does on Windows. Some installed software (audio effects, lighting control,
 * overlays) loads its DLL into every process through a global window hook, and the DLL's start-up delays the process.
 * Two things can be refused from here:
 * <ul>
 *   <li>in this process, the legacy extension points (global window hooks, AppInit DLLs, Winsock layered providers,
 *       legacy input method editors), with the {@code ProcessExtensionPointDisablePolicy} mitigation;</li>
 *   <li>in WebView2's network service process, the same and more, by asking the browser to run it in its sandbox.</li>
 * </ul>
 * WebView2's browser process is started by the runtime and cannot be restricted by the application.
 */
final class InjectedCode {

    private static final System.Logger LOG = System.getLogger("io.github.b077as.jolt.win32");

    /** Read by {@code WebView2Loader.dll} when an environment is created; added to the arguments the browser starts with. */
    static final String ARGUMENTS_VARIABLE = "WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS";
    private static final String SANDBOX_FEATURE = "NetworkServiceSandbox";
    /** An {@code --enable-features=} switch with its list; the list may be quoted. */
    private static final Pattern ENABLE_FEATURES = Pattern.compile("(?<!\\S)--enable-features=(\"[^\"]*\"|\\S*)");

    private static final int PROCESS_EXTENSION_POINT_DISABLE_POLICY = 6;
    private static final int DISABLE_EXTENSION_POINTS = 1;

    private static final SymbolLookup KERNEL32 = SymbolLookup.libraryLookup("kernel32.dll", Arena.global());
    private static final MethodHandle SET_POLICY = Native.downcall(KERNEL32, "SetProcessMitigationPolicy",
            FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, JAVA_LONG));
    private static final MethodHandle GET_POLICY = Native.downcall(KERNEL32, "GetProcessMitigationPolicy",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_LONG));
    private static final MethodHandle GET_VARIABLE = Native.downcall(KERNEL32, "GetEnvironmentVariableW",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT));
    private static final MethodHandle SET_VARIABLE = Native.downcall(KERNEL32, "SetEnvironmentVariableW",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));

    private InjectedCode() {}

    /**
     * Stops hooks and the other legacy extension points from loading code into this process from now on. Cannot be undone,
     * and does not unload what is already there, so it belongs before the first window. Best effort: a failure is logged.
     */
    static void refuseInThisProcess() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment flags = arena.allocate(JAVA_INT);
            flags.set(JAVA_INT, 0, DISABLE_EXTENSION_POINTS);
            if ((int) SET_POLICY.invokeExact(PROCESS_EXTENSION_POINT_DISABLE_POLICY, flags, JAVA_INT.byteSize()) == 0) {
                LOG.log(System.Logger.Level.WARNING, "Windows did not accept the request to refuse injected code");
            }
        } catch (Throwable t) {
            throw failed(t);
        }
    }

    /** Whether this process refuses the legacy extension points. For tests. */
    static boolean refusedInThisProcess() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment flags = arena.allocate(JAVA_INT);
            MemorySegment thisProcess = MemorySegment.ofAddress(-1); // the pseudo handle GetCurrentProcess returns
            int ok = (int) GET_POLICY.invokeExact(thisProcess, PROCESS_EXTENSION_POINT_DISABLE_POLICY, flags, JAVA_INT.byteSize());
            return ok != 0 && (flags.get(JAVA_INT, 0) & DISABLE_EXTENSION_POINTS) != 0;
        } catch (Throwable t) {
            throw failed(t);
        }
    }

    /**
     * {@code existing} browser arguments with the network service sandbox turned on. Chromium reads only the last
     * {@code --enable-features}, so the feature joins that list rather than adding a second switch.
     */
    static String browserArguments(String existing) {
        String arguments = existing == null ? "" : existing.strip();
        Matcher matcher = ENABLE_FEATURES.matcher(arguments);
        int start = -1;
        int end = -1;
        String value = "";
        while (matcher.find()) {
            start = matcher.start(1);
            end = matcher.end(1);
            value = matcher.group(1);
        }
        if (start < 0) {
            return (arguments + " --enable-features=" + SANDBOX_FEATURE).strip();
        }
        String quote = value.startsWith("\"") ? "\"" : "";
        String list = value.replace("\"", "");
        for (String feature : list.split(",")) {
            if (feature.equals(SANDBOX_FEATURE)) {
                return arguments;
            }
        }
        String joined = list.isEmpty() ? SANDBOX_FEATURE : list + "," + SANDBOX_FEATURE;
        return arguments.substring(0, start) + quote + joined + quote + arguments.substring(end);
    }

    /**
     * Runs {@code createEnvironment} with the sandbox argument in the environment variable the loader reads, then puts the
     * variable back, so that programs this one starts do not inherit it. UI thread.
     */
    static <T> T withSandboxArgument(java.util.function.Supplier<T> createEnvironment) {
        String before = variable(ARGUMENTS_VARIABLE);
        setVariable(ARGUMENTS_VARIABLE, browserArguments(before));
        try {
            return createEnvironment.get();
        } finally {
            setVariable(ARGUMENTS_VARIABLE, before);
        }
    }

    /** The process's environment variable as it is now ({@code System.getenv} is a copy made at start), or {@code null}. */
    static String variable(String name) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment wideName = Native.allocWide(arena, name);
            int needed = (int) GET_VARIABLE.invokeExact(wideName, MemorySegment.NULL, 0);
            if (needed == 0) {
                return null;
            }
            MemorySegment buffer = arena.allocate(needed * 2L);
            int ignored = (int) GET_VARIABLE.invokeExact(wideName, buffer, needed);
            return Native.readWide(buffer);
        } catch (Throwable t) {
            throw failed(t);
        }
    }

    /** Sets the variable, or removes it when {@code value} is {@code null}. */
    static void setVariable(String name, String value) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment wideValue = value == null ? MemorySegment.NULL : Native.allocWide(arena, value);
            int ignored = (int) SET_VARIABLE.invokeExact(Native.allocWide(arena, name), wideValue);
        } catch (Throwable t) {
            throw failed(t);
        }
    }

    private static RuntimeException failed(Throwable t) {
        if (t instanceof Error e) {
            throw e;
        }
        return t instanceof RuntimeException r ? r : new IllegalStateException(t);
    }
}
