package pl.lokos.core.economy;

import org.junit.jupiter.api.Test;
import pl.lokos.core.auth.DiscordRewardPolicy;
import pl.lokos.core.border.ExplorationMilestones;
import pl.lokos.core.crates.CrateManager;
import pl.lokos.core.crates.CrateType;
import pl.lokos.core.crates.MobKeyDropRules;
import pl.lokos.core.daily.DailyRewardCatalog;
import pl.lokos.core.daily.DailyRewardRules;
import pl.lokos.core.journey.Settlement;
import pl.lokos.core.pass.BattlePassRewards;
import pl.lokos.core.pass.BattlePassRules;
import pl.lokos.core.plots.PlotScore;
import pl.lokos.core.quests.QuestCatalog;
import pl.lokos.core.quests.QuestRules;
import pl.lokos.core.vouchers.ExchangeOffer;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Every free source of keys in one place, for half a year, and what falls out of the crates. A new source has to fit into these limits. */
class KeySupplyTest {
    private static final int EDITION = 182;
    /** @param hours played a day @param kills natural monsters a day @param afk keys from the AFK zone a day @param sectors discovered @param plot points of the plot @param pass points of the pass a day */
    private record Player(String name, int hours, int kills, int afk, int sectors, int plot, int pass, boolean votes) {}
    private static final Player REGULAR = new Player("zwykły", 2, 60, 1, 100, 9_000, 120, false), ACTIVE = new Player("aktywny", 5, 200, 2, 500, 35_000, 225, true),
            BEST = new Player("najlepszy", 10, 650, 3, 2_000, 55_000, 240, true);

    private static final class Keys {
        final Map<String, Map<CrateType, Double>> by = new LinkedHashMap<>();
        void add(String source, CrateType type, double count) { by.computeIfAbsent(source, s -> new EnumMap<>(CrateType.class)).merge(type, count, Double::sum); }
        double all(CrateType type) { return by.values().stream().mapToDouble(m -> m.getOrDefault(type, 0d)).sum(); }
    }
    private static Keys keys(Player who) {
        var out = new Keys(); int days = EDITION;
        out.add("potwory", CrateType.ZWYKLA, days * Math.min(MobKeyDropRules.DAILY_ORDINARY, Math.min(MobKeyDropRules.DAILY_ROLLS, who.kills()) * .02));
        out.add("potwory", CrateType.SPECJALNA, days * who.kills() * .0002);
        for (int order = 5; order <= 50; order += 5) out.add("zlecenia", QuestRules.key(order), QuestCatalog.Patron.values().length);
        for (int level = 1; level <= 50; level++) for (var key : BattlePassRewards.get(level, BattlePassRewards.Track.FREE).keys().entrySet()) out.add("karnet", CrateType.parse(key.getKey()), key.getValue());
        for (int level = 1; level <= BattlePassRules.mastery(days * who.pass() * 100); level++) out.add("karnet po 50", BattlePassRules.masteryKey(level), 1);
        for (int day = 1; day <= DailyRewardRules.DAYS; day++) for (var reward : DailyRewardCatalog.get(day).rewards()) if (reward.kind() == DailyRewardCatalog.Kind.KEY) out.add("codzienne", CrateType.parse(reward.key()), (double) days / DailyRewardRules.DAYS);
        out.add("strefa AFK", CrateType.AFK, days * who.afk());
        for (var step : ExplorationMilestones.ALL) if (step.sectors() <= who.sectors()) out.add("odkrywanie", step.key(), step.amount());
        for (var rank : PlotScore.RANKS) if (rank.from() <= who.plot()) out.add("ranga działki", rank.key(), rank.amount());
        for (int level = 1; level <= (who.hours() >= 5 ? Settlement.MAX_LEVEL : 6); level++) if (Settlement.key(level) != null) out.add("osada", Settlement.key(level), 1);
        out.add("zestawy zbroi", CrateType.PREMIUM, who.hours() >= 5 ? 5 : 2); if (who.hours() >= 5) out.add("zestawy zbroi", CrateType.SPECJALNA, 1);
        // The hours of play buy the best key first, then Premium keys, then ordinary ones.
        double hours = days * who.hours();
        for (var offer : new ExchangeOffer[]{ExchangeOffer.TIME_KEY_SPECIAL, ExchangeOffer.TIME_KEY_PREMIUM, ExchangeOffer.TIME_KEY}) {
            double most = offer.limit().window() == ExchangeOffer.Window.DAY ? days * offer.limit().count() : days / 7d * offer.limit().count(), count = Math.min(most, hours * 60 / offer.cost());
            out.add("wymiana czasu", offer.prize().key(), count); hours -= count * offer.cost() / 60d;
        }
        for (int week = 0; week < days / 7; week++) out.add("status na Discordzie", DiscordRewardPolicy.special(week) ? CrateType.SPECJALNA : CrateType.PREMIUM, 1);
        if (who.votes()) out.add("głosy, 2 dziennie", CrateType.SPECJALNA, days * 2 / 20d);
        return out;
    }
    /** What one crate gives on average; keys inside crates are opened too. */
    private static double inside(CrateType type, String item, int depth) {
        if (depth > 3) return 0;
        double sum = 0; var pool = new CrateManager.Settings().pool(type); double all = pool.values().stream().mapToInt(Integer::intValue).sum();
        for (var row : pool.entrySet()) {
            String id = row.getKey(); double chance = row.getValue() / all;
            if (id.startsWith("klucz_")) { var next = CrateType.parse(id.substring(6)); if (next != null) sum += chance * inside(next, item, depth + 1); continue; }
            String[] part = id.split("\\*");
            if (part[0].equals("minecraft:" + item)) sum += chance * (part.length > 1 ? Integer.parseInt(part[1]) : 1);
        }
        return sum;
    }
    private static double supply(Keys keys, String item) { double sum = 0; for (var type : CrateType.values()) sum += keys.all(type) * inside(type, item, 0); return sum; }

