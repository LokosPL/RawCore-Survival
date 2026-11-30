package pl.lokos.core.manager;

import java.util.*;
import java.util.function.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.config.CoreConfig;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.region.Region;

/** Shared five-second travel presentation for region destinations and accepted player requests. */
public final class RegionTeleportManager implements Listener {
  private final JavaPlugin plugin;
  private final RegionManager regions;
  private final RankManager ranks;
  private final CoreConfig.Regions settings;
  private final Map<UUID, Pending> pending = new HashMap<>();
  private PlayerStatusBar statusBar;
  private Predicate<Player> gameplay = p -> true;

  private static final class Pending {
    final Player player;
    final Location origin;
    final String label;
    final Supplier<Location> target;
    final BooleanSupplier allowed;
    final Consumer<Boolean> done;
    final String successCategory;
    BukkitTask task;
    int remaining = 5;
    boolean arriving, cancelled;
    Location destination;

    Pending(
        Player player,
        String label,
        Supplier<Location> target,
        BooleanSupplier allowed,
        Consumer<Boolean> done,String successCategory) {
      this.successCategory=successCategory;
      this.player = player;
      this.label = label;
      this.target = target;
      this.allowed = allowed;
      this.done = done;
      origin = player.getLocation().clone();
    }
  }

  public RegionTeleportManager(
      JavaPlugin p, RegionManager r, RankManager ranks, CoreConfig.Regions s) {
    plugin = p;
    regions = r;
    this.ranks = ranks;
    settings = s;
  }

  public void setStatusBar(PlayerStatusBar bar) {
    statusBar = bar;
  }

  public void setGameplayAllowed(Predicate<Player> allowed) {
    gameplay = Objects.requireNonNull(allowed);
  }

  private void notice(Player p, String text) {
    if (statusBar != null)
      statusBar.notice(p, text, 1200, PlayerStatusBar.Priority.TELEPORT, "teleport");
  }

  public boolean busy(Player p) {
    return pending.containsKey(p.getUniqueId());
  }

  public void start(Player player, String name) {
    Region region = regions.index().byName(name);
    if (region == null || region.spawn() == null) {
      Messages.error(player, "Ta lokalizacja nie ma punktu teleportacji.");
      return;
    }
    startCustom(
        player,
        name,
        () -> regions.spawnOf(regions.index().byName(name)),
        () -> {
          Region current = regions.index().byName(name);
          return current != null && regions.canEnter(player, current);
        },
        instantAllowed(ranks.snapshot(), player.getUniqueId(), player.isOp()),
        ok -> {},regions.mainSpawn()!=null && name.equals(regions.mainSpawn().name())?"Spawn":"Region");
  }

  public void startCustom(
      Player player,
      String label,
      Supplier<Location> target,
      BooleanSupplier allowed,
      boolean instant,
      Consumer<Boolean> done) {
    // This route is used by /tpa; named regions pass their own category.
    startCustom(player,label,target,allowed,instant,done,"Gracz");
  }

