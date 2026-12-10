package pl.lokos.core.media;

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
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.helpers.ProfileGuiStyle;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.GuiInteractionPolicy;
import pl.lokos.core.vouchers.VoucherKind;
import pl.lokos.core.vouchers.VoucherService;

import java.util.*;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * /media. Everyone sees the requirements and perks (MediaInfo, same text as the Discord panel). A Media player also
 * opens the edition's giveaway pack and hands pieces to other online players. The pack never reaches the Media
 * player's own account: MediaRepository refuses the Media UUID as a target and the pool lives only in SQL.
 */
public final class MediaMenu implements Listener {
    private final JavaPlugin plugin;
    private final RankManager ranks;
    private final MediaRepository repo;
    private final VoucherService vouchers;
    private final Predicate<Player> allowed;
    /** Players hidden from the picker (incognito); wired from CosmeticService. */
    private Predicate<UUID> hidden = id -> false;
    private final Set<UUID> busy = Collections.synchronizedSet(new HashSet<>());

    public void setHidden(Predicate<UUID> value) { hidden = Objects.requireNonNull(value); }

    private static final class Menu implements InventoryHolder {
        final UUID owner;
        final Map<Integer, Runnable> actions = new HashMap<>();
        Inventory inv;
        Menu(UUID owner) { this.owner = owner; }
        @Override public Inventory getInventory() { return inv; }
    }

    public MediaMenu(JavaPlugin plugin, RankManager ranks, MediaRepository repo, VoucherService vouchers, Predicate<Player> allowed) {
        this.plugin = plugin;
        this.ranks = ranks;
        this.repo = repo;
        this.vouchers = vouchers;
        this.allowed = allowed;
    }

    /** Active Media rank in the cached snapshot (SQL re-checks it on every claim and gift). */
    public boolean media(Player p) {
        var grant = ranks.snapshot().grants().get(p.getUniqueId());
        return grant != null && grant.active(System.currentTimeMillis()) && "media".equalsIgnoreCase(grant.rank().strip());
    }

    private static void put(Menu m, int slot, ItemStack item, Runnable action) {
        m.inv.setItem(slot, item);
        if (action != null) m.actions.put(slot, action);
    }

    private static Material icon(MediaGift gift) {
        return switch (gift) {
            case PREMIUM_1D -> Material.PAPER;
            case PLUS_7D -> Material.NETHER_STAR;
            case KEY_ZWYKLA -> Material.TRIPWIRE_HOOK;
            case KEY_PREMIUM -> Material.GOLD_NUGGET;
            case KEY_SPECJALNA -> Material.ECHO_SHARD;
            case KEY_KOSMETYCZNA -> Material.AMETHYST_SHARD;
        };
    }

    /** Paragraphs wrapped to the tooltip width, each line in the given colour. */
    static String[] lines(String color, String... paragraphs) {
        List<String> out = new ArrayList<>();
        for (String paragraph : paragraphs) {
            if (paragraph.startsWith("&#")) { out.add(paragraph); continue; }
            StringBuilder line = new StringBuilder();
            for (String word : paragraph.split(" ")) {
                if (line.length() > 0 && line.length() + 1 + word.length() > 38) { out.add(color + line); line.setLength(0); }
                if (line.length() > 0) line.append(' ');
                line.append(word);
            }
            if (line.length() > 0) out.add(color + line);
        }
        return out.toArray(String[]::new);
    }

    private void main(Runnable task) {
        if (Bukkit.isPrimaryThread()) task.run();
        else Bukkit.getScheduler().runTask(plugin, task);
    }

    private static String reason(Throwable error) {
        Throwable cause = error;
        while (cause instanceof java.util.concurrent.CompletionException && cause.getCause() != null) cause = cause.getCause();
        return cause instanceof IllegalArgumentException ? cause.getMessage() : null;
    }

    public void open(Player p) {
        if (!allowed.test(p)) return;
        if (!media(p)) { draw(p, null); return; }
        repo.pool(p.getUniqueId()).whenComplete((pool, error) -> main(() -> {
            if (!p.isOnline()) return;
            if (error != null) {
                plugin.getLogger().log(Level.WARNING, "MEDIA: nie można odczytać pakietu " + p.getUniqueId(), error);
                Messages.error(p, "Nie udało się odczytać pakietu Media. Spróbuj za chwilę.");
                return;
            }
            draw(p, pool);
        }));
    }

