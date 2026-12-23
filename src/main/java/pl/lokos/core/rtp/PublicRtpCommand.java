package pl.lokos.core.rtp;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.TeleportTitles;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

/** A player-facing entry point independent of the signed-pad inventory flow. */
public final class PublicRtpCommand implements BasicCommand, Listener {
    static final long COOLDOWN_MS = 10_000L;
    private static final long SEARCH_MS = 8_000L;
    private static final int MAX_ATTEMPTS = 18, MAX_CONCURRENT = 3;
    private record Search(Location origin, long deadline) {}
    private final Map<UUID, Search> active = new HashMap<>();
    private final Map<UUID, Long> falls = new HashMap<>();
    private final Map<UUID, Long> recent = new HashMap<>();
    private final JavaPlugin plugin;
    private final RtpCooldownRepository cooldowns;
    private final RtpLiveLandingValidator validator;
    private final Predicate<Player> allowed;
    private final RtpAdminCommand admin;
    private final Predicate<UUID> padBusy;
    private java.util.function.Consumer<Player> landed=player->{};
    public void onLanded(java.util.function.Consumer<Player> callback){landed=callback;}

    public PublicRtpCommand(JavaPlugin plugin, DatabaseExecutor database, RtpLiveLandingValidator validator,
                            Predicate<Player> allowed, RtpAdminCommand admin, Predicate<UUID> padBusy) {
        this.plugin = plugin;
        this.cooldowns = new RtpCooldownRepository(database);
        this.validator = validator;
        this.allowed = allowed;
        this.admin = admin;
        this.padBusy = padBusy;
    }

    public boolean busy(UUID id) { return active.containsKey(id); }