  private void startCustom(
      Player player,
      String label,
      Supplier<Location> target,
      BooleanSupplier allowed,
      boolean instant,
      Consumer<Boolean> done,
      String successCategory) {
    Pending old = pending.get(player.getUniqueId());
    if (old != null && old.arriving) {
      Messages.info(player, "Poczekaj na zakończenie poprzedniej teleportacji.");
      done.accept(false);
      return;
    }
    cancel(player, false);
    Pending travel = new Pending(player, label, target, allowed, done,successCategory);
    if (!valid(travel)) {
      Messages.error(player, "Teleportacja jest teraz niedostępna.");
      done.accept(false);
      return;
    }
    Location destination = target.get();
    if (destination == null || destination.getWorld() == null) {
      Messages.error(player, "Cel teleportacji jest niedostępny.");
      done.accept(false);
      return;
    }
    if (player.getWorld() == destination.getWorld()
        && player.getLocation().distanceSquared(destination) < .25) {
      Messages.info(player, "Jesteś już w miejscu docelowym.");
      done.accept(false);
      return;
    }
    pending.put(player.getUniqueId(), travel);
    TeleportTitles.begin(player, label, instant);
    if (instant) {
      arrive(travel);
      return;
    }
    travel.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(travel), 0, 20);
  }

  private boolean valid(Pending p) {
    return !p.cancelled
        && p.player.isOnline()
        && !p.player.isDead()
        && Bukkit.getPlayer(p.player.getUniqueId()) == p.player
        && gameplay.test(p.player)
        && p.allowed.getAsBoolean();
  }

  private void tick(Pending p) {
    if (pending.get(p.player.getUniqueId()) != p) return;
    if (!valid(p)) {
      cancel(p.player, true, "Cel niedostępny, blokada walki lub brak dostępu");
      return;
    }
    if (settings.cancelTeleportOnMove()
        && (p.player.getWorld() != p.origin.getWorld()
            || p.player.getLocation().distanceSquared(p.origin) > .3)) {
      cancel(p.player, true, "Poruszyłeś się");
      return;
    }
    if (p.remaining == 0) {
      arrive(p);
      return;
    }
    TeleportTitles.countdown(p.player,p.label,p.remaining);
    p.remaining--; // No ActionBar teleport timer.
    p.player.playSound(p.player.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, .4f, 1.2f);
    p.player
        .getWorld()
        .spawnParticle(
            Particle.END_ROD, p.player.getLocation().add(0, .15, 0), 8, .4, .12, .4, .025);
  }

  private void arrive(Pending p) {
    if (p.task != null) p.task.cancel();
    if (!valid(p)) {
      finish(p, false);
      return;
    }
    p.destination = p.target.get();
    if (p.destination == null || p.destination.getWorld() == null) {
      finish(p, false);
      return;
    }
    p.arriving = true;
    // TITLE presentation owns teleport progress.
    try {
      pl.lokos.core.helpers.CrossWorldTeleport.prepare(p.player, p.destination);
      p.player
          .teleportAsync(p.destination)
          .orTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
          .whenComplete(
              (ok, error) -> {
                if (plugin.isEnabled())
                  Bukkit.getScheduler()
                      .runTask(
                          plugin,
                          () ->
                              finish(p, error == null && Boolean.TRUE.equals(ok) && !p.cancelled));
              });
    } catch (RuntimeException failure) {
      finish(p, false);
    }
  }

  private void finish(Pending p, boolean success) {
    if (!pending.remove(p.player.getUniqueId(), p)) return;
    if (p.task != null) p.task.cancel();
    if (p.player.isOnline()) {
      if (success) {
        TeleportTitles.success(p.player,p.successCategory,p.label);
        Messages.success(p.player, "Teleportowano do " + p.label + ".");
        p.player.playSound(p.player.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, .65f, 1.2f);
        p.player
            .getWorld()
            .spawnParticle(
                Particle.PORTAL, p.player.getLocation().add(0, 1, 0), 28, .35, .6, .35, .08);
      } else TeleportTitles.cancelled(p.player,"Cel teleportacji jest niedostępny");
    }
    p.done.accept(success);
  }

  public static boolean instantAllowed(RankSnapshot snapshot, UUID id, boolean op) {
    return pl.lokos.core.security.CoreAccess.allowed(
        op, snapshot, id, "core.lokalizacje.instant", false);
  }

  public void cancel(Player player, boolean notify) {
    cancel(player,notify,"Teleportacja została przerwana");
  }

  private void cancel(Player player,boolean notify,String reason) {
    Pending p = pending.get(player.getUniqueId());
    if (p == null) return;
    p.cancelled = true;
    if (p.task != null) p.task.cancel();
    if (!p.arriving) {
      pending.remove(player.getUniqueId());
      p.done.accept(false);
    }
    if (notify && player.isOnline()){
      TeleportTitles.cancelled(player,reason);
      // No teleport ActionBar.
    }
  }

  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
  public void teleport(PlayerTeleportEvent event) {
    Pending p = pending.get(event.getPlayer().getUniqueId());
    if (p == null) return;
    if (!p.arriving) {
      cancel(event.getPlayer(), false);
      return;
    }
    Location to = event.getTo();
    if (to != null
        && p.destination != null
        && to.getWorld() == p.destination.getWorld()
        && to.distanceSquared(p.destination) < .01) {
      if (!valid(p)) event.setCancelled(true);
    } else cancel(event.getPlayer(), false);
  }

  public void cancelAll() {
    for (Pending p : List.copyOf(pending.values())) {
      p.cancelled = true;
      if (p.task != null) p.task.cancel();
      p.done.accept(false);
    }
    pending.clear();
  }
}
