package pl.lokos.core.tutorial;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Registry and event glue of the reading table. While a player reads, the mouse wheel does not change the hotbar slot but
 * turns pages, clicks press the button under the crosshair, and Shift closes the book.
 */
public final class BookReaderService implements Listener {
    private final Plugin plugin;
    private final Map<UUID, BookReader> readers = new HashMap<>();

    public BookReaderService(Plugin plugin) {
        this.plugin = plugin;
    }

    /** Whether the reading table is switched on (config {@code tutorial.book.enabled}). */
    public boolean enabled() {
        return plugin.getConfig().getBoolean("tutorial.book.enabled", true);
    }

    public boolean reading(Player player) {
        return readers.containsKey(player.getUniqueId());
    }

    /**
     * Opens the book for the player. False when there is no room, the player is busy or the feature is off;
     * if the scene cannot be built a moment later, {@code fallback} (a chat hint) receives the player.
     */
    public boolean open(Player player, Consumer<Player> fallback) {
        if (!enabled() || reading(player)) return false;
        String anchor = plugin.getConfig().getString("tutorial.book.text-anchor", "center").toLowerCase();
        UUID id = player.getUniqueId();
        BookReader reader = new BookReader(plugin, player, new BookContent(player.getName()), anchor, () -> readers.remove(id), fallback);
        readers.put(id, reader);
        player.closeInventory();
        try {
            if (reader.start()) return true;
        } catch (RuntimeException ex) {
            plugin.getLogger().log(java.util.logging.Level.WARNING, "Tutorial reading table could not start for " + player.getName(), ex);
            try { reader.destroy(); } catch (RuntimeException ignored) { }
        }
        readers.remove(id);
        return false;
    }

    public void shutdown() {
        for (BookReader reader : new ArrayList<>(readers.values())) reader.destroy();
        readers.clear();
    }

    private BookReader of(Player player) {
        BookReader reader = readers.get(player.getUniqueId());
        return reader != null && reader.alive() ? reader : null;
    }

    // ---------------------------------------------------------------------------------------------- input
    @EventHandler(priority = EventPriority.HIGHEST)
    public void held(PlayerItemHeldEvent event) {
        BookReader reader = of(event.getPlayer());
        if (reader == null) return;
        event.setCancelled(true);
        int delta = Math.floorMod(event.getNewSlot() - event.getPreviousSlot() + 4, 9) - 4;
        reader.scroll(delta);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void swing(PlayerAnimationEvent event) {
        BookReader reader = of(event.getPlayer());
        if (reader != null && event.getAnimationType() == PlayerAnimationType.ARM_SWING) reader.click();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void interact(PlayerInteractEvent event) {
        BookReader reader = of(event.getPlayer());
        if (reader == null) return;
        event.setCancelled(true);
        reader.click();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void interactEntity(PlayerInteractEntityEvent event) {
        BookReader reader = of(event.getPlayer());
        if (reader == null) return;
        event.setCancelled(true);
        reader.click();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void interactAt(PlayerInteractAtEntityEvent event) {
        if (of(event.getPlayer()) != null) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void attack(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player && of(player) != null) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void swap(PlayerSwapHandItemsEvent event) {
        if (of(event.getPlayer()) != null) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void drop(PlayerDropItemEvent event) {
        if (of(event.getPlayer()) != null) event.setCancelled(true);
    }

    @EventHandler
    public void sneak(PlayerToggleSneakEvent event) {
        BookReader reader = of(event.getPlayer());
        if (reader != null && event.isSneaking()) reader.close(null);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void dismount(EntityDismountEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        BookReader reader = of(player);
        if (reader == null) return;
        if (event.isCancellable()) event.setCancelled(true);
        reader.close(null);
    }

    // ---------------------------------------------------------------------------------------------- end of reading
    @EventHandler(priority = EventPriority.MONITOR)
    public void damaged(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && !event.isCancelled()) {
            BookReader reader = of(player);
            if (reader != null) reader.destroy();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void death(PlayerDeathEvent event) {
        BookReader reader = of(event.getEntity());
        if (reader != null) reader.destroy();
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        BookReader reader = of(event.getPlayer());
        if (reader != null) reader.destroy();
    }

    @EventHandler
    public void world(PlayerChangedWorldEvent event) {
        BookReader reader = of(event.getPlayer());
        if (reader != null) reader.destroy();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent event) {
        BookReader reader = of(event.getPlayer());
        if (reader != null && event.getCause() != PlayerTeleportEvent.TeleportCause.UNKNOWN) {
            Bukkit.getScheduler().runTask(plugin, reader::destroy);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void inventory(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player) {
            BookReader reader = of(player);
            if (reader != null) reader.close(null);
        }
    }
}
