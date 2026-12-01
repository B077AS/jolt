package io.github.b077as.jolt.linux;

import io.github.b077as.jolt.spi.PointerCursor;

/**
 * What a page under the pointer wants the pointer to look like, and the tooltip it wants, for a view that is drawn into another toolkit:
 * there is no window of the web view's own for it to set a cursor or show a tooltip in. A small script in every top-level page watches the
 * pointer and reports what the element under it says through the ordinary message bridge; the report is taken apart here and never reaches
 * the application's message listeners. A page can fake it, but all that costs is the look of the pointer.
 */
final class EmbeddedHover {

    private static final String PREFIX = "\u0001jolt-view:hover:";

    private EmbeddedHover() {}

    /** The cursor (a CSS cursor name) and title of the element under the pointer. */
    record Hover(PointerCursor cursor, String title) {}

    static boolean isHover(String message) {
        return message.startsWith(PREFIX);
    }

    static Hover parse(String message) {
        String body = message.substring(PREFIX.length());
        int bar = body.indexOf('|');
        String css = bar < 0 ? body : body.substring(0, bar);
        String title = bar < 0 ? "" : body.substring(bar + 1);
        return new Hover(cursorOf(css), title.length() > 500 ? title.substring(0, 500) : title);
    }

    static PointerCursor cursorOf(String css) {
        return switch (css) {
            case "text", "vertical-text" -> PointerCursor.TEXT;
            case "pointer" -> PointerCursor.HAND;
            case "wait" -> PointerCursor.WAIT;
            case "progress" -> PointerCursor.PROGRESS;
            case "crosshair" -> PointerCursor.CROSSHAIR;
            case "move", "all-scroll", "grab", "grabbing" -> PointerCursor.MOVE;
            case "not-allowed", "no-drop" -> PointerCursor.NOT_ALLOWED;
            case "help" -> PointerCursor.HELP;
            case "ew-resize", "col-resize", "e-resize", "w-resize" -> PointerCursor.RESIZE_EW;
            case "ns-resize", "row-resize", "n-resize", "s-resize" -> PointerCursor.RESIZE_NS;
            case "nesw-resize", "ne-resize", "sw-resize" -> PointerCursor.RESIZE_NESW;
            case "nwse-resize", "nw-resize", "se-resize" -> PointerCursor.RESIZE_NWSE;
            case "none" -> PointerCursor.NONE;
            default -> PointerCursor.DEFAULT;
        };
    }

    /** Runs in every top-level document, after the bridge script. */
    static String script() {
        return "(function () {\n"
                + "  if (window.__joltHover || !window.jolt) { return; }\n"
                + "  window.__joltHover = true;\n"
                + "  var last = '';\n"
                + "  var textInput = 'input:not([type=button]):not([type=submit]):not([type=reset]):not([type=checkbox]):not([type=radio])"
                + ":not([type=range]):not([type=color]):not([type=file]):not([type=image]),textarea,[contenteditable=\"\"],[contenteditable=\"true\"]';\n"
                + "  addEventListener('mousemove', function (e) {\n"
                + "    var el = e.target;\n"
                + "    if (!el || !el.closest) { return; }\n"
                + "    var css = getComputedStyle(el).cursor;\n"
                + "    if (css === 'auto') { css = el.closest(textInput) ? 'text' : (el.closest('a[href]') ? 'pointer' : 'default'); }\n"
                + "    var holder = el.closest('[title]');\n"
                + "    var message = css + '|' + (holder ? holder.title : '');\n"
                + "    if (message !== last) { last = message; window.jolt.postMessage('" + PREFIX + "' + message); }\n"
                + "  }, true);\n"
                + "})();\n";
    }
}
