package pl.lokos.core.listeners.players;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.manager.RegionManager;
import pl.lokos.core.manager.RegionTeleportManager;
import pl.lokos.core.manager.PlayerStatusBar;
import pl.lokos.core.region.Region;

/** Pierwsze wejscie, respawn, osobisty czas i actionbar aktualnego podregionu. */
public final class RegionPlayerListener implements Listener {
    private final JavaPlugin plugin;
    private final RegionManager regions;
    private final RegionTeleportManager teleports;
    private final PlayerStatusBar statusBar;
    private final java.util.Map<java.util.UUID,Player> pendingRefresh=new java.util.HashMap<>();
    private final SpawnTimes spawnTimes=new SpawnTimes();
    private final SpawnWeatherOverlay spawnWeather=new SpawnWeatherOverlay();
    private volatile boolean closed;

    public RegionPlayerListener(JavaPlugin plugin,RegionManager regions,RegionTeleportManager teleports,PlayerStatusBar statusBar) {
        this.plugin=plugin;this.regions=regions;this.teleports=teleports;this.statusBar=statusBar;
        regions.start().whenComplete((unused,error)->{
            if(error==null&&!closed&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{
                if(closed)return;
                for(Player player:Bukkit.getOnlinePlayers())refreshSpawnTime(player);
            });
        });
    }

    static void applySpawnTime(Player player,boolean inside,java.util.Map<java.util.UUID,Boolean> states){
        applySpawnTime(player,inside,states,false);
    }

    private static void applySpawnTime(Player player,boolean inside,
                                       java.util.Map<java.util.UUID,Boolean> states,boolean invalidated){
        java.util.UUID id=player.getUniqueId();
        if(!invalidated&&java.util.Objects.equals(states.get(id),inside))return;
        // Visual sky only. World time, block light and night mechanics stay untouched.
        if(inside)player.setPlayerTime(6000L,false);else player.resetPlayerTime();
        states.put(id,inside);
    }

    static boolean insideSpawn(Region spawn,Location at){
        return spawn!=null&&at!=null&&at.getWorld()!=null
                &&spawn.contains(at.getWorld().getUID(),at.getBlockX(),at.getBlockZ());
    }

    /** Main-thread state. A client reload invalidates the cache, not ownership of its overlay. */
    static final class SpawnTimes {
        private final java.util.Map<java.util.UUID,Boolean> applied=new java.util.HashMap<>();
        private final java.util.Set<java.util.UUID> invalidated=new java.util.HashSet<>();

        void invalidate(Player player){invalidated.add(player.getUniqueId());}

        void update(Player player,boolean inside){
            java.util.UUID id=player.getUniqueId();
            applySpawnTime(player,inside,applied,invalidated.contains(id));
            invalidated.remove(id);
        }

        void remove(Player player){
            java.util.UUID id=player.getUniqueId();
            invalidated.remove(id);
            if(Boolean.TRUE.equals(applied.remove(id)))player.resetPlayerTime();
        }

        void resetAll(java.util.function.Function<java.util.UUID,Player> players){
            RuntimeException failure=null;
            try{
                for(var entry:applied.entrySet())if(entry.getValue()){
                    try{
                        Player player=players.apply(entry.getKey());
                        if(player!=null)player.resetPlayerTime();
                    }catch(RuntimeException error){
                        if(failure==null)failure=error;
                        else if(failure!=error)failure.addSuppressed(error);
                    }
                }
            }finally{
                applied.clear();invalidated.clear();
            }
            if(failure!=null)throw failure;
        }
    }

    private void refreshSpawnTime(Player player){
        if(closed||!regions.ready())return;
        boolean inside=insideSpawn(regions.mainSpawn(),player.getLocation());
        spawnTimes.update(player,inside);
        spawnWeather.update(player,inside);
    }

