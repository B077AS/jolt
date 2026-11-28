package io.github.b077as.jolt.internal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DownloadNameScriptTest {

    @Test
    void theScriptHoldsTheOrigin() {
        assertTrue(DownloadNameScript.script("jolt://app").contains("\"jolt://app\""));
    }

    @Test
    void aReportedNameIsGivenOnce() {
        DownloadNameScript names = new DownloadNameScript();
        String message = "\u0001jolt-download:jolt://app/a\nmy file.txt";
        assertTrue(DownloadNameScript.isNameMessage(message));
        names.remember(message);
        assertEquals("my file.txt", names.take("jolt://app/a"));
        assertNull(names.take("jolt://app/a"));
    }

    @Test
    void onlyTheNewestNamesAreKept() {
        DownloadNameScript names = new DownloadNameScript();
        for (int i = 0; i < 100; i++) {
            names.remember("\u0001jolt-download:jolt://app/" + i + "\nn" + i);
        }
        assertNull(names.take("jolt://app/0"));
        assertEquals("n99", names.take("jolt://app/99"));
    }
}
