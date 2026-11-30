package pl.lokos.core.manager;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Shared idle clock for the AFK sidebar and paused playtime. An actionbar is only a fallback when the
 * player has hidden the sidebar. AFK-zone reward accounting remains owned by CrateManager.
 */
public final class IdleNotice implements Listener, AutoCloseable {
    public static final long IDLE_MILLIS = AfkSidebar.IDLE_MILLIS;
    private static final String SOURCE = "idle";

    private final JavaPlugin plugin;
    private final Map<UUID, Long> lastActive = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> shown = new ConcurrentHashMap<>();
    private final Map<UUID, Long> zoneEntered = new ConcurrentHashMap<>();
    private final java.util.Set<UUID> actionbarShown = ConcurrentHashMap.newKeySet();
    private final Predicate<Player> eligible;
    private final Predicate<Player> afkZone;
    private final BukkitTask task;
    private volatile boolean closed;
    private Predicate<Player> sidebarAvailable=player->false;
    public void setSidebarAvailable(Predicate<Player> available){sidebarAvailable=Objects.requireNonNull(available);}

    /** Main-thread display snapshot; no SQL, money, key progress or active-time counters are modified. */
    public AfkSidebar.State snapshot(Player player){
        if(closed)return AfkSidebar.ACTIVE;
        long now=System.currentTimeMillis();UUID id=player.getUniqueId();
        boolean allowed,inZone;
        try{allowed=eligible.test(player);inZone=allowed&&afkZone.test(player);}
        catch(RuntimeException unavailable){allowed=false;inZone=false;}
        long entered=inZone?zoneEntered.computeIfAbsent(id,unused->now):now;
        if(!inZone)zoneEntered.remove(id);
        return AfkSidebar.state(allowed,inZone,lastActive.getOrDefault(id,now),entered,now);
    }

    /**
     * @param eligible logged in and playing (not on the login screen, not checked by staff)
     * @param afkZone  player stands in the AFK zone (its own HUD, never the idle notice)
     */
    public IdleNotice(JavaPlugin plugin, Predicate<Player> eligible, Predicate<Player> afkZone) {
        this.plugin = Objects.requireNonNull(plugin);
        this.eligible = Objects.requireNonNull(eligible);
        this.afkZone = Objects.requireNonNull(afkZone);
        long now = System.currentTimeMillis();
        for (Player player : Bukkit.getOnlinePlayers()) lastActive.put(player.getUniqueId(), now);
        this.task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    /** Pure rule: idle after 5 minutes without activity. */
    public static boolean idleAt(long lastActive, long now) {
        return now - lastActive >= IDLE_MILLIS;
    }

    /** True while the player has been inactive for 5 minutes (safe from any thread). */
    public boolean idle(UUID player) {
        Long last = lastActive.get(player);
        return last != null && idleAt(last, System.currentTimeMillis());
    }

    private void active(Player player) {
        if(closed)return;
        lastActive.put(player.getUniqueId(), System.currentTimeMillis());
        if (shown.remove(player.getUniqueId()) != null) {
            Runnable back = () -> {
                if (closed||!player.isOnline()) return;
                actionbarShown.remove(player.getUniqueId());
                ActionBarBridge.clear(player, SOURCE);
                boolean playing;
                try{playing=eligible.test(player)&&!afkZone.test(player);}catch(RuntimeException unavailable){playing=false;}
                if(playing&&snapshot(player).mode()==AfkSidebar.Mode.ACTIVE)
                    ActionBarBridge.send(player, "&#89E5B0Witaj z powrotem! &#A8B7C9Czas gry znów się liczy.", SOURCE + "-back");
            };
            if (Bukkit.isPrimaryThread()) back.run();
            else if(plugin.isEnabled())try{Bukkit.getScheduler().runTask(plugin,back);}
                catch(org.bukkit.plugin.IllegalPluginAccessException stopping){/* shutdown */}
        }
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            lastActive.computeIfAbsent(id, unused -> now);
            AfkSidebar.State state=snapshot(player);
            if(state.mode()!=AfkSidebar.Mode.IDLE){
                shown.remove(id);
                if(actionbarShown.remove(id))ActionBarBridge.clear(player,SOURCE);
                continue;
            }
            boolean first = shown.put(id, Boolean.TRUE) == null;
            boolean onSidebar;
            try{onSidebar=sidebarAvailable.test(player);}catch(RuntimeException unavailable){onSidebar=false;}
            if(onSidebar){if(actionbarShown.remove(id))ActionBarBridge.clear(player,SOURCE);}
            else {
                actionbarShown.add(id);
                ActionBarBridge.send(player,"&#9CF2FFJesteś AFK &#687A8C• &#A8B7C9"+state.elapsedMillis()/60_000L
                        +" min bez ruchu &#687A8C• &#FFE47ARusz się, aby wrócić",SOURCE);
            }
            if (first) pl.lokos.core.gui.CoreSounds.play(player, pl.lokos.core.gui.CoreSounds.NOTICE, .35f, .8f);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void moved(PlayerMoveEvent event) {
        Location from = event.getFrom(), to = event.getTo();
        boolean walked = from.getWorld() != to.getWorld() || from.distanceSquared(to) > 0.0004;
        boolean looked = Math.abs(from.getYaw() - to.getYaw()) > 1.5f || Math.abs(from.getPitch() - to.getPitch()) > 1.5f;
        // Riding a minecart or being pushed by water does not count: the player must walk or look around.
        if ((walked && !event.getPlayer().isInsideVehicle()) || looked) active(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void interacted(PlayerInteractEvent event) {
        active(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void chatted(io.papermc.paper.event.player.AsyncChatEvent event) {
        active(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void command(PlayerCommandPreprocessEvent event) {
        active(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void joined(PlayerJoinEvent event) {
        lastActive.put(event.getPlayer().getUniqueId(), System.currentTimeMillis());
        zoneEntered.remove(event.getPlayer().getUniqueId());shown.remove(event.getPlayer().getUniqueId());actionbarShown.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event) {
        lastActive.remove(event.getPlayer().getUniqueId());
        shown.remove(event.getPlayer().getUniqueId());
        zoneEntered.remove(event.getPlayer().getUniqueId());actionbarShown.remove(event.getPlayer().getUniqueId());
    }

    @Override
    public void close() {
        closed=true;
        task.cancel();
        for(Player player:Bukkit.getOnlinePlayers())if(actionbarShown.contains(player.getUniqueId()))ActionBarBridge.clear(player,SOURCE);
        shown.clear();zoneEntered.clear();actionbarShown.clear();
        // PlayerDataManager still reads idle(UUID) while its last sessions are being closed.
    }
}
