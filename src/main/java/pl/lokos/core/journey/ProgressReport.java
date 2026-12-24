package pl.lokos.core.journey;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.database.PlayerCareerStats;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.gui.CoreSounds;
import pl.lokos.core.helpers.ChatCard;
import pl.lokos.core.pass.BattlePassRules;
import pl.lokos.core.pass.BattlePassService;
import pl.lokos.core.plots.PlotIndustry;
import pl.lokos.core.plots.PlotScore;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.quests.QuestService;

/**
 * Two short private messages that show progress: after every hour of play what that hour gave, and after a longer
 * absence what the plot earned meanwhile. Nothing is paid here; every number comes from the systems that own it.
 */
public final class ProgressReport implements Listener, AutoCloseable {
    static final long HOUR = 3_600_000L, AWAY = 30 * 60_000L;
    /** Everything counted for one player at one moment. {@code plot} is null without a plot. */
    record Totals(long at, int orders, long earned, int pass, int score, long ores, long mobs, String plot) {}
    /** Lifetime totals of one plot, kept with the player's own saved data between visits. */
    record Mark(String plot, long at, long money, long harvest) {
        String write() { return plot + ";" + at + ";" + money + ";" + harvest; }
        static Mark read(String saved) {
            try {
                String[] part = saved.split(";");
                return part.length != 4 ? null : new Mark(part[0], Long.parseLong(part[1]), Long.parseLong(part[2]), Long.parseLong(part[3]));
            } catch (RuntimeException invalid) { return null; }
        }
    }
    private final NamespacedKey key;
    private final PlotsManager plots;
    private final BattlePassService pass;
    private final QuestService quests;
    private final Predicate<Player> allowed;
    private final Map<UUID, Totals> started = new HashMap<>();
    private final Set<UUID> greeted = new HashSet<>();
    private final BukkitTask task;

