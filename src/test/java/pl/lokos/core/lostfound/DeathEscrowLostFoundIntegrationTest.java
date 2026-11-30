package pl.lokos.core.lostfound;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.backup.DeathRecordRepository;
import pl.lokos.core.database.*;

import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** Real SQLite transactions; restart, failure injection, capacity and double run. */
class DeathEscrowLostFoundIntegrationTest {
    @TempDir Path folder;
    Db db;
    LostFoundRepository repo;
    UUID death,owner;
    byte[] bytes={0x12,0x34,0x56};
    long occurredAt,now;
    List<LostFoundRepository.DeathSlot> slots;

    static class Db implements DatabaseExecutor {
        final String url;
        Db(Path file){url="jdbc:sqlite:"+file.toAbsolutePath();}
        @Override public SqlDialect dialect(){return new SqlDialect(DatabaseType.SQLITE);}
        @Override public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> action){
            try(var connection=DriverManager.getConnection(url)){
                try(var s=connection.createStatement()){s.execute("PRAGMA busy_timeout=10000");}
                return CompletableFuture.completedFuture(action.run(connection));
            }catch(SQLException|RuntimeException error){
                return CompletableFuture.failedFuture(error);
            }
        }
    }
    @BeforeEach void schema(){
        db=new Db(folder.resolve("escrow.db"));
        Flyway.configure().dataSource(db.url,"","")
                .table("core_schema_history")
                .locations("classpath:db/migration/sqlite").load().migrate();
        repo=new LostFoundRepository(db);
        death=UUID.randomUUID();owner=UUID.randomUUID();
        now=System.currentTimeMillis();
        occurredAt=now-181_000;
        slots=List.of(new LostFoundRepository.DeathSlot(0,new byte[]{1},"Sword",1),
                new LostFoundRepository.DeathSlot(40,new byte[]{2},"Helmet",1));
        new DeathRecordRepository(db).recordEscrow(new DeathRecordRepository.Capture(
                death,owner,"Tester",occurredAt,UUID.randomUUID(),"world",0,70,0,
                "FALL",null,null,false,2,bytes)).join();
        assertTrue(new DeathRecordRepository(db)
                .markHeadEscrowEligible(death,owner,occurredAt).join());
    }
    String state(){
        return db.query(c->{try(var p=c.prepareStatement(
                "SELECT restore_state FROM core_death_records WHERE death_id=?")){
            p.setString(1,death.toString());
            try(var r=p.executeQuery()){assertTrue(r.next());return r.getString(1);}
        }}).join();
    }
    int count(String table){
        return db.query(c->{try(var s=c.createStatement();
                var r=s.executeQuery("SELECT COUNT(*) FROM "+table)){
            assertTrue(r.next());return r.getInt(1);}
        }).join();
    }
    LostFoundRepository.DeathTransfer run(int capacity){
        return repo.transferExpiredDeath(death,owner,bytes,slots,occurredAt,now,capacity).join();
    }

    @Test void transfersEverySlotAndDeathLeaseAtomically(){
        assertEquals(LostFoundRepository.DeathTransfer.COMMITTED,run(50));
        assertEquals("LOST_FOUND",state());
        assertEquals(2,count("core_lost_found_items"));
        assertEquals(1,count("core_death_lost_found_transfers"));
        assertEquals(2,count("core_death_lost_found_slots"));
        assertEquals(2,repo.page(0).join().size());
        assertEquals(Set.of(slots.get(0).itemId(death),slots.get(1).itemId(death)),
                repo.captured(List.of(slots.get(0).itemId(death),
                        slots.get(1).itemId(death))).join());
        assertEquals(death.toString(),db.query(c->{
            try(var p=c.prepareStatement(
                    "SELECT deposit_id FROM core_death_lost_found_transfers WHERE death_id=?")){
                p.setString(1,death.toString());
                try(var r=p.executeQuery()){assertTrue(r.next());return r.getString(1);}
            }
        }).join());
    }
    @Test void duplicateExecutionAndNewRepositoryAfterRestartNeverDuplicateItems(){
        assertEquals(LostFoundRepository.DeathTransfer.COMMITTED,run(50));
        assertEquals(LostFoundRepository.DeathTransfer.ALREADY,run(50));
        repo=new LostFoundRepository(new Db(folder.resolve("escrow.db")));
        assertEquals(LostFoundRepository.DeathTransfer.ALREADY,run(50));
        assertEquals(2,count("core_lost_found_items"));
        assertEquals(1,count("core_death_lost_found_transfers"));
        assertEquals(2,count("core_death_lost_found_slots"));
    }
    @Test void fullLostFoundLeavesExactEscrowAndNoAuditOrItems(){
        assertEquals(LostFoundRepository.DeathTransfer.FULL,run(1));
        assertEquals("ESCROWED",state());
        assertEquals(0,count("core_lost_found_items"));
        assertEquals(0,count("core_death_lost_found_transfers"));
        assertEquals(0,count("core_death_lost_found_slots"));
        assertEquals(LostFoundRepository.DeathTransfer.COMMITTED,run(2));
    }
    @Test void interruptedPublishRollsBackReserveAndDeathTransition(){
        db.query(c->{try(var s=c.createStatement()){
            s.execute("CREATE TRIGGER reject_helmet BEFORE UPDATE OF item_state "+
                    "ON core_lost_found_items WHEN NEW.item_state=0 AND OLD.item_label='Helmet' "+
                    "BEGIN SELECT RAISE(ABORT,'simulated crash during publish'); END");
        }return null;}).join();
        assertThrows(CompletionException.class,()->run(50));
        assertEquals("ESCROWED",state());
        assertEquals(0,count("core_lost_found_items"));
        assertEquals(0,count("core_death_lost_found_transfers"));
        assertEquals(0,count("core_death_lost_found_slots"));
        db.query(c->{try(var s=c.createStatement()){s.execute("DROP TRIGGER reject_helmet");}return null;}).join();
        assertEquals(LostFoundRepository.DeathTransfer.COMMITTED,run(50));
        assertEquals(2,count("core_lost_found_items"));
    }
    @Test void restartScannerPagesPastPermanentlyHeldEscrows(){
        var history=new DeathRecordRepository(db);
        for(int i=0;i<8;i++){
            UUID old=UUID.randomUUID();
            history.recordEscrow(new DeathRecordRepository.Capture(
                    old,owner,"Tester",occurredAt-(i+1)*1000L,
                    UUID.randomUUID(),"world",0,70,0,
                    "FALL",null,null,false,1,new byte[]{3,4,5})).join();
            assertTrue(history.markHeadEscrowEligible(old,owner,
                    occurredAt-(i+1)*1000L).join());
        }
        var first=history.expiredEscrows(now,8,0).join();
        var second=history.expiredEscrows(now,8,8).join();
        assertEquals(8,first.size());
        assertEquals(1,second.size());
        assertEquals(death,second.getFirst().death());
        assertTrue(history.expiredEscrows(now,8,16).join().isEmpty());
    }
    @Test void historicalEscrowWithoutLiveMarkerIsNotPublished(){
        db.query(c->{try(var p=c.prepareStatement(
                "DELETE FROM core_death_lost_found_eligible WHERE death_id=?")){
            p.setString(1,death.toString());assertEquals(1,p.executeUpdate());
        }return null;}).join();
        assertEquals(LostFoundRepository.DeathTransfer.LOCKED,run(50));
        assertEquals("ESCROWED",state());
        assertEquals(0,count("core_lost_found_items"));
        assertEquals(0,count("core_death_lost_found_transfers"));
        assertTrue(new DeathRecordRepository(db).expiredEscrows(now,8).join().isEmpty());
    }
    @Test void readonlyDeathAndWrongSnapshotAreNeverMinted(){
        db.query(c->{try(var s=c.createStatement()){
            s.execute("UPDATE core_death_records SET restore_state='READ_ONLY'");
        }return null;}).join();
        assertEquals(LostFoundRepository.DeathTransfer.LOCKED,run(50));
        assertEquals(0,count("core_lost_found_items"));
        db.query(c->{try(var s=c.createStatement()){
            s.execute("UPDATE core_death_records SET restore_state='ESCROWED'");
        }return null;}).join();
        assertEquals(LostFoundRepository.DeathTransfer.LOCKED,
                repo.transferExpiredDeath(death,owner,new byte[]{99},slots,occurredAt,now,50).join());
    }
}
