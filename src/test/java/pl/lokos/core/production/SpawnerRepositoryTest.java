package pl.lokos.core.production;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.database.DatabaseManager;
import pl.lokos.core.database.DatabaseType;
import pl.lokos.core.database.SqlDialect;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import static org.junit.jupiter.api.Assertions.*;

class SpawnerRepositoryTest {
    @TempDir Path temp;

    @Test void tokenCannotPlaceTwiceAndDemolitionRotatesItAtomically() throws Exception {
        DatabaseExecutor database=new DatabaseExecutor(){
            @Override public SqlDialect dialect(){return new SqlDialect(DatabaseType.SQLITE);}
            @Override public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> operation){
                try(var connection=DriverManager.getConnection("jdbc:sqlite:"+temp.resolve("spawners.db"))){
                    return CompletableFuture.completedFuture(operation.run(connection));
                }catch(Exception error){return CompletableFuture.failedFuture(error);}
            }
        };
        String ddl;
        try(var input=getClass().getResourceAsStream("/db/migration/sqlite/V188__purchased_spawners.sql")){
            ddl=new String(input.readAllBytes(),StandardCharsets.UTF_8);
        }
        String upgradeDdl;
        try(var input=getClass().getResourceAsStream("/db/migration/sqlite/V191__industry_starter_kit_antibot.sql")){
            upgradeDdl=new String(input.readAllBytes(),StandardCharsets.UTF_8);
        }
        var repo=new SpawnerRepository(database);
        UUID id=UUID.randomUUID(), owner=UUID.randomUUID(), replacement=UUID.randomUUID();
        database.query(sql->{
            try(var ddlStatement=sql.createStatement()){ddlStatement.execute(ddl);for(String part:upgradeDdl.split(";"))if(part.contains("core_purchased_spawners"))ddlStatement.execute(part);}
            repo.issue(sql,id,owner,SpawnerCatalog.SKELETON);
            return null;
        }).join();
        var position=new SpawnerRepository.Position(UUID.randomUUID(),0,64,15);
        var issued=new SpawnerRepository.Device(id,owner,SpawnerCatalog.SKELETON,"plot",owner.toString(),position);
        assertTrue(repo.place(issued).join());
        assertFalse(repo.place(issued).join());
        assertEquals(issued,repo.placed().join().getFirst());
        assertThrows(java.util.concurrent.CompletionException.class,()->repo.release(issued,replacement,owner,sql->{
            throw new java.sql.SQLException("inbox failure");
        }).join());
        assertEquals(issued,repo.placed().join().getFirst());
        assertTrue(repo.release(issued,replacement,owner,sql->{}).join());
        assertFalse(repo.place(issued).join());
        var next=new SpawnerRepository.Device(replacement,owner,SpawnerCatalog.SKELETON,"plot",owner.toString(),position);
        assertTrue(repo.place(next).join());
        // A plot member may place a spawner bought by someone else, and it becomes his token; a copy still fails.
        UUID gift=UUID.randomUUID(),member=UUID.randomUUID();
        database.query(sql->{repo.issue(sql,gift,owner,SpawnerCatalog.SKELETON);return null;}).join();
        var there=new SpawnerRepository.Position(position.world(),5,64,15);
        var byMember=new SpawnerRepository.Device(gift,member,SpawnerCatalog.SKELETON,"plot",owner.toString(),there);
        assertTrue(repo.place(byMember).join());
        assertTrue(repo.placed().join().contains(byMember));
        assertFalse(repo.place(new SpawnerRepository.Device(gift,owner,SpawnerCatalog.SKELETON,"plot",owner.toString(),
                new SpawnerRepository.Position(position.world(),9,64,15))).join());
        // A bought spawner gets its number when it is placed; a cancelled placing leaves nothing behind.
        var bought=new SpawnerRepository.Device(UUID.randomUUID(),member,SpawnerCatalog.SKELETON,"plot",owner.toString(),
                new SpawnerRepository.Position(position.world(),12,64,15));
        assertTrue(repo.placeNew(bought).join());
        assertEquals(bought,repo.stored(bought).join());
        assertTrue(repo.forget(bought).join());
        assertFalse(repo.placed().join().contains(bought));
    }

    @Test void levelsShortenTheWaitAndNeverWeakenASpawner() {
        for(var mob:SpawnerCatalog.values())for(int level=2;level<=SpawnerCatalog.MAX_LEVEL;level++){
            assertTrue(SpawnerCatalog.interval(mob.seconds,level)<=SpawnerCatalog.interval(mob.seconds,level-1));
            assertTrue(SpawnerCatalog.interval(mob.seconds,level)>=mob.seconds/2);
            assertTrue(SpawnerCatalog.fewest(level)>=SpawnerCatalog.fewest(level-1)&&SpawnerCatalog.most(level)>=SpawnerCatalog.most(level-1));
            assertTrue(SpawnerCatalog.upgradeCents(mob.dollars,level)>SpawnerCatalog.upgradeCents(mob.dollars,level-1));
        }
        assertEquals(45,SpawnerCatalog.interval(45,1));
    }

    @Test void levelSurvivesDismantlingAndCannotBeBoughtTwice() throws Exception {
        DatabaseExecutor database=new DatabaseExecutor(){
            @Override public SqlDialect dialect(){return new SqlDialect(DatabaseType.SQLITE);}
            @Override public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> operation){
                try(var connection=DriverManager.getConnection("jdbc:sqlite:"+temp.resolve("levels.db"))){
                    return CompletableFuture.completedFuture(operation.run(connection));
                }catch(Exception error){return CompletableFuture.failedFuture(error);}
            }
        };
        var repo=new SpawnerRepository(database);
        UUID id=UUID.randomUUID(),owner=UUID.randomUUID(),token=UUID.randomUUID();
        database.query(sql->{
            try(var ddl=sql.createStatement()){
                for(String file:new String[]{"V188__purchased_spawners","V191__industry_starter_kit_antibot"})
                    try(var input=getClass().getResourceAsStream("/db/migration/sqlite/"+file+".sql")){
                        for(String part:new String(input.readAllBytes(),StandardCharsets.UTF_8).split(";"))
                            if(!part.isBlank()&&!part.contains("rawstone"))ddl.execute(part);
                    }catch(java.io.IOException error){throw new java.io.UncheckedIOException(error);}
            }
            repo.issue(sql,id,owner,SpawnerCatalog.COW);return null;
        }).join();
        var device=new SpawnerRepository.Device(id,owner,SpawnerCatalog.COW,"plot",owner.toString(),new SpawnerRepository.Position(UUID.randomUUID(),1,64,1));
        assertTrue(repo.place(device).join());
        database.query(sql->{SpawnerRepository.upgrade(sql,id,1);return null;}).join();
        assertTrue(database.query(sql->{SpawnerRepository.upgrade(sql,id,1);return null;}).isCompletedExceptionally());
        repo.count(java.util.Map.of(id,7)).join();
        assertTrue(repo.release(device,token,owner,null).join());
        var again=new SpawnerRepository.Device(token,owner,SpawnerCatalog.COW,"plot2",owner.toString(),device.position());
        assertTrue(repo.place(again).join());
        assertEquals(2,repo.stored(again).join().level());
        assertEquals(7,repo.placed().join().getFirst().spawned());
        assertFalse(repo.place(new SpawnerRepository.Device(token,owner,SpawnerCatalog.BLAZE,"plot",owner.toString(),device.position())).join());
    }
}