    public ProgressReport(JavaPlugin plugin, PlotsManager plots, BattlePassService pass, QuestService quests, Predicate<Player> allowed) {
        key = new NamespacedKey(plugin, "plot_last_visit");
        this.plots = plots; this.pass = pass; this.quests = quests; this.allowed = allowed;
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 200L, 200L);
    }
    private void tick() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!allowed.test(p)) continue;
            var board = quests.board(p.getUniqueId());
            if (board == null) continue; // The first hour must start from real numbers.
            if (greeted.add(p.getUniqueId())) send(p, "Witaj z powrotem", returned(p));
            var before = started.get(p.getUniqueId());
            if (before != null && now - before.at() < HOUR) continue;
            var after = totals(p, board.account(), now);
            started.put(p.getUniqueId(), after);
            if (before != null) send(p, "Ostatnia godzina", hour(before, after));
        }
    }
    private Totals totals(Player p, pl.lokos.core.quests.QuestData.Account account, long now) {
        int orders = 0; long earned = 0;
        for (var stats : account.stats.values()) { orders += stats.completed; earned += stats.earned; }
        var plot = plots.memberPlot(p);
        return new Totals(now, orders, earned, pass.progress(p.getUniqueId()).points(), plot == null ? 0 : plots.score(plot),
                PlayerCareerStats.ores(p).values().stream().mapToLong(Long::longValue).sum(), p.getStatistic(Statistic.MOB_KILLS), plot == null ? null : plot.id());
    }
    /** Only what really grew; empty for somebody who did not play. */
    static List<String> hour(Totals a, Totals b) {
        var out = new ArrayList<String>();
        if (b.earned() > a.earned()) out.add("Zarobek na zleceniach: " + ChatCard.VALUE + EconomyManager.format(b.earned() - a.earned()) + " $" + (b.orders() > a.orders() ? ChatCard.TEXT + " (" + orders(b.orders() - a.orders()) + ")" : ""));
        if (b.pass() > a.pass()) {
            int from = BattlePassRules.level(a.pass()), to = BattlePassRules.level(b.pass());
            out.add("Karnet: " + ChatCard.VALUE + "+" + BattlePassRules.points(b.pass() - a.pass()) + " pkt" + (to > from ? ChatCard.TEXT + ", poziom " + ChatCard.VALUE + from + " → " + to
                    : to < BattlePassRules.LEVELS ? ChatCard.TEXT + ", do poziomu " + (to + 1) + " brakuje " + BattlePassRules.points(BattlePassRules.threshold(to + 1) - b.pass()) : ""));
        }
        if (b.plot() != null && b.plot().equals(a.plot()) && b.score() > a.score()) {
            int rank = PlotScore.rank(b.score());
            out.add("Działka: " + ChatCard.VALUE + "+" + (b.score() - a.score()) + " pkt" + (rank < PlotScore.RANKS.size() ? ChatCard.TEXT + ", do nowej rangi brakuje " + (PlotScore.RANKS.get(rank).from() - b.score()) : ""));
        }
        var work = new ArrayList<String>();
        if (b.ores() > a.ores()) work.add("wykopane rudy: " + ChatCard.VALUE + (b.ores() - a.ores()) + ChatCard.TEXT);
        if (b.mobs() > a.mobs()) work.add("pokonane moby: " + ChatCard.VALUE + (b.mobs() - a.mobs()) + ChatCard.TEXT);
        if (!work.isEmpty()) { String line = String.join(", ", work); out.add(Character.toUpperCase(line.charAt(0)) + line.substring(1)); }
        // One small thing is not a report.
        return out.size() < 2 ? List.of() : out;
    }
    private static String orders(int n) { return n == 1 ? "1 zlecenie" : n % 10 >= 2 && n % 10 <= 4 && (n % 100 < 12 || n % 100 > 14) ? n + " zlecenia" : n + " zleceń"; }

    static Mark mark(String plot, PlotIndustry industry, long now) {
        return new Mark(plot, now, industry.seller().marketCents() + industry.seller().serverCents(), industry.farm().total());
    }
    private Mark now(Player p) {
        var plot = plots.memberPlot(p);
        return plot == null ? null : mark(plot.id(), plots.state().meta(plot.id()).industry(), System.currentTimeMillis());
    }
    private List<String> returned(Player p) {
        var data = p.getPersistentDataContainer();
        String saved = data.get(key, PersistentDataType.STRING); var now = now(p);
        if (saved == null || now == null) return List.of();
        data.set(key, PersistentDataType.STRING, now.write());
        return returned(Mark.read(saved), now);
    }
    static List<String> returned(Mark before, Mark now) {
        if (before == null || !before.plot().equals(now.plot()) || now.at() - before.at() < AWAY) return List.of();
        var out = new ArrayList<String>();
        long money = now.money() - before.money(), harvest = now.harvest() - before.harvest();
        if (money > 0) out.add("AutoSprzedawca zarobił: " + ChatCard.VALUE + EconomyManager.format(money) + " $" + ChatCard.TEXT + ". Pieniądze są w skarbcu działki.");
        if (harvest > 0) out.add("Duszek Farmer zebrał: " + ChatCard.VALUE + EconomyManager.format(harvest * 100) + ChatCard.TEXT + " plonów");
        if (!out.isEmpty()) out.addFirst("Nie było Cię " + away(now.at() - before.at()) + ".");
        return out;
    }
    static String away(long millis) {
        long hours = millis / HOUR, days = hours / 24;
        return days == 1 ? "1 dzień" : days > 1 ? days + " dni" : hours > 0 ? hours + " h" : millis / 60_000 + " min";
    }
    private static void send(Player p, String title, List<String> lines) {
        if (lines.isEmpty()) return;
        var card = ChatCard.titled(title).accent(ChatCard.TIP);
        lines.forEach(card::line);
        p.sendMessage(card.build());
        CoreSounds.play(p, CoreSounds.PATH_STEP, .5f, 1f);
    }
    @EventHandler public void quit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        started.remove(p.getUniqueId()); greeted.remove(p.getUniqueId());
        var mark = now(p);
        if (mark != null) p.getPersistentDataContainer().set(key, PersistentDataType.STRING, mark.write());
    }
    @Override public void close() { task.cancel(); }
}
