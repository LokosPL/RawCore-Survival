package pl.lokos.core.gui.guide;

import org.junit.jupiter.api.Test;
import pl.lokos.core.chat.AdvertisingGuard;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HelpTopicsTest {
    private static String text(String section) {
        var found = HelpTopics.get(section);
        assertNotNull(found, section);
        return String.join("\n", found.articles().stream().flatMap(a -> a.lines().stream()).toList());
    }
    @Test void everySectionHasItsOwnPlaceInTheWindow() {
        assertTrue(HelpTopics.sections().size() <= HelpMenu.TOPIC_SLOTS.length, "Dział bez pola w oknie /pomoc.");
        assertEquals(HelpMenu.TOPIC_SLOTS.length, new HashSet<>(Arrays.stream(HelpMenu.TOPIC_SLOTS).boxed().toList()).size());
        assertEquals(HelpTopics.sections().size(), new HashSet<>(HelpTopics.sections().stream().map(HelpTopics.Section::id).toList()).size());
        for (int slot : HelpMenu.TOPIC_SLOTS) assertFalse(List.of(4, 40, 47, 49, 51).contains(slot), "Pole zajęte przez przycisk: " + slot);
        for (var section : HelpTopics.sections()) for (var article : section.articles()) {
            assertFalse(article.lines().isEmpty(), article.title());
            assertTrue(article.lines().stream().noneMatch(String::isBlank), article.title());
        }
    }
    @Test void theNewRulesAreExplained() {
        String chat = text("czat");
        for (String needed : List.of("Fioletowy dymek", "/nagroda", "#weryfikacja", "***", "/mailbox", "!!", "Po " + AdvertisingGuard.MUTE_AT + " próbach"))
            assertTrue(chat.contains(needed), needed);
        assertTrue(text("podroz").contains("dywanie"));
        assertTrue(text("nagrody").contains("klucz do innej"));
        assertTrue(text("otchlan").contains("poza planem"));
    }
    @Test void commandDocsDescribeTheSameThings() {
        var docs = CommandDocs.ALL;
        assertTrue(docs.get("event").usage().contains("/event otchlan"));
        assertTrue(String.join(" ", docs.get("nagroda").details()).contains("ikonkę Discorda"));
    }
}