    private void draw(Player p, MediaRepository.Pool pool) {
        Menu m = new Menu(p.getUniqueId());
        m.inv = Bukkit.createInventory(m, 54, Colors.guiTitle(GuiTheme.title(MediaInfo.TITLE)));
        ProfileGuiStyle.fill(m.inv);
        put(m, 4, GuiTheme.button(Material.SPYGLASS, "&#FF6EC7&lRANGA MEDIA",
                lines("&#BBC8D7", MediaInfo.INTRO, pool != null ? "&#89E5B0✔ Masz rangę Media." : "&#A8B7C9Rangę przyznaje administracja po zgłoszeniu.")), null);
        // Requirements side by side (for everyone without the rank); the rank's owner sees the perks there instead.
        if (pool == null) {
            put(m, 10, GuiTheme.button(Material.NOTE_BLOCK, "&#FF6EC7&lTIKTOK", lines("&#BBC8D7", MediaInfo.plain(MediaInfo.TIKTOK))), null);
            put(m, 12, GuiTheme.button(Material.JUKEBOX, "&#FF727F&lYOUTUBE", lines("&#BBC8D7", MediaInfo.plain(MediaInfo.YOUTUBE))), null);
            put(m, 14, GuiTheme.button(Material.WRITABLE_BOOK, "&#FFE47A&lPRZED ZGŁOSZENIEM", lines("&#BBC8D7", MediaInfo.plain(MediaInfo.BEFORE))), null);
            put(m, 16, GuiTheme.button(Material.BELL, "&#70D6E8&lJAK SIĘ ZGŁOSIĆ", lines("&#BBC8D7", MediaInfo.plain(MediaInfo.NEXT))), null);
        }
        // What the rank gives: one card per benefit, the same width as the rows of /rangi.
        int[] perkSlots = pool == null ? new int[] {28, 30, 32, 34} : new int[] {10, 12, 14, 16};
        Material[] perkIcons = {Material.NETHER_STAR, Material.NAME_TAG, Material.CHEST, Material.SHIELD};
        String[] perkTitles = {"&#C78BFA&lWSZYSTKO Z PREMIUM PLUS", "&#FFE47A&lLINKI NA CZACIE", "&#89E5B0&lPAKIET DLA WIDZÓW", "&#FF9E7A&lTYLKO DLA INNYCH"};
        for (int i = 0; i < MediaInfo.PERKS.size() && i < perkSlots.length; i++)
            put(m, perkSlots[i], GuiTheme.button(perkIcons[i], perkTitles[i], lines("&#BBC8D7", MediaInfo.plain(MediaInfo.PERKS.get(i)))), null);
        if (pool == null) {
            put(m, 49, GuiTheme.action(Material.EMERALD, "&#89E5B0&lZGŁOŚ SIĘ NA DISCORDZIE",
                    "&#BBC8D7Te same wymagania są na kanale 🎥・wymagania.",
                    "&#A8B7C9Otwórz Centrum pomocy i wybierz „Media”.",
                    "&#D4AF37▶ Kliknij, aby otworzyć centrum Discord."), () -> { p.closeInventory(); p.performCommand("discord"); });
        } else if (!pool.claimed()) {
            put(m, 31, GuiTheme.action(Material.CHEST, "&#89E5B0&lODBIERZ PAKIET EDYCJI",
                    "&#BBC8D7Pakiet do rozdania widzom, raz na edycję.",
                    "&#A8B7C9Trafia do puli /media, nie do Twojego konta.",
                    "&#D4AF37▶ Kliknij, aby odebrać pakiet."), () -> claim(p));
        } else {
            int[] slots = {28, 29, 30, 32, 33, 34};
            MediaGift[] gifts = MediaGift.values();
            for (int i = 0; i < gifts.length; i++) {
                MediaGift gift = gifts[i];
                int left = pool.left().getOrDefault(gift, 0);
                ItemStack item = GuiTheme.action(icon(gift), (left > 0 ? "&#FFD166" : "&#687A8C") + gift.title(),
                        "&#BBC8D7Zostało: " + left + " z " + gift.amount() + ".",
                        gift == MediaGift.PLUS_7D ? "&#A8B7C9Gracz dostaje 7 dni Premium Plus od razu." :
                                gift == MediaGift.PREMIUM_1D ? "&#A8B7C9Gracz dostaje voucher do /vouchery." : "&#A8B7C9Klucz trafia do /odbierz gracza.",
                        "&#A8B7C9Tylko dla innych graczy.",
                        left > 0 ? "&#D4AF37▶ Kliknij, aby wybrać gracza." : "");
                item.setAmount(Math.max(1, Math.min(64, left)));
                put(m, slots[i], item, left > 0 ? () -> pick(p, gift, 0) : null);
            }
            put(m, 49, GuiTheme.button(Material.CLOCK, "&#A8B7C9Pakiet odebrany",
                    "&#A8B7C9Nowy pakiet przyjdzie w następnej edycji.",
                    "&#A8B7C9Każde rozdanie jest zapisywane."), null);
        }
        p.openInventory(m.inv);
        pl.lokos.core.gui.GuiSoundService.play(p, pl.lokos.core.gui.GuiSoundService.Cue.OPEN);
    }

