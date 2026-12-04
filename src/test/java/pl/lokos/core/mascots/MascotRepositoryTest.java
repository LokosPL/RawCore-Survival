package pl.lokos.core.mascots;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.*;
import pl.lokos.core.crates.CrateType;
import pl.lokos.core.region.*;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static pl.lokos.core.mascots.MascotRules.*;

class MascotRepositoryTest {
    @TempDir Path folder;Db db;MascotRepository repo;final long now=1_793_750_000_000L;
    static final class Db implements DatabaseExecutor {
        final String url;Db(Path file){url="jdbc:sqlite:"+file.toAbsolutePath();}
        public SqlDialect dialect(){return new SqlDialect(DatabaseType.SQLITE);}
        public <T>CompletableFuture<T> query(DatabaseManager.SqlOperation<T> op){
            try(var c=DriverManager.getConnection(url)){try(var s=c.createStatement()){s.execute("PRAGMA busy_timeout=15000");}
                return CompletableFuture.completedFuture(op.run(c));
            }catch(SQLException|RuntimeException error){return CompletableFuture.failedFuture(error);}
        }
        long number(String sql){return query(c->{try(var s=c.createStatement();var r=s.executeQuery(sql)){r.next();return r.getLong(1);}}).join();}
        void execute(String sql){query(c->{try(var s=c.createStatement()){s.execute(sql);}return null;}).join();}
    }
    @BeforeEach void setup(){db=new Db(folder.resolve("mascots.db"));Flyway.configure().dataSource(db.url,"","").table("core_schema_history").locations("classpath:db/migration/sqlite").load().migrate();repo=new MascotRepository(db);}
    MascotRepository.Event event(EventKind kind,long at){
        UUID mascot=mascot("spawn",0);
        for(int i=0;i<100;i++)assertTrue(repo.pet(mascot,"spawn",UUID.randomUUID(),at,kind).join().accepted());
        return repo.poll(at).join().active();
    }
    @Test void minuteCooldownAndProgressSurviveRestartAndArePerMascot(){
        UUID player=UUID.randomUUID(),rudi=mascot("spawn",0),lumi=mascot("spawn",1);
        assertTrue(repo.pet(rudi,"spawn",player,now,EventKind.PINATA).join().accepted());
        assertFalse(new MascotRepository(db).pet(rudi,"spawn",player,now+59999,EventKind.PINATA).join().accepted());
        assertTrue(repo.pet(lumi,"spawn",player,now+1,EventKind.PINATA).join().accepted());
        assertTrue(repo.pet(rudi,"spawn",player,now+60000,EventKind.PINATA).join().accepted());
        assertEquals(2,repo.poll(now+60000).join().progress().stream().filter(p->p.id().equals(rudi)).findFirst().orElseThrow().total());
    }
    @Test void oneHundredthPetQueuesExactlyOneEventEvenWithRacingPlayers()throws Exception{
        UUID mascot=mascot("spawn",0);
        for(int i=0;i<99;i++)repo.pet(mascot,"spawn",UUID.randomUUID(),now,EventKind.TAG).join();
        try(var pool=Executors.newFixedThreadPool(2)){
            var first=CompletableFuture.supplyAsync(()->repo.pet(mascot,"spawn",UUID.randomUUID(),now,EventKind.TAG).join(),pool);
            var second=CompletableFuture.supplyAsync(()->repo.pet(mascot,"spawn",UUID.randomUUID(),now,EventKind.TAG).join(),pool);
            first.get();second.get();
        }
        assertEquals(1,db.number("SELECT COUNT(*) FROM core_mascot_events"));
        assertEquals(1,repo.poll(now).join().progress().getFirst().progress());
        var active=repo.poll(now).join().active();assertEquals(EventKind.TAG,active.kind());assertEquals(now+180000,active.end());
        assertEquals(active,new MascotRepository(db).poll(now+20000).join().active());
    }
    @Test void globalQueueDoesNotOverlapEventsAndRestartDoesNotResetTimers(){
        UUID rudi=mascot("spawn",0),lumi=mascot("spawn",1);
        for(int i=0;i<100;i++)repo.pet(rudi,"spawn",UUID.randomUUID(),now,EventKind.PINATA).join();
        for(int i=0;i<100;i++)repo.pet(lumi,"spawn",UUID.randomUUID(),now+1,EventKind.PARTY).join();
        var first=repo.poll(now+2).join().active();assertEquals(EventKind.PINATA,first.kind());
        assertEquals(first.id(),repo.poll(now+3).join().active().id());
        var second=repo.poll(first.end()).join().active();assertEquals(EventKind.PARTY,second.kind());assertEquals(first.end(),second.start());
        assertEquals(1,db.number("SELECT COUNT(*) FROM core_mascot_events WHERE event_state=1"));
        assertEquals(second,new MascotRepository(db).poll(second.start()+40000).join().active());
    }

