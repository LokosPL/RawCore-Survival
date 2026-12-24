package pl.lokos.core.economy;

import org.junit.jupiter.api.Test;
import pl.lokos.core.journey.Expedition;
import pl.lokos.core.journey.Settlement;
import pl.lokos.core.market.AutoSellPrices;
import pl.lokos.core.market.WeeklyDemand;
import pl.lokos.core.pass.BattlePassRules;
import pl.lokos.core.plots.PlotIndustry;
import pl.lokos.core.production.RawStoneModule;
import pl.lokos.core.production.RawStoneRules;
import pl.lokos.core.production.SpawnerCatalog;
import pl.lokos.core.quests.QuestCatalog;
import pl.lokos.core.quests.QuestEconomy;

import static org.junit.jupiter.api.Assertions.*;

/** How long a regular player (about two hours a day) saves for the server's goals. */
class EconomyPacingTest {
    /** Cents a regular player earns a day: an hour of orders, one expedition, a part of the demand and small rewards. */
    static final long DAY = 130_000;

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
        assertTrue(BattlePassRules.PREMIUM_MONEY <= 35 * DAY && BattlePassRules.PREMIUM_MONEY >= 15 * DAY);
        assertTrue(SpawnerCatalog.CHICKEN.dollars * 100L <= 2 * DAY && RawStoneRules.tier(2).dollars() * 100L <= 2 * DAY);
    }

    /** Cents a day from a plot that sells everything its generators dig to the server. */
    private static long plot(int generators, int tier, int seller) {
        long sum = 0;
        var materials = new java.util.ArrayList<>(RawStoneRules.minerals());
        materials.remove("COAL"); materials.add("COBBLESTONE");
        for (String material : materials)
            sum += AutoSellPrices.sale(material, 0, (int) Math.round(RawStoneModule.BRAK.hourly(tier, material) * 24 * generators), PlotIndustry.quotaCents(seller));
        return sum;
    }

    @Test void machinesHelpButDoNotReplacePlaying() {
        for (int level = 1; level <= 5; level++) System.out.println("Poziom " + level + ": 1 / 4 / 8 / 16 generatorów = " + plot(1, level, level) / 100 + " / " + plot(4, level, level) / 100
                + " / " + plot(8, level, level) / 100 + " / " + plot(16, level, level) / 100 + " $ na dobę, rudy +" + (level == 1 ? 0 : RawStoneRules.moreOre(level)) + "%");
        assertTrue(plot(4, 1, 1) < DAY / 3, "start: " + plot(4, 1, 1));
        assertTrue(plot(4, 5, 5) > DAY / 2 && plot(4, 5, 5) < 2 * DAY, "cztery najlepsze: " + plot(4, 5, 5));
        // Even the richest plot with all sixteen generators stays below what one active player may earn in a day.
        assertTrue(plot(16, 5, 5) < IncomeBudget.PLAYER_DAILY_CENTS * 4 / 5, "wszystko: " + plot(16, 5, 5));
    }

    @Test void moreGeneratorsHelpLessThanBetterOnes() {
        for (int tier = 1; tier <= 5; tier++) {
            assertTrue(plot(8, tier, tier) > plot(4, tier, tier) && plot(16, tier, tier) > plot(8, tier, tier));
            assertTrue(plot(16, tier, tier) < 3 * plot(4, tier, tier), "16 to nie cztery razy więcej");
        }
        assertTrue(plot(4, 5, 5) > 2 * plot(16, 1, 1), "cztery najlepsze biją szesnaście najsłabszych");
        for (int level = 2; level <= 5; level++) {
            double generators = 4d * RawStoneRules.tier(level).dollars() * 100 / (plot(4, level, level) - plot(4, level - 1, level));
            double seller = (double) PlotIndustry.upgradeCents(level) / (plot(4, level, level) - plot(4, level, level - 1));
            assertTrue(generators <= 75 && seller <= 60, "poziom " + level + " zwraca się po " + generators + " i " + seller + " dniach");
        }
        for (var resource : WeeklyDemand.ALL_RESOURCES)
            assertTrue(AutoSellPrices.cents(resource.material(), 100) < 100 * resource.baseCents(), resource.material());
    }

    @Test void poolGrowsWithPlayersButTheLimitOfOnePlayerStays() {
        assertEquals(IncomeBudget.SERVER_DAILY_CENTS, IncomeBudget.serverPool(1));
        assertEquals(IncomeBudget.SERVER_DAILY_CENTS, IncomeBudget.serverPool(20));
        assertEquals(100 * IncomeBudget.SERVER_PER_PLAYER_CENTS, IncomeBudget.serverPool(100));
        assertTrue(IncomeBudget.SERVER_PER_PLAYER_CENTS < IncomeBudget.PLAYER_DAILY_CENTS);
    }
}
