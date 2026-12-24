package pl.lokos.core.goals;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.plots.PlotIndustry;
import pl.lokos.core.plots.PlotsManager;

/** What the plot did while the player was away. The counters from his last visit are kept with his own saved data. */
public final class ReturnReport implements Listener {
    static final long SHORTEST = 30 * 60_000L;
    /** Lifetime totals of one plot at one moment. */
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
    public ReturnReport(JavaPlugin plugin, PlotsManager plots) { key = new NamespacedKey(plugin, "plot_last_visit"); this.plots = plots; }

    static Mark mark(String plot, PlotIndustry industry, long now) {
        return new Mark(plot, now, industry.seller().marketCents() + industry.seller().serverCents(), industry.farm().total());
    }
    private Mark now(Player p) {
        var plot = plots.memberPlot(p);
        return plot == null ? null : mark(plot.id(), plots.state().meta(plot.id()).industry(), System.currentTimeMillis());
    }
    @EventHandler public void quit(PlayerQuitEvent event) {
        var mark = now(event.getPlayer());
        if (mark != null) event.getPlayer().getPersistentDataContainer().set(key, PersistentDataType.STRING, mark.write());
    }
    /** Empty when nothing was earned, the absence was short or the player changed his plot. Each visit is reported once. */
    public List<String> lines(Player p) {
        var data = p.getPersistentDataContainer();
        String saved = data.get(key, PersistentDataType.STRING);
        if (saved == null) return List.of();
        var now = now(p);
        if (now == null) return List.of();
        data.set(key, PersistentDataType.STRING, now.write());
        return lines(Mark.read(saved), now);
    }
    static List<String> lines(Mark before, Mark now) {
        if (before == null || !before.plot().equals(now.plot()) || now.at() - before.at() < SHORTEST) return List.of();
        var out = new ArrayList<String>();
        long money = now.money() - before.money(), harvest = now.harvest() - before.harvest();
        if (money > 0) out.add("AutoSprzedawca zarobił: &#FFE47A" + EconomyManager.format(money) + " $ &#BBC8D7(czekają w skarbcu działki)");
        if (harvest > 0) out.add("Duszek Farmer zebrał: &#FFE47A" + EconomyManager.format(harvest * 100) + " plonów");
        if (!out.isEmpty()) out.addFirst("Nie było Cię " + away(now.at() - before.at()) + ".");
        return out;
    }
    static String away(long millis) {
        long hours = millis / 3_600_000, days = hours / 24;
        return days == 1 ? "1 dzień" : days > 1 ? days + " dni" : hours > 0 ? hours + " h" : millis / 60_000 + " min";
    }
}
