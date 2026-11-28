package io.github.b077as.jolt.internal;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * For a web view that cannot download from the app's own scheme, so that Jolt saves the file itself: the native side then
 * learns the address of such a download but not the name in the link's {@code download} attribute. This script reports it
 * when the link is clicked, and an instance of this class remembers the names until the downloads ask for them. UI thread.
 */
public final class DownloadNameScript {

    private static final String PREFIX = "\u0001jolt-download:";
    private static final int REMEMBERED = 32;

    private final Map<String, String> names = new LinkedHashMap<>();

    /** @param origin the origin of the app's pages; only links into it are reported */
    public static String script(String origin) {
        return """
                (() => {
                  const origin = %s;
                  if (!window.jolt || window.__joltDownloadNames) return;
                  Object.defineProperty(window, '__joltDownloadNames', { value: true });
                  const send = window.jolt.postMessage;
                  const report = (link) => {
                    const name = link.getAttribute('download');
                    if (name && link.href.startsWith(origin + '/')) send('\\u0001jolt-download:' + link.href + '\\n' + name);
                  };
                  addEventListener('click', (e) => {
                    const target = e.composedPath()[0];
                    const link = target instanceof Element ? target.closest('a[download], area[download]') : null;
                    if (link) report(link);
                  }, true);
                  // a link that is not in the document is clicked from a script, and its event never reaches the window
                  const click = HTMLElement.prototype.click;
                  HTMLElement.prototype.click = function () {
                    if (this instanceof HTMLAnchorElement && !this.isConnected && this.hasAttribute('download')) report(this);
                    return click.call(this);
                  };
                })();
                """.formatted(JsLiteral.quote(origin));
    }

    public static boolean isNameMessage(String message) {
        return message.startsWith(PREFIX);
    }

    public void remember(String message) {
        int split = message.indexOf('\n');
        if (split < 0) {
            return;
        }
        String url = message.substring(PREFIX.length(), split);
        names.remove(url);
        names.put(url, message.substring(split + 1));
        if (names.size() > REMEMBERED) {
            names.remove(names.keySet().iterator().next());
        }
    }

    /** The name reported for {@code url}, forgotten by this call; null if none was. */
    public String take(String url) {
        return names.remove(url);
    }
}
