package pl.lokos.core.mascots;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class MascotGoalCutoverTest {
 @TempDir Path dir;
 @Test void upgradeRetiresOnlyOldWaitingEventsOnceAndPreservesProgressRewardsAndActiveEvent(){
    var db=new MascotRepositoryTest.Db(dir.resolve("upgrade.db"));
    Flyway.configure().dataSource(db.url,"","").table("core_schema_history").locations("classpath:db/migration/sqlite").target("130").load().migrate();
    var repo=new MascotRepository(db,1);UUID actor=MascotRules.mascot("spawn",0);long now=1000000;
    repo.pet(actor,"spawn",UUID.randomUUID(),now,MascotRules.EventKind.PARTY).join();
    repo.pet(actor,"spawn",UUID.randomUUID(),now+1,MascotRules.EventKind.TAG).join();var active=repo.poll(now).join().active();
    db.execute("UPDATE core_mascots SET progress=42,pet_total=142");
    db.execute("INSERT INTO core_key_inbox(player_uuid,crate_type,amount) VALUES('"+UUID.randomUUID()+"','zwykla',7)");
    var latest=Flyway.configure().dataSource(db.url,"","").table("core_schema_history").locations("classpath:db/migration/sqlite").load();latest.migrate();latest.validate();
    assertEquals(1,db.number("SELECT COUNT(*) FROM core_mascot_queue_cutover"));
    assertEquals(1,db.number("SELECT COUNT(*) FROM core_mascot_events WHERE event_state=3"));
    assertEquals(active.id(),new MascotRepository(db).poll(now+100).join().active().id());
    assertEquals(42,db.number("SELECT progress FROM core_mascots"));assertEquals(142,db.number("SELECT pet_total FROM core_mascots"));
    assertEquals(7,db.number("SELECT amount FROM core_key_inbox"));
    repo.poll(active.end()).join();
    for(int i=0;i<58;i++)new MascotRepository(db).pet(actor,"spawn",UUID.randomUUID(),active.end()+200,MascotRules.EventKind.TAG).join();
    assertEquals(1,db.number("SELECT COUNT(*) FROM core_mascot_events WHERE event_state=0"));
    assertEquals(0,latest.migrate().migrationsExecuted);assertEquals(1,db.number("SELECT COUNT(*) FROM core_mascot_events WHERE event_state=0"));
    assertTrue(pl.lokos.core.persistence.EditionDataPolicy.permanentTable("core_mascot_queue_cutover"));
 }
}
