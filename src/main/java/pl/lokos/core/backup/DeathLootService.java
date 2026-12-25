package pl.lokos.core.backup;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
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
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.events.StateFile;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.Messages;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Level;

/**
 * The head that appears after a death holds the items that would have dropped on the ground. Any player can open
 * the head and take items one by one, like from a chest; what is left goes to the spawn treasure chest (/smieci)
 * when the head expires. Nothing falls on the ground.
 *
 * Anti-duplication order: the slot is removed from the committed state FIRST and the item is handed out only after
 * that write succeeded; for the leftovers the treasure chest acknowledges the (stable) slot id first and only then the slot leaves this state. A crash in between can lose an item,
 * never duplicate it. Everything here runs on the server thread except the StateFile write itself.
 */
public final class DeathLootService implements Listener, AutoCloseable {
    private static final long TICK = 100L;

    private final JavaPlugin plugin;
    private final StateFile<DeathLootState> store;
    private final BukkitTask ticker;
    /** death + slot being taken right now, so a fast double click never hands out one item twice. */
    private final Set<String> taking = new HashSet<>();
    /** deaths whose leftovers are being dropped. */
    private final Set<UUID> dropping = new HashSet<>();
    private boolean closed;

    private static final class View implements InventoryHolder {
        final UUID death;
        Inventory inventory;
        View(UUID death) { this.death = death; }
        @Override public Inventory getInventory() { return inventory; }
    }

