package io.github.b077as.jolt.credentials.internal;

import io.github.b077as.jolt.credentials.CredentialStoreUnavailableException;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.SymbolLookup;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** Runs wherever libsecret cannot be loaded, which includes Windows. */
class MissingLibsecretTest {

    @Test
    void openingWithoutLibsecretSaysUnavailableEveryTime() {
        assumeFalse(libsecretLoads(), "libsecret is installed here");

        assertThrows(CredentialStoreUnavailableException.class, () -> new LinuxSecretServiceStore("jolt-test"));
        assertThrows(CredentialStoreUnavailableException.class, () -> new LinuxSecretServiceStore("jolt-test"));
    }

    private static boolean libsecretLoads() {
        try (Arena arena = Arena.ofConfined()) {
            SymbolLookup.libraryLookup("libsecret-1.so.0", arena);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
