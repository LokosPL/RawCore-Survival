package pl.lokos.core.goals;

import java.util.function.Function;
import org.bukkit.entity.Player;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.goals.GoalService.Near;
import pl.lokos.core.journey.Settlement;
import pl.lokos.core.journey.SettlementService;
import pl.lokos.core.pass.BattlePassRules;
import pl.lokos.core.pass.BattlePassService;
import pl.lokos.core.plots.PlotIndustry;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.quests.QuestCatalog;
import pl.lokos.core.quests.QuestService;

/** How far the player is in the other systems, for "Najbliżej ukończenia" in /cele. */
public final class NearGoals {
    private NearGoals() {}
    private static int percent(long have, long need) { return need <= 0 ? 100 : (int) Math.clamp(have * 100 / need, 0, 100); }
    private static String money(long cents) { return EconomyManager.format(cents) + " $"; }

    static Near pass(int points) {
        int level = BattlePassRules.level(points);
        if (level == BattlePassRules.LEVELS) {
            int have = BattlePassRules.masteryProgress(points), next = BattlePassRules.mastery(points) + 1;
            return new Near("Karnet: poziom mistrzowski " + next, percent(have, BattlePassRules.MASTERY_STEP), "Brakuje: " + BattlePassRules.points(BattlePassRules.MASTERY_STEP - have) + " pkt. do klucza");
        }
        int from = BattlePassRules.threshold(level), to = BattlePassRules.threshold(level + 1);
        return new Near("Karnet: poziom " + (level + 1), percent(points - from, to - from), "Brakuje: " + BattlePassRules.points(to - points) + " pkt.");
    }
    static Near orders(QuestCatalog.Patron patron, int completed) {
        if (patron == null || completed >= 50) return null;
        int left = 10 - completed % 10;
        return new Near("Zlecenia: " + patron.title(), completed % 10 * 10, "Do klucza " + (left == 1 ? "zostało 1 zlecenie" : left < 5 ? "zostały " + left + " zlecenia" : "zostało " + left + " zleceń"));
    }
    static Near settlement(Settlement s) {
        if (s == null || s.level() >= Settlement.MAX_LEVEL) return null;
        int work = percent(s.work(), s.goal()), cash = percent(s.invested(), s.cost());
        return new Near("Osada: poziom " + (s.level() + 1), Math.min(work, cash), work <= cash ? "Brakuje: " + Math.max(0, s.goal() - s.work()) + " punktów aktywności" : "Brakuje: " + money(Math.max(0, s.cost() - s.invested())) + " wpłat");
    }
    static Near plotRank(int score) {
        int rank = pl.lokos.core.plots.PlotScore.rank(score);
        if (rank == pl.lokos.core.plots.PlotScore.RANKS.size()) return null;
        var next = pl.lokos.core.plots.PlotScore.RANKS.get(rank); int from = rank == 0 ? 0 : pl.lokos.core.plots.PlotScore.RANKS.get(rank - 1).from();
        return new Near(next.title() + " działka", percent(score - from, next.from() - from), "Brakuje: " + EconomyManager.format((next.from() - score) * 100L) + " punktów działki");
    }
    static Near seller(PlotIndustry.Seller seller, long balance) {
        if (!seller.placed() || seller.level() >= 5) return null;
        long cost = PlotIndustry.upgradeCents(seller.level() + 1);
        return new Near("AutoSprzedawca: poziom " + (seller.level() + 1), percent(balance, cost), balance >= cost ? "Masz już pieniądze na to ulepszenie" : "Brakuje: " + money(cost - balance));
    }
    public static Function<Player, Near> pass(BattlePassService pass) { return p -> pass(pass.progress(p.getUniqueId()).points()); }
    public static Function<Player, Near> orders(QuestService quests) {
        return p -> {
            var board = quests.board(p.getUniqueId());
            var patron = board == null ? null : QuestCatalog.Patron.parse(board.account().patron);
            return patron == null ? null : orders(patron, board.account().stats(patron).completed);
        };
    }
    public static Function<Player, Near> settlement(PlotsManager plots, SettlementService settlements) {
        return p -> { var plot = plots.memberPlot(p); return plot == null ? null : settlement(settlements.settlement(plot.id())); };
    }
    public static Function<Player, Near> plotRank(PlotsManager plots) {
        return p -> { var plot = plots.memberPlot(p); return plot == null ? null : plotRank(plots.score(plot)); };
    }
    public static Function<Player, Near> seller(PlotsManager plots, EconomyManager economy) {
        return p -> { var plot = plots.memberPlot(p); return plot == null ? null : seller(plots.state().meta(plot.id()).industry().seller(), economy.money(p.getUniqueId())); };
    }
}
