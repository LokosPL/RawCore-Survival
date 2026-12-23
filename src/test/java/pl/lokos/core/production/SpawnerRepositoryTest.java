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
        var repo=new SpawnerRepository(database);
        UUID id=UUID.randomUUID(), owner=UUID.randomUUID(), replacement=UUID.randomUUID();
        database.query(sql->{
            try(var ddlStatement=sql.createStatement()){ddlStatement.execute(ddl);}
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
    }
}
