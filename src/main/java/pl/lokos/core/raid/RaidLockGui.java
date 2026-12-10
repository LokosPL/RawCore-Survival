package pl.lokos.core.raid;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.ProfileGuiStyle;

/**
 * The lock the raider has to pick: a needle runs along a row and the raider latches each pin while it is inside the
 * green zone. Every pin is drawn at random on the server (start, direction, speed, zone), so there is nothing to
 * memorise or to copy from a recording. Pure presentation; the game state lives in {@link RaidService.Session}.
 */
final class RaidLockGui {
    private RaidLockGui() {}

    static final int TRACK_FIRST = 9;
    static final int INFO_SLOT = 4;
    static final int LATCH_SLOT = 22;
    static final int ABORT_SLOT = 26;

    static final class Holder implements InventoryHolder {
        final RaidService.Session session;
        Inventory inventory;

        Holder(RaidService.Session session) {
            this.session = session;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    /** True for the slots of the track and the latch button: every one of them tries to latch the pin. */
    static boolean latchSlot(int slot) {
        return slot == LATCH_SLOT || (slot >= TRACK_FIRST && slot < TRACK_FIRST + RaidRules.TRACK);
    }

    static float pitch(int pin, int pins) {
        return 0.7f + 0.8f * Math.min(1f, pin / (float) Math.max(1, pins - 1));
    }

    static Inventory open(Player player, RaidService.Session session) {
        Holder holder = new Holder(session);
        Inventory inventory = Bukkit.createInventory(holder, 27, Colors.guiTitle(GuiTheme.title("Zamek rdzenia")));
        holder.inventory = inventory;
        session.gui = holder;
        render(session);
        player.openInventory(inventory);
        return inventory;
    }

    /** Redraws the whole lock. */
    static void render(RaidService.Session session) {
        Holder holder = session.gui;
        if (holder == null || holder.inventory == null) return;
        Inventory inventory = holder.inventory;
        ProfileGuiStyle.fill(inventory);
        inventory.setItem(INFO_SLOT, info(session));
        inventory.setItem(LATCH_SLOT, GuiTheme.button(Material.LIME_CONCRETE, "&#89E5B0&lZATRZASK",
                "&7Kliknij, gdy wskaźnik jest w zielonej strefie.", "&7Pudło kosztuje życie."));
        inventory.setItem(ABORT_SLOT, GuiTheme.button(Material.BARRIER, "&#FF727FPrzerwij włamanie",
                "&7Zamknięcie okna też przerywa.", session.demo ? "&7To tylko test." : "&cKaucja przepada na rzecz właściciela."));
        renderTrack(session);
    }

    /** Redraws only the row with the needle (called every 2 ticks). */
    static void renderTrack(RaidService.Session s) {
        Holder holder = s.gui;
        if (holder == null || holder.inventory == null) return;
        for (int i = 0; i < RaidRules.TRACK; i++) {
            boolean zone = RaidRules.inZone(i, s.zoneStart, s.zoneWidth);
            boolean needle = i == s.needle;
            ItemStack item;
            if (needle) {
                item = GuiTheme.button(zone ? Material.LIME_CONCRETE : Material.WHITE_CONCRETE,
                        zone ? "&#89E5B0&l▼ TERAZ!" : "&f&l▼", "&7Kliknij ZATRZASK w zielonej strefie.");
                ItemMeta meta = item.getItemMeta();
                meta.setEnchantmentGlintOverride(true);
                item.setItemMeta(meta);
            } else if (zone) {
                item = GuiTheme.button(Material.LIME_STAINED_GLASS_PANE, "&#89E5B0Strefa", "&7Czekaj na wskaźnik.");
            } else {
                item = GuiTheme.button(Material.GRAY_STAINED_GLASS_PANE, "&8 ");
            }
            holder.inventory.setItem(TRACK_FIRST + i, item);
        }
    }

    private static ItemStack info(RaidService.Session s) {
        int pins = RaidRules.pins(s.guard);
        StringBuilder bar = new StringBuilder();
        for (int i = 0; i < pins; i++) bar.append(i < s.progress ? "&#89E5B0■" : "&#687A8C□");
        StringBuilder hearts = new StringBuilder();
        for (int i = 0; i < RaidRules.LIVES; i++) hearts.append(i < s.lives ? "&#FF727F❤" : "&#687A8C❤");
        return GuiTheme.button(Material.TRIPWIRE_HOOK, "&#FFE47AZamek • Strażnik " + s.guard + "/" + RaidRules.MAX_GUARD,
                "&#89E5B0Zatrzaskuj zapadki w zielonej strefie.",
                "&7Zapadki: " + bar,
                "&7Życia: " + hearts,
                "&7Pudło = życie mniej i nowa zapadka.",
                "&7Czas na całość: &f" + RaidRules.timeLimitSeconds(s.guard) + " s");
    }
}
