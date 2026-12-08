package io.github.b077as.jolt.javafx.internal;

import io.github.b077as.jolt.Menu;
import io.github.b077as.jolt.Shortcut;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MenusTest {

    @org.junit.jupiter.api.BeforeAll
    static void toolkit() {
        io.github.b077as.jolt.javafx.FxTestSupport.start();
    }

    @Test
    void mnemonicsAndAmpersandsAreTranslatedToJavaFxSpelling() {
        assertEquals("_File", Menus.label("&File"));
        assertEquals("Fish & Chips", Menus.label("Fish && Chips"));
        assertEquals("snake__case", Menus.label("snake_case"));
        assertEquals("Open_ing", Menus.label("Open&ing"));
        assertEquals("trailing", Menus.label("trailing&"));
        assertEquals("", Menus.label(""));
    }

    @Test
    void aShortcutBecomesTheCombinationOfTheSameKeys() {
        KeyCodeCombination combination = (KeyCodeCombination) Menus.combination(Shortcut.parse("Ctrl+Shift+N"));
        assertEquals(KeyCode.N, combination.getCode());
        assertEquals("Ctrl+Shift+N", combination.getDisplayText());
        assertNull(Menus.combination(null));
        assertEquals("F5", Menus.combination(Shortcut.parse("F5")).getDisplayText());
    }

    @Test
    void aMenuKeepsItsEntriesStatesAndActions() {
        io.github.b077as.jolt.javafx.FxTestSupport.fx(MenusTest::aMenuKeepsItsEntriesStatesAndActionsOnTheFxThread);
    }

    private static void aMenuKeepsItsEntriesStatesAndActionsOnTheFxThread() {
        List<String> log = new ArrayList<>();
        AtomicBoolean checked = new AtomicBoolean();
        Menu menu = Menu.of(
                Menu.action("&Reply", "Ctrl+R", () -> log.add("reply")),
                Menu.disabled("Delete"),
                Menu.separator(),
                Menu.check("Dense", true, checked::set),
                Menu.submenu("More", Menu.action("Deep", () -> log.add("deep"))));
        ContextMenu result = Menus.toContextMenu(menu);

        List<MenuItem> items = result.getItems();
        assertEquals(5, items.size());
        assertEquals("_Reply", items.get(0).getText());
        assertEquals("Ctrl+R", items.get(0).getAccelerator().getDisplayText());
        assertFalse(items.get(0).isDisable());
        assertTrue(items.get(1).isDisable());
        assertInstanceOf(SeparatorMenuItem.class, items.get(2));
        CheckMenuItem check = assertInstanceOf(CheckMenuItem.class, items.get(3));
        assertTrue(check.isSelected());
        javafx.scene.control.Menu more = assertInstanceOf(javafx.scene.control.Menu.class, items.get(4));
        assertEquals(1, more.getItems().size());

        items.get(0).fire();
        more.getItems().get(0).fire();
        checked.set(true);
        check.setSelected(false); // what a click does before it fires the item
        check.fire();
        assertEquals(List.of("reply", "deep"), log);
        assertFalse(checked.get(), "the callback gets the state the user asked for");
    }
}