    @Test void pinataRollDistributionIsExactlyBoundedAndMoneyIsSeparateFromWallet(){
        int money=0,keys=0,xp=0;
        for(int i=0;i<10000;i++)switch(drop(i)){case MONEY->money++;case KEY->keys++;case EXPERIENCE->xp++;}
        assertEquals(1000,money);assertEquals(50,keys);assertEquals(8950,xp);
        assertEquals(1000,moneyCents(10));assertEquals(15000,moneyCents(150));
        assertThrows(IllegalArgumentException.class,()->moneyCents(151));
        assertThrows(IllegalArgumentException.class,()->drop(10000));
    }
    @Test void lootIsIdempotentAndBottlesAreNeverReissuedAfterRestart(){
        var active=event(EventKind.PINATA,now);
        var money=repo.prepareLoot(active,0,100,50,now).join();
        assertEquals(DropKind.MONEY,money.kind());assertEquals(5000,money.cents());
        assertEquals(money,new MascotRepository(db).prepareLoot(active,0,1,150,now+1000).join());
        assertNotNull(repo.prepareLoot(active,1,5000,10,now).join());
        assertNull(new MascotRepository(db).prepareLoot(active,1,5000,10,now+1).join());
        assertEquals(2,db.number("SELECT COUNT(*) FROM core_mascot_loot"));
        assertEquals(List.of(money),new MascotRepository(db).pendingLoot(active.id(),now+2000).join());
        assertTrue(repo.pendingLoot(active.id(),active.end()).join().isEmpty());
        assertThrows(IllegalArgumentException.class,()->repo.prepareLoot(active,100,5000,10,now));
        assertNull(repo.prepareLoot(active,2,1,10,active.end()).join());
    }
    @Test void keyClaimCreditsOnlyOneOrdinaryKeyAndRejectsReplayOrExpiry(){
        var active=event(EventKind.PINATA,now);UUID player=UUID.randomUUID();
        var key=repo.prepareLoot(active,0,49,10,now).join();
        assertTrue(repo.keyClaim(key,player,now+1).join());
        assertFalse(new MascotRepository(db).keyClaim(key,UUID.randomUUID(),now+2).join());
        assertEquals(1,db.number("SELECT amount FROM core_key_inbox WHERE crate_type='zwykla'"));
        var expired=repo.prepareLoot(active,1,0,10,now).join();
        assertThrows(CompletionException.class,()->repo.keyClaim(expired,player,active.end()+1).join());
        assertEquals(1,db.number("SELECT SUM(amount) FROM core_key_inbox"));
    }
    @Test void tagScoresTokensAndSingleWinnerRewardSurviveRestart(){
        var active=event(EventKind.TAG,now);UUID winner=UUID.randomUUID(),other=UUID.randomUUID();
        assertTrue(repo.collectToken(active.id(),0,winner,"Winner",now+1).join());
        assertFalse(repo.collectToken(active.id(),0,other,"Other",now+2).join());
        assertTrue(repo.collectToken(active.id(),1,winner,"Winner",now+2).join());
        assertFalse(repo.collectToken(active.id(),3,other,"Other",now+2).join());
        var snapshot=new MascotRepository(db).poll(now+1000).join();
        assertEquals(Set.of(0,1),snapshot.tokens());assertEquals(3,snapshot.scores().getFirst().points());
        var finished=repo.poll(active.end()).join();assertEquals(winner,finished.finished().getFirst().winner());
        assertTrue(TAG_KEYS.contains(finished.finished().getFirst().reward()));
        assertTrue(repo.poll(active.end()+1).join().finished().isEmpty());
        assertEquals(1,db.number("SELECT SUM(amount) FROM core_key_inbox"));
        assertFalse(repo.collectToken(active.id(),2,other,"Other",active.end()+1).join());
        assertFalse(TAG_KEYS.contains(CrateType.AFK));assertFalse(TAG_KEYS.contains(CrateType.EVENTOWA));assertFalse(TAG_KEYS.contains(CrateType.SPECJALNA));
    }
    @Test void failedKeyRewardRollsBackContestFinishAndCanBeRetried(){
        var active=event(EventKind.TAG,now);UUID winner=UUID.randomUUID();repo.collectToken(active.id(),0,winner,"Winner",now+1).join();
        db.execute("CREATE TRIGGER fail_prize BEFORE INSERT ON core_key_inbox BEGIN SELECT RAISE(ABORT,'prize'); END");
        assertThrows(CompletionException.class,()->repo.poll(active.end()).join());
        assertEquals(1,db.number("SELECT event_state FROM core_mascot_events"));
        db.execute("DROP TRIGGER fail_prize");assertEquals(winner,repo.poll(active.end()+1).join().finished().getFirst().winner());
        assertEquals(1,db.number("SELECT SUM(amount) FROM core_key_inbox"));
    }
    @Test void partyBoosterIsGlobalFiftyPercentForTwentyMinutesAndFrozenOnPaymentId(){
        var party=event(EventKind.PARTY,now);UUID player=UUID.randomUUID();
        assertEquals(15000,repo.quoteTopup("payment-1",player,10000,now+1).join().total());
        assertEquals(15000,new MascotRepository(db).quoteTopup("payment-1",player,10000,now+PARTY_BOOSTER+1).join().total());
        assertEquals(10000,repo.quoteTopup("payment-2",player,10000,now+PARTY_BOOSTER).join().total());
        assertThrows(CompletionException.class,()->repo.quoteTopup("payment-1",UUID.randomUUID(),10000,now).join());
        assertThrows(CompletionException.class,()->repo.quoteTopup("payment-1",player,9999,now).join());
        assertEquals(15001,boostedTopup(10001,true));
        assertEquals(now+300000,party.end());
    }
    @Test void draftAutoSavesOnePointAndCommitThenDeletePreserveRewardHistory(){
        var drafts=new MascotDrafts(db);UUID admin=UUID.randomUUID(),world=UUID.randomUUID();
        var a=new SpawnTrailRepository.Point(0,65,0);var b=new SpawnTrailRepository.Point(5,65,0);
        drafts.save(admin,new MascotDrafts.Draft("spawn",world,List.of(a))).join();
        assertEquals(List.of(a),new MascotDrafts(db).load(admin).join().orElseThrow().points());
        var trail=new SpawnTrailRepository.Trail("spawn",world,List.of(a,b),SpawnTrailRepository.Kind.GOLEM,false);
        drafts.commit(admin,trail).join();assertTrue(drafts.load(admin).join().isEmpty());
        assertEquals(trail,new SpawnTrailRepository(db).load().join().getFirst());
        event(EventKind.PINATA,now);drafts.deleteRoute("spawn").join();
        assertTrue(new SpawnTrailRepository(db).load().join().isEmpty());
        assertEquals(3,db.number("SELECT event_state FROM core_mascot_events"));
        assertEquals(100,db.number("SELECT pet_total FROM core_mascots"));
    }
    @Test void upgrade129AddsMascotsWithoutChangingSavedTrailMoneyOrKeyReservations()throws Exception{
        Db old=new Db(folder.resolve("upgrade129.db"));
        Flyway.configure().dataSource(old.url,"","").table("core_schema_history").locations("classpath:db/migration/sqlite").target("129").load().migrate();
        String world=UUID.randomUUID().toString(),player=UUID.randomUUID().toString();
        old.execute("INSERT INTO core_region_trails VALUES('spawn','"+world+"','NIUCHACZ',1,'0,65,0;5,65,0',1000)");
        old.execute("INSERT INTO core_key_inbox(player_uuid,crate_type,amount,reserved_amount,reservation_id) VALUES('"+player+"','zwykla',7,2,'keep')");
        old.execute("INSERT INTO core_economy_balances VALUES('"+player+"','Tester',12300,98700)");
        var upgrade=Flyway.configure().dataSource(old.url,"","").table("core_schema_history").locations("classpath:db/migration/sqlite").load();
        int pending=upgrade.info().pending().length;assertTrue(pending>=30);assertEquals(pending,upgrade.migrate().migrationsExecuted);upgrade.validate();assertEquals(0,upgrade.migrate().migrationsExecuted);
        var trail=new SpawnTrailRepository(old).load().join().getFirst();assertEquals(SpawnTrailRepository.Kind.NIUCHACZ,trail.kind());assertTrue(trail.music());
        assertEquals(12300,old.number("SELECT wallet_cents FROM core_economy_balances"));assertEquals(98700,old.number("SELECT money_cents FROM core_economy_balances"));
        assertEquals(7,old.number("SELECT amount FROM core_key_inbox"));assertEquals(2,old.number("SELECT reserved_amount FROM core_key_inbox"));
        assertTrue(pl.lokos.core.persistence.EditionDataPolicy.permanentTable("core_mascot_topups"));
        assertFalse(pl.lokos.core.persistence.EditionDataPolicy.permanentTable("core_mascot_pets"));
        assertEquals(0,old.number("SELECT COUNT(*) FROM core_mascot_events"));
    }

