package pl.lokos.core.raid;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.ProfileGuiStyle;
import pl.lokos.core.plots.PlotsState;
import pl.lokos.core.security.GuiInteractionPolicy;

import java.util.List;
import java.util.Map;

/**
 * /napad: the player-facing panel - how raids work, the state of the owner's guard and window (changed on the plot's upgrades
 * screen, not here) and the thieves' ranking.
 */
public final class RaidMenu implements Listener {
    private static final int GUARD = 11, WINDOW = 13, RULES = 15, LOCKPICK = 20, CHRONICLE = 22, RANKING = 24, CLOSE = 31;

    private static final class Holder implements InventoryHolder {
        Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private final JavaPlugin plugin;
    private final RaidService raids;

    public RaidMenu(JavaPlugin plugin, RaidService raids) {
        this.plugin = plugin;
        this.raids = raids;
    }

    public void open(Player player) {
        Holder holder = new Holder();
        Inventory inventory = Bukkit.createInventory(holder, 36, Colors.guiTitle(GuiTheme.title("Napady na magazyny")));
        holder.inventory = inventory;
        render(player, inventory);
        player.openInventory(inventory);
    }

    private void render(Player player, Inventory inventory) {
        ProfileGuiStyle.fill(inventory);
        long now = System.currentTimeMillis();
        PlotsState.Plot plot = raids.plots().memberPlot(player);
        if (plot != null) {
            RaidState.Plot raid = raids.state().plot(plot.id()).settled(now);
            int guard = raid.guard();
            int start = RaidRules.effectiveStart(raid, now);
            inventory.setItem(GUARD, GuiTheme.action(Material.SHIELD, "&#89E5BEStrażnik: poziom " + guard + "/" + RaidRules.MAX_GUARD,
                    "&7Łup z udanego napadu: &f" + RaidUpgradesPanel.percent(guard) + " &7surowców z magazynu",
                    "&7Zamek złodzieja: &f" + RaidRules.pins(guard) + " zapadek&7, strefa &f" + RaidRules.zoneWidth(guard) + "&7, &f" + RaidRules.timeLimitSeconds(guard) + " s",
                    RaidUpgradesPanel.rest(raid, now),
                    "&7Dziś okradziono ją: &f" + RaidRules.raidsToday(raid, now) + "/" + RaidRules.MAX_PER_PLOT_DAY,
                    "&8Wyższy poziom utrudnia włamanie.",
                    "&#70D6E8» Kliknij, aby otworzyć Ulepszenia działki."));
            inventory.setItem(WINDOW, GuiTheme.action(Material.CLOCK, "&#FFE47AOkno napadów: " + RaidRules.windowText(start),
                    "&7Tylko w tych godzinach (czas serwera)",
                    "&7ktoś może spróbować okraść Twój magazyn.",
                    "&8Odblokowanie i zmiana (raz na " + RaidRules.WINDOW_STEP + " h) kosztują surowce z magazynu.",
                    "&#70D6E8» Kliknij, aby otworzyć Ulepszenia działki."));
        } else {
            inventory.setItem(GUARD, GuiTheme.button(Material.SHIELD, "&#89E5BEStrażnik",
                    "&7Po założeniu działki wzmocnisz tu w panelu",
                    "&7działki zamek swojego rdzenia Pieczęciami Strażnika."));
            inventory.setItem(WINDOW, GuiTheme.button(Material.CLOCK, "&#FFE47AOkno napadów",
                    "&7Domyślnie: &f" + RaidRules.windowText(RaidRules.DEFAULT_START) + "&7. Właściciel albo zarządca może je zmienić w panelu działki."));
        }
        inventory.setItem(RULES, GuiTheme.button(Material.WRITABLE_BOOK, "&#70D6E8Jak działa napad?",
                "&7Stań na terenie &fcudzej&7 działki i kliknij prawym, trzymając wytrych.",
                "&7Zatrzaskuj zapadki, gdy wskaźnik jest w zielonej strefie.",
                "&7Sukces: zabierasz część &fmagazynu&7 (nie bloki!).",
                "&7Porażka: tracisz kaucję " + EconomyManager.format(RaidRules.BAIL_CENTS) + ".",
                "&7Okradziona działka odpoczywa &f" + RaidRules.restText() + "&7, najwyżej &f" + RaidRules.MAX_PER_PLOT_DAY + " &7napady dziennie.",
                "&7Drugi napad tego dnia zabiera &f" + RaidRules.repeatPercent(1) + "%&7, trzeci &f" + RaidRules.repeatPercent(2) + "%&7, czwarty &f" + RaidRules.repeatPercent(3) + "% &7łupu.",
                "&7Tę samą działkę spróbujesz okraść znowu po &f" + RaidRules.hours(RaidRules.SAME_TARGET_COOLDOWN) + "&7.",
                "&7Zostało Ci dziś włamań: &f" + RaidRules.attemptsLeft(raids.state().thief(player.getUniqueId().toString()), now) + "/" + RaidRules.MAX_ATTEMPTS_PER_THIEF_DAY + "&7. Nowe o północy.",
                "&7Po " + RaidRules.ALARM_AFTER_SECONDS + " s włącza się alarm u właścicieli.",
                "&7Nieudany wytrych się psuje."));
        inventory.setItem(LOCKPICK, GuiTheme.button(Material.CRAFTING_TABLE, "&#FF727FWytrych i Pieczęć",
                "&7Receptury: &f/crafting &7→ Działkowe.",
                "&7Wytrych: hak, żelazo, perła Endu, złoto.",
                "&7Pieczęć: obsydian, złoto i diament.",
                "&7Kaucja: &f" + EconomyManager.format(RaidRules.BAIL_CENTS) + " &7(wraca przy sukcesie)."));
        List<Map.Entry<String, RaidState.Thief>> top = raids.top(5);
        String[] lines = new String[Math.max(1, top.size()) + 1];
        lines[0] = "&7Ranking wg wartości łupu:";
        if (top.isEmpty()) lines[1] = "&8Jeszcze nikt nie próbował.";
        for (int i = 0; i < top.size(); i++) {
            RaidState.Thief thief = top.get(i).getValue();
            lines[i + 1] = "&f" + (i + 1) + ". " + (thief.name().isBlank() ? "?" : thief.name())
                    + " &7- udane: &f" + thief.wins() + "&7, nieudane: &f" + thief.fails();
        }
        inventory.setItem(RANKING, GuiTheme.button(Material.PLAYER_HEAD, "&#FFE47ANajlepsi włamywacze", lines));
        inventory.setItem(CHRONICLE, GuiTheme.button(Material.WRITTEN_BOOK, "&#C9A7FFOstatnie napady",
                chronicleLines(raids.chronicle(), now)));
        inventory.setItem(CLOSE, GuiTheme.action(Material.BARRIER, "&#FF727FZamknij"));
    }