    @Test void theBetterTheKeyTheRarerItIs() {
        for (var who : List.of(REGULAR, ACTIVE, BEST)) {
            var keys = keys(who); double ordinary = keys.all(CrateType.ZWYKLA), premium = keys.all(CrateType.PREMIUM), special = keys.all(CrateType.SPECJALNA);
            System.out.printf("Klucze przez pół roku, %s: Zwykły %.0f, Premium %.0f, Specjalny %.0f, Aktywności %.0f%n", who.name(), ordinary, premium, special, keys.all(CrateType.AFK));
            assertTrue(special < premium && premium * 4 < ordinary, who.name() + ": " + ordinary + " / " + premium + " / " + special);
            assertTrue(premium > 26, "every player opens a Premium crate at least once a week: " + premium);
            double given = keys.by.get("status na Discordzie").getOrDefault(CrateType.SPECJALNA, 0d);
            assertTrue(given < special / 3, "a status is not the main way to the rarest key: " + given + " of " + special);
        }
        assertTrue(keys(REGULAR).all(CrateType.SPECJALNA) > 18 && keys(BEST).all(CrateType.SPECJALNA) < 110, "at least three a month for everybody, not one a day for the best");
    }
    @Test void cratesGiveRareThingsRarely() {
        for (var who : List.of(REGULAR, ACTIVE, BEST)) {
            var keys = keys(who); double weeks = EDITION / 7d;
            double scrap = supply(keys, "netherite_scrap") + supply(keys, "ancient_debris") + 4 * supply(keys, "netherite_ingot");
            System.out.printf("Ze skrzyń, %s: diamenty %.0f, szmaragdy %.0f, netheryt (odłamki) %.0f, totemy %.1f, zaklęte jabłka %.1f, muszle %.0f, elytra %.2f, beacon %.2f%n", who.name(), supply(keys, "diamond"), supply(keys, "emerald"),
                    scrap, supply(keys, "totem_of_undying"), supply(keys, "enchanted_golden_apple"), supply(keys, "shulker_shell"), supply(keys, "elytra"), supply(keys, "beacon"));
            // A full set of netherite takes 16 scraps: crates help, the Nether is where it comes from.
            assertTrue(scrap < 3 * weeks && supply(keys, "diamond") < 12 * weeks, who.name());
            assertTrue(supply(keys, "totem_of_undying") < weeks / 2 && supply(keys, "enchanted_golden_apple") < weeks / 3, who.name());
            assertTrue(supply(keys, "elytra") < .5 && supply(keys, "beacon") < 1, "one player finds an elytra or a beacon at most once in a few editions");
        }
    }
}
