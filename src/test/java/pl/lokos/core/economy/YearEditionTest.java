package pl.lokos.core.economy;

import org.junit.jupiter.api.Test;
import pl.lokos.core.goals.GoalRules;
import pl.lokos.core.journey.Expedition;
import pl.lokos.core.journey.Settlement;
import pl.lokos.core.market.AutoSellPrices;
import pl.lokos.core.market.Treasures;
import pl.lokos.core.pass.BattlePassRules;
import pl.lokos.core.plots.PlotIndustry;
import pl.lokos.core.production.RawStoneModule;
import pl.lokos.core.production.RawStoneRules;
import pl.lokos.core.production.SpawnerCatalog;
import pl.lokos.core.quests.QuestCatalog;
import pl.lokos.core.quests.QuestRules;

import static org.junit.jupiter.api.Assertions.*;

/** An edition may last a year: whatever a player earns, there must be something left to spend it on and to work for. */
class YearEditionTest {
    private static final int YEAR = 365;

    /** Cents a day from auto-sold generator goods, as in {@link EconomyPacingTest}. */
    private static long plot(int generators, int tier) {
        long sum = 0;
        var materials = new java.util.ArrayList<>(RawStoneRules.minerals());
        materials.remove("COAL"); materials.add("COBBLESTONE");
        for (String material : materials)
            sum += AutoSellPrices.sale(material, 0, (int) Math.round(RawStoneModule.BRAK.hourly(tier, material) * 24 * generators), PlotIndustry.quotaCents(tier));
        return sum;
    }
    private static long masterOrder() {
        long sum = 0;
        for (var patron : QuestCatalog.Patron.values()) sum += QuestRules.reward(QuestCatalog.task(patron, 45, true), true, false, 100);
        return sum / QuestCatalog.Patron.values().length;
    }
    /** Things bought once: generators, seller, one full spawner of each kind, pass, a third of the settlement and the elytra. */
    private static long goals() {
        long sum = BattlePassRules.PREMIUM_MONEY;
        for (int tier = 2; tier <= 5; tier++) sum += 16 * RawStoneRules.tier(tier).dollars() * 100L;
        for (int level = 2; level <= 5; level++) sum += PlotIndustry.upgradeCents(level);
        for (var mob : SpawnerCatalog.values()) {
            sum += mob.dollars * 100L;
            for (int level = 2; level <= 5; level++) sum += SpawnerCatalog.upgradeCents(mob.dollars, level);
        }
        for (int level = 0; level < Settlement.MAX_LEVEL; level++) sum += new Settlement("", "FARM", level, 0, 0, 0, 0).cost() / 3;
        for (var offer : Treasures.POOL) if (offer.edition() > 0) sum += offer.cents();
        return sum;
    }
    /** What the weekly treasures can take in a year from somebody who buys all of them. */
    private static long treasures() {
        long week = 0;
        for (var offer : Treasures.KEYS) week += offer.cents() * offer.weekly();
        long rotation = 0;
        for (var offer : Treasures.POOL) if (offer.edition() == 0) rotation += offer.cents() * offer.weekly();
        return 52 * week + 52 * rotation * Treasures.ROTATING / Treasures.POOL.size();
    }

    @Test void moneyAlwaysHasSomewhereToGo() {
        long expedition = Expedition.REWARD - Expedition.FEE, order = masterOrder();
        // Two hours a day: one or two orders, one expedition, some selling; plus a share of a middle-sized plot.
        long regular = YEAR * (order * 3 / 2 + expedition + 15_000 + 2 * GoalRules.TASK_CENTS + plot(4, 3) / 2);
        long active = YEAR * (order * 3 + 2 * expedition + 50_000 + 3 * GoalRules.TASK_CENTS + plot(8, 4) / 2);
        long top = YEAR * (IncomeBudget.PLAYER_DAILY_CENTS + 3 * GoalRules.TASK_CENTS + plot(16, 5));
        long goals = goals(), weekly = treasures();
        System.out.println("Rok: zwykły " + regular / 100 + " $, aktywny " + active / 100 + " $, najlepszy " + top / 100
                + " $; cele jednorazowe " + goals / 100 + " $, skarby co tydzień " + weekly / 100 + " $, zlecenie mistrza " + order / 100 + " $");
        assertTrue(regular < goals, "zwykły gracz ma cele na cały rok");
        assertTrue(active < goals + weekly / 2, "aktywny gracz też");
        assertTrue(top < goals + weekly, "nawet najlepszy nie zostaje z pieniędzmi bez celu");
        assertTrue(regular > goals / 3, "cele są osiągalne");
        long elytra = Treasures.POOL.stream().filter(o -> o.id().equals("elytra")).findFirst().orElseThrow().cents();
        assertTrue(elytra > 90 * regular / YEAR && elytra < YEAR * regular / YEAR, "elytra to cel na miesiące");
    }

    @Test void workDoesNotEndAfterTheFirstMonths() {
        // Pass: at least 40 days to level 50, then a key every one to three days of play until the end.
        int perDay = 10_000, last = YEAR * perDay;
        assertTrue(BattlePassRules.threshold(50) / BattlePassRules.DAILY_POINTS >= 40);
        assertTrue(BattlePassRules.mastery(last) >= 80 && BattlePassRules.mastery(last) <= 150);
        // Settlement: a crew that collects 800 points a day needs about half a year.
        long points = 0;
        for (int level = 0; level < Settlement.MAX_LEVEL; level++) points += new Settlement("", "FARM", level, 0, 0, 0, 0).goal();
        assertTrue(points / 800 > 150 && points / 800 < YEAR);
        assertTrue(QuestRules.MASTER_DAILY * masterOrder() < IncomeBudget.PLAYER_DAILY_CENTS / 2);
    }
}
