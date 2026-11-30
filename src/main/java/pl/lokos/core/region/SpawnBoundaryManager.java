package pl.lokos.core.region;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.manager.RegionManager;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Red-concrete spawn perimeter follows the actual ground on LOADED chunks.
 * A SQL ownership row is committed BEFORE placing every block. No player
 * building, terrain or tile entity is overwritten. Bounded work per refresh.
 */
public final class SpawnBoundaryManager implements Listener {
    public record Point(String world,int x,int y,int z) {}
    private final JavaPlugin plugin;
    private final DatabaseExecutor database;
    private final RegionManager regions;
    private final AtomicBoolean busy=new AtomicBoolean();
    // Cached list prevents querying tens of thousands of old wall blocks every second.
    private List<Point> pending;
    private boolean dirty=true;
    private String previous="";
    public SpawnBoundaryManager(JavaPlugin plugin,DatabaseExecutor db,RegionManager regions){
        this.plugin=plugin;this.database=db;this.regions=regions;
    }
    public static Set<Long> outline(int minX,int maxX,int minZ,int maxZ){
        if(maxX<minX||maxZ<minZ)throw new IllegalArgumentException("Nieprawidłowe granice.");
        long perimeter=2L*(maxX-minX+1L)+2L*(maxZ-minZ+1L);
        if(perimeter>5000)throw new IllegalArgumentException(
                "Granica spawnu jest zbyt długa (maksymalnie 5000 bloków).");
        Set<Long> points=new LinkedHashSet<>();
        for(int x=minX;x<=maxX;x++){
            points.add(pair(x,minZ));points.add(pair(x,maxZ));
        }
        for(int z=minZ;z<=maxZ;z++){
            points.add(pair(minX,z));points.add(pair(maxX,z));
        }
        return points;
    }
    private static long pair(int x,int z){return (long)x<<32|(z&0xffffffffL);}
    @EventHandler public void loadChunk(ChunkLoadEvent event){
        Region spawn=regions.mainSpawn();
        if(spawn==null||!spawn.world().equals(event.getWorld().getUID()))return;
        int chunkX=event.getChunk().getX(),chunkZ=event.getChunk().getZ();
        if(chunkX*16>spawn.maxX()||chunkX*16+15<spawn.minX()
                ||chunkZ*16>spawn.maxZ()||chunkZ*16+15<spawn.minZ())return;
        dirty=true;
    }

    /** Removal-only migration: NEVER place boundary blocks again. Existing
     * SQL-owned markers are removed in bounded batches whenever their chunks
     * happen to be loaded. No chunk generation, no player block replacement.
     */
    public void tick(){
        if(!plugin.isEnabled()||!busy.compareAndSet(false,true))return;
        if(pending!=null){
            drainLoaded();return;
        }
        database.query(c->{
            List<Point> recorded=new ArrayList<>();
            try(PreparedStatement p=c.prepareStatement(
                    "SELECT world_uuid,block_x,block_y,block_z FROM core_spawn_boundary_blocks");
                ResultSet rs=p.executeQuery()){
                while(rs.next())recorded.add(new Point(rs.getString(1),rs.getInt(2),
                        rs.getInt(3),rs.getInt(4)));
            }
            return recorded;
        }).whenComplete((rows,error)->{
            if(!plugin.isEnabled()){busy.set(false);return;}
            if(error!=null){
                plugin.getLogger().warning("Nie wczytano dawnych znaczników spawnu: "+error);
                busy.set(false);return;
            }
            try{
                Bukkit.getScheduler().runTask(plugin,()->{
                    pending=new ArrayList<>(rows);
                    drainLoaded();
                });
            }catch(org.bukkit.plugin.IllegalPluginAccessException shutdown){
                busy.set(false);
            }
        });
    }
    private void drainLoaded(){
        if(pending==null||pending.isEmpty()){busy.set(false);return;}
        List<Point> done=new ArrayList<>(256);
        for(Point row:pending){
            if(done.size()>=256)break;
            UUID id;
            try{id=UUID.fromString(row.world());}catch(IllegalArgumentException ignored){continue;}
            World world=Bukkit.getWorld(id);
            if(world==null||!world.isChunkLoaded(row.x()>>4,row.z()>>4))continue;
            if(row.y()<world.getMinHeight()||row.y()>=world.getMaxHeight())continue;
            Block block=world.getBlockAt(row.x(),row.y(),row.z());
            if(block.getType()==Material.RED_CONCRETE)block.setType(Material.AIR,false);
            done.add(row);
        }
        if(done.isEmpty()){busy.set(false);return;}
        database.query(c->{
            try(PreparedStatement p=c.prepareStatement(
                    "DELETE FROM core_spawn_boundary_blocks WHERE "+
                            "world_uuid=? AND block_x=? AND block_y=? AND block_z=?")){
                for(Point old:done){
                    p.setString(1,old.world());
                    p.setInt(2,old.x());p.setInt(3,old.y());p.setInt(4,old.z());
                    p.addBatch();
                }
                p.executeBatch();
            }
            return null;
        }).whenComplete((unused,error)->{
            if(error!=null)
                plugin.getLogger().warning("Ponowię zapis usuniętych znaczników: "+error);
            if(!plugin.isEnabled()){busy.set(false);return;}
            try{
                Bukkit.getScheduler().runTask(plugin,()->{
                    if(error==null)pending.removeAll(done);
                    busy.set(false);
                });
            }catch(org.bukkit.plugin.IllegalPluginAccessException shutdown){
                busy.set(false);
            }
        });
    }

}