    /** Newest raids first: who, whose storage, result and loot. */
    static String[] chronicleLines(List<RaidState.Chronicle> entries, long now) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add("&7Ostatnie napady na serwerze:");
        if (entries.isEmpty()) lines.add("&8Jeszcze nikt nie próbował.");
        for (int i = 0; i < Math.min(8, entries.size()); i++) {
            RaidState.Chronicle e = entries.get(i);
            String ago = ago(now - e.at());
            if (e.defended())
                lines.add("&#89E5B0🛡 &f" + e.owner() + " &7obronił się przed &f" + e.thief()
                        + (e.defender().isBlank() ? "" : " &8(złapał: &f" + e.defender() + "&8)") + " &8" + ago);
            else {
                String loot = e.loot().length() > 34 ? e.loot().substring(0, 33) + "…" : e.loot();
                lines.add("&#FF727F🔓 &f" + e.thief() + " &7okradł &f" + e.owner() + " &8" + ago);
                lines.add("   &7zabrał: &f" + loot);
            }
        }
        lines.add("");
        lines.add("&7Złap złodzieja na swojej działce: &f" + EconomyManager.format(RaidRules.DEFENSE_REWARD_CENTS) + " &7z jego kaucji.");
        return lines.toArray(String[]::new);
    }

    static String ago(long millis) {
        long minutes = Math.max(0, millis) / 60_000L;
        if (minutes < 1) return "przed chwilą";
        if (minutes < 60) return minutes + " min temu";
        long hours = minutes / 60;
        if (hours < 24) return hours + " h temu";
        return hours / 24 + " d temu";
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)
                || event.getClickedInventory() != event.getView().getTopInventory()
                || !GuiInteractionPolicy.action(event.getRawSlot(), event.getView().getTopInventory().getSize(), event.getClick(),
                event.getCursor() == null || event.getCursor().getType().isAir())) return;
        switch (event.getRawSlot()) {
            case GUARD, WINDOW -> {
                // the upgrades themselves live on the plot's upgrades screen
                PlotsState.Plot own = raids.plots().memberPlot(player);
                if (own != null) Bukkit.getScheduler().runTask(plugin, () -> raids.plots().show(player, own.id(), "upgrades"));
                return;
            }
            case CLOSE -> {
                Bukkit.getScheduler().runTask(plugin, () -> player.closeInventory());
                return;
            }
            default -> {
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Holder) event.setCancelled(true);
    }
}
