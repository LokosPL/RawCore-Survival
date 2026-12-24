package pl.lokos.core.economy;

import org.junit.jupiter.api.Test;
import pl.lokos.core.journey.Expedition;
import pl.lokos.core.journey.Settlement;
import pl.lokos.core.market.AutoSellPrices;
import pl.lokos.core.market.BuildingShopCatalog;
import pl.lokos.core.pass.BattlePassRules;
import pl.lokos.core.plots.PlotIndustry;
import pl.lokos.core.plots.PlotPoints;
import pl.lokos.core.plots.PlotScore;
import pl.lokos.core.production.RawStoneModule;
import pl.lokos.core.production.RawStoneRules;
import pl.lokos.core.production.SpawnerCatalog;
import pl.lokos.core.quests.QuestCatalog;
import pl.lokos.core.quests.QuestEconomy;
import pl.lokos.core.quests.QuestPassRules;
import pl.lokos.core.quests.QuestRules;

import static org.junit.jupiter.api.Assertions.*;

/** An edition lasts about half a year: something is visibly better after an hour, and there is still a goal in the last month. */
class HalfYearEditionTest {
    private static final int EDITION = 182;
    /** Finding, walking back to the NPC and reading, in seconds for one order. */
    private static final int WALK = 150;

    private record Hour(int orders, long money, int points, int keys) {}
    private static Hour play(QuestCatalog.Patron patron, int seconds) {
        long time = 0, money = 0; int orders = 0, raw = 0;
        while (orders < 50) {
            var task = QuestCatalog.task(patron, orders + 1);
            time += QuestEconomy.effort(task.goals()) / 10 + WALK;
            if (time > seconds) break;
            orders++; money += task.rewardCents();
            raw += BattlePassRules.award(QuestPassRules.baseUnits(false), false, raw, 0, false, raw);
        }
        return new Hour(orders, money, raw, orders / QuestRules.KEY_EVERY);
    }
    @Test void theFirstEveningAlreadyChangesSomething() {
        for (var patron : QuestCatalog.Patron.values()) {
            var one = play(patron, 3600); var two = play(patron, 7200);
            System.out.println("Start " + patron + ": 1 h " + one.orders() + " zleceń, " + one.money() / 100 + " $, karnet " + BattlePassRules.level(one.points()) + ", klucze " + one.keys()
                    + " | 2 h " + two.orders() + ", " + two.money() / 100 + " $, karnet " + BattlePassRules.level(two.points()) + ", klucze " + two.keys());
            assertTrue(one.money() >= RawStoneRules.tier(2).dollars() * 100L, patron + ": po godzinie stać na lepszy generator");
            assertTrue(two.money() >= PlotIndustry.upgradeCents(2) && two.money() >= SpawnerCatalog.CHICKEN.dollars * 100L, patron + ": po dwóch na spawner albo AutoSprzedawcę");
            assertTrue(one.keys() >= 1 && two.keys() >= 2, patron + ": klucze " + one + two);
            assertTrue(BattlePassRules.level(one.points()) >= 4 && BattlePassRules.level(two.points()) >= 5, patron.title());
        }
        assertTrue(PlotScore.RANKS.getFirst().from() <= 4 * PlotScore.generator(1), "cztery pierwsze generatory to już ranga");
    }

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
    @Test void goalsLastForTheWholeEdition() {
        long goals = BattlePassRules.PREMIUM_MONEY;
        for (int tier = 2; tier <= 5; tier++) goals += 16 * RawStoneRules.tier(tier).dollars() * 100L;
        for (int level = 2; level <= 5; level++) goals += PlotIndustry.upgradeCents(level);
        for (var mob : SpawnerCatalog.values()) {
            goals += mob.dollars * 100L;
            for (int level = 2; level <= 5; level++) goals += SpawnerCatalog.upgradeCents(mob.dollars, level);
        }
        long work = 0;
        for (int level = 0; level < Settlement.MAX_LEVEL; level++) {
            var s = new Settlement("", "FARM", level, 0, 0, 0, 0);
            goals += s.cost() / 3; work += s.goal();
        }
        long elytra = BuildingShopCatalog.product("ELYTRA").baseCents();
        long expedition = Expedition.REWARD - Expedition.FEE, order = masterOrder();
        long regular = 2 * order + expedition + 15_000 + plot(4, 3) / 2, active = 3 * order + 2 * expedition + 50_000 + plot(8, 4) / 2;
        long top = IncomeBudget.PLAYER_DAILY_CENTS + plot(16, 5);
        System.out.println("Pół roku: zwykły " + EDITION * regular / 100 + " $, aktywny " + EDITION * active / 100 + " $, najlepszy " + EDITION * top / 100 + " $; cele " + goals / 100
                + " $, elytra " + elytra / 100 + " $, zlecenie mistrza " + order / 100 + " $, dzień: " + regular / 100 + " / " + active / 100 + " / " + top / 100);
        assertTrue(EDITION * regular < goals + elytra, "zwykły gracz ma na co odkładać do końca");
        assertTrue(EDITION * regular > goals * 6 / 10, "i większość celów jest dla niego osiągalna");
        assertTrue(EDITION * active < 2 * (goals + elytra));
        assertTrue(elytra > 45 * regular && elytra < 120 * regular, "elytra to cel na miesiące");
        assertTrue(work / 800 > 90 && work / 800 < EDITION, "osada: " + work / 800 + " dni");
        assertTrue(BattlePassRules.threshold(50) / BattlePassRules.DAILY_POINTS >= 34);
        assertTrue(BattlePassRules.threshold(50) / 15_000 < EDITION / 2, "karnet w pierwszej połowie, potem poziomy mistrzowskie");
        assertTrue(EDITION * PlotPoints.DAILY > 15_000 && PlotScore.RANKS.getLast().from() > 50_000);
        assertTrue(QuestRules.MASTER_DAILY * order < IncomeBudget.PLAYER_DAILY_CENTS / 2);
    }
}
