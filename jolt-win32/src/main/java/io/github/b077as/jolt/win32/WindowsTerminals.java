package io.github.b077as.jolt.win32;

import io.github.b077as.jolt.Shell;
import io.github.b077as.jolt.internal.Executables;
import io.github.b077as.jolt.internal.Pty;
import io.github.b077as.jolt.internal.PtyBackend;
import io.github.b077as.jolt.internal.ffi.Native;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/** Terminals on Windows: ConPTY, and the shells this machine has. */
final class WindowsTerminals implements PtyBackend {

    private static final SymbolLookup ADVAPI32 = SymbolLookup.libraryLookup("advapi32.dll", Arena.global());
    private static final MethodHandle OPEN_KEY = Native.downcall(ADVAPI32, "RegOpenKeyExW",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
    private static final MethodHandle ENUM_KEY = Native.downcall(ADVAPI32, "RegEnumKeyExW",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
    private static final MethodHandle GET_VALUE = Native.downcall(ADVAPI32, "RegGetValueW",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
    private static final MethodHandle CLOSE_KEY = Native.downcall(ADVAPI32, "RegCloseKey",
            FunctionDescriptor.of(JAVA_INT, ADDRESS));

    private static final MemorySegment CURRENT_USER = MemorySegment.ofAddress((long) 0x80000001);
    private static final MemorySegment LOCAL_MACHINE = MemorySegment.ofAddress((long) 0x80000002);
    private static final int KEY_READ = 0x20019;
    private static final int RRF_RT_REG_SZ = 0x2;
    private static final String LXSS = "Software\\Microsoft\\Windows\\CurrentVersion\\Lxss";

    static PtyBackend backend() {
        if (!WindowsPty.available()) {
            throw new UnsupportedOperationException("terminals need Windows 10 version 1809 or later");
        }
        return new WindowsTerminals();
    }

    @Override
    public Pty start(List<String> command, Path directory, Map<String, String> environment, int columns, int rows)
            throws IOException {
        return WindowsPty.start(command, directory, environment, columns, rows);
    }

    @Override
    public List<Shell> shells() {
        List<Shell> shells = new ArrayList<>();
        Path system = Path.of(System.getenv().getOrDefault("SystemRoot", "C:\\Windows"), "System32");
        Path programFiles = Path.of(System.getenv().getOrDefault("ProgramFiles", "C:\\Program Files"));

        Path pwsh = programFiles.resolve("PowerShell\\7\\pwsh.exe");
        if (!Files.exists(pwsh)) {
            try {
                pwsh = Executables.find("pwsh.exe", System.getenv(), true); // a Store or zip install
            } catch (IOException e) {
                pwsh = null;
            }
        }
        if (pwsh != null) {
            shells.add(Shell.of("pwsh", "PowerShell", pwsh.toString(), "-NoLogo"));
        }
        add(shells, system.resolve("WindowsPowerShell\\v1.0\\powershell.exe"), "powershell", "Windows PowerShell", "-NoLogo");
        add(shells, system.resolve("cmd.exe"), "cmd", "Command Prompt");

        Path git = gitFolder(programFiles);
        if (git != null) {
            // CHERE_INVOKING keeps a login shell in the folder it was started in
            shells.add(Shell.of("git-bash", "Git Bash", git.resolve("bin\\bash.exe").toString(), "--login", "-i")
                    .withEnvironment("CHERE_INVOKING", "1"));
        }

        Path wsl = system.resolve("wsl.exe");
        if (Files.exists(wsl)) {
            for (String distribution : distributions()) {
                String id = "wsl-" + distribution.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9.]+", "-");
                shells.add(Shell.of(id, distribution + " (WSL)", wsl.toString(), "-d", distribution));
            }
        }
        return shells;
    }

    private static void add(List<Shell> shells, Path program, String id, String name, String... arguments) {
        if (Files.exists(program)) {
            List<String> command = new ArrayList<>();
            command.add(program.toString());
            command.addAll(List.of(arguments));
            shells.add(new Shell(id, name, command, Map.of()));
        }
    }

    private static Path gitFolder(Path programFiles) {
        List<String> candidates = new ArrayList<>();
        candidates.add(string(CURRENT_USER, "Software\\GitForWindows", "InstallPath"));
        candidates.add(string(LOCAL_MACHINE, "Software\\GitForWindows", "InstallPath"));
        candidates.add(programFiles.resolve("Git").toString());
        for (String candidate : candidates) {
            if (candidate != null && Files.exists(Path.of(candidate, "bin", "bash.exe"))) {
                return Path.of(candidate);
            }
        }
        return null;
    }

    /** The installed Linux distributions, read from the registry; those Docker keeps for itself are left out. */
    private static List<String> distributions() {
        List<String> names = new ArrayList<>();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(ADDRESS);
            if ((int) OPEN_KEY.invokeExact(CURRENT_USER, Native.allocWide(arena, LXSS), 0, KEY_READ, out) != 0) {
                return names;
            }
            MemorySegment key = out.get(ADDRESS, 0);
            try {
                MemorySegment name = arena.allocate(512);
                MemorySegment length = arena.allocate(JAVA_INT);
                for (int index = 0; index < 64; index++) {
                    length.set(JAVA_INT, 0, 256);
                    if ((int) ENUM_KEY.invokeExact(key, index, name, length, MemorySegment.NULL, MemorySegment.NULL,
                            MemorySegment.NULL, MemorySegment.NULL) != 0) {
                        break;
                    }
                    String distribution = string(CURRENT_USER, LXSS + "\\" + name.getString(0, StandardCharsets.UTF_16LE),
                            "DistributionName");
                    if (distribution != null && !distribution.startsWith("docker-desktop")) {
                        names.add(distribution);
                    }
                }
            } finally {
                int ignored = (int) CLOSE_KEY.invokeExact(key);
            }
        } catch (Throwable t) {
            throw new IllegalStateException("cannot list the WSL distributions", t);
        }
        return names;
    }

    private static String string(MemorySegment root, String key, String value) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment data = arena.allocate(2048);
            MemorySegment size = arena.allocate(JAVA_INT);
            size.set(JAVA_INT, 0, (int) data.byteSize());
            int status = (int) GET_VALUE.invokeExact(root, Native.allocWide(arena, key), Native.allocWide(arena, value),
                    RRF_RT_REG_SZ, MemorySegment.NULL, data, size);
            return status == 0 ? data.getString(0, StandardCharsets.UTF_16LE) : null;
        } catch (Throwable t) {
            throw new IllegalStateException("cannot read the registry", t);
        }
    }
}
