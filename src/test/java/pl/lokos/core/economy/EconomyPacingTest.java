package pl.lokos.core.economy;

import org.junit.jupiter.api.Test;
import pl.lokos.core.journey.Expedition;
import pl.lokos.core.journey.Settlement;
import pl.lokos.core.market.AutoSellPrices;
import pl.lokos.core.market.WeeklyDemand;
import pl.lokos.core.pass.BattlePassRules;
import pl.lokos.core.plots.PlotIndustry;
import pl.lokos.core.production.RawStoneRules;
import pl.lokos.core.production.SpawnerCatalog;
import pl.lokos.core.quests.QuestCatalog;
import pl.lokos.core.quests.QuestEconomy;

import static org.junit.jupiter.api.Assertions.*;

/** How long a regular player (about two hours a day) saves for the server's goals. */
class EconomyPacingTest {
    /** Cents a regular player earns a day: an hour of orders, one expedition, a part of the demand and small rewards. */
    static final long DAY = 80_000;

    @Test void noActivityIsWorthManyTimesMoreThanTheOthers() {
        long money = 0, effort = 0;
        for (var patron : QuestCatalog.Patron.values()) for (int stage = 1; stage <= 50; stage++) {
            var task = QuestCatalog.task(patron, stage);
            money += task.rewardCents(); effort += QuestEconomy.effort(task.goals());
        }
        double questHour = money / (effort / 36_000d);
        double expeditionHour = (Expedition.REWARD - Expedition.FEE) * (3_600_000d / Expedition.DURATION);
        assertTrue(expeditionHour > questHour && expeditionHour < 3 * questHour, questHour + " / " + expeditionHour);
        // All expeditions of a day must leave room for other work in the daily limit.
        assertTrue(Expedition.DAILY * (Expedition.REWARD - Expedition.FEE) <= IncomeBudget.PLAYER_DAILY_CENTS / 2);
    }

    @Test void goalsTakeDaysNotMonths() {
        for (int tier = 2; tier <= 5; tier++) assertTrue(RawStoneRules.tier(tier).dollars() * 100L <= 14 * DAY, "generator " + tier);
        for (int level = 2; level <= 5; level++) assertTrue(PlotIndustry.upgradeCents(level) <= 14 * DAY, "sprzedawca " + level);
        for (var mob : SpawnerCatalog.values()) {
            assertTrue(mob.dollars * 100L <= 14 * DAY, mob.name());
            for (int level = 2; level <= 5; level++) assertTrue(SpawnerCatalog.upgradeCents(mob.dollars, level) <= 14 * DAY, mob + " " + level);
        }
        for (int level = 0; level < 3; level++) assertTrue(new Settlement("", "FARM", level, 0, 0, 0, 0).cost() <= 14 * DAY);
        assertTrue(BattlePassRules.PREMIUM_MONEY <= 35 * DAY && BattlePassRules.PREMIUM_MONEY >= 20 * DAY);
        assertTrue(SpawnerCatalog.CHICKEN.dollars * 100L <= 2 * DAY && RawStoneRules.tier(2).dollars() * 100L <= 2 * DAY);
    }

    @Test void machinesPayLessThanPlayingAndEveryLevelIsWorthIt() {
        for (int level = 2; level <= 5; level++) {
            long more = (PlotIndustry.serverSaleCents(level) - PlotIndustry.serverSaleCents(level - 1)) * (86_400_000L / PlotIndustry.SERVER_SALE_MS);
            assertTrue(more > 0 && PlotIndustry.upgradeCents(level) / more <= 45, "zwrot poziomu " + level);
        }
        // No daily limit: the pace of the best device is the only brake, a fraction of an hour of active play.
        long hour = PlotIndustry.serverSaleCents(5) * (3_600_000L / PlotIndustry.SERVER_SALE_MS);
        assertTrue(hour <= DAY / 10, "AutoSprzedawca na godzinę: " + hour);
        for (var resource : WeeklyDemand.ALL_RESOURCES)
            assertTrue(AutoSellPrices.cents(resource.material(), 100) < 100 * resource.baseCents(), resource.material());
    }

    @Test void poolGrowsWithPlayersButTheLimitOfOnePlayerStays() {
        assertEquals(IncomeBudget.SERVER_DAILY_CENTS, IncomeBudget.serverPool(1));
        assertEquals(IncomeBudget.SERVER_DAILY_CENTS, IncomeBudget.serverPool(20));
        assertEquals(18_750_000L, IncomeBudget.serverPool(100));
        assertTrue(IncomeBudget.SERVER_PER_PLAYER_CENTS < IncomeBudget.PLAYER_DAILY_CENTS);
    }
}
