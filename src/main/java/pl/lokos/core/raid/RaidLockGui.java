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
 * The lock the raider has to pick: four coloured plates that flash a sequence, which must then be repeated.
 * Pure presentation; the game state lives in {@link RaidService.Session}.
 */
final class RaidLockGui {
    private RaidLockGui() {}

    static final int[] BUTTONS = {10, 12, 14, 16};
    static final int INFO_SLOT = 4;
    static final int ABORT_SLOT = 22;
    private static final Material[] DIM = {Material.RED_TERRACOTTA, Material.LIME_TERRACOTTA, Material.BLUE_TERRACOTTA, Material.YELLOW_TERRACOTTA};
    private static final Material[] LIT = {Material.RED_CONCRETE, Material.LIME_CONCRETE, Material.BLUE_CONCRETE, Material.YELLOW_CONCRETE};
    private static final String[] NAMES = {"&#FF727FCzerwony", "&#89E5B0Zielony", "&#70D6E8Niebieski", "&#FFE47AŻółty"};
    private static final float[] PITCH = {0.7f, 0.9f, 1.15f, 1.5f};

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

    static int colorAt(int slot) {
        for (int i = 0; i < BUTTONS.length; i++) if (BUTTONS[i] == slot) return i;
        return -1;
    }

    static float pitch(int color) {
        return PITCH[Math.max(0, Math.min(3, color))];
    }

    static Inventory open(Player player, RaidService.Session session) {
        Holder holder = new Holder(session);
        Inventory inventory = Bukkit.createInventory(holder, 27, Colors.guiTitle(GuiTheme.title("Zamek rdzenia")));
        holder.inventory = inventory;
        session.gui = holder;
        render(session, -1);
        player.openInventory(inventory);
        return inventory;
    }

    /** Redraws the whole lock; {@code lit} is the colour that glows right now (-1 = none). */
    static void render(RaidService.Session session, int lit) {
        Holder holder = session.gui;
        if (holder == null || holder.inventory == null) return;
        Inventory inventory = holder.inventory;
        ProfileGuiStyle.fill(inventory);
        for (int i = 0; i < BUTTONS.length; i++) {
            boolean glow = i == lit;
            ItemStack plate = GuiTheme.button(glow ? LIT[i] : DIM[i], (glow ? "&l▶ " : "") + NAMES[i],
                    session.phase == RaidService.Phase.INPUT ? "&7Kliknij w odpowiedniej kolejności." : "&7Zapamiętaj kolejność…");
            if (glow) {
                ItemMeta meta = plate.getItemMeta();
                meta.setEnchantmentGlintOverride(true);
                plate.setItemMeta(meta);
            }
            inventory.setItem(BUTTONS[i], plate);
        }
        inventory.setItem(INFO_SLOT, info(session));
        inventory.setItem(ABORT_SLOT, GuiTheme.button(Material.BARRIER, "&#FF727FPrzerwij włamanie",
                "&7Zamknięcie okna też przerywa.", "&cKaucja przepada na rzecz właściciela."));
    }

    private static ItemStack info(RaidService.Session s) {
        int length = s.sequence.length;
        StringBuilder bar = new StringBuilder();
        for (int i = 0; i < length; i++) bar.append(i < s.progress ? "&#89E5B0■" : "&#687A8C□");
        StringBuilder hearts = new StringBuilder();
        for (int i = 0; i < RaidRules.LIVES; i++) hearts.append(i < s.lives ? "&#FF727F❤" : "&#687A8C❤");
        String phase = switch (s.phase) {
            case SHOW -> "&#FFE47APatrz uważnie…";
            case INPUT -> "&#89E5B0Teraz Ty! Powtórz kolejność.";
        };
        return GuiTheme.button(Material.TRIPWIRE_HOOK, "&#FFE47AZamek • Strażnik " + s.guard + "/" + RaidRules.MAX_GUARD,
                phase,
                "&7Postęp: " + bar,
                "&7Życia: " + hearts,
                "&7Błąd = zamek powtarza kolejność.",
                "&7Czas na całość: &f" + RaidRules.timeLimitSeconds(s.guard) + " s");
    }
}
