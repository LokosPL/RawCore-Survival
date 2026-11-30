package pl.lokos.core.border;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 128 -> 256 recount by explored terrain: 30% of a 256-chunk sector, once, nothing already walked is lost. */
class ExplorationSectorMigrationTest {
    @TempDir Path folder;

    @Test void sectorsAreRecountedByExploredTerrainExactlyOnce()throws Exception{
        String url="jdbc:sqlite:"+folder.resolve("map.db");
        Flyway.configure().table("core_schema_history").dataSource(url,"","").locations("classpath:db/migration/sqlite").load().migrate();
        String p="11111111-1111-1111-1111-111111111111",q="22222222-2222-2222-2222-222222222222",w="33333333-3333-3333-3333-333333333333";
        try(var c=DriverManager.getConnection(url);var s=c.createStatement()){
            // p: all four cells of sector (0,0) discovered: 4 x 20 = 80 >= 77.
            for(int[] cell:new int[][]{{0,0},{1,0},{0,1},{1,1}})s.execute("INSERT INTO core_explored_sectors VALUES('"+p+"','"+w+"',"+cell[0]+","+cell[1]+")");
            // p: sector (5,5): two discovered cells (40) + a partial cell with 40 chunks = 80.
            s.execute("INSERT INTO core_explored_sectors VALUES('"+p+"','"+w+"',10,10)");
            s.execute("INSERT INTO core_explored_sectors VALUES('"+p+"','"+w+"',11,10)");
            s.execute("INSERT INTO core_exploration_progress VALUES('"+p+"','"+w+"',10,11,"+((1L<<40)-1)+",1)");
            // q: one discovered cell (20) in sector (-1,-1): not enough, but the credit stays as progress.
            s.execute("INSERT INTO core_explored_sectors VALUES('"+q+"','"+w+"',-1,-1)");
        }
        try(var c=DriverManager.getConnection(url)){
            var first=ExplorationSectorMigration.migrate(c,true);
            assertTrue(first.ran());assertEquals(2,first.discovered());assertEquals(1,first.players());assertEquals(1,first.credited());
            assertFalse(ExplorationSectorMigration.migrate(c,true).ran(),"runs once");
            Set<String> discovered=new HashSet<>();
            try(var s=c.createStatement();var r=s.executeQuery("SELECT player_uuid,sector_x,sector_z FROM core_discovered_sectors")){
                while(r.next())discovered.add(r.getString(1).charAt(0)+":"+r.getInt(2)+","+r.getInt(3));
            }
            assertEquals(Set.of("1:0,0","1:5,5"),discovered);
            Map<String,Integer> progress=new HashMap<>();
            try(var s=c.createStatement();var r=s.executeQuery("SELECT player_uuid,sector_x,sector_z,chunks FROM core_exploration_progress")){
                while(r.next())progress.put(r.getString(1).charAt(0)+":"+r.getInt(2)+","+r.getInt(3),Long.bitCount(r.getLong(4)));
            }
            assertEquals(Map.of("2:-1,-1",ExplorationSectorMigration.DISCOVERED_CELL),progress,"p's finished cells are cleared, q keeps 20 chunks");
            try(var s=c.createStatement();var r=s.executeQuery("SELECT COUNT(*) FROM core_explored_sectors")){r.next();assertEquals(7,r.getInt(1),"old rows untouched");}
        }
    }
}
