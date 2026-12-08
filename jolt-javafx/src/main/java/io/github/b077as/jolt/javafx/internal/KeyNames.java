package io.github.b077as.jolt.javafx.internal;

import javafx.scene.input.KeyCode;

import java.util.HashMap;
import java.util.Map;

/**
 * JavaFX key codes and the names {@link io.github.b077as.jolt.Shortcut} uses for keys, which is how the views talk about keys: a key
 * that makes text ({@code A}, {@code 7}, {@code Comma}, {@code Space}) is not sent as a key but as the text it produced, unless Ctrl,
 * Alt or the Windows key is held, and everything else ({@code Enter}, {@code Left}, {@code F5}) is a key.
 */
public final class KeyNames {

    private static final Map<KeyCode, String> NAMES = new HashMap<>();
    private static final Map<String, KeyCode> CODES = new HashMap<>();
    private static final Map<KeyCode, Boolean> TEXT = new HashMap<>();

    static {
        for (char c = 'A'; c <= 'Z'; c++) {
            add(KeyCode.valueOf(String.valueOf(c)), String.valueOf(c), true);
        }
        for (char c = '0'; c <= '9'; c++) {
            add(KeyCode.valueOf("DIGIT" + c), String.valueOf(c), true);
        }
        for (int n = 1; n <= 24; n++) {
            add(KeyCode.valueOf("F" + n), "F" + n, false);
        }
        add(KeyCode.ENTER, "Enter", false);
        add(KeyCode.SPACE, "Space", true);
        add(KeyCode.TAB, "Tab", false);
        add(KeyCode.ESCAPE, "Escape", false);
        add(KeyCode.BACK_SPACE, "Backspace", false);
        add(KeyCode.DELETE, "Delete", false);
        add(KeyCode.INSERT, "Insert", false);
        add(KeyCode.HOME, "Home", false);
        add(KeyCode.END, "End", false);
        add(KeyCode.PAGE_UP, "PageUp", false);
        add(KeyCode.PAGE_DOWN, "PageDown", false);
        add(KeyCode.UP, "Up", false);
        add(KeyCode.DOWN, "Down", false);
        add(KeyCode.LEFT, "Left", false);
        add(KeyCode.RIGHT, "Right", false);
        add(KeyCode.COMMA, "Comma", true);
        add(KeyCode.PERIOD, "Period", true);
        add(KeyCode.MINUS, "Minus", true);
        add(KeyCode.EQUALS, "Equal", true);
        add(KeyCode.SLASH, "Slash", true);
        add(KeyCode.SEMICOLON, "Semicolon", true);
        add(KeyCode.QUOTE, "Quote", true);
        add(KeyCode.OPEN_BRACKET, "LeftBracket", true);
        add(KeyCode.CLOSE_BRACKET, "RightBracket", true);
        add(KeyCode.BACK_SLASH, "Backslash", true);
        add(KeyCode.BACK_QUOTE, "Backquote", true);
    }

    private KeyNames() {}

    private static void add(KeyCode code, String name, boolean makesText) {
        NAMES.put(code, name);
        CODES.put(name, code);
        TEXT.put(code, makesText);
    }

    /** The name of {@code code} as a shortcut spells it, or {@code null} for a key the views do not know. */
    public static String nameOf(KeyCode code) {
        return NAMES.get(code);
    }

    /** The key code of a name given by {@link #nameOf}, or {@code null}. */
    public static KeyCode codeOf(String name) {
        return CODES.get(name);
    }

    /** Whether the key makes text (a letter, digit, punctuation or the space bar) rather than being an action key. */
    public static boolean makesText(KeyCode code) {
        return TEXT.getOrDefault(code, false);
    }

    /**
     * Whether a press of {@code code} with these modifiers should be sent as a key: action keys always, and keys that make text only
     * while Ctrl, Alt or the Windows key is held (those are shortcuts, not typing).
     */
    public static boolean sendsAsKey(KeyCode code, boolean ctrl, boolean alt, boolean meta) {
        String name = NAMES.get(code);
        if (name == null) {
            return false;
        }
        return !makesText(code) || ctrl || alt || meta;
    }
}
