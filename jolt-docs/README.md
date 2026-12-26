# The documentation of Jolt

`pages/` is what [jolt.williamsolari.com/docs](https://jolt.williamsolari.com/docs) shows. The website reads it from this repository every 15 minutes, so a change is online soon after it is on `master`.

Each page is one Markdown file. It starts like this:

```
---
title: Clipboard
group: Desktop
position: 330
description: One sentence for search engines and for the top of the page.
updated: 2026-12-08
---
```

- **The name of the file is its address:** `clipboard.md` is `/docs/clipboard`. Folders do not count. A renamed file breaks the links of other sites.
- `group` is the heading in the menu, and `position` the place in it. `updated` is the day of the last real change.
- Link to other pages by file, as on GitHub: `[Security](../reference/security.md#csp)`.
- A line `<a id="csp"></a>` above a heading gives it an address that stays when the heading changes.
- Name the file of an example after the language: ` ```java HelloApp.java `.
- `> [!NOTE]` starts a note.
- `{{version}}` is the latest release.
- The only HTML that works is `<kbd>`, `<br>` and the `<a id>` above.
