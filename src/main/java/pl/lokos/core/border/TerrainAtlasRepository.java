package pl.lokos.core.border;

import pl.lokos.core.database.DatabaseExecutor;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Shared world terrain colours only: no player positions, plots, rewards or balances. */
public final class TerrainAtlasRepository {
    public static final int COLOR_BYTES=64,MAX_BATCH=64;
    public static final int MIN_SECTOR=Math.floorDiv(-WorldMapBounds.RADIUS,128);
    public static final int MAX_SECTOR=Math.floorDiv(WorldMapBounds.RADIUS-1,128);
    public static final int MAX_TILES=(MAX_SECTOR-MIN_SECTOR+1)*(MAX_SECTOR-MIN_SECTOR+1);
    private final DatabaseExecutor database;

    public record Tile(int x,int z,byte[] colors){
        public Tile {
            validateCoordinates(x,z);
            if(colors==null||colors.length!=COLOR_BYTES)throw new IllegalArgumentException("A terrain tile needs 64 colours");
            colors=colors.clone();
        }
        @Override public byte[] colors(){return colors.clone();}
    }

    public TerrainAtlasRepository(DatabaseExecutor database){this.database=Objects.requireNonNull(database);}
    public static long key(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
    private static void validateCoordinates(int x,int z){
        if(x<MIN_SECTOR||x>MAX_SECTOR||z<MIN_SECTOR||z>MAX_SECTOR)
            throw new IllegalArgumentException("Terrain tile outside the 30k map");
    }

    public CompletableFuture<Map<Long,byte[]>> load(UUID world){
        Objects.requireNonNull(world,"world");
        return database.background("map:terrain-load",c->{
            Map<Long,byte[]> result=new HashMap<>();
            try(var q=c.prepareStatement("SELECT sector_x,sector_z,colors FROM core_map_terrain WHERE world_uuid=? AND sector_x BETWEEN ? AND ? AND sector_z BETWEEN ? AND ? LIMIT "+MAX_TILES)){
                q.setQueryTimeout(3);q.setString(1,world.toString());
                q.setInt(2,MIN_SECTOR);q.setInt(3,MAX_SECTOR);q.setInt(4,MIN_SECTOR);q.setInt(5,MAX_SECTOR);
                try(var rows=q.executeQuery()){
                    while(rows.next()){
                        byte[] colors=rows.getBytes(3);
                        // Damaged historical rows never become render buffers.
                        if(colors!=null&&colors.length==COLOR_BYTES)result.put(key(rows.getInt(1),rows.getInt(2)),colors);
                    }
                }
            }
            return Map.copyOf(result);
        });
    }

    /** Each small batch commits atomically. Zero samples never erase already captured terrain. */
    public CompletableFuture<Void> save(UUID world,List<Tile> tiles){
        Objects.requireNonNull(world,"world");Objects.requireNonNull(tiles,"tiles");
        if(tiles.size()>MAX_BATCH)throw new IllegalArgumentException("Terrain batch exceeds 64 tiles");
        List<Tile> snapshot=List.copyOf(tiles).stream().sorted(java.util.Comparator.comparingInt(Tile::x).thenComparingInt(Tile::z)).toList();
        if(snapshot.isEmpty())return CompletableFuture.completedFuture(null);
        boolean sqlite=database.dialect().sqlite();
        return database.background("map:terrain-save",c->{
            boolean owned=c.getAutoCommit();
            if(owned)c.setAutoCommit(false);
            try{
                merge(c,world,snapshot,sqlite);
                if(owned)c.commit();
                return null;
            }catch(SQLException|RuntimeException error){
                if(owned)try{c.rollback();}catch(SQLException rollback){error.addSuppressed(rollback);}
                throw error;
            }finally{
                if(owned)c.setAutoCommit(true);
            }
        });
    }

    private static void merge(Connection c,UUID world,List<Tile> tiles,boolean sqlite)throws SQLException{
        String insert="INSERT INTO core_map_terrain(world_uuid,sector_x,sector_z,colors) VALUES(?,?,?,?)"+
                (sqlite?" ON CONFLICT(world_uuid,sector_x,sector_z) DO NOTHING":
                        " ON DUPLICATE KEY UPDATE world_uuid=VALUES(world_uuid)");
        String select="SELECT colors FROM core_map_terrain WHERE world_uuid=? AND sector_x=? AND sector_z=?"+(sqlite?"":" FOR UPDATE");
        try(var seed=c.prepareStatement(insert);var read=c.prepareStatement(select);
            var update=c.prepareStatement("UPDATE core_map_terrain SET colors=? WHERE world_uuid=? AND sector_x=? AND sector_z=?")){
            seed.setQueryTimeout(3);read.setQueryTimeout(3);update.setQueryTimeout(3);
            for(Tile tile:tiles){
                byte[] incoming=tile.colors();
                seed.setString(1,world.toString());seed.setInt(2,tile.x());seed.setInt(3,tile.z());seed.setBytes(4,new byte[COLOR_BYTES]);seed.executeUpdate();
                read.setString(1,world.toString());read.setInt(2,tile.x());read.setInt(3,tile.z());
                byte[] merged;
                try(var rows=read.executeQuery()){
                    if(!rows.next())throw new SQLException("Terrain tile disappeared during merge");
                    merged=rows.getBytes(1);
                }
                boolean changed=merged==null||merged.length!=COLOR_BYTES;
                if(changed)merged=new byte[COLOR_BYTES];
                for(int i=0;i<COLOR_BYTES;i++)if(incoming[i]!=0&&incoming[i]!=merged[i]){merged[i]=incoming[i];changed=true;}
                if(!changed)continue; // Repeated captures are idempotent even with MySQL useAffectedRows=true.
                update.setBytes(1,merged);update.setString(2,world.toString());update.setInt(3,tile.x());update.setInt(4,tile.z());
                if(update.executeUpdate()!=1)throw new SQLException("Terrain tile merge did not update one row");
            }
        }
    }
}
