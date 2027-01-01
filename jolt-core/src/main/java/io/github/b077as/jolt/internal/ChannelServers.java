package io.github.b077as.jolt.internal;

import io.github.b077as.jolt.JoltException;
import io.github.b077as.jolt.SecurityPolicy;
import io.github.b077as.jolt.WebWindow;

import java.io.IOException;
import java.util.IdentityHashMap;
import java.util.Map;

/** Gives each window its {@link ChannelServer}, started the first time the window opens a channel and stopped when it closes. */
public final class ChannelServers {

    private static final System.Logger LOG = System.getLogger("io.github.b077as.jolt");

    private static final Map<WebWindow, ChannelServer> SERVERS = new IdentityHashMap<>();

    private ChannelServers() {}

    public static ChannelServer of(WebWindow window) {
        synchronized (SERVERS) {
            ChannelServer existing = SERVERS.get(window);
            if (existing != null) {
                return existing;
            }
            ChannelServer server;
            try {
                server = new ChannelServer(window::security);
            } catch (IOException e) {
                throw new JoltException("cannot start the channel server", e);
            }
            SERVERS.put(window, server);
            warnIfRefused(window.security());
            window.onClosed(() -> {
                synchronized (SERVERS) {
                    SERVERS.remove(window);
                }
                server.close();
            });
            // later documents get the script; the one already showing (if any) gets it now
            String script = server.script();
            window.addInitScript(script);
            window.eval(script).exceptionally(t -> null);
            return server;
        }
    }

    /**
     * The policy to serve with a document of {@code window}: once the window has a channel server, its port takes the place of
     * "every port of this machine". A document served before that keeps the wider source, or a channel opened while it is
     * shown could not reach it.
     */
    public static String policyFor(WebWindow window, String policy) {
        ChannelServer server;
        synchronized (SERVERS) {
            server = SERVERS.get(window);
        }
        return server == null ? policy : Csp.narrowedTo(policy, server.port());
    }

    /**
     * A policy without a source for the channel breaks it silently: the page's connection is refused and, for pop-out
     * windows, saving and notifications, nothing in Java hears of it. So say so.
     */
    private static void warnIfRefused(SecurityPolicy security) {
        if (security == null) {
            return;
        }
        boolean app = Csp.allowsChannel(security.appContentSecurityPolicy());
        boolean html = Csp.allowsChannel(security.htmlContentSecurityPolicy());
        if (!app || !html) {
            LOG.log(System.Logger.Level.WARNING, "the Content-Security-Policy of "
                    + (app ? "loadHtml" : html ? "loadResources" : "loadResources and loadHtml")
                    + " content refuses this window's channel (used by openChannel, pop-out windows, jolt.saveAs and jolt.notify). "
                    + "Allow it with SecurityPolicy.withCspSource(\"connect-src\", \"ws://127.0.0.1:*\")");
        }
    }
}
