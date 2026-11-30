package pl.lokos.core.border;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.database.DatabaseManager;
import pl.lokos.core.database.DatabaseType;
import pl.lokos.core.database.SqlDialect;
import pl.lokos.core.persistence.EditionDataPolicy;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.*;

class TerrainAtlasRepositoryTest {
    @TempDir Path folder;
    String url;
    TerrainAtlasRepository repository;
    UUID world=UUID.randomUUID();

    @BeforeEach void setup(){
        url="jdbc:sqlite:"+folder.resolve("terrain.db");
        Flyway.configure().table("core_schema_history").dataSource(url,"","")
                .locations("classpath:db/migration/sqlite").load().migrate();
        DatabaseExecutor database=new DatabaseExecutor(){
            @Override public SqlDialect dialect(){return new SqlDialect(DatabaseType.SQLITE);}
            @Override public <T>CompletableFuture<T> query(DatabaseManager.SqlOperation<T> work){
                try(var connection=DriverManager.getConnection(url)){return CompletableFuture.completedFuture(work.run(connection));}
                catch(SQLException error){return CompletableFuture.failedFuture(error);}
            }
        };
        repository=new TerrainAtlasRepository(database);
    }

    @Test void savesUpsertsAndMergesUnknownSamplesWithoutMixingWorlds(){
        byte[] first=new byte[64];first[0]=14;first[5]=(byte)201;
        repository.save(world,List.of(new TerrainAtlasRepository.Tile(-118,117,first))).join();
        byte[] second=new byte[64];second[1]=32;second[5]=(byte)202;
        repository.save(world,List.of(new TerrainAtlasRepository.Tile(-118,117,second))).join();
        repository.save(world,List.of(new TerrainAtlasRepository.Tile(-118,117,second))).join();
        var saved=repository.load(world).join();
        assertEquals(1,saved.size());byte[] merged=saved.get(TerrainAtlasRepository.key(-118,117));
        assertEquals(14,merged[0]);assertEquals(32,merged[1]);assertEquals((byte)202,merged[5]);
        UUID another=UUID.randomUUID();
        assertTrue(repository.load(another).join().isEmpty());
        repository.save(another,List.of(new TerrainAtlasRepository.Tile(-118,117,new byte[64]))).join();
        assertEquals(0,repository.load(another).join().get(TerrainAtlasRepository.key(-118,117))[0]);
        assertArrayEquals(merged,new TerrainAtlasRepository(new DatabaseExecutor(){
            @Override public SqlDialect dialect(){return new SqlDialect(DatabaseType.SQLITE);}
            @Override public <T>CompletableFuture<T> query(DatabaseManager.SqlOperation<T> work){
                try(var c=DriverManager.getConnection(url)){return CompletableFuture.completedFuture(work.run(c));}
                catch(SQLException e){return CompletableFuture.failedFuture(e);}
            }
        }).load(world).join().get(TerrainAtlasRepository.key(-118,117)),"Restart reads the same merged cache");
    }

    @Test void tilesAndSubmittedBatchesOwnTheirByteArrays(){
        byte[] input=new byte[64];input[0]=20;
        var tile=new TerrainAtlasRepository.Tile(0,0,input);input[0]=99;
        byte[] exposed=tile.colors();exposed[0]=98;
        repository.save(world,List.of(tile)).join();
        assertEquals(20,repository.load(world).join().get(TerrainAtlasRepository.key(0,0))[0]);
        assertEquals(20,tile.colors()[0]);
    }

    @Test void invalidCoordinatesLengthsWorldsAndOversizedBatchesAreRejected(){
        for(int coordinate:new int[]{Integer.MIN_VALUE,-119,118,Integer.MAX_VALUE}){
            assertThrows(IllegalArgumentException.class,()->new TerrainAtlasRepository.Tile(coordinate,0,new byte[64]));
            assertThrows(IllegalArgumentException.class,()->new TerrainAtlasRepository.Tile(0,coordinate,new byte[64]));
        }
        for(int length:new int[]{0,63,65,1000})assertThrows(IllegalArgumentException.class,()->new TerrainAtlasRepository.Tile(0,0,new byte[length]));
        assertThrows(IllegalArgumentException.class,()->new TerrainAtlasRepository.Tile(0,0,null));
        assertThrows(NullPointerException.class,()->repository.load(null));
        assertThrows(NullPointerException.class,()->repository.save(null,List.of()));
        List<TerrainAtlasRepository.Tile> tiles=new ArrayList<>();
        for(int i=0;i<65;i++)tiles.add(new TerrainAtlasRepository.Tile(i,0,new byte[64]));
        assertThrows(IllegalArgumentException.class,()->repository.save(world,tiles));
        repository.save(world,List.of()).join();assertTrue(repository.load(world).join().isEmpty());
        assertEquals(55_696,TerrainAtlasRepository.MAX_TILES);
    }

    @Test void maximumBatchIsAcceptedAndAllTilesRemainDistinct(){
        List<TerrainAtlasRepository.Tile> tiles=new ArrayList<>();
        for(int i=0;i<64;i++){byte[] colors=new byte[64];colors[0]=(byte)(i+1);tiles.add(new TerrainAtlasRepository.Tile(i-32,-1,colors));}
        repository.save(world,tiles).join();var saved=repository.load(world).join();
        assertEquals(64,saved.size());
        for(int i=0;i<64;i++)assertEquals((byte)(i+1),saved.get(TerrainAtlasRepository.key(i-32,-1))[0]);
    }

    @Test void malformedHistoricalRowsAndOutOfRangeCoordinatesCannotReachTheRenderer()throws Exception{
        try(var c=DriverManager.getConnection(url);var s=c.createStatement()){
            s.execute("PRAGMA ignore_check_constraints=ON");
            try(var q=c.prepareStatement("INSERT INTO core_map_terrain(world_uuid,sector_x,sector_z,colors) VALUES(?,?,?,?)")){
                q.setString(1,world.toString());q.setInt(2,0);q.setInt(3,0);q.setBytes(4,new byte[63]);q.executeUpdate();
                q.setInt(2,118);q.setBytes(4,new byte[64]);q.executeUpdate();
            }
        }
        assertTrue(repository.load(world).join().isEmpty());
        byte[] repaired=new byte[64];repaired[2]=19;
        repository.save(world,List.of(new TerrainAtlasRepository.Tile(0,0,repaired))).join();
        assertArrayEquals(repaired,repository.load(world).join().get(TerrainAtlasRepository.key(0,0)));
    }

    @Test void aFailedBatchRollsBackEarlierTilesAndTheAtlasResetsWithExploration()throws Exception{
        try(var c=DriverManager.getConnection(url);var s=c.createStatement()){
            s.execute("CREATE TRIGGER reject_second_terrain BEFORE INSERT ON core_map_terrain WHEN NEW.sector_x=1 BEGIN SELECT RAISE(ABORT,'injected'); END");
        }
        byte[] colors=new byte[64];colors[0]=20;
        assertThrows(CompletionException.class,()->repository.save(world,List.of(
                new TerrainAtlasRepository.Tile(0,0,colors),new TerrainAtlasRepository.Tile(1,0,colors))).join());
        assertTrue(repository.load(world).join().isEmpty());
        assertTrue(EditionDataPolicy.RESET_TABLES.contains("core_map_terrain"));
        assertFalse(EditionDataPolicy.permanentTable("core_map_terrain"));
    }
}