    public DeathLootService(JavaPlugin plugin, Path folder, DatabaseExecutor database) throws IOException {
        this.plugin = Objects.requireNonNull(plugin);
        this.store = new StateFile<>(folder, "DeathLoot.json", DeathLootState.class, DeathLootState::new,
                DeathLootState::validate, database);
        this.ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::expire, 60L, TICK);
    }

    private DeathLootState state() { return store.get(); }

    private void main(Runnable runnable) {
        if (plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin, runnable);
    }

    /** The saved items are known; before that {@link #holds} says nothing. */
    boolean available() { return !closed && store.sqlAuthoritative(); }
    public boolean holds(UUID death) {
        return !closed && store.sqlAuthoritative() && state().entry(death) != null;
    }

    /**
     * Called from the death event (server thread): moves {@code drops} into the head of {@code death}. Returns true
     * when the items are now in the head, so the caller clears the ground drops; false leaves the drops unchanged.
     */
    public boolean capture(UUID death, Player player, Location head, List<ItemStack> drops, long expires) {
        if (closed || !store.sqlAuthoritative() || drops == null || drops.isEmpty() || head == null
                || head.getWorld() == null) return false;
        List<String> items = new ArrayList<>();
        for (ItemStack item : drops) {
            if (item == null || item.getType().isAir()) continue;
            if (items.size() >= DeathLootState.MAX_SLOTS) return false; // too much for one head: keep ground drops
            try {
                items.add(Base64.getEncoder().encodeToString(item.clone().serializeAsBytes()));
            } catch (RuntimeException unsafe) {
                plugin.getLogger().log(Level.WARNING, "Łup z głowy: przedmiot nie do zapisania, zostaje zwykły drop " + death, unsafe);
                return false;
            }
        }
        if (items.isEmpty()) return false;
        DeathLootState.Entry entry = new DeathLootState.Entry(player.getUniqueId().toString(), player.getName(),
                head.getWorld().getUID().toString(), head.getX(), head.getY(), head.getZ(), expires, items);
        store.updateCommitted(old -> old.with(death, entry)).exceptionally(error -> {
            plugin.getLogger().log(Level.SEVERE, "Łup z głowy: zapis nie potwierdzony dla " + death
                    + " (przedmioty są w pamięci serwera i wypadną przy głowie po jej wygaśnięciu)", error);
            return null;
        });
        return true;
    }

    /** Items still waiting for this death; an unreadable one is not counted, it stays for the staff. */
    public List<ItemStack> waiting(UUID death) {
        DeathLootState.Entry entry = state().entry(death);
        List<ItemStack> items = new ArrayList<>();
        if (entry != null) for (String raw : entry.items()) {
            ItemStack item = raw.isEmpty() ? null : decode(raw);
            if (item != null) items.add(item);
        }
        return items;
    }
    /** The head appeared later or never: the items wait as long as the place they can be taken from. */
    public void until(UUID death, long expires) {
        if (!holds(death)) return;
        store.updateCommitted(old -> {
            DeathLootState.Entry e = old.entry(death);
            return e == null || e.expires() == expires ? old : old.with(death, new DeathLootState.Entry(e.owner(), e.ownerName(),
                    e.world(), e.x(), e.y(), e.z(), expires, e.items()));
        }).exceptionally(error -> {
            plugin.getLogger().log(Level.WARNING, "Łup z głowy " + death + ": nie zmieniono czasu odbioru.", error);
            return null;
        });
    }
    /**
     * Takes everything out for one receiver. The caller must already hold the SQL lease of this death. The items are
     * handed over only after the state without them is saved, so they can never be given twice.
     */
    public java.util.concurrent.CompletableFuture<List<ItemStack>> withdraw(UUID death) {
        if (closed || !dropping.add(death))
            return java.util.concurrent.CompletableFuture.failedFuture(new IllegalStateException("Łup jest właśnie przenoszony."));
        DeathLootState.Entry now = state().entry(death);
        List<ItemStack> items = new ArrayList<>();
        Map<Integer, String> slots = new HashMap<>();
        if (now != null) for (int slot = 0; slot < now.items().size(); slot++) {
            ItemStack item = now.items().get(slot).isEmpty() ? null : decode(now.items().get(slot));
            if (item == null) continue; // unreadable: stays here for the staff
            items.add(item);
            slots.put(slot, now.items().get(slot));
        }
        return store.updateCommitted(old -> {
            DeathLootState.Entry e = old.entry(death);
            if (e == null && slots.isEmpty()) return old;
            List<String> left = e == null ? List.of() : new ArrayList<>(e.items());
            for (var slot : slots.entrySet()) {
                if (slot.getKey() >= left.size() || !left.get(slot.getKey()).equals(slot.getValue()))
                    throw new IllegalStateException("Łup zmienił się w trakcie odbioru.");
                left.set(slot.getKey(), "");
            }
            DeathLootState.Entry rest = new DeathLootState.Entry(e.owner(), e.ownerName(), e.world(), e.x(), e.y(), e.z(), e.expires(), left);
            return old.with(death, rest.empty() ? null : rest);
        }).handle((ignored, error) -> {
            main(() -> { dropping.remove(death); refreshViewers(death); });
            if (error != null) throw new java.util.concurrent.CompletionException(error);
            return List.copyOf(items);
        });
    }

    // ------------------------------------------------------------------ GUI
    public void open(Player viewer, UUID death, String ownerName) {
        DeathLootState.Entry entry = state().entry(death);
        if (entry == null) return;
        View view = new View(death);
        view.inventory = Bukkit.createInventory(view, 54,
                Colors.guiTitle(GuiTheme.title("ŁUP • " + (ownerName == null || ownerName.isBlank() ? entry.ownerName() : ownerName))));
        render(view, entry);
        viewer.openInventory(view.inventory);
    }

    private void render(View view, DeathLootState.Entry entry) {
        Inventory inventory = view.inventory;
        inventory.clear();
        for (int slot = 0; slot < entry.items().size() && slot < 54; slot++) {
            String raw = entry.items().get(slot);
            if (raw.isEmpty()) continue;
            ItemStack item = decode(raw);
            inventory.setItem(slot, item != null ? item
                    : GuiTheme.button(Material.BARRIER, "&#FF6677Nieczytelny przedmiot", "&7Zostanie przy głowie."));
        }
        if (entry.empty()) {
            inventory.setItem(22, GuiTheme.button(Material.BONE, "&#C7C5D2Głowa jest pusta",
                    "&7Ktoś już zabrał wszystkie przedmioty."));
        }
    }

    private static ItemStack decode(String raw) {
        try {
            ItemStack item = ItemStack.deserializeBytes(Base64.getDecoder().decode(raw));
            return item == null || item.getType().isAir() ? null : item;
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    private void refreshViewers(UUID death) {
        DeathLootState.Entry entry = state().entry(death);
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (!(online.getOpenInventory().getTopInventory().getHolder() instanceof View view) || !view.death.equals(death))
                continue;
            if (entry == null) online.closeInventory();
            else render(view, entry);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof View view)) return;
        event.setCancelled(true); // nothing goes in, nothing moves by vanilla rules
        if (!(event.getWhoClicked() instanceof Player player) || event.getClickedInventory() != view.inventory) return;
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= 54) return;
        if (!(event.getClick().isLeftClick() || event.getClick().isRightClick())) return;
        if (event.getCursor() != null && !event.getCursor().getType().isAir()) return;
        main(() -> take(player, view, slot));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof View) event.setCancelled(true);
    }

    private void take(Player player, View view, int slot) {
        if (closed || !player.isOnline() || player.isDead()
                || player.getOpenInventory().getTopInventory() != view.inventory) return;
        DeathLootState.Entry entry = state().entry(view.death);
        if (entry == null || slot >= entry.items().size()) return;
        if (System.currentTimeMillis() >= entry.expires() || dropping.contains(view.death)) {
            Messages.error(player, "Głowa już zniknęła. Przedmioty trafiły do skrzyni skarbów na spawnie.");
            player.closeInventory();
            return;
        }
        String raw = entry.items().get(slot);
        if (raw.isEmpty()) return;
        ItemStack item = decode(raw);
        if (item == null) {
            Messages.error(player, "Tego przedmiotu nie da się odczytać. Wypadnie przy głowie, gdy zniknie.");
            return;
        }
        if (!fits(player, item)) {
            Messages.error(player, "Nie masz miejsca w ekwipunku na ten przedmiot.");
            return;
        }
        String key = view.death + "#" + slot;
        if (!taking.add(key)) return;
        UUID death = view.death;
        store.updateCommitted(old -> {
            DeathLootState.Entry current = old.entry(death);
            DeathLootState.Entry next = current == null || System.currentTimeMillis() >= current.expires()
                    ? null : current.take(slot, raw);
            if (next == null) throw new IllegalStateException("Ktoś był szybszy albo głowa zniknęła.");
            return old.with(death, next);
        }).whenComplete((ignored, error) -> main(() -> {
            taking.remove(key);
            if (error != null) {
                if (player.isOnline()) Messages.error(player, "Ten przedmiot jest już niedostępny.");
                refreshViewers(death);
                return;
            }
            // The slot is gone from the committed state; hand out the item now. If the player left or filled the
            // inventory meanwhile, it drops at the player (never back into the state, which would allow a dupe).
            if (player.isOnline()) {
                Map<Integer, ItemStack> rest = player.getInventory().addItem(item);
                for (ItemStack left : rest.values()) player.getWorld().dropItemNaturally(player.getLocation(), left);
            } else {
                Location at = new Location(Bukkit.getWorld(UUID.fromString(entry.world())), entry.x(), entry.y(), entry.z());
                if (at.getWorld() != null) at.getWorld().dropItemNaturally(at, item);
            }
            refreshViewers(death);
        }));
    }

    private static boolean fits(Player player, ItemStack item) {
        int need = item.getAmount();
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (ItemStack slot : contents) {
            if (slot == null || slot.getType().isAir()) return true;
            if (slot.isSimilar(item)) need -= Math.max(0, slot.getMaxStackSize() - slot.getAmount());
            if (need <= 0) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ expiry
    private pl.lokos.core.lostfound.LostFoundService treasure;
    private long lastFullWarning;
    /** The spawn treasure chest (/smieci) receives what nobody took from a head. */
    public void setTreasureChest(pl.lokos.core.lostfound.LostFoundService chest) { treasure = chest; }

    /** Stable id of one slot of one death, so a retried deposit is acknowledged instead of paid twice. */
    static UUID slotId(UUID death, int slot) {
        return UUID.nameUUIDFromBytes(("death-loot:" + death + ":" + slot).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /**
     * When the head is gone, what nobody took goes to the spawn treasure chest; nothing falls on the ground.
     * Order: the chest acknowledges the slot first, only then the slot leaves this state. If the chest is full or
     * unavailable the items wait here and the next tick retries.
     */
    private void expire() {
        if (closed || !store.sqlAuthoritative()) return;
        long now = System.currentTimeMillis();
        for (var e : state().entries().entrySet()) {
            DeathLootState.Entry entry = e.getValue();
            if (now < entry.expires()) continue;
            UUID death = UUID.fromString(e.getKey());
            if (!dropping.add(death)) continue;
            closeViews(death);
            if (entry.empty()) {
                store.updateCommitted(old -> old.with(death, null))
                        .whenComplete((ignored, error) -> main(() -> dropping.remove(death)));
                continue;
            }
            pl.lokos.core.lostfound.LostFoundService chest = treasure;
            if (chest == null) {
                dropping.remove(death);
                if (now - lastFullWarning > 600_000L) {
                    lastFullWarning = now;
                    plugin.getLogger().warning("Łup z głów: skrzynia skarbów (/smieci) jest wyłączona, przedmioty czekają w DeathLoot.");
                }
                continue;
            }
            Map<UUID, ItemStack> items = new LinkedHashMap<>();
            Map<UUID, Integer> slots = new HashMap<>();
            for (int slot = 0; slot < entry.items().size(); slot++) {
                String raw = entry.items().get(slot);
                if (raw.isEmpty()) continue;
                ItemStack item = decode(raw);
                if (item == null) continue; // unreadable: stays in the state for the staff, never lost silently
                UUID id = slotId(death, slot);
                items.put(id, item);
                slots.put(id, slot);
            }
            if (items.isEmpty()) {
                dropping.remove(death);
                continue;
            }
            chest.depositDirect(items).whenComplete((accepted, error) -> main(() -> {
                if (error != null || accepted == null) {
                    dropping.remove(death);
                    plugin.getLogger().log(Level.WARNING, "Łup z głowy " + death + ": skrzynia skarbów nie przyjęła przedmiotów, ponowię.", error);
                    return;
                }
                Set<Integer> moved = new HashSet<>();
                for (var row : accepted.entrySet())
                    if (Boolean.TRUE.equals(row.getValue()) && slots.containsKey(row.getKey())) moved.add(slots.get(row.getKey()));
                if (moved.size() < items.size() && System.currentTimeMillis() - lastFullWarning > 600_000L) {
                    lastFullWarning = System.currentTimeMillis();
                    plugin.getLogger().warning("Łup z głów: skrzynia skarbów jest pełna, " + (items.size() - moved.size())
                            + " przedmiotów czeka w DeathLoot i trafi do niej, gdy zwolni się miejsce.");
                }
                store.updateCommitted(old -> {
                    DeathLootState.Entry current = old.entry(death);
                    if (current == null) return old;
                    List<String> next = new ArrayList<>(current.items());
                    for (int slot : moved) if (slot < next.size()) next.set(slot, "");
                    DeathLootState.Entry updated = new DeathLootState.Entry(current.owner(), current.ownerName(),
                            current.world(), current.x(), current.y(), current.z(), current.expires(), next);
                    return old.with(death, updated.empty() ? null : updated);
                }).whenComplete((ignored, saveError) -> main(() -> {
                    dropping.remove(death);
                    if (saveError != null)
                        plugin.getLogger().log(Level.WARNING, "Łup z głowy " + death
                                + ": nie zapisano przeniesienia do skrzyni; ponowienie zostanie rozpoznane bez duplikatu.", saveError);
                }));
            }));
        }
    }

    void closeViews(UUID death) {
        for (Player online : Bukkit.getOnlinePlayers())
            if (online.getOpenInventory().getTopInventory().getHolder() instanceof View view && view.death.equals(death))
                online.closeInventory();
    }

    public java.util.concurrent.CompletableFuture<Void> ready() { return store.ready(); }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        ticker.cancel();
        for (Player online : Bukkit.getOnlinePlayers())
            if (online.getOpenInventory().getTopInventory().getHolder() instanceof View) online.closeInventory();
        store.close();
    }

    /** Text for the head GUI of a death that holds loot, e.g. "12 przedmiotów". */
    public int left(UUID death) {
        DeathLootState.Entry entry = state().entry(death);
        return entry == null ? 0 : entry.left();
    }
}
