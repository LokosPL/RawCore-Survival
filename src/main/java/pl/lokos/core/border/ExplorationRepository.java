package pl.lokos.core.border;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.border.ExplorationService.Sector;
import java.util.*;
import java.util.concurrent.CompletableFuture;
/** Discovered 256-block sectors (core_discovered_sectors) and per-cell partial progress (core_exploration_progress). */
public final class ExplorationRepository {
 private final DatabaseExecutor database;
 public ExplorationRepository(DatabaseExecutor database){this.database=Objects.requireNonNull(database);}
    /** Discovered map sector (256 × 256); the progress rows of its four 128-block cells are no longer needed. */
    public CompletableFuture<Void> remember(UUID player,Sector sector){
        return database.query(c->{
            String insert=database.dialect().sqlite()?"INSERT OR IGNORE":"INSERT IGNORE";
            try(var q=c.prepareStatement(insert+" INTO core_discovered_sectors(player_uuid,world_uuid,sector_x,sector_z,discovered_at) VALUES(?,?,?,?,?)")){
                q.setString(1,player.toString());q.setString(2,sector.world().toString());q.setInt(3,sector.x());q.setInt(4,sector.z());
                q.setLong(5,System.currentTimeMillis());q.executeUpdate();
            }
            try(var q=c.prepareStatement("DELETE FROM core_exploration_progress WHERE player_uuid=? AND world_uuid=? AND sector_x BETWEEN ? AND ? AND sector_z BETWEEN ? AND ?")){
                int cx=Sectors.firstCell(sector.x()),cz=Sectors.firstCell(sector.z());
                q.setString(1,player.toString());q.setString(2,sector.world().toString());
                q.setInt(3,cx);q.setInt(4,cx+1);q.setInt(5,cz);q.setInt(6,cz+1);q.executeUpdate();
            }
            return null;
        });
    }
    /** Most recently discovered sector of a player in one world (the NPC board centres its map there); null if none. */
    public CompletableFuture<Sector> latest(UUID player,UUID world){
        return database.query(c->{
            try(var q=c.prepareStatement("SELECT sector_x,sector_z FROM core_discovered_sectors WHERE player_uuid=? AND world_uuid=? ORDER BY discovered_at DESC LIMIT 1")){
                q.setString(1,player.toString());q.setString(2,world.toString());
                try(var rows=q.executeQuery()){return rows.next()?new Sector(world,rows.getInt(1),rows.getInt(2)):null;}
            }
        });
    }
    /** Progress of one 128-block cell (8 × 8 chunks, one bit each); {@code sector} holds the cell coordinates. */
    public record Partial(Sector sector,long chunks){}
    /** The 512 most recently touched cells of not yet discovered sectors of one player. */
    public CompletableFuture<List<Partial>> progress(UUID player){
        return database.query(c->{
            List<Partial> result=new ArrayList<>();
            try(var q=c.prepareStatement("SELECT world_uuid,sector_x,sector_z,chunks FROM core_exploration_progress WHERE player_uuid=? ORDER BY updated_at DESC LIMIT 512")){
                q.setQueryTimeout(3);q.setString(1,player.toString());
                try(var rows=q.executeQuery()){while(rows.next()){
                    UUID world;try{world=UUID.fromString(rows.getString(1));}catch(IllegalArgumentException invalid){continue;}
                    result.add(new Partial(new Sector(world,rows.getInt(2),rows.getInt(3)),rows.getLong(4)));
                }}
            }
            return List.copyOf(result);
        });
    }
    /** Merges (bitwise OR) visited chunks; never forgets a chunk already stored. One transaction per batch. */
    public CompletableFuture<Void> saveProgress(UUID player,List<Partial> rows,long now){
        if(rows.isEmpty())return CompletableFuture.completedFuture(null);
        List<Partial> copy=List.copyOf(rows);
        return database.query(c->{
            String sql=database.dialect().sqlite()
                    ?"INSERT INTO core_exploration_progress(player_uuid,world_uuid,sector_x,sector_z,chunks,updated_at) VALUES(?,?,?,?,?,?) "
                    +"ON CONFLICT(player_uuid,world_uuid,sector_x,sector_z) DO UPDATE SET chunks=(core_exploration_progress.chunks | excluded.chunks),updated_at=excluded.updated_at"
                    :"INSERT INTO core_exploration_progress(player_uuid,world_uuid,sector_x,sector_z,chunks,updated_at) VALUES(?,?,?,?,?,?) "
                    +"ON DUPLICATE KEY UPDATE chunks=CAST((chunks | VALUES(chunks)) AS SIGNED),updated_at=VALUES(updated_at)";
            // MySQL bit operators return BIGINT UNSIGNED; CAST keeps chunk 63 (sign bit) storable in the signed column.
            boolean auto=c.getAutoCommit();c.setAutoCommit(false);
            try(var q=c.prepareStatement(sql)){
                for(Partial row:copy){
                    q.setString(1,player.toString());q.setString(2,row.sector().world().toString());
                    q.setInt(3,row.sector().x());q.setInt(4,row.sector().z());q.setLong(5,row.chunks());q.setLong(6,now);q.addBatch();
                }
                q.executeBatch();c.commit();
            }catch(java.sql.SQLException|RuntimeException failure){c.rollback();throw failure;}
            finally{c.setAutoCommit(auto);}
            return null;
        });
    }
    /** Every sector the player has visited in one world (the /mapa history), for RTP SOLO. */
    public CompletableFuture<Set<Sector>> all(UUID player,UUID world){
        return database.query(c->{
            Set<Sector> result=new HashSet<>();
            try(var q=c.prepareStatement("SELECT sector_x,sector_z FROM core_discovered_sectors WHERE player_uuid=? AND world_uuid=?")){
                q.setString(1,player.toString());q.setString(2,world.toString());
                try(var rows=q.executeQuery()){while(rows.next())result.add(new Sector(world,rows.getInt(1),rows.getInt(2)));}
            }return Set.copyOf(result);
        });
    }
    /** Bounded, indexed history for solo RTP; old sectors outside the unlocked border do not count. */
    public CompletableFuture<Set<Sector>> within(UUID player,UUID world,int minX,int maxX,int minZ,int maxZ){
        int min=Math.floorDiv(-WorldMapBounds.RADIUS,Sectors.SIZE),max=Math.floorDiv(WorldMapBounds.RADIUS-1,Sectors.SIZE);
        if(minX>maxX||minZ>maxZ)return CompletableFuture.completedFuture(Set.of());
        if(minX<min||maxX>max||minZ<min||maxZ>max)throw new IllegalArgumentException("History outside map bounds");
        return database.query(c->{
            Set<Sector> result=new HashSet<>();
            try(var q=c.prepareStatement("SELECT sector_x,sector_z FROM core_discovered_sectors WHERE player_uuid=? AND world_uuid=? AND sector_x BETWEEN ? AND ? AND sector_z BETWEEN ? AND ?")){
                q.setQueryTimeout(2);
                q.setString(1,player.toString());q.setString(2,world.toString());
                q.setInt(3,minX);q.setInt(4,maxX);q.setInt(5,minZ);q.setInt(6,maxZ);
                try(var rows=q.executeQuery()){while(rows.next())result.add(new Sector(world,rows.getInt(1),rows.getInt(2)));}
            }return Set.copyOf(result);
        });
    }
    public CompletableFuture<Set<Sector>> nearby(UUID player,UUID world,int x,int z){
        return database.query(c->{
            Set<Sector> result=new HashSet<>();
            try(var q=c.prepareStatement("SELECT sector_x,sector_z FROM core_discovered_sectors WHERE player_uuid=? AND world_uuid=? AND sector_x BETWEEN ? AND ? AND sector_z BETWEEN ? AND ?")){
                q.setString(1,player.toString());q.setString(2,world.toString());q.setInt(3,x-2);q.setInt(4,x+2);q.setInt(5,z-1);q.setInt(6,z+1);
                try(var rows=q.executeQuery()){while(rows.next())result.add(new Sector(world,rows.getInt(1),rows.getInt(2)));}
            }return Set.copyOf(result);
        });
    }
}
