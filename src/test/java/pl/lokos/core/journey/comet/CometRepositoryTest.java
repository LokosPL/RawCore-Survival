package pl.lokos.core.journey.comet;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.*;
import pl.lokos.core.journey.*;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class CometRepositoryTest {
    @TempDir Path folder;Db db;CometRepository repo;long now;String campaign;UUID owner,player,other;CometRepository.Spot spot;
    static CometSettings small(){var d=CometSettings.defaults();return new CometSettings(true,Set.of(),4,10,100,0,4,3,3,1200,3,12,10,7,8,10,3,180,45,60,3);}
    @BeforeEach void setup(){db=new Db(folder.resolve("comet.db"));Flyway.configure().dataSource(db.url,"","").table("core_schema_history").locations("classpath:db/migration/sqlite").load().migrate();repo=new CometRepository(db);repo.ready().join();now=System.currentTimeMillis();campaign=UUID.randomUUID().toString();owner=UUID.randomUUID();player=UUID.randomUUID();other=UUID.randomUUID();spot=new CometRepository.Spot(UUID.randomUUID(),500,70,500);}
    void enqueue(WorldCampaign c){db.query(sql->{sql.setAutoCommit(false);try{CometRepository.enqueue(sql,true,c,now,small());sql.commit();return null;}catch(SQLException|RuntimeException e){sql.rollback();throw e;}}).join();}
    void unlock(){enqueue(new WorldCampaign(campaign,now-1000,3,0,200,7,now+600000));}
    void start(){unlock();assertNotNull(repo.start(campaign,owner,spot,now).join());}
    CometRepository.Action hit(UUID p,long damage){return new CometRepository.Action(UUID.randomUUID(),p,"Tester",CometRepository.Kind.HIT,damage,null,now);}
    CometRepository.Frame frame(CometRepository.Action...a){return repo.frame(campaign,owner,List.of(a),now).join();}
    long n(String sql){return db.query(c->{try(var s=c.createStatement();var r=s.executeQuery(sql)){assertTrue(r.next());return r.getLong(1);}}).join();}
    CometRepository.Encounter defeat(){CometRepository.Encounter e=repo.latest().join();for(int i=0;i<30&&e.state().equals("ACTIVE");i++){now+=100;e=frame(hit(player,2000)).encounter();}assertEquals("DEFEATED",e.state());return e;}
    @Test void onlyThreeSuccessfulChaptersUnlockOnce(){
        for(int phase=0;phase<4;phase++)for(int successes=0;successes<7;successes++)enqueue(new WorldCampaign(campaign,1,phase,1000,200,successes,now+1000));
        assertNull(repo.next(now).join());unlock();unlock();assertEquals(1,n("SELECT COUNT(*) FROM core_comet_encounters"));assertEquals("AVAILABLE",repo.next(now).join().state());
    }
    @Test void actualCampaignTransitionAndArchivePreserveBenefitAndFutureCycles(){
        db.query(c->{try(var p=c.prepareStatement("INSERT INTO core_world_campaigns(campaign_id,singleton_key,started_at,phase_number,progress_units,target_units,success_mask,ends_at) VALUES(?,1,?,2,200,200,3,?)")){p.setString(1,campaign);p.setLong(2,now-5*WorldCampaign.HOUR);p.setLong(3,now);p.executeUpdate();}return null;}).join();
        var campaigns=new WorldCampaignRepository(db);var completed=campaigns.tick(now,5).join();assertEquals(3,completed.phase());assertTrue(completed.benefit(now));assertNotNull(repo.next(now).join());campaigns.tick(now+1,5).join();assertEquals(1,n("SELECT COUNT(*) FROM core_comet_encounters"));
        var next=campaigns.tick(now+3*24*WorldCampaign.HOUR,5).join();assertNotEquals(completed.id(),next.id());assertEquals(0,next.phase());assertEquals(1,n("SELECT COUNT(*) FROM core_comet_encounters"));
    }
    @Test void duplicateHitAndLostCommitAcknowledgementDoNotRepeatDamage(){
        start();var a=hit(player,2000);var first=frame(a).encounter();repo=new CometRepository(db);var retry=frame(a);assertEquals(first.health(),retry.encounter().health());assertEquals(0,retry.applied().size());assertEquals(1,n("SELECT hit_count FROM core_comet_participants"));
    }
    @Test void concurrentCallbacksApplySameHitExactlyOnce(){
        start();var a=hit(player,2000);try(var pool=Executors.newFixedThreadPool(2)){var first=CompletableFuture.supplyAsync(()->frame(a),pool);var second=CompletableFuture.supplyAsync(()->frame(a),pool);assertEquals(1,first.join().applied().size()+second.join().applied().size());}assertEquals(9300,repo.latest().join().health());
    }
    @Test void simultaneousReservationCreatesOnlyOneOwner(){
        unlock();try(var pool=Executors.newFixedThreadPool(2)){var first=CompletableFuture.supplyAsync(()->repo.start(campaign,owner,spot,now).join(),pool);var second=CompletableFuture.supplyAsync(()->repo.start(campaign,other,spot,now).join(),pool);assertNotEquals(first.join()==null,second.join()==null);}assertEquals(1,n("SELECT COUNT(*) FROM core_comet_encounters WHERE active_slot=1"));
    }
    @Test void oneEncounterGloballyEvenAcrossCampaigns(){
        start();String second=UUID.randomUUID().toString();enqueue(new WorldCampaign(second,1,3,0,200,7,now+1000));assertNull(repo.start(second,other,spot,now).join());
    }
    @Test void gracefulPauseAndCrashRecoveryKeepAttemptHealthAndRemainingTime(){
        start();now+=1000;var before=frame(hit(player,2000)).encounter();repo.pause(campaign,owner,now,"restart").join();now+=20000;var resumed=repo.start(campaign,other,spot,now).join();assertEquals(before.attempt(),resumed.attempt());assertEquals(before.health(),resumed.health());assertEquals(before.remaining(),resumed.remaining());
        assertNull(repo.start(campaign,owner,spot,now+1000).join());now+=46000;var recovered=repo.start(campaign,owner,spot,now).join();assertEquals(resumed.attempt(),recovered.attempt());assertEquals(resumed.health(),recovered.health());assertEquals(resumed.remaining(),recovered.remaining());
        assertThrows(CompletionException.class,()->repo.frame(campaign,other,List.of(hit(player,2000)),now).join());
    }
    @Test void phasesProgressMonotonicallyAndArmorExposesOncePerPlayer(){
        start();var expose=new CometRepository.Action(UUID.randomUUID(),player,"Tester",CometRepository.Kind.EXPOSE,0,null,now);assertEquals(1,frame(expose).encounter().breaks());
        assertEquals(1,frame(new CometRepository.Action(UUID.randomUUID(),player,"Tester",CometRepository.Kind.EXPOSE,0,null,now)).encounter().breaks());
        var seen=new HashSet<Integer>();seen.add(1);for(int i=0;i<30&&repo.latest().join().state().equals("ACTIVE");i++){now+=100;seen.add(frame(hit(player,1000)).encounter().phase());}assertEquals(Set.of(1,2,3),seen);
    }
    void phaseTwo(){for(int i=0;i<5;i++){now+=100;frame(hit(player,2000));}assertEquals(2,repo.latest().join().phase());}
    @Test void boundedObjectsResolveOnceEvenWhenTwoPlayersFinishTogether(){
        start();assertTrue(repo.objects(campaign,owner,List.of(UUID.randomUUID()),now).join().isEmpty());phaseTwo();
        var ids=new ArrayList<UUID>();for(int i=0;i<20;i++)ids.add(UUID.randomUUID());var cores=repo.objects(campaign,owner,ids,now).join();assertEquals(3,cores.size());assertEquals(3,repo.objects(campaign,owner,ids,now).join().size());
        var object=cores.getFirst().id();frame(new CometRepository.Action(UUID.randomUUID(),player,"Tester",CometRepository.Kind.CORE,0,object,now),new CometRepository.Action(UUID.randomUUID(),other,"Other",CometRepository.Kind.CORE,0,object,now));
        assertEquals(1,n("SELECT SUM(support_count) FROM core_comet_participants"));assertEquals(1,repo.latest().join().breaks());
    }
    @Test void expiredAndFakeCoreCannotGrantSupport(){
        start();phaseTwo();var core=repo.objects(campaign,owner,List.of(UUID.randomUUID()),now).join().getFirst();now+=21000;
        frame(new CometRepository.Action(UUID.randomUUID(),player,"Tester",CometRepository.Kind.CORE,0,core.id(),now),new CometRepository.Action(UUID.randomUUID(),player,"Tester",CometRepository.Kind.CORE,0,UUID.randomUUID(),now));assertEquals(0,n("SELECT SUM(support_count) FROM core_comet_participants"));
    }
    @Test void lethalCommitAtomicallyCreatesRewardsAndNeverRestartsDefeatedBoss(){
        start();defeat();assertEquals(1,repo.rewards(player).join().size());assertNull(repo.next(now).join());assertNull(repo.start(campaign,other,spot,now+999999).join());repo=new CometRepository(db);assertEquals("DEFEATED",frame(hit(player,8000)).encounter().state());assertTrue(frame(hit(player,8000)).applied().isEmpty());assertEquals(1,repo.rewards(player).join().size());
        for(String table:List.of("core_key_inbox","core_economy_ledger","core_pass_awards","core_pass_deliveries"))assertEquals(0,n("SELECT COUNT(*) FROM "+table));
    }
    @Test void failureDuringDefeatRollsBackDamageReceiptAndEntitlement(){
        start();while(repo.latest().join().health()>1000){now+=100;frame(hit(player,1000));}var old=repo.latest().join();var lethal=hit(player,8000);
        db.query(c->{try(var s=c.createStatement()){s.execute("CREATE TRIGGER fail_comet_reward BEFORE INSERT ON core_comet_rewards BEGIN SELECT RAISE(ABORT,'injected failure'); END");}return null;}).join();
        assertThrows(CompletionException.class,()->frame(lethal));assertEquals(old.health(),repo.latest().join().health());assertTrue(repo.rewards(player).join().isEmpty());
        db.query(c->{try(var s=c.createStatement()){s.execute("DROP TRIGGER fail_comet_reward");}return null;}).join();assertEquals("DEFEATED",frame(lethal).encounter().state());assertEquals(1,repo.rewards(player).join().size());
    }
    @Test void offlineRecentParticipantQualifiesWhileAfkAndTokenHitDoNot(){
        start();frame(hit(other,1));UUID afk=UUID.randomUUID();assertTrue(repo.rewards(afk).join().isEmpty());defeat();assertTrue(repo.rewards(other).join().isEmpty());assertEquals(1,repo.rewards(player).join().size());
        // There is intentionally no online-player check in SQL: a qualified recent player may claim after login.
        repo=new CometRepository(db);assertEquals(1,repo.rewards(player).join().size());
    }
    @Test void twoSupportCoresPlusRealDamageCanQualifyWithoutBossKillerReward(){
        start();phaseTwo();var cores=repo.objects(campaign,owner,List.of(UUID.randomUUID(),UUID.randomUUID()),now).join();frame(hit(other,1000));
        for(var core:cores)frame(new CometRepository.Action(UUID.randomUUID(),other,"Other",CometRepository.Kind.CORE,0,core.id(),now));defeat();assertEquals(1,repo.rewards(other).join().size());assertEquals(0,n("SELECT COUNT(*) FROM core_key_inbox"));
    }
    @Test void singleConcurrentClaimUsesExistingInboxAndUnlocksExistingProfileOnce(){
        start();defeat();try(var pool=Executors.newFixedThreadPool(2)){var a=CompletableFuture.supplyAsync(()->repo.claim(player,"Tester",campaign,new byte[]{1,2},now).join(),pool);var b=CompletableFuture.supplyAsync(()->repo.claim(player,"Tester",campaign,new byte[]{1,2},now).join(),pool);assertNotEquals(a.join(),b.join());}
        assertEquals(1,n("SELECT COUNT(*) FROM core_pass_deliveries WHERE track='JOURNEY'"));assertTrue(new SurvivalProgressRepository(db).load(player,"Tester",now).join().profile().unlocks().contains("comet_guardian"));repo=new CometRepository(db);assertFalse(repo.claim(player,"Tester",campaign,new byte[]{1,2},now).join());assertFalse(repo.claim(other,"Other",campaign,new byte[]{1},now).join());
    }
    @Test void failedInboxDeliveryLeavesRewardUnclaimedForSafeRetry(){
        start();defeat();db.query(c->{try(var s=c.createStatement()){s.execute("CREATE TRIGGER fail_comet_delivery BEFORE INSERT ON core_pass_deliveries BEGIN SELECT RAISE(ABORT,'delivery failed'); END");}return null;}).join();
        assertThrows(CompletionException.class,()->repo.claim(player,"Tester",campaign,new byte[]{1},now).join());assertFalse(repo.rewards(player).join().getFirst().claimed());db.query(c->{try(var s=c.createStatement()){s.execute("DROP TRIGGER fail_comet_delivery");}return null;}).join();assertTrue(repo.claim(player,"Tester",campaign,new byte[]{1},now).join());
    }
    @Test void expiredEncounterCreatesNoEntitlementAndQueueCanContinue(){
        start();for(int i=0;i<31;i++){now+=45000;if(!repo.latest().join().state().equals("ACTIVE"))break;frame();}assertEquals("EXPIRED",repo.latest().join().state());assertTrue(repo.rewards(player).join().isEmpty());assertNull(repo.next(now).join());
    }
    @Test void futureAndOldActionsDoNotChangeHealth(){
        start();long health=repo.latest().join().health();frame(new CometRepository.Action(UUID.randomUUID(),player,"Tester",CometRepository.Kind.HIT,1000,null,now+1),new CometRepository.Action(UUID.randomUUID(),player,"Tester",CometRepository.Kind.HIT,1000,null,now-20000));assertEquals(health,repo.latest().join().health());
    }
    @Test void scalingUsesRealContributorsAndStaysBoundedForHundredPlayers(){
        var large=new CometSettings(true,Set.of(),4,12,10000,100,16,6,3,1200,3,12,10,7,8,80,3,180,45,60,3);
        db.query(c->{c.setAutoCommit(false);try{CometRepository.enqueue(c,true,new WorldCampaign(campaign,now,3,0,200,7,now+1000),now,large);c.commit();return null;}catch(SQLException|RuntimeException e){c.rollback();throw e;}}).join();repo.start(campaign,owner,spot,now).join();
        UUID[] players=new UUID[100];for(int i=0;i<100;i++)players[i]=UUID.randomUUID();long start=System.nanoTime();
        for(int batch=0;batch<40;batch++){List<CometRepository.Action> actions=new ArrayList<>();for(int i=0;i<125;i++)actions.add(hit(players[(batch*125+i)%100],100));repo.frame(campaign,owner,actions,now).join();}
        long elapsed=(System.nanoTime()-start)/1000000;System.out.println("COMET_SQL_BENCHMARK actions=5000 players=100 elapsed_ms="+elapsed);
        assertEquals(16,repo.latest().join().scaled());assertEquals(1150000,repo.latest().join().maximum());assertEquals(100,n("SELECT COUNT(*) FROM core_comet_participants"));assertEquals(5000,n("SELECT COUNT(*) FROM core_comet_actions"));
        assertThrows(CompletionException.class,()->repo.frame(campaign,owner,Collections.nCopies(129,hit(player,100)),now).join());
    }
    @Test void projectileCallbacksShareDurableReceiptAcrossRepositoryRestart(){
        start();UUID attempt=repo.latest().join().attempt(),projectile=UUID.randomUUID();var id=CometActionIds.projectile(attempt,projectile);
        frame(new CometRepository.Action(id,player,"Tester",CometRepository.Kind.HIT,2000,null,now));long health=repo.latest().join().health();repo=new CometRepository(db);now+=500;
        frame(new CometRepository.Action(CometActionIds.projectile(attempt,projectile),player,"Tester",CometRepository.Kind.HIT,2000,null,now));assertEquals(health,repo.latest().join().health());assertEquals(1,n("SELECT hit_count FROM core_comet_participants"));
        assertNotEquals(id,CometActionIds.projectile(UUID.randomUUID(),projectile));assertNotEquals(id,CometActionIds.projectile(attempt,UUID.randomUUID()));
    }
    @Test void delayedOlderActivityDoesNotEraseMoreRecentContributionTime(){
        start();now+=5000;frame(hit(player,1000));long latest=now;now+=1000;
        frame(new CometRepository.Action(UUID.randomUUID(),player,"Tester",CometRepository.Kind.HIT,1000,null,now-3000));assertEquals(latest,n("SELECT last_active FROM core_comet_participants"));assertEquals(2,n("SELECT hit_count FROM core_comet_participants"));
    }
    static final class Db implements DatabaseExecutor {final String url;Db(Path path){url="jdbc:sqlite:"+path;}public SqlDialect dialect(){return new SqlDialect(DatabaseType.SQLITE);}public <T>CompletableFuture<T> query(DatabaseManager.SqlOperation<T> op){try(var c=DriverManager.getConnection(url)){try(var s=c.createStatement()){s.execute("PRAGMA busy_timeout=10000");}return CompletableFuture.completedFuture(op.run(c));}catch(SQLException|RuntimeException e){return CompletableFuture.failedFuture(e);}}}
}
