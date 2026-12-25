package pl.lokos.core.raid;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.plots.PlotsState;

/**
 * The raid upgrades live on the plot's upgrades screen (/dzialka → Ulepszenia) next to the other upgrades of the base:
 * the Strażnik (guard) of the core lock and the raid window. /napad only explains the rules and shows the ranking.
 */
public final class RaidUpgradesPanel implements PlotsManager.RaidUpgrades {
    private final RaidService raids;

    public RaidUpgradesPanel(RaidService raids) {
        this.raids = raids;
    }

    @Override
    public ItemStack guardIcon(Player viewer, PlotsState.Plot plot) {
        long now = System.currentTimeMillis();
        RaidState.Plot raid = raids.state().plot(plot.id()).settled(now);
        int guard = raid.guard();
        boolean owner = plot.manager(viewer.getUniqueId());
        String next = guard >= RaidRules.MAX_GUARD ? "&#89E5B0Masz już najwyższy poziom."
                : "&#E8EEF6Koszt: &#FFE47A" + RaidRules.sealsFor(guard + 1) + " Pieczęci Strażnika"
                + (owner ? " &#BBC8D7(masz " + raids.count(viewer, "raid_guard_seal") + ")" : "");
        return GuiTheme.action(Material.SHIELD, "&#89E5B0Strażnik zamka: poziom " + guard + "/" + RaidRules.MAX_GUARD,
                "&#BBC8D7Złodziej zabierze najwyżej &#FFE47A" + percent(guard) + " &#BBC8D7surowców" + (guard >= RaidRules.MAX_GUARD ? "" : " &#89E5B0→ " + percent(guard + 1)),
                "&#BBC8D7Otwarcie zamka: &#FFE47A" + RaidRules.pins(guard) + " zapadek w " + RaidRules.timeLimitSeconds(guard) + " s",
                next,
                rest(raid, now),
                owner ? "&#70D6E8Kliknij, aby ulepszyć. Pieczęć zrobisz w /crafting" : "&#FF727FUlepsza właściciel albo zarządca.");
    }

    @Override
    public ItemStack windowIcon(Player viewer, PlotsState.Plot plot) {
        long now = System.currentTimeMillis();
        RaidState.Plot raid = raids.state().plot(plot.id()).settled(now);
        int start = RaidRules.effectiveStart(raid, now);
        boolean owner = plot.manager(viewer.getUniqueId());
        String pending = raid.pendingStart() != 0
                ? "&7Zmiana na &f" + RaidRules.windowText(raid.pendingStart()) + " &7za " + RaidRules.hours(Math.max(0, raid.pendingAt() - now))
                : "&#BBC8D7Zmiana działa po 24 godzinach.";
        int next = RaidRules.nextPreset(raid.pendingStart() != 0 ? raid.pendingStart() : start);
        if (!raid.windowUnlocked()) {
            return GuiTheme.action(Material.CLOCK, "&#FFE47AGodziny napadów: " + RaidRules.windowText(start),
                    "&#BBC8D7Tylko w tych godzinach ktoś może",
                    "&#BBC8D7próbować okraść Wasz magazyn.",
                    "&#BBC8D7Wybierz porę, gdy ekipa gra. Najpierw odblokuj zmianę.",
                    "&#E8EEF6Koszt odblokowania: &#FFE47A" + PlotsManager.costText(RaidRules.WINDOW_UNLOCK_COST),
                    "&#E8EEF6Potem zmiana o " + RaidRules.WINDOW_STEP + " h: &#FFE47A"
                            + PlotsManager.costText(RaidRules.WINDOW_MOVE_COST),
                    stockLine(plot, RaidRules.WINDOW_UNLOCK_COST),
                    owner ? "&#70D6E8Kliknij, aby odblokować" : "&#FF727FOdblokowuje właściciel albo zarządca.");
        }
        return GuiTheme.action(Material.CLOCK, "&#FFE47AGodziny napadów: " + RaidRules.windowText(start),
                "&#BBC8D7Tylko w tych godzinach ktoś może",
                "&#BBC8D7próbować okraść Wasz magazyn.",
                pending,
                "&#E8EEF6Po zmianie: &#FFE47A" + RaidRules.windowText(next) + "",
                "&#E8EEF6Koszt: &#FFE47A" + PlotsManager.costText(RaidRules.WINDOW_MOVE_COST),
                stockLine(plot, RaidRules.WINDOW_MOVE_COST),
                owner ? "&#70D6E8Kliknij, aby zmienić" : "&#FF727FZmienia właściciel albo zarządca.");
    }

    /** "Magazyn: wystarczy" or what is missing, so the owner knows before clicking. */
    static String stockLine(PlotsState.Plot plot, java.util.Map<String, Integer> cost) {
        java.util.Map<String, Integer> missing = new java.util.LinkedHashMap<>();
        for (var entry : cost.entrySet()) {
            int have = PlotsManager.stock(plot, entry.getKey());
            if (have < entry.getValue()) missing.put(entry.getKey(), entry.getValue() - have);
        }
        return missing.isEmpty() ? "&#89E5B0Masz wystarczająco surowców."
                : "&#FF727FBrakuje w magazynie: &f" + PlotsManager.costText(missing);
    }

    @Override
    public String hologramLine(PlotsState.Plot plot, long now) {
        return RaidRules.hologramLine(plot.protectedUntil(), raids.state().plot(plot.id()), now);
    }

    @Override
    public void upgradeGuard(Player player, PlotsState.Plot plot) {
        raids.upgrade(player, plot);
    }

    @Override
    public void changeWindow(Player player, PlotsState.Plot plot) {
        raids.changeWindow(player, plot);
    }

    /** Cooldown after a successful raid, as a lore line. */
    static String rest(RaidState.Plot raid, long now) {
        long left = raid.lastRaid() == 0 ? 0 : RaidRules.PLOT_COOLDOWN - (now - raid.lastRaid());
        return left > 0 && now >= raid.lastRaid()
                ? "&#FF727FPo napadzie odpoczywasz jeszcze &f" + RaidRules.hours(left) + "&#FF727F - nikt Cię nie okradnie."
                : "&7Po napadzie odpoczywa &f" + RaidRules.restText() + "&7. Najwyżej &f" + RaidRules.MAX_PER_PLOT_DAY + " &7napady dziennie, każdy zabiera mniej.";
    }

    static String percent(int guard) {
        return (int) Math.round(RaidRules.rate(guard) * 100) + "%";
    }
}