    private void claim(Player p) {
        if (!busy.add(p.getUniqueId())) return;
        repo.claimKit(p.getUniqueId()).whenComplete((done, error) -> main(() -> {
            busy.remove(p.getUniqueId());
            if (!p.isOnline()) return;
            if (error != null) {
                String why = reason(error);
                if (why == null) plugin.getLogger().log(Level.WARNING, "MEDIA: odbiór pakietu " + p.getUniqueId(), error);
                Messages.error(p, why != null ? why : "Nie udało się odebrać pakietu. Spróbuj za chwilę.");
                return;
            }
            Messages.success(p, "Pakiet Media odebrany. Rozdawaj go widzom w /media.");
            open(p);
        }));
    }

    private void pick(Player p, MediaGift gift, int page) {
        List<Player> targets = Bukkit.getOnlinePlayers().stream()
                .filter(t -> !t.getUniqueId().equals(p.getUniqueId()) && p.canSee(t) && !hidden.test(t.getUniqueId()))
                .sorted(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER))
                .map(t -> (Player) t).toList();
        int pages = Math.max(1, (targets.size() + 44) / 45);
        int current = Math.max(0, Math.min(page, pages - 1));
        Menu m = new Menu(p.getUniqueId());
        m.inv = Bukkit.createInventory(m, 54, Colors.guiTitle(GuiTheme.title("Komu dać: " + gift.title())));
        for (int i = 0; i < 45 && current * 45 + i < targets.size(); i++) {
            Player target = targets.get(current * 45 + i);
            UUID id = target.getUniqueId();
            String name = target.getName();
            put(m, i, GuiTheme.playerHead(id, "&#FFE47A" + name, "&#BBC8D7Dostanie: " + gift.title() + ".",
                    "&#D4AF37▶ Kliknij, aby dać."), () -> give(p, id, name, gift));
        }
        if (targets.isEmpty())
            put(m, 22, GuiTheme.button(Material.BARRIER, "&#FF727FBrak graczy", "&#A8B7C9Nikogo innego nie ma teraz online."), null);
        ProfileGuiStyle.fillEmpty(m.inv);
        put(m, 49, GuiTheme.back("Wróć do /media"), () -> open(p));
        if (current > 0) put(m, 45, GuiTheme.action(Material.ARROW, "&#BBC8D7Poprzednia strona"), () -> pick(p, gift, current - 1));
        if (current + 1 < pages) put(m, 53, GuiTheme.action(Material.ARROW, "&#BBC8D7Następna strona"), () -> pick(p, gift, current + 1));
        p.openInventory(m.inv);
    }

    private void give(Player p, UUID target, String targetName, MediaGift gift) {
        if (!busy.add(p.getUniqueId())) return;
        UUID media = p.getUniqueId();
        repo.give(media, target, gift).thenCompose(giftId -> {
            if (gift == MediaGift.PREMIUM_1D)
                return vouchers.give(target, UUID.randomUUID(), VoucherKind.PREMIUM_1D, 0, "MEDIA", p.getName())
                        .handle((ok, error) -> ok != null && ok && error == null)
                        .thenCompose(ok -> ok ? java.util.concurrent.CompletableFuture.completedFuture(true)
                                : repo.refund(media, gift, giftId).thenApply(v -> false));
            if (gift == MediaGift.PLUS_7D) return ranks.refresh().handle((v, error) -> true);
            return java.util.concurrent.CompletableFuture.completedFuture(true);
        }).whenComplete((delivered, error) -> main(() -> {
            busy.remove(media);
            if (error != null) {
                String why = reason(error);
                if (why == null) plugin.getLogger().log(Level.WARNING, "MEDIA: rozdanie " + gift.id() + " " + media + " -> " + target, error);
                if (p.isOnline()) Messages.error(p, why != null ? why : "Nie udało się przekazać nagrody. Spróbuj za chwilę.");
                return;
            }
            if (!Boolean.TRUE.equals(delivered)) {
                if (p.isOnline()) Messages.error(p, "Nie udało się wydać vouchera. Wrócił do Twojej puli.");
                return;
            }
            if (p.isOnline()) {
                Messages.success(p, "Przekazano " + gift.title() + " graczowi " + targetName + ".");
                open(p);
            }
            Player receiver = Bukkit.getPlayer(target);
            if (receiver != null) {
                String where = gift == MediaGift.PLUS_7D ? "Ranga działa już teraz."
                        : gift == MediaGift.PREMIUM_1D ? "Znajdziesz go w /vouchery." : "Odbierz go w /odbierz.";
                Messages.success(receiver, p.getName() + " (Media) dał Ci: " + gift.title() + ". " + where);
            }
        }));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Menu m)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || !m.owner.equals(p.getUniqueId()) || e.getClickedInventory() != m.inv
                || !GuiInteractionPolicy.action(e.getRawSlot(), m.inv.getSize(), e.getClick(), e.getCursor() == null || e.getCursor().getType().isAir()))
            return;
        Runnable action = m.actions.get(e.getRawSlot());
        if (action == null) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline() || p.getOpenInventory().getTopInventory() != m.inv || !allowed.test(p)) return;
            action.run();
        });
    }

    @EventHandler
    public void drag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }
}
