---
title: Messaging between Java and the page
group: Start
position: 120
description: Send messages both ways between Java and the page, step by step from one string to calling Java functions like async functions.
updated: 2026-12-08
---

Java and the page run in one process and exchange messages directly. There is no HTTP server and no socket between them. This page starts with one
message and builds up to calling Java functions from the page like ordinary `async` functions.

<a id="messages"></a>

## 1. Plain messages

A message is a string. Either side can send one at any time.

```java
window.onMessage(text -> window.postMessage("You said: " + text));   // page -> Java -> page
```

```js
jolt.postMessage("hi");                          // page -> Java
jolt.onMessage(message => console.log(message)); // Java -> page
```

- `window.onMessage(listener)` in Java is called once per message from the page. `window.postMessage(text)` sends one to the page.
- In the page, `jolt.postMessage(text)` sends to Java and `jolt.onMessage(callback)` registers a receiver. It returns a function that removes the
  receiver again.
- You can register several listeners on either side; each gets every message.

> [!NOTE]
> Message listeners run on the **UI thread**. Never block there, for example by calling `.get()` on an `eval` result. Hand slow work to another thread
> and post the answer when it is ready. Section 5 shows how.

<a id="json"></a>

## 2. Sending structured data

Messages are text, so to send more than a sentence, send JSON. The page has `JSON.stringify` and `JSON.parse` built in. In Java you use any JSON
library; the examples here use [Gson](https://github.com/google/gson) (`com.google.code.gson:gson`).

```js
jolt.postMessage(JSON.stringify({ kind: "greet", name: "Ada" }));
jolt.onMessage(raw => {
  const data = JSON.parse(raw);
  console.log(data.greeting);
});
```

```java
Gson gson = new Gson();
window.onMessage(raw -> {
    JsonObject message = JsonParser.parseString(raw).getAsJsonObject();
    if (message.get("kind").getAsString().equals("greet")) {
        JsonObject reply = new JsonObject();
        reply.addProperty("greeting", "Hello, " + message.get("name").getAsString());
        window.postMessage(gson.toJson(reply));
    }
});
```

That works, but with many kinds of message you end up writing a big `if` chain on each side. Section 6 replaces it with something tidier.

<a id="eval"></a>

## 3. Running a script in the page

Besides messages, Java can run JavaScript directly in the page:

```java
window.eval("document.title")
      .thenAccept(json -> System.out.println("title = " + json));     // title = "Hello"
window.eval("document.body.style.background = 'lightyellow'");
```

- `eval(script)` returns a `CompletableFuture<String>` holding the script's result **as JSON**, so a string comes back with its quotes.
- It does not wait for a promise. If your script starts a `fetch`, the future completes with what the script itself returned, not with the fetch result.
  To get an answer from asynchronous page code, have the page send a message.
- Do not build scripts by pasting user text into a string; that is how script injection happens. For data, use messages.
- `window.addInitScript(script)` runs a script in every page *before* the page's own scripts. Use it for global setup the page needs from its first
  line. For a script whose content changes, use [`setInitScript`](../desktop/lifecycle.md#init-scripts) (since 0.5.2).
- Pending `eval` results fail if the page's process [crashes](../desktop/lifecycle.md#crash).

<a id="ready"></a>

## 4. Timing: when can I send?

Calls made right after `createWindow` are queued and applied in order once the web view has finished starting, so you can write `createWindow`,
`onMessage`, `loadHtml` one after another without waiting. If you want to know when the web view is up, use `window.ready()`, a future that completes
then (or fails if the system's web view is missing).

Your page can only receive what Java sends *after* the page has registered `jolt.onMessage`. If Java must send something as soon as the page starts,
let the page ask first: send a `"ready"` message from the page's start-up code and have Java reply to it. The tutorial does exactly this.

<a id="threads"></a>

## 5. Threads

Every `Application` and `WebWindow` method may be called from any thread, so a worker can call `window.postMessage` directly. What must not happen is
slow work *inside* a listener:

```java
window.onMessage(text -> {
    // This runs on the UI thread. Return quickly.
    Thread.startVirtualThread(() -> {
        String answer = slowLookup(text);      // seconds are fine here
        window.postMessage(answer);            // any thread may send
    });
});
```

If you need to run something on the UI thread yourself, use `app.dispatch(() -> ...)`, or `app.submit(() -> value)` for a future with the result.

<a id="rpc"></a>

## 6. Calling Java functions from the page

For real apps you want request and response on top of messages: the page calls a Java function by name and gets the result as a promise, with errors
that work like ordinary exceptions. Since 0.4.2 Jolt has this built in, so there is nothing to write yourself. Register functions on an `Rpc`, attach
it to the window, and call them with `jolt.call`:

```java
record NewNote(String text) {}

Rpc rpc = Rpc.create()
        .on("notes.list", call -> store.list())
        .on("notes.add", NewNote.class, note -> store.add(note.text()));

rpc.attach(window);                          // before the page loads
window.loadResources(AppResources.classpath("ui"));
```

```js
const notes = await jolt.call('notes.list');
const note = await jolt.call('notes.add', { text: 'Buy milk' });

try {
  await jolt.call('notes.get', 99);
} catch (e) {
  console.log(e.code, e.message);          // from the RpcException Java threw
}
```

- Handlers run on their own virtual threads, so they may block, and the UI thread stays free. JSON is handled for you: records, enums, collections and
  the `java.time` types work with no library.
- An exception becomes a rejected promise, so ordinary `try/catch` works. Only what you choose to tell the page is sent, never a stack trace.
- Cancellation, progress, timeouts, streaming results, interceptors and generated TypeScript types are on their own page: [Calling Java from the page
  (RPC)](rpc.md).
- Validate the parameters as you would any input: a trusted origin you list is not code you wrote.

> [!NOTE]
> Before 0.4.2 this page showed a small `Rpc` class to copy into your project, and a `call()` function for the page. If you copied them, you can delete
> both: the built-in version does the same and more. RPC messages never reach `onMessage` or `jolt.onMessage`, so your own messages are unaffected.

<a id="push"></a>

## 7. Java telling the page about something

Not everything is an answer to a question. When Java has news (a download finished, a new mail arrived) it can push an event the page did not ask for,
to every window the `Rpc` is attached to and from any thread:

```java
rpc.emit("download.finished", Map.of("name", "report.pdf"));
```

```js
const stop = jolt.onEvent('download.finished', (data) => showToast(data.name + ' is ready'));
// stop() removes the receiver again
```

Plain messages stay available for anything that does not fit this shape: `window.postMessage(text)` and `jolt.onMessage` from section 1 work next to
RPC.

<a id="more"></a>

## 8. Good to know

- `app.openExternal(URI)` opens an `http`, `https` or `mailto` address in the user's browser or mail program (since 0.2.5). It returns a future that
  tells you whether the system accepted the request, and throws `IllegalArgumentException` for any other kind of address.
- For big or binary data use a [binary channel](../serving/channels.md) instead of messages. For a page that talks to Java the way a website talks to a
  server, see [serving files and requests](../serving/router.md).

<a id="origin"></a>

## Where the messages come from

Only pages your [SecurityPolicy](../reference/security.md) trusts can reach `onMessage`, so a page you did not intend to load can never call your Java
handlers.

Next: [calling Java from the page (RPC)](rpc.md) in full, then [building the frontend](frontend.md) with real files.
