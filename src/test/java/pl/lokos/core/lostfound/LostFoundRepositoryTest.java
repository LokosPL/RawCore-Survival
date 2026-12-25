package pl.lokos.core.lostfound;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.*;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class LostFoundRepositoryTest {
    @TempDir Path folder;Db db;LostFoundRepository repository;
    final UUID entity=UUID.randomUUID(),player=UUID.randomUUID();
    @BeforeEach void schema(){
        db=new Db(folder.resolve("depot.db"));
        Flyway.configure().dataSource(db.url,"","").table("core_schema_history").locations("classpath:db/migration/sqlite").load().migrate();
        repository=new LostFoundRepository(db);repository.ready().join();
    }
    long count(String table){return db.query(c->{try(var s=c.createStatement();var r=s.executeQuery("SELECT COUNT(*) FROM "+table)){r.next();return r.getLong(1);}}).join();}
    private LostFoundRepository.Candidate legacy(LostFoundRepository.Entry row,String key,int limit){
        return new LostFoundRepository.Candidate(row.id(),row.payload(),row.label(),row.amount(),10,key,limit);
    }
    @Test void preV129StacksCompactLosslesslyAndRetainSpentWorldReceipts(){
        String key="b".repeat(64);
        UUID a=UUID.randomUUID(),b=UUID.randomUUID(),c=UUID.randomUUID();
        repository.capture(a,new byte[]{1},"Iron",40,1,100).join();
        repository.capture(b,new byte[]{1},"Iron",40,2,100).join();
        repository.capture(c,new byte[]{1},"Iron",10,3,100).join();
        List<LostFoundRepository.Candidate> batch=repository.legacyStacks().join().stream()
                .map(row->legacy(row,key,64)).toList();
        repository.indexLegacyStacks(batch).join();
        assertTrue(repository.legacyStacks().join().isEmpty());
        var rows=repository.page(0).join();
        assertEquals(List.of(64,26),rows.stream().map(LostFoundRepository.Entry::amount).toList());
        assertEquals(new LostFoundRepository.Stats(2,90),repository.stats().join());
        assertEquals(Set.of(a,b,c),repository.captured(List.of(a,b,c)).join());
        repository.indexLegacyStacks(batch).join(); // replay/restart does not add items
        assertEquals(new LostFoundRepository.Stats(2,90),repository.stats().join());
        assertTrue(repository.capture(c,new byte[]{1},"restored copy",10,4,100).join());
        assertEquals(new LostFoundRepository.Stats(2,90),repository.stats().join());
        assertNotNull(repository.take(a,player,5,64,64,new byte[]{9}).join());
    }
    @Test void stacksOlderThanTheCutoffLeaveForGoodOthersStay(){
        UUID old=UUID.randomUUID(),fresh=UUID.randomUUID(),taken=UUID.randomUUID();
        repository.capture(old,new byte[]{1},"Old",5,1_000,100).join();
        repository.capture(fresh,new byte[]{2},"Fresh",7,9_000,100).join();
        repository.capture(taken,new byte[]{3},"Taken",1,1_500,100).join();
        assertNotNull(repository.take(taken,player,1).join());
        assertEquals(1,repository.expire(5_000,500).join());
        assertEquals(new LostFoundRepository.Stats(1,7),repository.stats().join());
        assertEquals(0,repository.expire(5_000,500).join(),"Second pass finds nothing");
        assertEquals(1,repository.expire(10_000,500).join());
        assertEquals(new LostFoundRepository.Stats(0,0),repository.stats().join());
    }
    @Test void legacyIndexingDoesNotResurrectTakenOrChangedRowsAndSkipsUniqueItems(){
        UUID other=UUID.randomUUID();
        repository.capture(entity,new byte[]{1},"Iron",12,1,100).join();
        repository.capture(other,new byte[]{2},"Signed item",1,2,100).join();
        var snapshot=repository.legacyStacks().join();
        repository.take(entity,player,3).join();
        repository.indexLegacyStacks(snapshot.stream().map(row->legacy(row,
                row.id().equals(other)?"":"a".repeat(64),64)).toList()).join();
        assertEquals(new LostFoundRepository.Stats(1,1),repository.stats().join());
        assertTrue(repository.legacyStacks().join().isEmpty());
        assertEquals(1,count("core_pass_deliveries"));
    }
    @Test void legacyCompactionFailureRollsBackEveryStackAndCanBeRetried(){
        repository.capture(entity,new byte[]{1},"Iron",8,1,100).join();
        repository.capture(UUID.randomUUID(),new byte[]{1},"Iron",8,2,100).join();
        var batch=repository.legacyStacks().join().stream().map(row->legacy(row,"c".repeat(64),64)).toList();
        db.query(c->{try(var s=c.createStatement()){
            s.execute("CREATE TRIGGER reject_compaction BEFORE UPDATE ON core_lost_found_items "+
                    "WHEN NEW.item_amount>OLD.item_amount BEGIN SELECT RAISE(ABORT,'compaction'); END");
        }return null;}).join();
        assertThrows(CompletionException.class,()->repository.indexLegacyStacks(batch).join());
        assertEquals(new LostFoundRepository.Stats(2,16),repository.stats().join());
        assertEquals(2,repository.legacyStacks().join().size());
        db.query(c->{try(var s=c.createStatement()){s.execute("DROP TRIGGER reject_compaction");}return null;}).join();
        repository.indexLegacyStacks(batch).join();
        assertEquals(new LostFoundRepository.Stats(1,16),repository.stats().join());
    }
    @Test void newLostFoundDeliveryIsRetrievedDirectlyBehindMoreThanOneHundredOldRewards(){
        db.query(c->{try(var p=c.prepareStatement("INSERT INTO core_pass_deliveries "+
                "(delivery_id,season_id,player_uuid,level_number,track,item_payload,item_label,created_at) "+
                "VALUES(?,'old',?,0,'FREE',?,'Old reward',1)")){
            for(int i=0;i<110;i++){
                p.setString(1,UUID.randomUUID().toString());p.setString(2,player.toString());p.setBytes(3,new byte[]{1});p.addBatch();
            }
            p.executeBatch();
        }return null;}).join();
        repository.capture(entity,new byte[]{7},"New diamond",1,2,100).join();
        UUID delivery=repository.take(entity,player,10).join();
        var inbox=new pl.lokos.core.pass.BattlePassRepository(db);
        assertTrue(inbox.deliveries(player).join().stream().noneMatch(row->row.id().equals(delivery)));
        var row=inbox.delivery(player,delivery).join().orElseThrow();
        assertArrayEquals(new byte[]{7},row.payload());assertEquals("LOST",row.track());
        assertTrue(inbox.delivery(UUID.randomUUID(),delivery).join().isEmpty());
        assertTrue(inbox.deliveryState(delivery,0,1,"").join());
        assertFalse(inbox.deliveryState(delivery,0,1,"").join());
        assertTrue(inbox.deliveryState(delivery,1,2,"").join());
        assertTrue(inbox.delivery(player,delivery).join().isEmpty());
    }
    @Test void capturedWorldCopyRemainsSpentAfterPublicWithdrawalAndRestart(){
        byte[] original={1,2,3};assertTrue(repository.capture(entity,original,"Named sword",1,1,100).join());original[0]=99;
        assertArrayEquals(new byte[]{1,2,3},repository.page(0).join().getFirst().payload());
        UUID delivery=repository.take(entity,player,2).join();assertNotNull(delivery);
        var restarted=new LostFoundRepository(db);assertEquals(Set.of(entity),restarted.captured(List.of(entity)).join());
        assertTrue(restarted.page(0).join().isEmpty());
        assertEquals(delivery,restarted.take(entity,player,3).join());
        assertNull(restarted.take(entity,UUID.randomUUID(),3).join());
        assertTrue(restarted.capture(entity,new byte[]{9},"Restored world copy",1,4,100).join());
        assertTrue(restarted.page(0).join().isEmpty());assertEquals(1,count("core_pass_deliveries"));
        assertEquals("LOST",db.query(c->{try(var p=c.prepareStatement(
                "SELECT track FROM core_pass_deliveries WHERE delivery_id=?")){
            p.setString(1,delivery.toString());try(var rs=p.executeQuery()){
                assertTrue(rs.next());return rs.getString(1);
            }
        }}).join());
    }
    @Test void strictMysqlLengthGuardAllowsWithdrawalAndKeepsUniqueReceipt(){
        // SQLite ignores VARCHAR(8). Simulate MySQL strict mode to catch invalid track values.
        db.query(c->{try(var p=c.createStatement()){
            p.execute("CREATE TRIGGER enforce_track_length BEFORE INSERT ON core_pass_deliveries "
                    +"WHEN length(NEW.track)>8 BEGIN SELECT RAISE(ABORT,'track exceeds VARCHAR(8)'); END");
        }return null;}).join();
        repository.capture(entity,new byte[]{1,2,3},"Long-lived sword",1,1,100).join();
        UUID id=repository.take(entity,player,2).join();
        assertNotNull(id);
        assertEquals(id,new LostFoundRepository(db).take(entity,player,3).join());
        assertEquals(1,count("core_pass_deliveries"));
        assertTrue(pl.lokos.core.persistence.EditionDataPolicy.PERMANENT_DELIVERIES.contains("'LOST'"));
        assertTrue(pl.lokos.core.persistence.EditionDataPolicy.PERMANENT_DELIVERIES.contains("'LOST_FOUND'"));
    }
    @Test void failedInboxInsertRollsBackPublicRemovalAndPayload(){
        repository.capture(entity,new byte[]{1,2},"Diamond",5,1,100).join();
        db.query(c->{try(var p=c.createStatement()){p.execute("CREATE TRIGGER fail_lost_found BEFORE INSERT ON core_pass_deliveries BEGIN SELECT RAISE(ABORT,'injected inbox error'); END");}return null;}).join();
        assertThrows(CompletionException.class,()->repository.take(entity,player,2).join());
        assertEquals(1,repository.page(0).join().size());assertArrayEquals(new byte[]{1,2},repository.page(0).join().getFirst().payload());
        assertEquals(0,count("core_pass_deliveries"));
        db.query(c->{try(var p=c.createStatement()){p.execute("DROP TRIGGER fail_lost_found");}return null;}).join();
        assertNotNull(repository.take(entity,player,3).join());
    }
    @Test void twoPlayersRacingForSameStackCreateOneDelivery()throws Exception{
        repository.capture(entity,new byte[]{1},"Emerald",64,1,100).join();
        var other=UUID.randomUUID();
        try(var executor=Executors.newFixedThreadPool(2)){
            var first=CompletableFuture.supplyAsync(()->repository.take(entity,player,2).join(),executor);
            var second=CompletableFuture.supplyAsync(()->repository.take(entity,other,2).join(),executor);
            int winners=(first.get()==null?0:1)+(second.get()==null?0:1);assertEquals(1,winners);
        }
        assertEquals(1,count("core_pass_deliveries"));assertEquals(1,count("core_lost_found_items"));
    }
    @Test void capacityAndStatsRemainBoundedAndTakenStackFreesSpace(){
        assertTrue(repository.capture(entity,new byte[]{1},"Diamond",64,1,1).join());
        UUID next=UUID.randomUUID();assertFalse(repository.capture(next,new byte[]{2},"Iron",8,2,1).join());
        assertEquals(new LostFoundRepository.Stats(1,64),repository.stats().join());
        repository.take(entity,player,3).join();assertTrue(repository.capture(next,new byte[]{2},"Iron",8,4,1).join());
        assertEquals(new LostFoundRepository.Stats(1,8),repository.stats().join());
    }
    @Test void duplicateCaptureCannotReplaceOriginalOrIncreaseAmount(){
        repository.capture(entity,new byte[]{1},"Original",2,1,100).join();
        repository.capture(entity,new byte[]{9},"Forged retry",64,2,100).join();
        var entry=repository.page(0).join().getFirst();assertEquals("Original",entry.label());assertEquals(2,entry.amount());assertArrayEquals(new byte[]{1},entry.payload());
    }
    @Test void pagesHaveOneLookaheadWithoutRepeatingVisibleStacks(){
        for(int i=0;i<91;i++)repository.capture(UUID.randomUUID(),new byte[]{1},"Stack",1,i,100).join();
        assertEquals(46,repository.page(0).join().size());assertEquals(46,repository.page(1).join().size());assertEquals(1,repository.page(2).join().size());
        Set<UUID> shown=new HashSet<>();for(int page=0;page<3;page++)for(var row:repository.page(page).join().stream().limit(45).toList())assertTrue(shown.add(row.id()));
        assertEquals(91,shown.size());
    }
    @Test void batchCapturesWithOneSqlJobAndPreservesCapacityAndTombstones(){
        var first=UUID.randomUUID();
        var second=UUID.randomUUID();
        var third=UUID.randomUUID();
        var records=List.of(
                new LostFoundRepository.Candidate(first,new byte[]{1},"First",1,1),
                new LostFoundRepository.Candidate(second,new byte[]{2},"Second",1,2),
                new LostFoundRepository.Candidate(third,new byte[]{3},"Third",1,3));
        int jobsBefore=db.executed.get();
        var result=repository.captureBatch(records,2).join();
        assertEquals(1,db.executed.get()-jobsBefore,"One SQL job must capture the whole group");
        assertEquals(Map.of(first,true,second,true,third,false),result);
        assertEquals(2,count("core_lost_found_items"));
        assertEquals(2,repository.stats().join().stacks());
        UUID receipt=repository.take(first,player,4).join();
        assertNotNull(receipt);
        // A stored entity can reappear after a world rollback; it cannot pay twice.
        assertEquals(Map.of(first,true,third,true),new LostFoundRepository(db).captureBatch(List.of(
                records.get(0),records.get(2)),2).join());
        assertEquals(1,count("core_pass_deliveries"));
        assertEquals(2,repository.stats().join().stacks());
        assertEquals(Set.of(first,second,third),repository.captured(List.of(first,second,third)).join());
    }

    @Test void batchIsAtomicWhenOneItemFailsAndCanBeRetriedWithoutLoss(){
        var first=UUID.randomUUID();
        var second=UUID.randomUUID();
        var records=List.of(
                new LostFoundRepository.Candidate(first,new byte[]{3},"Normal",1,1),
                new LostFoundRepository.Candidate(second,new byte[]{4},"FailMe",1,2));
        db.query(c->{try(var statement=c.createStatement()){
            statement.execute("CREATE TRIGGER reject_part_of_batch BEFORE INSERT ON core_lost_found_items "
                    +"WHEN NEW.item_label='FailMe' BEGIN SELECT RAISE(ABORT,'injected failure'); END");
        }return null;}).join();
        assertThrows(CompletionException.class,()->repository.captureBatch(records,50).join());
        assertEquals(0,count("core_lost_found_items"),"Earlier successful entries must roll back");
        db.query(c->{try(var statement=c.createStatement()){
            statement.execute("DROP TRIGGER reject_part_of_batch");
        }return null;}).join();
        assertEquals(Map.of(first,true,second,true),repository.captureBatch(records,50).join());
        assertEquals(2,count("core_lost_found_items"));
    }

    @Test void batchRejectsDuplicatesOversizeAndCopiesPayloadBeforeDispatch(){
        UUID id=UUID.randomUUID();
        byte[] payload=new byte[]{1,2,3};
        var candidate=new LostFoundRepository.Candidate(id,payload,"Snapshot",1,1);
        payload[0]=99;
        assertEquals(1,candidate.payload()[0]);
        byte[] exposed=candidate.payload();exposed[0]=99;
        assertEquals(1,candidate.payload()[0]);
        assertThrows(IllegalArgumentException.class,()->repository.captureBatch(List.of(candidate,candidate),50));
        assertThrows(IllegalArgumentException.class,()->repository.captureBatch(
                Collections.nCopies(LostFoundRepository.CAPTURE_BATCH_LIMIT+1,candidate),50));
        assertEquals(Map.of(id,true),repository.captureBatch(List.of(candidate),50).join());
        assertArrayEquals(new byte[]{1,2,3},repository.page(0).join().getFirst().payload());
    }

    @Test void ordinaryStacksMergeWithoutLosingOriginalWorldEntityUuids(){
        String key="a".repeat(64);
        UUID first=UUID.randomUUID(),second=UUID.randomUUID(),third=UUID.randomUUID();
        var items=List.of(new LostFoundRepository.Candidate(first,new byte[]{1},"Dirt",30,1,key,64),
                new LostFoundRepository.Candidate(second,new byte[]{2},"Dirt",20,2,key,64),
                new LostFoundRepository.Candidate(third,new byte[]{3},"Dirt",25,3,key,64));
        assertEquals(Map.of(first,true,second,true,third,true),
                repository.captureBatch(items,10).join());
        assertEquals(2,repository.stats().join().stacks());
        assertEquals(75,repository.stats().join().items());
        assertEquals(Set.of(first,second,third),repository.captured(List.of(first,second,third)).join());
        var stacks=repository.page(0).join();
        assertEquals(2,stacks.size());
        assertEquals(64,stacks.get(0).amount());
        assertEquals(11,stacks.get(1).amount());
        // A replayed world save cannot fill the chest a second time.
        assertTrue(repository.capture(second,new byte[]{90},"Forged copy",20,10,100).join());
        assertEquals(75,repository.stats().join().items());
    }
    @Test void partialTakeFromMergedStackReservesOneDeliveryAndRetainsRemainder(){
        String key="b".repeat(64);
        var one=new LostFoundRepository.Candidate(entity,new byte[]{1,2},"Emerald",50,1,key,64);
        repository.captureBatch(List.of(one),10).join();
        UUID delivery=repository.take(entity,player,2,50,25,new byte[]{7,8}).join();
        assertNotNull(delivery);
        assertEquals(25,repository.page(0).join().getFirst().amount());
        assertArrayEquals(new byte[]{7,8},db.query(c->{
            try(var p=c.prepareStatement("SELECT item_payload FROM core_pass_deliveries WHERE delivery_id=?")){
                p.setString(1,delivery.toString());
                try(var r=p.executeQuery()){assertTrue(r.next());return r.getBytes(1);}
            }
        }).join());
        assertNull(repository.take(entity,UUID.randomUUID(),3,50,25,new byte[]{7}).join(),
                "Stale GUI snapshot cannot mint another 25 items");
        UUID last=repository.take(entity,player,4,25,25,new byte[]{9}).join();
        assertNotNull(last);
        assertTrue(repository.page(0).join().isEmpty());
        assertEquals(2,count("core_pass_deliveries"));
        assertEquals(Set.of(entity),repository.captured(List.of(entity)).join());
    }
    @Test void invisibleDepositEscrowCannotBeClaimedUntilItIsPublished(){
        String key="c".repeat(64);
        UUID depositor=UUID.randomUUID(),pending=UUID.randomUUID();
        assertEquals(pending,repository.reserveDeposit(depositor,pending,
                new byte[]{6},"Diamond",16,1,key,64,100).join());
        assertTrue(repository.page(0).join().isEmpty());
        assertEquals(1,new LostFoundRepository(db).reservedDeposits().join().size());
        assertFalse(repository.capture(UUID.randomUUID(),new byte[]{7},"Other",1,3,1).join(),
                "Invisible escrow still reserves one capacity slot");
        assertTrue(repository.publishDeposit(depositor,pending).join());
        assertFalse(repository.publishDeposit(depositor,pending).join());
        assertEquals(1,repository.page(0).join().size());
        assertEquals(16,repository.page(0).join().getFirst().amount());
        assertTrue(repository.reservedDeposits().join().isEmpty());
        assertEquals(Set.of(pending),repository.captured(List.of(pending)).join());
    }
    @Test void canceledDepositNeverBecomesPublicAndReusesNoOldDelivery(){
        UUID depositor=UUID.randomUUID(),pending=UUID.randomUUID();
        repository.reserveDeposit(depositor,pending,new byte[]{3},"Stone",2,1,"",64,100).join();
        assertFalse(repository.cancelDeposit(UUID.randomUUID(),pending).join());
        assertTrue(repository.cancelDeposit(depositor,pending).join());
        assertTrue(repository.page(0).join().isEmpty());
        assertTrue(repository.reservedDeposits().join().isEmpty());
        assertEquals(0,count("core_pass_deliveries"));
    }
    @Test void depositPublishingMergesIntoExistingOrdinaryStack(){
        String key="d".repeat(64);
        repository.captureBatch(List.of(new LostFoundRepository.Candidate(entity,new byte[]{3},"Iron",50,1,key,64)),100).join();
        UUID deposit=UUID.randomUUID(),owner=UUID.randomUUID();
        repository.reserveDeposit(owner,deposit,new byte[]{4},"Iron",10,2,key,64,100).join();
        assertTrue(repository.publishDeposit(owner,deposit).join());
        assertEquals(1,repository.stats().join().stacks());
        assertEquals(60,repository.page(0).join().getFirst().amount());
        assertEquals(Set.of(entity,deposit),repository.captured(List.of(entity,deposit)).join());
    }

    private long finds(UUID who){return db.query(c->{try(var p=c.prepareStatement("SELECT trash_items FROM core_player_career_stats WHERE player_uuid=?")){
        p.setString(1,who.toString());try(var r=p.executeQuery()){return r.next()?r.getLong(1):0L;}}}).join();}
    private UUID find(UUID id,String name,long now,int count,int take){return repository.take(id,player,name,now,count,take,new byte[]{9}).join();}
    @Test void onlyThingsFromTheGroundCountInTheRankingOfFinds(){
        String key="d".repeat(64);
        repository.captureBatch(List.of(new LostFoundRepository.Candidate(entity,new byte[]{1},"Iron",20,1,key,64)),100).join();
        UUID gift=UUID.randomUUID();
        repository.reserveDeposit(player,gift,new byte[]{1},"Iron",30,2,key,64,100).join();
        assertTrue(repository.publishDeposit(player,gift).join());
        assertEquals(50,repository.page(0).join().getFirst().amount(),"jeden wspólny stos");
        assertNotNull(find(entity,"Kasia",3,50,25));
        assertEquals(0,finds(player),"najpierw wychodzi to, co ktoś sam włożył");
        assertNotNull(find(entity,"Kasia",4,25,25));
        assertEquals(20,finds(player));
        UUID alone=UUID.randomUUID();
        repository.reserveDeposit(player,alone,new byte[]{1},"Sword",1,5,"",1,100).join();
        repository.publishDeposit(player,alone).join();
        assertNotNull(find(alone,"Kasia",6,1,1));
        assertEquals(20,finds(player));
    }
    @Test void aDayHasALimitAndTheNextOneStartsFresh(){
        long day=1_800_000_000_000L;int stacks=pl.lokos.core.rankings.TrashFinds.DAILY/50+3;
        for(int i=0;i<stacks;i++){UUID id=UUID.randomUUID();repository.capture(id,new byte[]{1},"Iron",50,day,100).join();assertNotNull(find(id,"Kasia",day,50,50));}
        assertEquals(pl.lokos.core.rankings.TrashFinds.DAILY,finds(player));
        UUID next=UUID.randomUUID();repository.capture(next,new byte[]{1},"Iron",7,day,100).join();
        assertNotNull(find(next,"Kasia",day+86_400_000L,7,7));
        assertEquals(pl.lokos.core.rankings.TrashFinds.DAILY+7,finds(player));
        var top=db.query(c->pl.lokos.core.rankings.TopRankingsQuery.fetchSnapshot(c,"smieci")).join();
        assertTrue(top.size()<=1,"ranking czyta się bez błędu");
    }
    @Test void sitesPersistAndDuplicateCoordinatesAreRejectedWithoutDeletingLoot(){
        var site=new LostFoundRepository.Site(UUID.randomUUID(),UUID.randomUUID(),10,64,20);
        repository.place(site).join();assertEquals(List.of(site),new LostFoundRepository(db).sites().join());
        assertThrows(CompletionException.class,()->repository.place(new LostFoundRepository.Site(UUID.randomUUID(),site.world(),10,64,20)).join());
        repository.capture(entity,new byte[]{1},"Item",1,1,100).join();repository.remove(site.id()).join();
        assertTrue(repository.sites().join().isEmpty());assertEquals(1,repository.page(0).join().size());
    }
    @Test void junkFilterNeverDiscardsCustomizedItemsAndSettingsAreValidated(){
        var settings=LostFoundSettings.defaults();assertEquals(300,settings.groundSeconds());
        assertTrue(settings.discard("COBBLESTONE",false));assertFalse(settings.discard("COBBLESTONE",true));
        assertFalse(settings.discard("DIAMOND",false));assertFalse(settings.discard("DIAMOND_SWORD",false));
        assertThrows(IllegalArgumentException.class,()->new LostFoundSettings(true,0,100,Set.of()));
        assertThrows(IllegalArgumentException.class,()->new LostFoundSettings(true,300,0,Set.of()));
        assertThrows(IllegalArgumentException.class,()->new LostFoundSettings(true,300,100,Set.of("bad/material")));
    }
    static final class Db implements DatabaseExecutor{
        final java.util.concurrent.atomic.AtomicInteger executed=new java.util.concurrent.atomic.AtomicInteger();
        final String url;Db(Path path){url="jdbc:sqlite:"+path.toAbsolutePath();}
        public SqlDialect dialect(){return new SqlDialect(DatabaseType.SQLITE);}
        public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> operation){
            executed.incrementAndGet();
            try(var c=DriverManager.getConnection(url)){
                try(var p=c.createStatement()){p.execute("PRAGMA busy_timeout=10000");}
                return CompletableFuture.completedFuture(operation.run(c));
            }catch(SQLException|RuntimeException failure){return CompletableFuture.failedFuture(failure);}
        }
    }
    @Test void cursorWithdrawalRemainsDurablyReservedUntilPlacementAndCannotBeTakenTwice(){
        repository.capture(entity,new byte[]{1},"Iron",13,1,100).join();
        UUID delivery=repository.take(entity,player,2,13,7,new byte[]{7}).join();
        assertNotNull(delivery);assertEquals(6,repository.page(0).join().getFirst().amount());
        assertNull(repository.take(entity,UUID.randomUUID(),3,13,7,new byte[]{7}).join());
        var pass=new pl.lokos.core.pass.BattlePassRepository(db);
        assertTrue(pass.delivery(UUID.randomUUID(),delivery).join().isEmpty());
        assertTrue(pass.deliveryState(delivery,0,1,"").join());
        assertFalse(pass.deliveryState(delivery,0,1,"").join());
        assertEquals(1,new pl.lokos.core.pass.BattlePassRepository(db).delivery(player,delivery).join().orElseThrow().state());
        assertTrue(pass.deliveryState(delivery,1,2,"").join());
        assertTrue(pass.delivery(player,delivery).join().isEmpty());
        assertEquals(6,repository.page(0).join().getFirst().amount());
    }

}
