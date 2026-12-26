---
title: Serving files and requests
group: Serving
position: 200
description: Let the page talk to Java like a website talks to a server: fetch, forms and htmx answered by a handler or the Router, with no socket.
updated: 2026-12-08
---

Messages are one way to connect the page to Java. The other is to let the page talk to Java the way a website talks to a server: with `fetch`, forms,
htmx `hx-get` and `hx-post` and JSON APIs, answered by a Java handler. If you have built a web app before, this will feel familiar. Files are served
**inside the web view**, with no socket. The origin is `https://jolt.localhost` on Windows and `jolt://app` on Linux, so use relative URLs.

You can mix this with messages in the same window, and you can skip it entirely if messages are enough.

<a id="handler"></a>

## 1. The smallest handler

A `RequestHandler` gets each request the page makes to its own app and returns an `AppResponse`, or `null` to let your files answer:

```java
window.loadResources(AppResources.classpath("ui"), request -> switch (request.path()) {
    case "/hello" -> AppResponse.text("Hello from Java");
    default -> null;                                  // null: let the files answer
});
```

```js
const text = await (await fetch('/hello')).text();    // "Hello from Java"
```

`index.html`, `app.js` and the rest of your folder are still served as before; only requests your handler answers reach Java.

<a id="request"></a>

## 2. What a request contains

| Call | Gives you |
|---|---|
| `request.method()`, `request.path()` | `"POST"`, `"/notes/7"` |
| `request.param("id")` | A `{id}` part of a Router pattern (section 4). |
| `request.queryParams()` | The `?a=1&b=2` part as a map of lists. |
| `request.formValue("text")` | A field of a form post (also reads multipart text fields). `request.form()` gives all of them. |
| `request.bodyText()` | The body as UTF-8 text, for example a JSON body you parse yourself. |
| `request.header("Accept")` | One header, or `null`. |
| `request.isHtmx()` | Whether htmx sent it. |

Everything in a request is input from the page: validate it like you would a web form.

<a id="response"></a>

## 3. What you can answer with

| Call | Result |
|---|---|
| `AppResponse.html(String)` | 200 with an HTML body (a whole page or a fragment). |
| `AppResponse.text(String)` | 200 with plain text. |
| `AppResponse.status(204)` | An empty answer with that status. |
| `AppResponse.redirect("/notes")` | 303: the browser then does a `GET` of that address. |
| `.withStatus(500)`, `.withHeader(name, value)` | A copy with a different status or one more header. |

For JSON, build the response with the constructor. This helper is all you need:

```java
static AppResponse json(Object value) {
    return new AppResponse(200, Map.of("Content-Type", "application/json"),
            new Gson().toJson(value).getBytes(StandardCharsets.UTF_8));
}
```

<a id="router"></a>

## 4. The Router

A `switch` on the path gets awkward fast. `Router` is a `RequestHandler` that matches method and path for you:

```java
NoteStore store = new NoteStore();         // the class from the tutorial

Router router = Router.create()
    .get("/api/notes", request -> json(store.list()))
    .post("/api/notes", request -> json(store.add(request.formValue("text"))))
    .delete("/api/notes/{id}", request -> {
        store.remove(Integer.parseInt(request.param("id")));
        return AppResponse.status(204);
    })
    .onException(IllegalArgumentException.class,
            (request, error) -> AppResponse.text("Oops: " + error.getMessage()).withStatus(400));

window.loadResources(AppResources.classpath("ui"), router);
```

The page then reads like any web app:

```js
const notes = await (await fetch('/api/notes')).json();

const response = await fetch('/api/notes', {
  method: 'POST',
  body: new URLSearchParams({ text: 'Buy milk' }),
});
if (response.ok) console.log(await response.json());       // { id: 1, text: "Buy milk" }
else console.log(await response.text());                    // "Oops: A note cannot be empty"

await fetch('/api/notes/1', { method: 'DELETE' });           // 204
```

- Patterns: `{id}` captures one segment, `{*rest}` the rest. A plain segment beats `{id}`, which beats `{*rest}`. A route registered twice with the same
  shape is rejected when you register it.
- Methods: `get`, `post`, `put`, `patch`, `delete`.
- A request no route matches falls through to your files. A wrong method on a known path gets 405 with `Allow`.
- `onException(Type.class, handler)` turns an exception from a route into a response. Section 6 has the details. Without a handler an exception becomes
  a bare 500 and the details go to the log, never to the page.
- Register routes before `loadResources`.

<a id="forms"></a>

## 5. Forms and server-rendered pages

You do not need JavaScript at all. A route can build the whole page as HTML, and a plain form can post to another route. After a post, answer with a
redirect so a reload does not send the form again:

