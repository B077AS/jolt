package io.github.b077as.jolt.internal;

import io.github.b077as.jolt.SecurityPolicy;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CspTest {

    @Test
    void addsASourceToTheDirectiveThatIsThere() {
        assertEquals("default-src 'self'; img-src 'self' https:", Csp.with("default-src 'self'; img-src 'self'", "img-src", "https:"));
        assertEquals("img-src 'self' https:", Csp.with("img-src 'self'", "IMG-SRC", "https:", "https:", "'self'"));
    }

    @Test
    void aDirectiveThatIsNotNamedStartsFromTheOneItFallsBackTo() {
        assertEquals("default-src 'self'; img-src 'self' https:", Csp.with("default-src 'self'", "img-src", "https:"));
        assertEquals("default-src 'none'; script-src 'self'; worker-src 'self' blob:",
                Csp.with("default-src 'none'; script-src 'self'", "worker-src", "blob:"));
        assertEquals("default-src 'self' data:; font-src data:", Csp.without("default-src 'self' data:", "font-src", "'self'"));
    }

    @Test
    void noneGivesWayAndComesBack() {
        assertEquals("object-src https:", Csp.with("object-src 'none'", "object-src", "https:"));
        assertEquals("object-src 'none'", Csp.without("object-src https:", "object-src", "https:"));
    }

    @Test
    void whatNothingRestrictsStaysThatWay() {
        assertEquals("img-src 'self'", Csp.with("img-src 'self'", "form-action", "https:"));
        assertEquals("img-src 'self'", Csp.with("img-src 'self'", "font-src", "https:"));
        assertEquals("img-src 'self'", Csp.without("img-src 'self'", "font-src", "https:"));
        assertNull(Csp.with(null, "img-src", "https:"));
        assertNull(Csp.without(null, "img-src", "https:"));
    }

    @Test
    void anEditThatChangesNothingLeavesTheTextAlone() {
        String policy = "default-src 'self';  img-src 'self' ";
        assertEquals(policy, Csp.with(policy, "img-src", "'self'"));
        assertEquals(policy, Csp.without(policy, "img-src", "https:"));
    }

    @Test
    void refusesWhatWouldChangeOtherPartsOfThePolicy() {
        for (String source : new String[] {"", "a b", "https:; script-src *", "a,b", "é", "x\ny"}) {
            assertThrows(IllegalArgumentException.class, () -> Csp.with("img-src 'self'", "img-src", source), source);
        }
        assertThrows(IllegalArgumentException.class, () -> Csp.with("img-src 'self'", "img src", "https:"));
        assertThrows(IllegalArgumentException.class, () -> Csp.with("img-src 'self'", "img-src"));
    }

    @Test
    void knowsWhetherAChannelMayConnect() {
        assertTrue(Csp.allowsChannel(null));
        assertTrue(Csp.allowsChannel("img-src 'self'"));
        assertTrue(Csp.allowsChannel("default-src 'self' ws://127.0.0.1:*"));
        assertTrue(Csp.allowsChannel("connect-src ws:"));
        assertFalse(Csp.allowsChannel("default-src 'self'"));
        assertFalse(Csp.allowsChannel("default-src ws:; connect-src 'self'"));
        assertTrue(Csp.allowsChannel(SecurityPolicy.DEFAULT_APP_CSP));
        assertTrue(Csp.allowsChannel(SecurityPolicy.DEFAULT_HTML_CSP));
    }

    @Test
    void theSourceForEveryLocalPortIsNarrowedToTheChannelsPort() {
        String narrowed = Csp.narrowedTo(SecurityPolicy.DEFAULT_APP_CSP, 51234);
        assertTrue(narrowed.contains("connect-src 'self' data: blob: ws://127.0.0.1:51234;"), narrowed);
        assertFalse(narrowed.contains("127.0.0.1:*"), narrowed);
        assertEquals(SecurityPolicy.DEFAULT_APP_CSP, narrowed.replace(":51234", ":*"), "the rest is untouched");
        assertTrue(Csp.allowsChannel(narrowed));

        assertEquals("default-src 'self' ws://127.0.0.1:7", Csp.narrowedTo("default-src 'self' ws://127.0.0.1:*", 7));
        assertNull(Csp.narrowedTo(null, 7));
        // what an application wrote itself for its own servers is not touched
        String own = "connect-src ws://127.0.0.1:8080 ws://localhost:*";
        assertSame(own, Csp.narrowedTo(own, 7));
    }

    @Test
    void thePolicyEditsBothOfItsPolicies() {
        SecurityPolicy without = SecurityPolicy.standard().withoutCspSource("connect-src", "ws://127.0.0.1:*");
        assertFalse(Csp.allowsChannel(without.appContentSecurityPolicy()));
        assertFalse(Csp.allowsChannel(without.htmlContentSecurityPolicy()));
        assertTrue(without.appContentSecurityPolicy().contains("connect-src 'self' data: blob:;"), without.appContentSecurityPolicy());
        assertTrue(without.htmlContentSecurityPolicy().contains("script-src 'self' 'unsafe-inline'"), "the rest is untouched");

        SecurityPolicy with = SecurityPolicy.standard().withCspSource("img-src", "https:");
        assertTrue(with.appContentSecurityPolicy().contains("img-src 'self' data: blob: https:;"), with.appContentSecurityPolicy());

        SecurityPolicy off = SecurityPolicy.permissive().withCspSource("img-src", "https:");
        assertNull(off.appContentSecurityPolicy());
        assertNull(off.htmlContentSecurityPolicy());
    }
}