    @Test void temporaryOneClickGoalKeepsCooldownOldProgressAndSingleActiveEvent(){
        UUID actor=mascot("spawn",0),player=UUID.randomUUID();
        for(int i=0;i<37;i++)repo.pet(actor,"spawn",UUID.randomUUID(),now,EventKind.TAG).join();
        var fast=new MascotRepository(db,1);
        var pet=fast.pet(actor,"spawn",player,now,EventKind.PARTY).join();
        assertTrue(pet.accepted());assertNotNull(pet.queued());assertEquals(37,pet.progress().progress());
        assertEquals(38,pet.progress().total());assertEquals(now+60000,pet.nextAt());
        assertFalse(new MascotRepository(db,1).pet(actor,"spawn",player,now+59999,EventKind.PINATA).join().accepted());
        var active=fast.poll(now).join().active();assertEquals(EventKind.PARTY,active.kind());
        assertTrue(fast.pet(mascot("spawn",1),"spawn",player,now+1,EventKind.PINATA).join().eventActive());
        assertEquals(active.id(),fast.poll(now+2).join().active().id());
        assertEquals(1,db.number("SELECT COUNT(*) FROM core_mascot_events WHERE event_state=1"));
    }
    @Test void oneClickFromZeroQueuesExactlyOnceForDuplicateSamePlayerCallbacks()throws Exception{
        var fast=new MascotRepository(db,1);UUID actor=mascot("spawn",0),player=UUID.randomUUID();
        try(var pool=Executors.newFixedThreadPool(2)){
            var a=CompletableFuture.supplyAsync(()->fast.pet(actor,"spawn",player,now,EventKind.TAG).join(),pool);
            var b=CompletableFuture.supplyAsync(()->fast.pet(actor,"spawn",player,now,EventKind.TAG).join(),pool);
            assertNotEquals(a.get().accepted(),b.get().accepted());
        }
        assertEquals(1,db.number("SELECT COUNT(*) FROM core_mascot_events"));
        assertEquals(1,db.number("SELECT pet_total FROM core_mascots"));
    }

