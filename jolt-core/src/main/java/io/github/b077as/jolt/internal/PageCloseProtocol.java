package io.github.b077as.jolt.internal;

/**
 * The messages behind {@code WebWindow.askPageToClose} and the page's {@code jolt.onCloseRequest}.
 *
 * <p>Java asks with a script; the page answers over the ordinary bridge with {@code \u0001jolt-close:<id>:<verb>}, which
 * the backends hand to {@link WindowEvents} before application listeners. The verbs are {@code ack} (a handler has the
 * question), {@code front} (the user is about to be asked: bring the window forward), {@code yes} and {@code no}. A page
 * without a handler answers {@code yes} at once.
 */
public final class PageCloseProtocol {

    static final String PREFIX = "\u0001jolt-close:";

    /** The script part of the bridge, inside the closure that defines {@code window.jolt}; it uses its {@code send}. */
    static final String SCRIPT = """
            let closeHandler = null;
            Object.defineProperty(window, '__joltClose', {
              value: (id) => {
                const say = (verb) => send('\\u0001jolt-close:' + id + ':' + verb);
                const handler = closeHandler;
                if (!handler) { say('yes'); return; }
                say('ack');
                Promise.resolve()
                  .then(() => handler(Object.freeze({ bringToFront: () => say('front') })))
                  .then((close) => say(close === true ? 'yes' : 'no'), (e) => { console.error(e); say('no'); });
              },
            });
            const onCloseRequest = (handler) => {
              if (typeof handler !== 'function') throw new TypeError('onCloseRequest takes a function');
              closeHandler = handler;
              return () => { if (closeHandler === handler) closeHandler = null; };
            };
            """;

    private PageCloseProtocol() {
    }

    /** A script that puts question {@code id} to the page and evaluates to whether the page can be asked at all. */
    static String ask(long id) {
        return "typeof window.__joltClose === 'function' ? (window.__joltClose(" + id + "), true) : false";
    }

    public static boolean isCloseMessage(String message) {
        return message != null && message.startsWith(PREFIX);
    }
}
