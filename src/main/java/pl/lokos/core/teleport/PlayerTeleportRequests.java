package pl.lokos.core.teleport;

import java.util.*;
import java.util.function.Predicate;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerQuitEvent;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.*;

/** Main-thread requests bind both exact connections; acceptance is consumed once. */
public final class PlayerTeleportRequests implements Listener, AutoCloseable {
  private record Request(Player from, Player to, long until) {}

  private final Map<UUID, Request> requests = new LinkedHashMap<>();
  private final Map<UUID, Long> cooldown = new HashMap<>();
  private final RegionTeleportManager travel;
  private final RegionManager regions;
  private final RankManager ranks;
  private final Predicate<Player> allowed;
  private final java.util.function.Function<Player, TeleportRequestState.Refusal> switched;

  public PlayerTeleportRequests(
      RegionTeleportManager travel,
      RegionManager regions,
      RankManager ranks,
      Predicate<Player> allowed,
      java.util.function.Function<Player, TeleportRequestState.Refusal> switched) {
    this.travel = travel;
    this.regions = regions;
    this.ranks = ranks;
    this.allowed = allowed;
    this.switched = switched;
  }

  private boolean protectedDestination(Player player){
    return player!=null&&TeleportRequestPolicy.protectedTarget(
        ranks.snapshot(),player.getUniqueId(),player.isOp());
  }

  /** /ac tpa: did the administration switch requests of this player off? */
  private boolean refused(Player from) {
    return switched.apply(from) != TeleportRequestState.Refusal.NONE;
  }

  private static String reason(TeleportRequestState.Refusal refusal) {
    return refusal == TeleportRequestState.Refusal.EVERYBODY
        ? "Administracja wyłączyła na razie /tpa. Działają dalej /spawn, /dom i /warp."
        : "Administracja wyłączyła Ci /tpa. Powód wyjaśnisz przez /helpop.";
  }

  private boolean current(Player p) {
    return p != null
        && p.isOnline()
        && !p.isDead()
        && Bukkit.getPlayer(p.getUniqueId()) == p
        && allowed.test(p);
  }

  private void prune(long now) {
    requests.values().removeIf(r -> r.until() <= now || !current(r.from()) || !current(r.to())
        || protectedDestination(r.to()) || refused(r.from()));
  }

  public void request(Player from, String name) {
    long now = System.currentTimeMillis();
    prune(now);
    var refusal = switched.apply(from);
    if (refusal != TeleportRequestState.Refusal.NONE) {
      Messages.error(from, reason(refusal));
      return;
    }
    Player to = Bukkit.getPlayerExact(name);
    if (!current(from) || !current(to) || !from.canSee(to)) {
      Messages.error(from, "Gracz jest niedostępny albo trwa walka.");
      return;
    }
    if (from == to) {
      Messages.info(from, "Nie możesz wysłać prośby do siebie.");
      return;
    }
    if (protectedDestination(to)) {
      Messages.error(from, "Nie możesz teleportować się przez /tpa do administratora ani właściciela.");
      return;
    }
    if (now - cooldown.getOrDefault(from.getUniqueId(), 0L) < 5000) {
      pl.lokos.core.helpers.WaitTime.tell(from, "wyślesz kolejną prośbę o teleport",
          5000 - (now - cooldown.getOrDefault(from.getUniqueId(), 0L)));
      return;
    }
    if (requests.size() >= 5000) {
      Messages.error(from, "Zbyt wiele próśb. Spróbuj za chwilę.");
      return;
    }
    cooldown.put(from.getUniqueId(), now);
    requests.put(from.getUniqueId(), new Request(from, to, now + 60_000));
    Messages.success(from, "Wysłano prośbę do " + to.getName() + ". Wygasa za minutę.");
    // Set apart with empty lines and the teleport icon, so it is not lost in the chat.
    pl.lokos.core.helpers.ChatIcons.spaced(to,
        pl.lokos.core.helpers.Colors.color(
                "&#70D6E8" + pl.lokos.core.helpers.ChatIcons.TELEPORT + " &#FFD58A"
                    + from.getName()
                    + " &#D8E1EDchce się do Ciebie teleportować. &#89E5B0[AKCEPTUJ]")
            .clickEvent(pl.lokos.core.helpers.ClickCommands.run("/akceptuje " + from.getName())));
  }

  public void accept(Player to, String name) {
    prune(System.currentTimeMillis());
    if (!current(to)) {
      Messages.error(to, "Teleportacja jest niedostępna podczas walki lub przed logowaniem.");
      return;
    }
    List<Request> waiting = requests.values().stream().filter(r -> r.to() == to).toList();
    List<Request> chosen =
        name == null
            ? (waiting.size() == 1 ? waiting : List.of())
            : waiting.stream()
                .filter(r -> name.equals("*") || r.from().getName().equalsIgnoreCase(name))
                .toList();
    if (waiting.isEmpty() && switched.apply(to) == TeleportRequestState.Refusal.EVERYBODY) {
      Messages.error(to, reason(TeleportRequestState.Refusal.EVERYBODY));
      return;
    }
    if (chosen.isEmpty()) {
      Messages.info(
          to, waiting.isEmpty() ? "Nie masz aktywnych próśb." : "Użyj /akceptuje <nick|*>.");
      return;
    }
    for (Request r : chosen) {
      if (!requests.remove(r.from().getUniqueId(), r)) continue;
      if (!current(r.from()) || !current(r.to()) || protectedDestination(to)) continue;
      // The same rule as /spawn: five seconds of standing still.
      boolean instant = RegionTeleportManager.instantAllowed(ranks.snapshot(), r.from().getUniqueId(), r.from().isOp());
      Messages.info(to, "Zaakceptowano prośbę gracza " + r.from().getName() + ".");
      pl.lokos.core.helpers.ChatIcons.spaced(r.from(), pl.lokos.core.helpers.Colors.color("&#70D6E8"
          + pl.lokos.core.helpers.ChatIcons.TELEPORT + " &#FFD58A" + to.getName() + " &#D8E1EDzaakceptował Twoją prośbę. &#89E5B0" + (instant ? "Teleportacja…" : "Stój spokojnie, teleport ruszy za 5 sekund.")));
      travel.startCustom(
          r.from(),
          to.getName(),
          () -> current(to) && !protectedDestination(to) ? to.getLocation().clone() : null,
          () -> {
            if (!current(r.from()) || !current(to) || !r.from().canSee(to)
                || protectedDestination(to) || refused(r.from())) return false;
            var at = to.getLocation();
            var region = regions.at(at);
            return at.getWorld().getWorldBorder().isInside(at)
                && (region == null || regions.canEnter(r.from(), region));
          },
          instant,
          ok -> {});
    }
  }

  public List<String> suggestions(Player p, boolean accepting) {
    prune(System.currentTimeMillis());
    if (accepting) {
      var names =
          new ArrayList<>(
              requests.values().stream()
                  .filter(r -> r.to() == p)
                  .map(r -> r.from().getName())
                  .toList());
      if (!names.isEmpty()) names.add("*");
      return names;
    }
    if (refused(p)) return List.of();
    return Bukkit.getOnlinePlayers().stream()
        .filter(o -> o != p && current(o) && p.canSee(o) && !protectedDestination(o))
        .map(Player::getName)
        .toList();
  }

  @EventHandler
  public void quit(PlayerQuitEvent event) {
    Player p = event.getPlayer();
    requests.values().removeIf(r -> r.from() == p || r.to() == p);
    cooldown.remove(p.getUniqueId());
    travel.cancel(p, false);
  }

  @Override
  public void close() {
    requests.clear();
    cooldown.clear();
  }
}
