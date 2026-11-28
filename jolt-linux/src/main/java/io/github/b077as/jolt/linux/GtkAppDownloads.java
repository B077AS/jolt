package io.github.b077as.jolt.linux;

import io.github.b077as.jolt.AppResponse;
import io.github.b077as.jolt.DownloadRequest;
import io.github.b077as.jolt.internal.ContentDisposition;
import io.github.b077as.jolt.internal.DownloadNameScript;

import java.lang.foreign.MemorySegment;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Downloads from the app's own scheme. WebKitGTK cannot do them: its downloads are made by its network process, which does
 * not know a scheme answered by the application ("The URL can't be shown"), and it does not show the headers of such an
 * answer, so it cannot tell that one is an attachment. Jolt has both the headers and the bytes, so it saves the file
 * itself, asking {@code onDownload} as for any other download. UI thread only; one per window.
 */
final class GtkAppDownloads {

    private static final System.Logger LOG = System.getLogger("io.github.b077as.jolt.linux");
    /** Answers to navigations whose policy decision has not come yet; only a navigation that was abandoned stays. */
    private static final int REMEMBERED = 8;

    private final GtkPageEvents pageEvents;
    private final DownloadNameScript names = new DownloadNameScript();
    private final Map<String, AppResponse> navigations = new LinkedHashMap<>();

    GtkAppDownloads(GtkPageEvents pageEvents) {
        this.pageEvents = pageEvents;
    }

    static boolean isAppAddress(String url) {
        return url != null && url.startsWith(GtkResources.ORIGIN + "/");
    }

    private static String withoutFragment(String url) {
        int hash = url.indexOf('#');
        return hash < 0 ? url : url.substring(0, hash);
    }

    /** The page reported the name of a link's {@code download} attribute. */
    void nameReported(String message) {
        names.remember(message);
    }

    /** A navigation to {@code url} is being answered with {@code response}; its policy decision comes next. */
    void answering(String url, AppResponse response) {
        if (response.status() < 200 || response.status() > 299) {
            return; // an error is shown and reported, not saved
        }
        String key = withoutFragment(url);
        navigations.remove(key);
        navigations.put(key, response);
        if (navigations.size() > REMEMBERED) {
            navigations.remove(navigations.keySet().iterator().next());
        }
    }

    /**
     * A {@code decide-policy} for a response from the app's scheme: an attachment, or something the web view cannot show,
     * is saved instead of shown.
     *
     * @return whether the decision was taken here
     */
    boolean saveInstead(MemorySegment decision, String url) {
        AppResponse response = navigations.remove(withoutFragment(url));
        if (response == null) {
            return false;
        }
        String disposition = header(response, "Content-Disposition");
        if (!ContentDisposition.isAttachment(disposition) && GtkPageEvents.mimeTypeSupported(decision)) {
            return false;
        }
        Gtk.ignoreDecision(decision);
        save(url, response);
        return true;
    }

    /** Saves {@code response}, the answer to {@code url}. */
    void save(String url, AppResponse response) {
        if (response.status() < 200 || response.status() > 299) {
            LOG.log(System.Logger.Level.WARNING, "download of " + url + " failed: HTTP " + response.status());
            return;
        }
        String reported = names.take(url);
        String name = ContentDisposition.fileName(header(response, "Content-Disposition"));
        if (name == null) {
            name = reported != null ? reported : URI.create(url).getPath(); // only the last segment of a path is kept
        }
        String type = header(response, "Content-Type");
        String mime = type == null ? "" : type.split(";", 2)[0].strip();
        pageEvents.save(new DownloadRequest(url, name, mime, response.body().length), response.body());
    }

    private static String header(AppResponse response, String name) {
        for (Map.Entry<String, String> header : response.headers().entrySet()) {
            if (header.getKey().equalsIgnoreCase(name)) {
                return header.getValue();
            }
        }
        return null;
    }
}