```java
Router router = Router.create()
    .get("/notes", request -> {
        String items = store.list().stream()
                .map(n -> "<li>" + escape(n.text()) + "</li>")
                .collect(Collectors.joining());
        return AppResponse.html("""
                <!doctype html><meta charset="utf-8">
                <ul>%s</ul>
                <form method="post" action="/notes"><input name="text"><button>Add</button></form>
                """.formatted(items));
    })
    .post("/notes", request -> {
        store.add(request.formValue("text"));
        return AppResponse.redirect("/notes");
    });

window.loadResources(AppResources.classpath("ui"), router,
        ResourceOptions.defaults().withStartPath("/notes"));       // open on /notes instead of index.html
```

> [!NOTE]
> **Escape user text** before putting it into HTML; Jolt cannot do it for you. Here `escape` replaces `&`, `<`, `>` and `"`. A note typed as
> `<b>Milk</b> & eggs` then shows as typed instead of being treated as markup. Template engines such as Thymeleaf or JTE do this automatically.

Pages served this way run under the default [Content-Security-Policy](../reference/security.md#csp) (since 0.5.1): the HTML you build cannot contain
inline `<script>` or `onclick` attributes. A route can send its own `Content-Security-Policy` header, which then replaces the default for that answer.
To send a file for the user to save, see [Downloads](../desktop/downloads.md#from-java).

With htmx the idea is the same, but the answer is a fragment that htmx swaps into the page: `hx-post="/notes"` on a form, a route that returns
`AppResponse.html(renderList())`. `request.isHtmx()` tells you if it was htmx asking, so one route can answer a full page or a fragment. Add the htmx
script to your `ui` folder yourself; Jolt does not depend on it, and the default policy refuses a copy loaded from a CDN. htmx's `hx-on` and `js:`
values need `'unsafe-eval'`, which you would have to allow.

<a id="filters"></a>

## 6. Groups, filters and errors

When parts of the app need a check before they run, such as a login, use a group with a filter:

```java
Router router = Router.create()
    .get("/notes/{id}", request -> AppResponse.html(pages.note(request.param("id"))))
    .post("/notes", request -> { notes.add(request.formValue("text")); return AppResponse.redirect("/notes"); })
    .group("/admin", admin -> admin
        .before(request -> loggedIn(request) ? null : AppResponse.redirect("/login"))
        .get("/users", request -> AppResponse.html(pages.users())))
    .onException(NoteNotFoundException.class, (request, error) -> AppResponse.html(pages.notFound()).withStatus(404))
    .onException(Exception.class, (request, error) -> AppResponse.html(pages.error()).withStatus(500))
    .onError((request, error) -> log.warn("{} {} failed", request.method(), request.path(), error));
```

A `before` filter returns `null` to let the request go on, or a response to answer it right there.

**Errors work like [RPC errors](../start/rpc.md#errors).** This changed in 0.5.0:

- `onException(Type.class, (request, error) -> response)` is routed by type. The **most specific type wins**, as with `catch` clauses, and
  `Exception.class` or `Throwable.class` catches the rest. Register as many as you need.
- A handled exception is an **expected failure**: it is logged at `DEBUG` only and not given to the listener, unless the response you return has a 5xx
  status.
- `onError(BiConsumer<AppRequest, Throwable>)` is now a **listener** for the unexpected ones: an exception nobody handled, or one handled with a 5xx. It
  returns nothing. Use it to log or report.
- An unhandled exception still gets a bare 500 and is logged. A handler that throws or returns `null` is logged, and the exception is treated as
  unhandled.

> [!NOTE]
> **Upgrading from 0.4.x:** `onError((request, error) -> response)` no longer exists. The same behaviour is
> `onException(Exception.class, (request, error) -> response)`.

<a id="threads"></a>

## 7. Threads and safety

- Handlers run on **worker threads**, possibly several at once. Keep shared data thread-safe, and use `app.dispatch(...)` if a handler must touch a
  window.
- Keep `GET` handlers free of side effects. Changes belong in `POST`, `PUT`, `PATCH` or `DELETE`.
- You do not need CSRF tokens on this transport; it is only reachable from inside your window. (The loopback fallback below adds them for you.)

<a id="uploads"></a>

## 8. Uploads

`multipart/form-data` works with plain forms, `fetch` and htmx. Read it with `request.parts()` or `request.part(name)`:

```java
AppRequest.Part file = request.part("document");
if (file != null && !file.filename().isEmpty()) {
    Files.write(uploads.resolve(UUID.randomUUID() + ".bin"), file.content());   // choose the stored name yourself
}
```

Treat uploaded files as untrusted: `filename()` and `contentType()` come from the user's machine. Bodies are held in memory, 8 MB by default (413
above that). Raise the limit with `ResourceOptions.defaults().withMaxRequestBytes(...)`, up to 1 GB.

<a id="loopback"></a>

## 9. Loopback fallback

The in-process transport needs WebKitGTK 2.40 or newer on Linux. Older systems fall back automatically to a guarded server on `127.0.0.1` with a
per-run CSRF token and `Origin`, `Host` and `Sec-Fetch-Site` checks. You can also ask for it, for example to open the app in a normal browser:
`window.loadResources(resources, handler, 48123)`. A fixed port also keeps `localStorage` between runs.

Next: [binary channels](channels.md) for large data.
