package pl.lokos.core.events;

import org.junit.jupiter.api.Test;
import pl.lokos.core.market.MarketOrdersService;
import pl.lokos.core.market.DemandRotation;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WeeklyDiscordTextTest {
    private static long at(int year, int month, int day, int hour) {
        return LocalDateTime.of(year, month, day, hour, 0).atZone(WeeklyCycle.ZONE).toInstant().toEpochMilli();
    }

    @Test
    void summaryKeepsEachRankingAndRaidCounterOnItsOwnLine() {
        String text = WeeklyDiscordText.summary(at(2026, 11, 22, 20),
                List.of(new WeeklyDiscordText.MoneyLeader("LokosPL", 970_000),
                        new WeeklyDiscordText.MoneyLeader("Bartek", 66_458)),
                List.of(new WeeklyDiscordText.ZoneLeader("Ekipa", 14)),
                2, 3, new WeeklyDiscordText.BestRaid("Zlodziej", "Obronca", "64× drewno"), 1120L);

        assertTrue(text.startsWith("**Tydzień 16.11–22.11**\n\n**💰 Najbogatsi**\n\n"));
        assertTrue(text.contains("**1.** LokosPL — **9.700 $**\n**2.** Bartek — **664,58 $**\n\n**⚔"));
        assertTrue(text.contains("Udane napady: **2**\nObronione napady: **3**\n\n**Najlepszy napad**\n"));
        assertTrue(text.contains("**📦 Skup serwera**\n\nW tym tygodniu gracze sprzedali serwerowi **1120 szt. surowców**."));
        assertFalse(text.contains("----"));
    }

    @Test
    void ordersListEveryCurrentOfferSeparatelyWithPriceAndInstructions() {
        long now = at(2026, 11, 16, 1);
        var demands = DemandRotation.demands(now);
        String text = WeeklyDiscordText.orders(now, demands);

        for (var demand : demands) {
            assertTrue(text.contains("\n\n" + MarketOrdersService.name(demand.material()) + " — **"));
        }
        assertEquals(demands.size(), text.split("\\$/szt\\.\\*\\*", -1).length - 1);
        assertTrue(text.contains("**Limity zwykłego skupu**\nZwykłe oferty mają limit na gracza i na serwer."));
        assertTrue(text.contains("`/rynek` → **Skup • Rotacja**"));
        assertTrue(text.contains("co **2–3 dni**"));
        assertFalse(text.contains("każdy poniedziałek"));
        assertTrue(text.length() < 3500, "All offers must fit without truncation in the event transport");
    }

    @Test
    void playerInputCannotCreateNewSectionsMentionsOrFormatting() {
        String text = WeeklyDiscordText.summary(at(2026, 11, 22, 20),
                List.of(new WeeklyDiscordText.MoneyLeader("&c**Nick**\n@everyone", 123)),
                List.of(new WeeklyDiscordText.ZoneLeader("<@123>_plot_", 2)),
                1, 0, new WeeklyDiscordText.BestRaid("`raid`", "||spoiler||", "[link](https://test)\n# fake"), null);

        assertTrue(text.contains("\\*\\*Nick\\*\\* @\u200Beveryone"));
        assertTrue(text.contains("\\<@\u200B123\\>\\_plot\\_"));
        assertFalse(text.contains("\n@everyone"));
        assertFalse(text.contains("\n# fake"));
        assertFalse(text.contains("&c"));
        assertTrue(text.contains("**💰 Najbogatsi**"), "Authored markdown remains active");
    }

    @Test
    void missingSourcesAndAvailableEmptySourcesHaveReadableFallbacks() {
        long now = at(2026, 11, 22, 20);
        assertTrue(WeeklyDiscordText.summary(now, null, null, null, null, null, null)
                .endsWith("Spokojny tydzień na serwerze."));
        String empty = WeeklyDiscordText.summary(now, List.of(), List.of(), 0, 0, null, 0L);
        assertTrue(empty.contains("Brak wyników do pokazania."));
        assertTrue(empty.contains("W tym tygodniu nikt nie punktował."));
        assertFalse(empty.contains("Nieznany gracz"));
        assertFalse(empty.contains("Najlepszy napad"));
    }

    @Test
    void boundedUntrustedFieldsKeepTheSummaryWithinDiscordLimit() {
        String longName = "*".repeat(1000);
        String text = WeeklyDiscordText.summary(at(2026, 11, 22, 20),
                java.util.Collections.nCopies(5, new WeeklyDiscordText.MoneyLeader(longName, Long.MAX_VALUE)),
                java.util.Collections.nCopies(3, new WeeklyDiscordText.ZoneLeader(longName, Long.MAX_VALUE)),
                Integer.MAX_VALUE, Integer.MAX_VALUE, new WeeklyDiscordText.BestRaid(longName, longName, longName), Long.MAX_VALUE);
        assertTrue(text.length() < 3500);
        assertTrue(text.contains("…"));
    }
}
