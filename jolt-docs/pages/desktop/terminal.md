---
title: Terminals
group: Desktop
position: 420
description: Run PowerShell, cmd, Git Bash, WSL, bash or zsh inside your window, drawn by xterm.js.
updated: 2027-01-01
---

An IDE, a deployment tool or a database client often needs a terminal. Jolt runs the system's shells in a real pseudo-terminal, so prompts,
colours, <kbd>Ctrl</kbd>+<kbd>C</kbd> and full-screen programs such as vim behave as in any terminal. [xterm.js](https://xtermjs.org) draws
it in your page. Nothing else is needed: no extra module and no native library.

<a id="start"></a>

## 1. A terminal in three steps

Turn terminals on for a window, **before the page loads**:

```java
window.enableTerminals(TerminalOptions.defaults().withDirectory(projectFolder));
window.loadResources(AppResources.classpath("ui"));
```

Add xterm.js to your front end:

```
npm install @xterm/xterm @xterm/addon-fit
```

Then open a shell and attach it:

```js
import { Terminal } from "@xterm/xterm";
import { FitAddon } from "@xterm/addon-fit";
import "@xterm/xterm/css/xterm.css";

const term = new Terminal();
const fit = new FitAddon();
term.loadAddon(fit);
term.open(document.getElementById("terminal"));
fit.fit();
addEventListener("resize", () => fit.fit());

const session = await jolt.terminal.open();   // the default shell
session.attach(term);                         // typing, output and size
session.onExit((code) => console.log("exited with", code));
```

`window.enableTerminals()` without options works too. New terminals then start in the user's home folder.

<a id="shells"></a>

## 2. Choosing a shell

```js
const shells = await jolt.terminal.shells();   // [{ id: "powershell", name: "Windows PowerShell" }, ...]
const session = await jolt.terminal.open("git-bash");
```

The first shell of the list is the default. Jolt finds them by itself:

| System | Shells | Ids |
|---|---|---|
| Windows | PowerShell 7, Windows PowerShell, Command Prompt, Git Bash, each WSL distribution | `pwsh`, `powershell`, `cmd`, `git-bash`, `wsl-ubuntu` |
| Linux | The user's `$SHELL`, then bash, zsh, fish and the others listed in `/etc/shells` | `bash`, `zsh`, `fish` |

Add programs of your own, or offer only those you name:

```java
Shell python = Shell.of("python", "Python", "python", "-i");
TerminalOptions.defaults().withExtraShells(python);   // besides the system's shells
TerminalOptions.defaults().withShells(python);        // only this one
```

For tabs, open one session per tab, each with its own xterm.js `Terminal`. `session.close()` ends its shell.

If your front end throws a view away and builds another, as frameworks do when a panel is closed and opened again, let go of the old one and
attach the new one. The program keeps running, and the new view is shown the last 256 KB it printed:

```js
session.detach();              // before the old xterm.js terminal is disposed
session.attach(anotherTerm);
```

While a session has no view its output waits, and after 512 KB the program waits too.

| Page | What it does |
|---|---|
| `jolt.terminal.shells()` | The shells on offer. |
| `jolt.terminal.open(id)` | Start one. Rejects if there is no such shell or too many are open. |
| `session.attach(term)` | Connect an xterm.js terminal. |
| `session.detach()` | Disconnect it, so that another can be attached. |
| `session.write(text)`, `session.resize(cols, rows)` | Type into it, set its size. |
| `session.onData(bytes => ...)` | Instead of `attach`, if you draw the output yourself. It gets a `Uint8Array`. |
| `session.onExit(code => ...)`, `session.close()` | Its end. |
| `jolt.terminal.onOpen(session => ...)` | A terminal that Java started, see below. |

<a id="folder"></a>

## 3. Where a terminal starts

New terminals start in the folder of `TerminalOptions.withDirectory`, which `terminals.setDirectory(folder)` changes later. One terminal can
start elsewhere. From Java:

```java
terminals.open(terminals.shells().getFirst(), project.resolve("web"));   // it appears in the page, see below
```

The page can choose the folder too, for an "Open terminal here" in your file tree, once you allow it:

```java
window.enableTerminals(TerminalOptions.defaults().withDirectoriesFromPage());
```

```js
const session = await jolt.terminal.open("pwsh", { directory: "C:\\code\\site" });
```

The folder must exist on this computer and be given in full. Network shares are refused. `open()` without an id takes the default shell:
`open(null, { directory })`.

<a id="java"></a>

## 4. Start one from Java

A Run button should show its output in a terminal. `enableTerminals` returns a `Terminals` for that:

```java
Terminals terminals = window.enableTerminals();

Terminal build = terminals.open(Shell.of("build", "Build", "mvn", "test"));
build.exit().thenAccept(code -> System.out.println("build finished with " + code));
```

The page hears of it and shows it like any other:

```js
jolt.terminal.onOpen((session) => {
  const term = addTab(session.shell.name);   // your code: a new xterm.js Terminal
  session.attach(term);
});
```

A terminal started before the page listens waits for it, with the last 256 KB of what it printed. On the Java side, `Terminal` also has
`write`, `resize`, `onOutput`, `processId` and `close`, and `Terminals` has `running()` and `setDirectory(folder)`.

Java also hears of every terminal that starts, including those the page opens, for a log or a "still running" question before closing:

```java
terminals.onOpen(terminal -> terminal.exit().thenAccept(code -> log.info(terminal.shell().name() + " ended: " + code)));
```

With TypeScript, the file that [`rpc.writeTypeScript`](../start/rpc.md#typescript) writes declares `jolt.terminal` as well.

<a id="security"></a>

## 5. Security

> [!NOTE]
> **A script in a window with terminals can run anything the user can.** Enable terminals only for windows that never run content you did
> not write. If your app shows files, READMEs or web content the user opened, show them so that they cannot run script, and keep the
> default [Content-Security-Policy](../reference/security.md#csp).

- A window has no terminal unless you call `enableTerminals`.
- Only pages that your [SecurityPolicy](../reference/security.md) trusts can reach it.
- The page picks a shell by id. It cannot send a command line to start, and it is not told where programs are.
- The page cannot choose the folder unless you call `withDirectoriesFromPage()`. Think twice if you offer only a program that acts on the folder
  it starts in, such as a build: the page then chooses what it builds.
- A program given without a folder is looked up in `PATH` only, never in the current folder.
- The page has at most 16 terminals at once (`withMaxTerminals`).

These limit who can open a terminal. They cannot limit what is typed into one that is open.

<a id="behaviour"></a>

## 6. Behaviour

- **Closing** a terminal, closing its window or reloading the page ends the shell and what it started.
- A shell that ends by itself leaves its background programs running, as in any terminal.
- **Output the page has not drawn is limited** to 512 KB per terminal. Beyond that the program waits, so `yes` or a huge file cannot fill the
  memory, and <kbd>Ctrl</kbd>+<kbd>C</kbd> stays responsive. This includes a session that is never attached.
- Every terminal gets `TERM=xterm-256color` and the application's environment. `withEnvironment` changes it.
- A WSL shell is a different system: it gets the variables you add with `withEnvironment` (through `WSLENV`), not the rest of Windows', and never
  the `PATH`.
- **Git Bash** sometimes loses the first character typed after the terminal was resized (`cho` instead of `echo`). It takes bash's own line editing
  (nothing is lost with `--noediting`); PowerShell and Command Prompt are not affected.

<a id="platforms"></a>

## 7. Platforms

- **Windows** 10 version 1809 or later (ConPTY).
- **Linux** with glibc 2.29 or later. Load the page with `loadResources`, as for any [channel](../serving/channels.md).
- `enableTerminals` throws `UnsupportedOperationException` where terminals are not available.
