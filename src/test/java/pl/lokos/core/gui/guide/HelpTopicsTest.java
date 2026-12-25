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
    /** Reference pages and one-window settings that need no article of their own. */
    private static final java.util.Set<String> ONLY_IN_THE_COMMAND_LIST = java.util.Set.of("pomoc", "lokalizacje", "akceptuje", "reply", "walka",
            "zima", "halloween", "wielkanoc", "lato", "zabojstwa", "zniwa", "wedkowanie", "karnetadmin");
    @Test void everyPlayerCommandIsExplainedInSomeArticle() {
        var catalog = new pl.lokos.core.registry.CommandCatalog();
        String all = HelpTopics.sections().stream().flatMap(s -> s.articles().stream()).flatMap(a -> a.lines().stream())
                .collect(java.util.stream.Collectors.joining("\n"));
        var missing = catalog.identifiers().stream().filter(id -> !catalog.administrative(id) && !ONLY_IN_THE_COMMAND_LIST.contains(id))
                .filter(id -> java.util.stream.Stream.concat(java.util.stream.Stream.of(id), catalog.get(id).aliases().stream())
                        .noneMatch(name -> java.util.regex.Pattern.compile("/" + name + "(?![\\p{L}\\d])").matcher(all).find()))
                .sorted().toList();
        assertEquals(List.of(), missing, "Komendy bez poradnika w /pomoc");
    }
    @Test void topicsCoverWhatPlayersAskAbout() {
        String all = String.join("\n", HelpTopics.sections().stream().flatMap(s -> s.articles().stream()).map(HelpTopics.Article::title).toList());
        for (String needed : List.of("Co się dzieje po śmierci?", "Kiedy jestem w walce?", "Jak doładować portfel?", "Co się dzieje po wpłacie?", "Deszcz kluczy",
                "Zestaw startowy", "Gdy sprawdza Cię ekipa", "Rangi Premium", "Czym są RawCoins?", "Album ryb", "Co daje mistrzostwo",
                "Klucze w ItemShopie", "Nagrody za wsparcie", "Skróty komend", "Wsparcie serwera"))
            assertTrue(all.contains(needed), needed);
        // Numbers come from the rules, not from memory.
        assertTrue(text("sojusze").contains("Główka stoi " + pl.lokos.core.backup.DeathRemainsWindow.TTL_MILLIS / 60_000 + " minuty"));
        assertTrue(text("sojusze").contains("Masz na to " + pl.lokos.core.backup.DeathRemainsWindow.PICKUP_MILLIS / 60_000 + " minut"));
        assertTrue(text("zakupy").contains("Premium Pro: Klucz Premium co 6 h, punkty karnetu ×2,3"), text("zakupy"));
    }
    @Test void noArticleSendsPlayersToAStaffCommand() {
        for (var section : HelpTopics.sections()) for (var article : section.articles()) for (String line : article.lines())
            assertFalse(line.matches(".*/(?:event|core|ranga|skrzynia|region)(?![\\p{L}\\d]).*"), article.title() + ": " + line);
        for (var event : pl.lokos.core.events.EventType.values()) {
            String text = event.guide() + String.join(" ", event.instructions());
            assertFalse(text.matches(".*(?:/event(?![\\p{L}])|PPM|_SAC|Shift\\+).*"), event + ": " + text);
        }
    }
    @Test void commandDocsDescribeTheSameThings() {
        var docs = CommandDocs.ALL;
        assertTrue(docs.get("event").usage().contains("/event otchlan"));
        assertTrue(String.join(" ", docs.get("nagroda").details()).contains("ikonkę Discorda"));
    }
}
