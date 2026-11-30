package pl.lokos.core.border;

import pl.lokos.core.database.DatabaseExecutor;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * One-time recount of discoveries from 128-block sectors to 256-block sectors, by explored terrain:
 * a new sector is discovered when the chunks explored in its four old cells reach 30% of its 256 chunks.
 * <ul>
 *     <li>an old discovered cell counts as {@value #DISCOVERED_CELL} chunks — the least it needed (30% of 64);
 *     the exact chunks were not kept after discovery;</li>
 *     <li>a partially explored cell counts its real chunk bits.</li>
 * </ul>
 * For a sector that does not reach 30%, the credit of its discovered cells is written back as cell progress, so
 * nothing already walked is lost: exploring the rest continues from there. Old rows stay untouched; the whole
 * conversion is one transaction guarded by {@code core_sector_migrations}, so it runs exactly once.
 */
public final class ExplorationSectorMigration {
    public static final String NAME="sector256";
    public static final int DISCOVERED_CELL=20;
    private ExplorationSectorMigration(){}

    record Key(String player,String world,int x,int z){}
    public record Result(boolean ran,int players,int discovered,int credited){}

    public static CompletableFuture<Result> run(DatabaseExecutor database){
        return database.query(c->migrate(c,database.dialect().sqlite()));
    }

    static Result migrate(Connection c,boolean sqlite)throws SQLException{
        boolean auto=c.getAutoCommit();c.setAutoCommit(false);
        try{
            try(var q=c.prepareStatement("SELECT 1 FROM core_sector_migrations WHERE name=?")){
                q.setString(1,NAME);try(var r=q.executeQuery()){if(r.next()){c.rollback();return new Result(false,0,0,0);}}
            }
            // Per cell: chunks known to be explored.
            Map<Key,Integer> cellChunks=new HashMap<>();Set<Key> discoveredCells=new HashSet<>();
            try(var q=c.prepareStatement("SELECT player_uuid,world_uuid,sector_x,sector_z FROM core_explored_sectors");var r=q.executeQuery()){
                while(r.next()){Key k=new Key(r.getString(1),r.getString(2),r.getInt(3),r.getInt(4));discoveredCells.add(k);cellChunks.merge(k,DISCOVERED_CELL,Math::max);}
            }
            try(var q=c.prepareStatement("SELECT player_uuid,world_uuid,sector_x,sector_z,chunks FROM core_exploration_progress");var r=q.executeQuery()){
                while(r.next())cellChunks.merge(new Key(r.getString(1),r.getString(2),r.getInt(3),r.getInt(4)),Long.bitCount(r.getLong(5)),Math::max);
            }
            Map<Key,Integer> sectorChunks=new HashMap<>();
            cellChunks.forEach((cell,chunks)->sectorChunks.merge(new Key(cell.player(),cell.world(),Sectors.ofCell(cell.x()),Sectors.ofCell(cell.z())),chunks,Integer::sum));
            int required=ExplorationService.required(Sectors.CHUNKS*Sectors.CHUNKS);
            long now=System.currentTimeMillis();
            String insert=(sqlite?"INSERT OR IGNORE":"INSERT IGNORE")+" INTO core_discovered_sectors(player_uuid,world_uuid,sector_x,sector_z,discovered_at) VALUES(?,?,?,?,?)";
            Set<String> players=new HashSet<>();int discovered=0,credited=0;
            Set<Key> reached=new HashSet<>();
            try(var q=c.prepareStatement(insert)){
                for(var e:sectorChunks.entrySet()){
                    if(e.getValue()<required)continue;
                    Key k=e.getKey();reached.add(k);players.add(k.player());
                    q.setString(1,k.player());q.setString(2,k.world());q.setInt(3,k.x());q.setInt(4,k.z());q.setLong(5,now);q.addBatch();discovered++;
                }
                q.executeBatch();
            }
            // Cells of sectors that are discovered now: their partial progress is complete.
            try(var q=c.prepareStatement("DELETE FROM core_exploration_progress WHERE player_uuid=? AND world_uuid=? AND sector_x BETWEEN ? AND ? AND sector_z BETWEEN ? AND ?")){
                for(Key k:reached){
                    int cx=Sectors.firstCell(k.x()),cz=Sectors.firstCell(k.z());
                    q.setString(1,k.player());q.setString(2,k.world());q.setInt(3,cx);q.setInt(4,cx+1);q.setInt(5,cz);q.setInt(6,cz+1);q.addBatch();
                }
                q.executeBatch();
            }
            // Old discovered cells of sectors still below 30%: keep their credit as cell progress.
            String upsert=sqlite
                    ?"INSERT INTO core_exploration_progress(player_uuid,world_uuid,sector_x,sector_z,chunks,updated_at) VALUES(?,?,?,?,?,?) "
                    +"ON CONFLICT(player_uuid,world_uuid,sector_x,sector_z) DO UPDATE SET chunks=(core_exploration_progress.chunks | excluded.chunks)"
                    :"INSERT INTO core_exploration_progress(player_uuid,world_uuid,sector_x,sector_z,chunks,updated_at) VALUES(?,?,?,?,?,?) "
                    +"ON DUPLICATE KEY UPDATE chunks=CAST((chunks | VALUES(chunks)) AS SIGNED)";
            try(var q=c.prepareStatement(upsert)){
                for(Key cell:discoveredCells){
                    Key sector=new Key(cell.player(),cell.world(),Sectors.ofCell(cell.x()),Sectors.ofCell(cell.z()));
                    if(reached.contains(sector))continue;
                    q.setString(1,cell.player());q.setString(2,cell.world());q.setInt(3,cell.x());q.setInt(4,cell.z());
                    q.setLong(5,credit());q.setLong(6,now);q.addBatch();credited++;
                }
                q.executeBatch();
            }
            try(var q=c.prepareStatement("INSERT INTO core_sector_migrations(name,done_at) VALUES(?,?)")){
                q.setString(1,NAME);q.setLong(2,now);q.executeUpdate();
            }
            c.commit();
            return new Result(true,players.size(),discovered,credited);
        }catch(SQLException|RuntimeException failure){c.rollback();throw failure;}
        finally{c.setAutoCommit(auto);}
    }
    /** {@value #DISCOVERED_CELL} chunks of a cell, spread over its 8 × 8 grid (which ones is not known any more). */
    static long credit(){
        long bits=0;int set=0;
        for(int i=0;i<64&&set<DISCOVERED_CELL;i+=3){bits|=1L<<i;set++;}
        return bits;
    }
}
