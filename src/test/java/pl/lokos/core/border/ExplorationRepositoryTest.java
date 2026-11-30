package pl.lokos.core.border;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
class ExplorationRepositoryTest {
 @TempDir Path folder;
 @Test void sectorWritesAreIdempotentAndReadsIsolatePlayersWorldsAndWindow()throws Exception{
  String url="jdbc:sqlite:"+folder.resolve("map.db");
  Flyway.configure().table("core_schema_history").dataSource(url,"","").locations("classpath:db/migration/sqlite").load().migrate();
  DatabaseExecutor db=new DatabaseExecutor(){public SqlDialect dialect(){return new SqlDialect(DatabaseType.SQLITE);}public <T>CompletableFuture<T> query(DatabaseManager.SqlOperation<T> work){try(var c=DriverManager.getConnection(url)){return CompletableFuture.completedFuture(work.run(c));}catch(SQLException e){return CompletableFuture.failedFuture(e);}}};
  // Exercise actual repository methods without scheduling Bukkit tasks.
  UUID player=UUID.randomUUID(),other=UUID.randomUUID(),world=UUID.randomUUID(),another=UUID.randomUUID();
  ExplorationRepository repository=new ExplorationRepository(db);
  var near=new ExplorationService.Sector(world,-1,-1);
  repository.remember(player,near).join();repository.remember(player,near).join();
  repository.remember(player,new ExplorationService.Sector(world,5,5)).join();
  repository.remember(other,new ExplorationService.Sector(world,1,0)).join();
  repository.remember(player,new ExplorationService.Sector(another,0,0)).join();
  assertEquals(Set.of(near),repository.nearby(player,world,0,0).join());
  assertEquals(Set.of(new ExplorationService.Sector(world,5,5)),repository.nearby(player,world,5,5).join());
  assertEquals(Set.of(near),repository.within(player,world,-2,2,-2,2).join());
  assertEquals(Set.of(new ExplorationService.Sector(world,5,5)),repository.within(player,world,5,5,5,5).join());
  assertEquals(Set.of(),repository.within(player,world,1,0,1,0).join());
  assertThrows(IllegalArgumentException.class,()->repository.within(player,world,-60,59,-59,58));
  assertEquals(Set.of(near,new ExplorationService.Sector(world,5,5)),repository.all(player,world).join());
  try(var c=DriverManager.getConnection(url);var s=c.createStatement();var r=s.executeQuery("SELECT COUNT(*) FROM core_discovered_sectors")){r.next();assertEquals(4,r.getInt(1));}
  assertTrue(Set.of(near,new ExplorationService.Sector(world,5,5)).contains(repository.latest(player,world).join()));
  assertNull(repository.latest(UUID.randomUUID(),world).join());
 }
 @Test void upgradeRetiresOnlyTartakAndKeepsDrwalAndUnknownNpc()throws Exception{
  String url="jdbc:sqlite:"+folder.resolve("upgrade.db");
  Flyway.configure().table("core_schema_history").dataSource(url,"","").target("135").locations("classpath:db/migration/sqlite").load().migrate();
  try(var c=DriverManager.getConnection(url);var q=c.prepareStatement("INSERT INTO core_npcs(npc_id,kind,world_uuid,x,y,z,yaw,pitch,skin_name,created_at) VALUES(?,?,?,0,65,0,0,0,'Tester',1)")){
   for(String kind:List.of("tartak","drwal","future_kind")){q.setString(1,UUID.randomUUID().toString());q.setString(2,kind);q.setString(3,UUID.randomUUID().toString());q.executeUpdate();}
  }
  Flyway.configure().table("core_schema_history").dataSource(url,"","").locations("classpath:db/migration/sqlite").load().migrate();
  Set<String> kinds=new HashSet<>();try(var c=DriverManager.getConnection(url);var s=c.createStatement();var r=s.executeQuery("SELECT kind FROM core_npcs")){while(r.next())kinds.add(r.getString(1));}
  assertEquals(Set.of("drwal","future_kind"),kinds);
 }
}
