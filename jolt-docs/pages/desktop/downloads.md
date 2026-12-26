---
title: Downloads
group: Desktop
position: 310
description: Decide what happens when a page saves a file: refuse it, save it to a folder or ask the user where, all from Java.
updated: 2026-12-08
---

Available since **0.5.1**. A page asks to save a file when the user clicks a link with `download`, when the page makes a `blob:` to save, or when an
answer arrives with `Content-Disposition: attachment`. Your Java code decides whether that happens and where the file goes.

<a id="refused"></a>

## 1. Refused until you say so

**Without a handler a download is refused** and reported to `onBlocked` with the kind `DOWNLOAD`. Before 0.5.1 the web view handled downloads by
itself, so an app that relied on that needs the handler below.

<a id="folder"></a>

## 2. Save to a folder

`onDownload` receives a `DownloadRequest` and returns a `DownloadDecision`:

```java
Path downloads = Path.of(System.getProperty("user.home"), "Downloads");

window.onDownload(request -> DownloadDecision.saveTo(downloads.resolve(request.fileName())));
```

The page needs nothing special:

```html
<a href="report.pdf" download>Save the report</a>
```

- `saveTo` needs an **absolute path** in a folder that exists, and it **replaces** a file that is already there.
- `DownloadDecision.deny()` refuses.
- The handler runs on the UI thread. There is one per window, and `onDownload(null)` removes it.

<a id="ask"></a>

## 3. Ask the user where

`saveWhen` takes a future, in the same shape as the result of a [save dialog](dialogs.md). An empty result refuses the download:

```java
window.onDownload(request -> DownloadDecision.saveWhen(
        window.dialogs().saveFile(FileDialogOptions.defaults().withFileName(request.fileName()))));
```

<a id="from-java"></a>

## 4. Files your Java code makes

A [Router](../serving/router.md) route can answer with an attachment, which reaches the same handler:

```java
router.get("/export.csv", request -> AppResponse.text(notesAsCsv())
        .withHeader("Content-Disposition", "attachment; filename=\"notes.csv\""));
```

<a id="request"></a>

## 5. What the request tells you

| Call | Gives you |
|---|---|
| `request.url()` | Where the file comes from. May be a `blob:` or `data:` address. |
| `request.fileName()` | The suggested name, already reduced to a plain, safe file name. Never empty. |
| `request.mimeType()` | The declared type, or an empty string. |
| `request.totalBytes()` | The declared size, or `-1` if unknown. |

<a id="safety"></a>

## 6. Safety and limits

- Everything in the request still comes from the page or the server. The name has no path separators or reserved names, but it may be misleading (an
  executable, say), and `saveTo(folder.resolve(name))` overwrites a file of that name.
- The handler decides for **every page** in the window, so check `request.url()` if you let other sites in.
- There is no progress or completion callback yet.
- `SecurityPolicy.withBlockDownloads(false)` lets the web view handle downloads by itself while there is no handler.
- To save data your own page has made, [`jolt.saveAs`](dialogs.md#page) is usually simpler.

<a id="linux"></a>

## 7. On Linux

WebKitGTK cannot download from the `jolt://app` address of `loadResources`, so Jolt saves your own files itself, through `onDownload` like any other
download (fixed in 0.5.1). Two things differ there:

- The file is held in memory, and for `<a download>` your request handler receives a plain `GET`.
- A frame inside the page that navigates to an attachment is not covered, and a link inside a frame gets its name from the answer or the address, not
  from `download`.
