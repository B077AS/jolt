package io.github.b077as.jolt.javafx.internal;

import io.github.b077as.jolt.Shortcut;
import javafx.scene.input.KeyCode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeyNamesTest {

    @Test
    void everyNameIsOneAShortcutAccepts() {
        for (KeyCode code : KeyCode.values()) {
            String name = KeyNames.nameOf(code);
            if (name != null) {
                assertEquals(name, Shortcut.of(name).key(), name + " is not the canonical spelling of a shortcut key");
                assertEquals(code, KeyNames.codeOf(name), name + " does not map back");
            }
        }
    }

    @Test
    void lettersDigitsFunctionKeysAndNamedKeysAreKnown() {
        assertEquals("A", KeyNames.nameOf(KeyCode.A));
        assertEquals("7", KeyNames.nameOf(KeyCode.DIGIT7));
        assertEquals("F11", KeyNames.nameOf(KeyCode.F11));
        assertEquals("Enter", KeyNames.nameOf(KeyCode.ENTER));
        assertEquals("Backspace", KeyNames.nameOf(KeyCode.BACK_SPACE));
        assertEquals("PageDown", KeyNames.nameOf(KeyCode.PAGE_DOWN));
        assertEquals("LeftBracket", KeyNames.nameOf(KeyCode.OPEN_BRACKET));
        assertNull(KeyNames.nameOf(KeyCode.SHIFT), "modifier keys are not keys of a view");
        assertNull(KeyNames.nameOf(KeyCode.UNDEFINED));
    }

    @Test
    void keysThatMakeTextAreNotSentAsKeysUnlessAShortcutModifierIsHeld() {
        assertFalse(KeyNames.sendsAsKey(KeyCode.A, false, false, false), "typing a is text");
        assertFalse(KeyNames.sendsAsKey(KeyCode.SPACE, false, false, false));
        assertTrue(KeyNames.sendsAsKey(KeyCode.A, true, false, false), "Ctrl+A is a key");
        assertTrue(KeyNames.sendsAsKey(KeyCode.A, false, true, false), "Alt+A is a key");
        assertTrue(KeyNames.sendsAsKey(KeyCode.ENTER, false, false, false), "Enter is an action key");
        assertTrue(KeyNames.sendsAsKey(KeyCode.LEFT, false, false, false));
        assertTrue(KeyNames.sendsAsKey(KeyCode.F5, false, false, false));
        assertFalse(KeyNames.sendsAsKey(KeyCode.SHIFT, true, false, false));
        assertNotNull(KeyNames.codeOf("Escape"));
    }
}
