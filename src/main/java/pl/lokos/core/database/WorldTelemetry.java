package pl.lokos.core.database;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.PreparedStatement;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/**
 * Main-thread immutable Bukkit snapshots; only JDBC writes execute off-thread.
 * World "size" is the world-border diameter, not physical region-folder bytes.
 */
public final class WorldTelemetry implements Listener {
    public record WorldSample(String uuid,String name,String environment,double borderDiameter,
                              int chunks,int players,long time,long fullTime,boolean storm,
                              String difficulty,int minHeight,int maxHeight,long capturedAt) {}
    public record PlayerSample(String uuid,String name,String world,
                               double x,double y,double z,double health,int food,
                               int level,int totalExperience,int deaths,int mobKills,
                               int playerKills,int playTicks,long capturedAt) {}

    private final JavaPlugin plugin;
    private final DatabaseExecutor database;
    private final boolean sqlite;
    private java.util.function.Predicate<UUID> authenticated=id->false;

    /** Only approved Discord sessions are eligible for player telemetry. */
    public void setAuthenticated(java.util.function.Predicate<UUID> predicate){
        authenticated=Objects.requireNonNull(predicate);
    }

    public WorldTelemetry(JavaPlugin plugin,DatabaseExecutor database){
        this.plugin=Objects.requireNonNull(plugin);
        this.database=Objects.requireNonNull(database);
        this.sqlite=database.dialect().sqlite();
    }

    static WorldSample snapshotWorld(World world,long now){
        return new WorldSample(world.getUID().toString(),world.getName(),
                world.getEnvironment().name(),world.getWorldBorder().getSize(),
                world.getLoadedChunks().length,world.getPlayers().size(),
                world.getTime(),world.getFullTime(),world.hasStorm(),
                world.getDifficulty().name(),world.getMinHeight(),world.getMaxHeight(),now);
    }
    static PlayerSample snapshotPlayer(Player player,long now){
        Location where=player.getLocation();
        return new PlayerSample(player.getUniqueId().toString(),player.getName(),
                where.getWorld().getUID().toString(),where.getX(),where.getY(),where.getZ(),
                player.getHealth(),player.getFoodLevel(),player.getLevel(),
                player.getTotalExperience(),
                player.getStatistic(Statistic.DEATHS),player.getStatistic(Statistic.MOB_KILLS),
                player.getStatistic(Statistic.PLAYER_KILLS),
                player.getStatistic(Statistic.PLAY_ONE_MINUTE),now);
    }

    public CompletableFuture<Void> capture(){
        // Must be called from Paper main thread. Bukkit objects are never accessed by SQL workers.
        long now=System.currentTimeMillis();
        List<WorldSample> worlds=Bukkit.getWorlds().stream()
                .map(w->snapshotWorld(w,now)).toList();
        List<PlayerSample> players=Bukkit.getOnlinePlayers().stream()
                .filter(p->authenticated.test(p.getUniqueId()))
                .map(p->snapshotPlayer(p,now)).toList();
        return store(worlds,players);
    }

    @EventHandler public void quit(PlayerQuitEvent event){
        if(!authenticated.test(event.getPlayer().getUniqueId()))return;
        long now=System.currentTimeMillis();
        store(List.of(),List.of(snapshotPlayer(event.getPlayer(),now)))
                .exceptionally(error->{
                    plugin.getLogger().log(Level.WARNING,"Nie zapisano statystyk gracza przy wyjściu.",error);
                    return null;
                });
    }

    public CompletableFuture<Void> store(List<WorldSample> worlds,List<PlayerSample> players){
        if(worlds.isEmpty()&&players.isEmpty())return CompletableFuture.completedFuture(null);
        return write(database,worlds,players);
    }

