package io.github.b077as.jolt.javafx.internal;

import io.github.b077as.jolt.Menu;
import io.github.b077as.jolt.Shortcut;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;

import java.util.List;

/** Turns a Jolt {@link Menu} into JavaFX menu items, so a context menu of the page is a JavaFX one like the rest of the application's. */
public final class Menus {

    private Menus() {}

    /** A context menu with the entries of {@code menu}. */
    public static ContextMenu toContextMenu(Menu menu) {
        ContextMenu result = new ContextMenu();
        result.getItems().addAll(items(menu.items()));
        return result;
    }

    private static List<MenuItem> items(List<Menu.Item> items) {
        java.util.ArrayList<MenuItem> result = new java.util.ArrayList<>();
        for (Menu.Item item : items) {
            switch (item) {
                case Menu.Action action -> {
                    MenuItem entry = new MenuItem(label(action.label()));
                    entry.setMnemonicParsing(true);
                    entry.setDisable(!action.enabled());
                    entry.setAccelerator(combination(action.accelerator()));
                    Runnable run = action.onSelect();
                    entry.setOnAction(event -> run.run());
                    result.add(entry);
                }
                case Menu.Check check -> {
                    CheckMenuItem entry = new CheckMenuItem(label(check.label()));
                    entry.setMnemonicParsing(true);
                    entry.setSelected(check.checked());
                    entry.setDisable(!check.enabled());
                    entry.setAccelerator(combination(check.accelerator()));
                    entry.setOnAction(event -> check.onToggle().accept(entry.isSelected()));
                    result.add(entry);
                }
                case Menu.Submenu submenu -> {
                    javafx.scene.control.Menu entry = new javafx.scene.control.Menu(label(submenu.label()));
                    entry.setMnemonicParsing(true);
                    entry.setDisable(!submenu.enabled());
                    entry.getItems().addAll(items(submenu.items()));
                    result.add(entry);
                }
                case Menu.Separator separator -> result.add(new SeparatorMenuItem());
            }
        }
        return result;
    }

    /**
     * A label as JavaFX wants it for mnemonic parsing: Jolt marks the mnemonic letter with {@code &} ({@code &&} is a real ampersand),
     * JavaFX with {@code _} ({@code __} is a real underscore).
     */
    public static String label(String joltLabel) {
        StringBuilder out = new StringBuilder(joltLabel.length() + 2);
        for (int i = 0; i < joltLabel.length(); i++) {
            char c = joltLabel.charAt(i);
            if (c == '&') {
                if (i + 1 < joltLabel.length() && joltLabel.charAt(i + 1) == '&') {
                    out.append('&');
                    i++;
                } else if (i + 1 < joltLabel.length()) {
                    out.append('_');
                } // a lone & at the end marks nothing
            } else if (c == '_') {
                out.append("__");
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** The JavaFX combination of a shortcut, or {@code null} for none or for a key JavaFX has no code for. */
    public static KeyCombination combination(Shortcut shortcut) {
        if (shortcut == null) {
            return null;
        }
        KeyCode code = KeyNames.codeOf(shortcut.key());
        if (code == null) {
            return null;
        }
        KeyCombination.ModifierValue down = KeyCombination.ModifierValue.DOWN, up = KeyCombination.ModifierValue.UP;
        return new KeyCodeCombination(code, shortcut.shift() ? down : up, shortcut.ctrl() ? down : up, shortcut.alt() ? down : up,
                shortcut.meta() ? down : up, up);
    }
}
