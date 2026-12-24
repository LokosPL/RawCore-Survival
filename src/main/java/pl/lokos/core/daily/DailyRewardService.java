package pl.lokos.core.daily;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.gui.GuiSoundService;
import pl.lokos.core.helpers.*;
import pl.lokos.core.security.GuiInteractionPolicy;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.logging.Level;

/** Read-only calendar UI. Only a fresh SQL transaction may queue a reward. */
public final class DailyRewardService implements Listener, AutoCloseable {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
            .withZone(ZoneId.of("Europe/Warsaw"));
    private static final class View implements InventoryHolder {
        final UUID player;
        DailyRewardRepository.Snapshot snapshot;
        Inventory inventory;
        boolean refreshing;
        View(UUID player, DailyRewardRepository.Snapshot snapshot) { this.player = player; this.snapshot = snapshot; }
        @Override public Inventory getInventory() { return inventory; }
    }
    private final JavaPlugin plugin;
    private final DailyRewardRepository repository;
    private final EconomyManager economy;
    private final Predicate<Player> access;
    private final Set<UUID> busy = new HashSet<>(), opening = new HashSet<>();
    private final BukkitTask ticker;
    private Consumer<Player> inbox = p -> {};
    private boolean closed;

    public DailyRewardService(JavaPlugin plugin, DailyRewardRepository repository,
                              EconomyManager economy, Predicate<Player> access) {
        this.plugin = Objects.requireNonNull(plugin); this.repository = Objects.requireNonNull(repository);
        this.economy = Objects.requireNonNull(economy); this.access = Objects.requireNonNull(access);
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
        Bukkit.getScheduler().runTaskTimer(plugin, this::mailboxSweep, 3000L, 36000L);
    }
    public CompletableFuture<Void> ready() { return repository.ready(); }
    public void setInbox(Consumer<Player> inbox) { this.inbox = Objects.requireNonNull(inbox); }
    private pl.lokos.core.mailbox.MailboxService mailbox;
    /** The mailbox gets a message when a day's reward is waiting (it stays valid for 24 hours). */
    public void setMailbox(pl.lokos.core.mailbox.MailboxService mailbox) { this.mailbox = mailbox; }
    private void remind(Player player, DailyRewardRepository.Snapshot snapshot, int day, boolean loud) {
        if (mailbox == null) return;
        long now = System.currentTimeMillis();
        long closes = DailyRewardRules.opens(snapshot.firstSeen(), snapshot.cycle(), day) + 24L * 3_600_000L;
        var draft = new pl.lokos.core.mailbox.MailboxEntry.Draft(pl.lokos.core.mailbox.MailboxEntry.Kind.REWARD,
                "daily:" + snapshot.cycle() + ":" + day, "Nagroda dzienna czeka: dzień " + day,
                "Codzienna nagroda za dzień " + day + " jest gotowa do odebrania. Masz na to 24 godziny od jej otwarcia, potem przepada. Otwórz kalendarz komendą /codzienne.",
                "/codzienne", 0, closes > now ? closes : now + 3_600_000L);
        if (loud) mailbox.notify(player.getUniqueId(), draft); else mailbox.store(player.getUniqueId(), draft);
    }
    /** About twice an hour: a reward that opened while the player is online also reaches the mailbox. */
    private void mailboxSweep() {
        if (closed || mailbox == null) return;
        for (Player player : java.util.List.copyOf(Bukkit.getOnlinePlayers())) {
            if (!allowed(player)) continue;
            repository.load(player.getUniqueId()).whenComplete((snapshot, error) -> main(() -> {
                if (error != null || !allowed(player)) return;
                int day = available(snapshot, System.currentTimeMillis());
                if (day > 0) remind(player, snapshot, day, true);
            }));
        }
    }
    private boolean allowed(Player p) {
        return !closed && p != null && p.isOnline() && !p.isDead()
                && Bukkit.getPlayer(p.getUniqueId()) == p && access.test(p);
    }
    private void main(Runnable run) { if (!closed && plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin, run); }
    /** The first authenticated gameplay entry starts the one-time clock, even if the menu is never opened. */
    public void authenticated(Player player) {
        if (!allowed(player)) return;
        repository.load(player.getUniqueId()).whenComplete((snapshot, error) -> main(() -> {
            if (!allowed(player)) return;
            if (error != null) { failure(player, "Nie uruchomiono zegara nagród dziennych.", error); return; }
            int day = available(snapshot, System.currentTimeMillis());
            if (day > 0) {
                Messages.info(player, "Czeka na Ciebie nagroda za dzień " + day + ". Otwórz /codzienne lub porozmawiaj z NPC.");
                remind(player, snapshot, day, false);
            }
        }));
    }
    private java.util.function.Consumer<Player> goals;
    public void setGoals(java.util.function.Consumer<Player> opener) { goals = opener; }
    public void open(Player player) {
        if (!allowed(player) || !opening.add(player.getUniqueId())) return;
        Inventory previous = player.getOpenInventory().getTopInventory();
        repository.load(player.getUniqueId()).whenComplete((snapshot, error) -> main(() -> {
            opening.remove(player.getUniqueId());
            if (!allowed(player) || player.getOpenInventory().getTopInventory() != previous) return;
            if (error != null) { failure(player, "Nie odczytano codziennych nagród. Spróbuj ponownie.", error); return; }
            View view = new View(player.getUniqueId(), snapshot);
            view.inventory = Bukkit.createInventory(view, 54, Colors.guiTitle(ProfileGuiStyle.title("Codzienne nagrody", "31 dni")));
            ProfileGuiStyle.fill(view.inventory);
            paint(view, System.currentTimeMillis());
            player.openInventory(view.inventory);
            GuiSoundService.play(player, GuiSoundService.Cue.OPEN);
        }));
    }
    public static int slot(int day) {
        if (day < 1 || day > 31) throw new IllegalArgumentException("Dzień: 1–31.");
        return day <= 27 ? day + 8 : day + 10;
    }
    private static int available(DailyRewardRepository.Snapshot snapshot, long now) {
        for (int day = 1; day <= 31; day++) if (snapshot.status(day, now) == DailyRewardRules.Status.AVAILABLE) return day;
        return 0;
    }
    private ItemStack icon(Material material, int count, String title, boolean glow, List<String> lore) {
        ItemStack stack = new ItemStack(material, count);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(GuiTheme.text(title));
        meta.lore(GuiLore.components(lore.stream().map(Colors::color).toList()));
        meta.setEnchantmentGlintOverride(glow);
        stack.setItemMeta(meta); return stack;
    }
    private void paint(View view, long now) {
        var state = view.snapshot;
        long first = DailyRewardRules.opens(state.firstSeen(), state.cycle(), 1);
        view.inventory.setItem(4, icon(Material.CLOCK, 1, "&#89E5B0&lCODZIENNE NAGRODY", false, List.of(
                "&#BFC9D6Twój osobisty kalendarz na 31 dni.",
                "&#93A5B5Dzień 1 jest dostępny od pierwszego wejścia.",
                "&#93A5B5Każda nagroda czeka przez kolejne 24 godziny.",
                "", "&#BFC9D6Cykl: &#9CF2FF" + (state.cycle() + 1),
                "&#BFC9D6Zapisane nagrody: &#89E5B0" + Long.bitCount(state.claimed()) + "/31",
                "&#93A5B5Czas płynie również, gdy jesteś offline.",
                "&#93A5B5Po 31 dniach rozpoczyna się następny cykl.")));
        for (int day = 1; day <= 31; day++) {
            var reward = DailyRewardCatalog.get(day);
            var status = state.status(day, now);
            long opens = DailyRewardRules.opens(state.firstSeen(), state.cycle(), day);
            String color = switch (status) {
                case CLAIMED -> "&#89E5B0"; case AVAILABLE -> "&#9CF2FF";
                case MISSED -> "&#FF6B7C"; case LOCKED -> "&#93A5B5";
            };
            String label = switch (status) {
                case CLAIMED -> "ODEBRANO"; case AVAILABLE -> "DO ODBIORU";
                case MISSED -> "PRZEPADŁO"; case LOCKED -> "ZABLOKOWANE";
            };
            Material material = switch (status) {
                case CLAIMED -> Material.MINECART; case MISSED -> Material.TNT_MINECART;
                default -> Material.CHEST_MINECART;
            };
            List<String> lore = new ArrayList<>();
            lore.add("&#BFC9D6Nagrody:");
            for (var part : reward.rewards()) {
                switch (part.kind()) {
                    case MONEY -> lore.add("&#FFD68A" + EconomyManager.format(part.cents()) + " $ &#BFC9D6waluty survival • na saldo");
                    case WALLET -> {
                        if (state.walletBonusClaimed()) lore.add("&#93A5B55,00 zł ItemShop • bonus już wykorzystany");
                        else {
                            lore.add("&#E7B3FF5,00 zł do ItemShopu • na saldo");
                            lore.add("&#93A5B5Jednorazowo na gracza, również między cyklami.");
                        }
                    }
                    default -> lore.add("&#E8EFF7" + part.label() + " &#89E5B0×" + part.amount() + " &#93A5B5• /odbierz");
                }
            }
            lore.add("");
            switch (status) {
                case CLAIMED -> {
                    lore.add("&#89E5B0Nagrody za ten dzień zostały przyznane.");
                    lore.add("&#93A5B5Pieniądze na saldo, przedmioty i klucze do /odbierz.");
                }
                case MISSED -> {
                    lore.add("&#FF6B7CNie odebrano w ciągu 24 godzin.");
                    lore.add("&#93A5B5Jutro czeka kolejna nagroda.");
                }
                case LOCKED -> {
                    lore.add("&#BFC9D6Dostępna za: &#9CF2FF" + DailyRewardRules.remaining(opens - now));
                    lore.add("&#93A5B5Od " + DATE.format(Instant.ofEpochMilli(opens)) + ".");
                }
                case AVAILABLE -> {
                    lore.add("&#BFC9D6Pozostało: &#FFD68A" + DailyRewardRules.remaining(opens + DailyRewardRules.DAY - now));
                    lore.add("&#9CF2FFKliknij świecący wagonik, aby odebrać pakiet.");
                    lore.add("&#93A5B5Pieniądze na saldo, przedmioty i klucze do /odbierz.");
                }
            }
            view.inventory.setItem(slot(day), icon(material, day, color + "&lDZIEŃ " + day + " &#687A8C» " + color + label,
                    status == DailyRewardRules.Status.AVAILABLE, lore));
        }
        view.inventory.setItem(45, icon(Material.BOOK, 1, "&#89E5B0Jak to działa?", false, List.of(
                "&#BFC9D6Pusty wagonik — nagroda odebrana.", "&#FF6B7CWagonik z TNT — pominięty dzień.",
                "&#9CF2FFWagonik ze skrzynią — nagroda czeka.", "&#93A5B5Odbierasz tylko aktualny dzień.",
                "&#93A5B5Pominięcie nie zeruje kolejnych dni.")));
        if (goals != null) view.inventory.setItem(47, icon(Material.NETHER_STAR, 1, "&#FFE47AZadania dnia i cele", false, List.of(
                "&#BFC9D6Trzy zadania dziennie i osiągnięcia.", "&#BFC9D6Nagrody: pieniądze, punkty karnetu i klucze.", "&#9CF2FFKliknij, aby otworzyć.")));
        view.inventory.setItem(49, icon(Material.ENDER_CHEST, 1, "&#89E5B0&lTWÓJ MAGAZYN • /odbierz", false, List.of(
                "&#BFC9D6Przedmioty i klucze czekają w magazynie.",
                "&#BFC9D6Pieniądze i ItemShop dopisuje kliknięcie wagonika.",
                "&#93A5B5Pełny ekwipunek nie powoduje utraty nagrody.", "&#9CF2FFKliknij, aby otworzyć.")));
        long next = first;
        if (now >= first) next = first + ((now - first) / DailyRewardRules.DAY + 1) * DailyRewardRules.DAY;
        view.inventory.setItem(53, icon(Material.SUNFLOWER, 1, "&#FFD68ANastępna nagroda", false, List.of(
                "&#BFC9D6Odblokowanie za: &#9CF2FF" + DailyRewardRules.remaining(next - now),
                "&#93A5B5Licznik odświeża się automatycznie.", "&#93A5B5Menu zamykasz klawiszem ESC.")));
    }
    private void refresh(Player p, View view) {
        if (view.refreshing) return;
        view.refreshing = true;
        repository.load(p.getUniqueId()).whenComplete((snapshot, error) -> main(() -> {
            view.refreshing = false;
            if (!allowed(p) || p.getOpenInventory().getTopInventory().getHolder() != view) return;
            if (error != null) { failure(p, "Nie odświeżono kalendarza. Nagrody są nadal zapisane.", error); return; }
            view.snapshot = snapshot; paint(view, System.currentTimeMillis());
        }));
    }
    private void tick() {
        if (closed) return;
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!(p.getOpenInventory().getTopInventory().getHolder() instanceof View view)) continue;
            if (!allowed(p)) { p.closeInventory(); continue; }
            if (DailyRewardRules.cycle(view.snapshot.firstSeen(), now) != view.snapshot.cycle()) refresh(p, view);
            else paint(view, now);
        }
    }
    @EventHandler public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof View view)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player p) || !view.player.equals(p.getUniqueId()) || !allowed(p)
                || !GuiInteractionPolicy.action(event.getRawSlot(), 54, event.getClick(), event.getCursor() == null || event.getCursor().getType().isAir())) return;
        int slot = event.getRawSlot();
        main(() -> {
            if (!allowed(p) || p.getOpenInventory().getTopInventory().getHolder() != view) return;
            if (slot == 49) { inbox.accept(p); return; }
            if (slot == 47 && goals != null) { goals.accept(p); return; }
            for (int day = 1; day <= 31; day++) if (slot(day) == slot) { claim(p, view, day); return; }
        });
    }
    private void claim(Player p, View view, int day) {
        if (!busy.add(p.getUniqueId())) return;
        if (view.snapshot.status(day, System.currentTimeMillis()) != DailyRewardRules.Status.AVAILABLE) {
            busy.remove(p.getUniqueId()); GuiSoundService.play(p, GuiSoundService.Cue.DENIED); refresh(p, view); return;
        }
        var reward = DailyRewardCatalog.get(day);
        UUID player = p.getUniqueId(); String name = p.getName(); long cycle = view.snapshot.cycle();
        CompletableFuture<DailyRewardRepository.Claim> pending;
        try {
            List<byte[]> payloads = reward.items().stream().map(part -> new ItemStack(
                    Objects.requireNonNull(Material.getMaterial(part.material())), part.amount()).serializeAsBytes()).toList();
            pending = repository.load(player).thenCompose(fresh -> {
                if (fresh.cycle() != cycle) return CompletableFuture.failedFuture(new IllegalStateException("Nowy cykl. Odśwież kalendarz."));
                if (fresh.status(day, System.currentTimeMillis()) == DailyRewardRules.Status.CLAIMED)
                    return CompletableFuture.completedFuture(new DailyRewardRepository.Claim(fresh, false));
                long wallet = fresh.walletBonusClaimed() ? 0 : reward.walletCents();
                if (reward.moneyCents() == 0 && wallet == 0) return repository.claim(player, cycle, day, payloads);
                return economy.dailyClaim(player, name, reward.moneyCents(), wallet,
                        DailyRewardRepository.receipt(player, cycle, day), repository.claimHook(player, cycle, day, payloads, wallet))
                        .thenCompose(changed -> repository.load(player).thenApply(state -> new DailyRewardRepository.Claim(state, changed)));
            });
        } catch (RuntimeException error) {
            busy.remove(p.getUniqueId()); failure(p, "Nie przygotowano nagrody. Spróbuj ponownie później.", error); return;
        }
        pending.whenComplete((result, error) -> main(() -> {
            busy.remove(p.getUniqueId());
            if (!allowed(p)) return;
            if (error != null) { failure(p, "Nie potwierdzono odbioru. Odśwież kalendarz, sprawdź saldo i /odbierz.", error); refresh(p, view); return; }
            if (p.getOpenInventory().getTopInventory().getHolder() == view) {
                view.snapshot = result.snapshot(); paint(view, System.currentTimeMillis());
            }
            if (mailbox != null) mailbox.withdraw(player, "daily:" + cycle + ":" + day);
            if (result.changed()) {
                Messages.success(p, "Odebrano dzień " + day + ". Pieniądze dopisano do salda, przedmioty i klucze czekają w /odbierz.");
                pl.lokos.core.manager.TeleportTitles.dailyReward(p,day);
                GuiSoundService.play(p, GuiSoundService.Cue.REWARD);
            }
        }));
    }
    @EventHandler public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof View) event.setCancelled(true);
    }
    public CompletableFuture<List<DailyRewardRepository.Cash>> pendingCash(UUID player) { return repository.pendingCash(player); }
    public void takeCash(Player p, UUID delivery, Runnable refreshed) {
        if (!allowed(p) || !busy.add(p.getUniqueId())) return;
        String name = p.getName(); UUID player = p.getUniqueId();
        repository.pendingCash(player).thenCompose(rows -> {
            var cash = rows.stream().filter(r -> r.id().equals(delivery)).findFirst();
            if (cash.isEmpty()) return CompletableFuture.completedFuture(false);
            var row = cash.get();
            return economy.dailyReward(player, name, row.cents(), row.id(), repository.cashHook(player, row));
        }).whenComplete((changed, error) -> main(() -> {
            busy.remove(player);
            if (!allowed(p)) return;
            if (error != null) failure(p, "Nie potwierdzono wypłaty. Odśwież magazyn przed kolejną próbą.", error);
            else if (Boolean.TRUE.equals(changed)) {
                Messages.success(p, "Pieniądze z codziennej nagrody dopisano do salda survival.");
                GuiSoundService.play(p, GuiSoundService.Cue.INBOX_TAKE);
            }
            refreshed.run();
        }));
    }
    private void failure(Player p, String message, Throwable error) {
        plugin.getLogger().log(Level.WARNING, "Daily reward: " + p.getUniqueId(), error);
        Messages.error(p, message);
    }
    @Override public void close() {
        closed = true; ticker.cancel();
        for (Player p : Bukkit.getOnlinePlayers()) if (p.getOpenInventory().getTopInventory().getHolder() instanceof View) p.closeInventory();
        busy.clear(); opening.clear();
    }
}