    @Override public void execute(CommandSourceStack source, String[] args) {
        if (args.length != 0) { admin.execute(source, args); return; }
        if (!(source.getSender() instanceof Player player)) return;
        UUID id = player.getUniqueId();
        if (!eligible(player)) { Messages.error(player, "Teraz nie możesz użyć losowego teleportu."); return; }
        if (busy(id) || padBusy.test(id)) { Messages.info(player, "Losowy teleport już trwa."); return; }
        recent.values().removeIf(until -> until <= System.currentTimeMillis());
        if (recent.containsKey(id)) { cooldown(player, recent.get(id)); return; }
        if (active.size() >= MAX_CONCURRENT) { Messages.info(player, "Trwają inne podróże. Spróbuj za chwilę."); return; }
        Search search = new Search(player.getLocation(), System.currentTimeMillis() + SEARCH_MS);
        active.put(id, search);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (active.get(id) == search) cancel(player, "Nie znaleziono bezpiecznego miejsca w wyznaczonym czasie.");
        }, 260L);
        cooldowns.availableAt(id).whenComplete((until, error) -> main(() -> {
            if (!valid(player, search)) return;
            if (error != null) { cancel(player, "Nie można teraz sprawdzić czasu odnowienia."); return; }
            if (until > System.currentTimeMillis()) { active.remove(id, search); cooldown(player, until); return; }
            Messages.info(player, "Szukam bezpiecznego miejsca...");
            find(player, search, 0);
        }));
    }

    @Override public Collection<String> suggest(CommandSourceStack source, String[] args) {
        return admin.suggest(source, args);
    }

    private boolean eligible(Player player) {
        return player.isOnline() && !player.isDead() && !player.isInsideVehicle()
                && (player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE)
                && player.getWorld().getEnvironment() == World.Environment.NORMAL && allowed.test(player);
    }

    private boolean valid(Player player, Search search) {
        if (active.get(player.getUniqueId()) != search) return false;
        if (!eligible(player) || player.getWorld() != search.origin().getWorld()
                || player.getLocation().distanceSquared(search.origin()) > .25) {
            cancel(player, "Podróż przerwana.");
            return false;
        }
        return true;
    }

    private void find(Player player, Search search, int attempts) {
        if (!valid(player, search)) return;
        if (attempts >= MAX_ATTEMPTS || System.currentTimeMillis() >= search.deadline()) {
            cancel(player, "Nie znaleziono bezpiecznego miejsca. Spróbuj ponownie.");
            return;
        }
        World world = search.origin().getWorld();
        var border = world.getWorldBorder();
        var center = border.getCenter();
        double half = Math.min(border.getSize() / 2 - 5, 12000);
        if (half < 2) { cancel(player, "Granica świata nie zostawia miejsca na podróż."); return; }
        var random = ThreadLocalRandom.current();
        int x = (int)Math.floor(center.getX() + random.nextDouble(-half, half));
        int z = (int)Math.floor(center.getZ() + random.nextDouble(-half, half));
        // Existing chunks only. An RTP command cannot be used to generate new terrain on demand.
        world.getChunkAtAsync(x >> 4, z >> 4, false).whenComplete((chunk, error) -> main(() -> {
            if (!valid(player, search)) return;
            var landings = error == null && chunk != null ? validator.landings(world, x, z, false, 1)
                    : java.util.List.<Location>of();
            if (landings.isEmpty()) { find(player, search, attempts + 1); return; }
            countdown(player, search, x, z, 3);
        }));
    }

    private void countdown(Player player, Search search, int x, int z, int seconds) {
        if (!valid(player, search)) return;
        if (seconds > 0) {
            TeleportTitles.countdown(player, "Losowy teleport", seconds);
            Bukkit.getScheduler().runTaskLater(plugin, () -> countdown(player, search, x, z, seconds - 1), 20);
            return;
        }
        World world = search.origin().getWorld();
        world.getChunkAtAsync(x >> 4, z >> 4, false).whenComplete((chunk, error) -> main(() -> {
            if (!valid(player, search)) return;
            var landings = error == null && chunk != null ? validator.landings(world, x, z, false, 1)
                    : java.util.List.<Location>of();
            if (landings.isEmpty()) { cancel(player, "Miejsce lądowania przestało być bezpieczne."); return; }
            UUID id = player.getUniqueId();
            if (!player.teleport(landings.getFirst())) { cancel(player, "Teleport został odrzucony."); return; }
            long now = System.currentTimeMillis();
            long until = now + COOLDOWN_MS;
            falls.put(id, now + 5_000);
            Bukkit.getScheduler().runTaskTimer(plugin, task -> {
                Long expires = falls.get(id);
                if (expires == null) { task.cancel(); return; }
                if (!player.isOnline() || player.isOnGround() || expires <= System.currentTimeMillis()) {
                    falls.remove(id, expires);
                    task.cancel();
                }
            }, 1L, 1L);
            recent.put(id, until);
            active.remove(id, search);
            cooldowns.markSuccess(id, until).whenComplete((done, failure) -> {
                if (failure != null) plugin.getLogger().log(java.util.logging.Level.WARNING,
                        "Nie zapisano czasu odnowienia publicznego RTP dla " + id, failure);
            });
            TeleportTitles.success(player, "Losowy teleport", "Nowe miejsce");
            landed.accept(player);
        }));
    }

    private void main(Runnable task) {
        if (plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin, task);
    }

    private void cooldown(Player player, long until) {
        long seconds = Math.max(0, (until - System.currentTimeMillis() + 999) / 1000);
        Messages.info(player, "Do kolejnego losowego teleportu pozostało " + seconds + " s.");
    }

    private void cancel(Player player, String reason) {
        if (active.remove(player.getUniqueId()) != null && player.isOnline())
            TeleportTitles.cancelled(player, reason);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void moved(PlayerMoveEvent event) {
        if (event instanceof org.bukkit.event.player.PlayerTeleportEvent) return;
        Search search = active.get(event.getPlayer().getUniqueId());
        Location to = event.getTo();
        if (search != null && (to.getWorld() != search.origin().getWorld()
                || to.distanceSquared(search.origin()) > .25))
            cancel(event.getPlayer(), "Poruszyłeś się.");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void protectLanding(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && event.getCause() == EntityDamageEvent.DamageCause.FALL
                && falls.getOrDefault(player.getUniqueId(), 0L) > System.currentTimeMillis()) {
            falls.remove(player.getUniqueId());
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void tookDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && event.getFinalDamage() > 0)
            cancel(player, "Otrzymałeś obrażenia.");
    }

    @EventHandler public void changedWorld(PlayerChangedWorldEvent event) {
        falls.remove(event.getPlayer().getUniqueId());
        cancel(event.getPlayer(), "Zmieniono świat.");
    }

    @EventHandler public void quit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        falls.remove(id);
        active.remove(id);
    }
}