    @Test void productionGoalAgainRequiresAHundredAcceptedPets(){
        assertEquals(100,PET_GOAL);assertEquals(PET_GOAL,TEMPORARY_PET_GOAL);
        UUID actor=mascot("spawn",0);for(int n=1;n<100;n++){
            var pet=repo.pet(actor,"spawn",UUID.randomUUID(),now,EventKind.PARTY).join();
            assertNull(pet.queued());assertEquals(n,pet.progress().progress());
        }
        assertNull(repo.poll(now).join().active());assertNotNull(repo.pet(actor,"spawn",UUID.randomUUID(),now,EventKind.PARTY).join().queued());
    }
    @Test void goldCombosAndSprintPointsSurviveRestartWithoutAnotherTokenOrKey(){
        var active=event(EventKind.TAG,now);UUID player=UUID.randomUUID();
        assertEquals(1,repo.claimGame(active.id(),0,player,"A",now+1).join().gained());
        assertEquals(2,repo.claimGame(active.id(),1,player,"A",now+2).join().gained());
        var gold=new MascotRepository(db).claimGame(active.id(),2,player,"A",now+3).join();
        assertEquals(9,gold.gained());assertEquals(12,gold.total());assertEquals(3,gold.combo());
        assertFalse(repo.claimGame(active.id(),2,player,"A",now+4).join().accepted());
        var sprint=repo.claimGame(active.id(),38,player,"A",now+120001).join();assertEquals(6,sprint.gained());assertEquals(1,sprint.combo());
        assertEquals(18,new MascotRepository(db).poll(now+120002).join().scores().getFirst().points());
        repo.poll(active.end()).join();repo.poll(active.end()+1).join();assertEquals(1,db.number("SELECT SUM(amount) FROM core_key_inbox"));
    }
    @Test void partyRoundsAreSharedButEachPlayerCanOnlyScoreOncePerRound(){
        var active=event(EventKind.PARTY,now);UUID a=UUID.randomUUID(),b=UUID.randomUUID(),c=UUID.randomUUID();
        assertTrue(repo.claimGame(active.id(),0,a,"A",now+500).join().accepted());
        assertFalse(new MascotRepository(db).claimGame(active.id(),1,a,"A",now+600).join().accepted());
        assertTrue(repo.claimGame(active.id(),1,b,"B",now+600).join().accepted());
        assertTrue(repo.claimGame(active.id(),2,c,"C",now+700).join().accepted());
        assertFalse(repo.claimGame(active.id(),3,a,"A",now+9999).join().accepted());
        var second=repo.claimGame(active.id(),3,a,"A",now+10500).join();assertEquals(2,second.combo());assertEquals(4,second.gained());
        assertEquals(Set.of(0,1,2,3),new MascotRepository(db).poll(now+11000).join().tokens());
        assertFalse(repo.claimGame(active.id(),4,b,"B",now+20000).join().accepted());
        var finish=repo.poll(active.end()).join().finished().getFirst();assertEquals(a,finish.winner());assertNull(finish.reward());assertEquals(3,finish.podium().size());
        assertEquals(0,db.number("SELECT COUNT(*) FROM core_key_inbox"));assertTrue(repo.poll(active.end()+1).join().finished().isEmpty());
    }
    @Test void gameReceiptAndScoreRollbackTogetherAndCannotBeReplayedAfterExpiry(){
        var active=event(EventKind.PARTY,now);UUID player=UUID.randomUUID();
        db.execute("CREATE TRIGGER deny_game BEFORE INSERT ON core_mascot_scores BEGIN SELECT RAISE(ABORT,'test'); END");
        assertThrows(CompletionException.class,()->repo.claimGame(active.id(),0,player,"A",now+500).join());
        assertEquals(0,db.number("SELECT COUNT(*) FROM core_mascot_tokens"));
        db.execute("DROP TRIGGER deny_game");assertTrue(repo.claimGame(active.id(),0,player,"A",now+600).join().accepted());
        assertFalse(repo.claimGame(active.id(),1,player,"A",active.end()).join().accepted());
    }

    @Test void activeEventBlocksBothMascotsInSqlWithoutConsumingProgressOrCooldown(){
        var active=event(EventKind.PARTY,now);UUID player=UUID.randomUUID(),lumi=mascot("spawn",1);
        var refused=new MascotRepository(db).pet(lumi,"spawn",player,now+1,EventKind.TAG).join();
        assertFalse(refused.accepted());assertTrue(refused.eventActive());assertNull(refused.queued());
        assertEquals(0,db.number("SELECT COUNT(*) FROM core_mascot_pets WHERE player_uuid='"+player+"'"));
        assertEquals(0,db.number("SELECT COUNT(*) FROM core_mascots WHERE mascot_id='"+lumi+"'"));
        repo.poll(active.end()).join();assertTrue(repo.pet(lumi,"spawn",player,active.end()+1,EventKind.TAG).join().accepted());
    }

}