    /** Testable SQL projection independent of Paper's main thread. */
    public static CompletableFuture<Void> write(DatabaseExecutor database,
                                                List<WorldSample> worlds,List<PlayerSample> players){
        if(worlds.isEmpty()&&players.isEmpty())return CompletableFuture.completedFuture(null);
        // The upserts are idempotent (guarded by recorded_at), so one retry on a fresh pooled connection is safe
        // when the first one died, e.g. because the database service was restarted a moment earlier.
        return writeOnce(database,worlds,players).handle((ok,error)->{
            if(error==null)return CompletableFuture.<Void>completedFuture(null);
            if(!connectionLost(error))return CompletableFuture.<Void>failedFuture(error);
            return writeOnce(database,worlds,players);
        }).thenCompose(next->next);
    }

    static boolean connectionLost(Throwable error){
        for(Throwable t=error;t!=null;t=t.getCause()){
            if(t instanceof java.sql.SQLTransientConnectionException)return true;
            if(t instanceof java.sql.SQLException sql&&sql.getSQLState()!=null&&sql.getSQLState().startsWith("08"))return true;
            if(t.getCause()==t)break;
        }
        return false;
    }

    private static CompletableFuture<Void> writeOnce(DatabaseExecutor database,
                                                     List<WorldSample> worlds,List<PlayerSample> players){
        boolean sqlite=database.dialect().sqlite();
        return database.query(connection->{
            String worldQuery="INSERT INTO core_world_snapshots "+
                    "(world_uuid,world_name,environment,border_diameter,loaded_chunks,online_players,"+
                    "world_time,world_full_time,storm,difficulty,min_height,max_height,recorded_at) "+
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?) "+
                    (sqlite?"ON CONFLICT(world_uuid) DO UPDATE SET "+
                    "world_name=excluded.world_name,environment=excluded.environment,"+
                    "border_diameter=excluded.border_diameter,loaded_chunks=excluded.loaded_chunks,"+
                    "online_players=excluded.online_players,world_time=excluded.world_time,"+
                    "world_full_time=excluded.world_full_time,storm=excluded.storm,"+
                    "difficulty=excluded.difficulty,min_height=excluded.min_height,"+
                    "max_height=excluded.max_height,recorded_at=excluded.recorded_at "+
                    "WHERE excluded.recorded_at>=core_world_snapshots.recorded_at":
                    "ON DUPLICATE KEY UPDATE "+
                    "world_name=IF(VALUES(recorded_at)>=recorded_at,VALUES(world_name),world_name),"+
                    "environment=IF(VALUES(recorded_at)>=recorded_at,VALUES(environment),environment),"+
                    "border_diameter=IF(VALUES(recorded_at)>=recorded_at,VALUES(border_diameter),border_diameter),"+
                    "loaded_chunks=IF(VALUES(recorded_at)>=recorded_at,VALUES(loaded_chunks),loaded_chunks),"+
                    "online_players=IF(VALUES(recorded_at)>=recorded_at,VALUES(online_players),online_players),"+
                    "world_time=IF(VALUES(recorded_at)>=recorded_at,VALUES(world_time),world_time),"+
                    "world_full_time=IF(VALUES(recorded_at)>=recorded_at,VALUES(world_full_time),world_full_time),"+
                    "storm=IF(VALUES(recorded_at)>=recorded_at,VALUES(storm),storm),"+
                    "difficulty=IF(VALUES(recorded_at)>=recorded_at,VALUES(difficulty),difficulty),"+
                    "min_height=IF(VALUES(recorded_at)>=recorded_at,VALUES(min_height),min_height),"+
                    "max_height=IF(VALUES(recorded_at)>=recorded_at,VALUES(max_height),max_height),"+
                    "recorded_at=GREATEST(recorded_at,VALUES(recorded_at))");
            String playerQuery="INSERT INTO core_player_live_stats "+
                    "(player_uuid,last_name,world_uuid,pos_x,pos_y,pos_z,health,food_level,"+
                    "experience_level,total_experience,deaths,mob_kills,player_kills,play_ticks,recorded_at) "+
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) "+
                    (sqlite?"ON CONFLICT(player_uuid) DO UPDATE SET "+
                    "last_name=excluded.last_name,world_uuid=excluded.world_uuid,"+
                    "pos_x=excluded.pos_x,pos_y=excluded.pos_y,pos_z=excluded.pos_z,"+
                    "health=excluded.health,food_level=excluded.food_level,"+
                    "experience_level=excluded.experience_level,total_experience=excluded.total_experience,"+
                    "deaths=excluded.deaths,mob_kills=excluded.mob_kills,"+
                    "player_kills=excluded.player_kills,play_ticks=excluded.play_ticks,"+
                    "recorded_at=excluded.recorded_at "+
                    "WHERE excluded.recorded_at>=core_player_live_stats.recorded_at":
                    "ON DUPLICATE KEY UPDATE "+
                    "last_name=IF(VALUES(recorded_at)>=recorded_at,VALUES(last_name),last_name),"+
                    "world_uuid=IF(VALUES(recorded_at)>=recorded_at,VALUES(world_uuid),world_uuid),"+
                    "pos_x=IF(VALUES(recorded_at)>=recorded_at,VALUES(pos_x),pos_x),"+
                    "pos_y=IF(VALUES(recorded_at)>=recorded_at,VALUES(pos_y),pos_y),"+
                    "pos_z=IF(VALUES(recorded_at)>=recorded_at,VALUES(pos_z),pos_z),"+
                    "health=IF(VALUES(recorded_at)>=recorded_at,VALUES(health),health),"+
                    "food_level=IF(VALUES(recorded_at)>=recorded_at,VALUES(food_level),food_level),"+
                    "experience_level=IF(VALUES(recorded_at)>=recorded_at,VALUES(experience_level),experience_level),"+
                    "total_experience=IF(VALUES(recorded_at)>=recorded_at,VALUES(total_experience),total_experience),"+
                    "deaths=IF(VALUES(recorded_at)>=recorded_at,VALUES(deaths),deaths),"+
                    "mob_kills=IF(VALUES(recorded_at)>=recorded_at,VALUES(mob_kills),mob_kills),"+
                    "player_kills=IF(VALUES(recorded_at)>=recorded_at,VALUES(player_kills),player_kills),"+
                    "play_ticks=IF(VALUES(recorded_at)>=recorded_at,VALUES(play_ticks),play_ticks),"+
                    "recorded_at=GREATEST(recorded_at,VALUES(recorded_at))");
            try(PreparedStatement w=connection.prepareStatement(worldQuery);
                PreparedStatement p=connection.prepareStatement(playerQuery)){
                for(WorldSample x:worlds){
                    w.setString(1,x.uuid());w.setString(2,x.name());w.setString(3,x.environment());
                    w.setDouble(4,x.borderDiameter());w.setInt(5,x.chunks());w.setInt(6,x.players());
                    w.setLong(7,x.time());w.setLong(8,x.fullTime());w.setBoolean(9,x.storm());
                    w.setString(10,x.difficulty());w.setInt(11,x.minHeight());w.setInt(12,x.maxHeight());
                    w.setLong(13,x.capturedAt());w.addBatch();
                }
                if(!worlds.isEmpty())w.executeBatch();
                for(PlayerSample x:players){
                    p.setString(1,x.uuid());p.setString(2,x.name());p.setString(3,x.world());
                    p.setDouble(4,x.x());p.setDouble(5,x.y());p.setDouble(6,x.z());
                    p.setDouble(7,x.health());p.setInt(8,x.food());p.setInt(9,x.level());
                    p.setInt(10,x.totalExperience());p.setInt(11,x.deaths());p.setInt(12,x.mobKills());
                    p.setInt(13,x.playerKills());p.setInt(14,x.playTicks());p.setLong(15,x.capturedAt());
                    p.addBatch();
                }
                if(!players.isEmpty())p.executeBatch();
            }
            return null;
        });
    }
}