    private void invalidateSpawnTime(Player player){
        spawnTimes.invalidate(player);
        spawnWeather.invalidate(player);
        scheduleRefresh(player);
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void disabled(org.bukkit.event.server.PluginDisableEvent event){
        if(event.getPlugin()!=plugin)return;
        closed=true;
        pendingRefresh.clear();
        try{spawnTimes.resetAll(Bukkit::getPlayer);}
        catch(RuntimeException error){
            plugin.getLogger().log(java.util.logging.Level.WARNING,
                    "Nie zresetowano osobistego czasu jednego lub kilku graczy przy wyłączaniu Core.",error);
        }
        try{spawnWeather.resetAll(Bukkit::getPlayer);}
        catch(RuntimeException error){
            plugin.getLogger().log(java.util.logging.Level.WARNING,
                    "Nie przywrócono osobistej pogody niektórym graczom przy wyłączaniu Core.",error);
        }
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void join(PlayerJoinEvent event) {
        invalidateSpawnTime(event.getPlayer());
        if(event.getPlayer().hasPlayedBefore())return;
        var player=event.getPlayer();
        regions.start().whenComplete((v,error)-> {
            if(error!=null || closed || !plugin.isEnabled())return;
            Bukkit.getScheduler().runTask(plugin,()->{
                if(closed||!player.isOnline()||Bukkit.getPlayer(player.getUniqueId())!=player)return;
                Region spawn=regions.mainSpawn();
                Location target=regions.spawnOf(spawn);
                if(target!=null && (spawn==null || regions.canEnter(player,spawn)))
                    player.teleportAsync(target); // nie wczytujemy chunkow synchronicznie
            });
        });
    }

    @EventHandler(priority=EventPriority.HIGHEST)
    public void respawn(PlayerRespawnEvent event) {
        // Death is handled by CombatManager.
        if(event.getRespawnReason()==PlayerRespawnEvent.RespawnReason.DEATH)return;
        Region spawn=regions.mainSpawn();
        Location loc=regions.spawnOf(spawn);
        if(loc!=null && (spawn==null || regions.canEnter(event.getPlayer(),spawn)))event.setRespawnLocation(loc);
    }

    @EventHandler
    public void quit(PlayerQuitEvent e) {
        teleports.cancel(e.getPlayer(),false);
        statusBar.remove(e.getPlayer().getUniqueId());
        pendingRefresh.remove(e.getPlayer().getUniqueId());
        spawnTimes.remove(e.getPlayer());
        spawnWeather.remove(e.getPlayer());
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void hurt(EntityDamageEvent e) {
        if(e.getEntity() instanceof Player p)teleports.cancel(p,true);
    }

    public void actionbar() {
        if(closed)return;
        // Reconcile region-definition changes and vehicle/dismount updates too.
        // The cache sends no time update while membership and client state are unchanged.
        for(Player player:Bukkit.getOnlinePlayers())refreshSpawnTime(player);
        statusBar.tick();
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void moved(org.bukkit.event.player.PlayerMoveEvent event){
        Location from=event.getFrom(),to=event.getTo();if(to==null)return;
        if(java.util.Objects.equals(from.getWorld(),to.getWorld())
                &&from.getBlockX()==to.getBlockX()&&from.getBlockY()==to.getBlockY()&&from.getBlockZ()==to.getBlockZ())return;
        scheduleRefresh(event.getPlayer());
    }

    private void scheduleRefresh(Player player){
        if(closed||!plugin.isEnabled())return;
        java.util.UUID id=player.getUniqueId();
        statusBar.clearNotice(player,"spawn-exit");
        if(pendingRefresh.put(id,player)==player)return;
        // Run after the accepted move updates Player's location. Coalesce multiple
        // moves in one tick; all overlays then see the same actual destination.
        Bukkit.getScheduler().runTask(plugin,()->{
            if(closed||!pendingRefresh.remove(id,player))return;
            if(player.isOnline()&&Bukkit.getPlayer(id)==player){refreshSpawnTime(player);statusBar.refresh(player);}
        });
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void changedWorld(org.bukkit.event.player.PlayerChangedWorldEvent event){
        invalidateSpawnTime(event.getPlayer());
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void clientLoaded(io.papermc.paper.event.player.PlayerClientLoadedWorldEvent event){
        // Respawn/reconfiguration may replace the client's time state without a
        // block movement. Keep the previous ownership until reconciliation/cleanup.
        invalidateSpawnTime(event.getPlayer());
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void respawned(PlayerRespawnEvent event){invalidateSpawnTime(event.getPlayer());}

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void vehicleMoved(io.papermc.paper.event.entity.EntityMoveEvent event){
        if(!(event.getEntity() instanceof org.bukkit.entity.HappyGhast)||!event.hasChangedPosition())return;
        Location from=event.getFrom(),to=event.getTo();
        if(java.util.Objects.equals(from.getWorld(),to.getWorld())&&from.getBlockX()==to.getBlockX()&&from.getBlockZ()==to.getBlockZ())return;
        for(var passenger:event.getEntity().getPassengers())if(passenger instanceof Player player)scheduleRefresh(player);
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void teleported(org.bukkit.event.player.PlayerTeleportEvent event){
        // Teleports can reload the client even at the same block coordinates.
        // Reconcile against the final location, not a possibly rewritten getTo().
        invalidateSpawnTime(event.getPlayer());
    }
}
