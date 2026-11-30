package pl.lokos.core.journey.events;

import com.google.gson.Gson;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.*;
import pl.lokos.core.economy.EconomyState;
import pl.lokos.core.events.*;
import pl.lokos.core.events.contracts.EventContractSettings;
import pl.lokos.core.events.integration.*;
import pl.lokos.core.journey.*;
import pl.lokos.core.plots.*;
import java.nio.file.Path;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;
import static pl.lokos.core.events.integration.EventActivityKind.*;

class SettlementEventRepositoryTest {
    @TempDir Path folder;Db db;ClockNow clock;EventProgressBridge bridge;SettlementEventRepository repository;
    final UUID player=UUID.randomUUID(),partner=UUID.randomUUID(),world=UUID.randomUUID();String plot=UUID.randomUUID().toString();
    long session,ends;EventType event;PlotsState plots;
    @BeforeEach void setup(){
        db=new Db(folder.resolve("projects.db"));clock=new ClockNow();
        Flyway.configure().dataSource(db.url,"","").table("core_schema_history").locations("classpath:db/migration/sqlite").load().migrate();
        settings(new EventDevelopmentSettings(true,true,true,true,20,20,Set.of(),Map.of()));
        repository.ready().join();new WorldCampaignRepository(db).tick(clock.millis(),5).join();
    }
    void settings(EventDevelopmentSettings settings){repository=new SettlementEventRepository(db,settings,clock);bridge=new EventProgressBridge(db,EventIntegrationSettings.defaults(),EventContractSettings.defaults(),settings,clock);}
    void session(EventType type){event=type;session=clock.millis()-1000;ends=clock.millis()+60000;var state=new EventState(type.id(),session,ends,Map.of());
        db.query(c->{try(var p=c.prepareStatement("INSERT OR REPLACE INTO core_state_documents(module,document_key,payload_json,revision,updated_at) VALUES('EventState','root',?,1,?)")){p.setString(1,new Gson().toJson(state));p.setLong(2,clock.millis());p.executeUpdate();}return null;}).join();}
    void settlement(String focus){
        var p=new PlotsState.Plot(plot,player.toString(),"Tester",world.toString(),500,64,500,1,1,0,0,0,0,Map.of(),Map.of(),Map.of(partner.toString(),PlotsState.Member.defaults()),null);
        project(new PlotsState(Map.of(plot,p)));
        db.query(c->{try(var s=c.prepareStatement("INSERT INTO core_journey_settlements(plot_id,focus_kind,level_number,stock_units,treasury_cents) VALUES(?,?,1,500,1000000)")){s.setString(1,plot);s.setString(2,focus);s.executeUpdate();}return null;}).join();
    }
    void project(PlotsState next){db.query(c->{c.setAutoCommit(false);try{PlotMembershipProjection.project(c,plots,next);c.commit();return null;}catch(SQLException|RuntimeException e){c.rollback();throw e;}}).join();plots=next;}
    EventActivityConfirmed activity(UUID who,EventActivityKind kind,String source,Map<String,String> meta){clock.now.incrementAndGet();return new EventActivityConfirmed(who,"Tester",false,session,source,kind,1,clock.millis(),meta);}
    void emit(EventActivityConfirmed activity){db.query(c->{c.setAutoCommit(false);try{bridge.confirm(c,activity);c.commit();return null;}catch(SQLException|RuntimeException e){c.rollback();throw e;}}).join();}
    void emit(EventActivityKind kind,String source){emit(activity(player,kind,source,kind==METEOR_CORE_DESTROYED?Map.of("hits","2"):Map.of()));}
    SettlementEventRepository.Project current(){return repository.view(plot,player).join().getFirst();}
    long n(String sql){return db.query(c->{try(var s=c.createStatement();var r=s.executeQuery(sql)){assertTrue(r.next());return r.getLong(1);}}).join();}
    Caravan run(UUID actor){return new Caravan(UUID.randomUUID(),actor,"Tester",plot,world,500.5,65,500.5,0,64,0,"OUTBOUND",75000,37500,8,clock.millis(),clock.millis()+Caravan.DURATION);}
    @Test void verifiedMembersCompleteProjectWithoutChangingStockTreasuryKeysOrCash(){
        settlement("FORGE");session(EventType.METEORY);emit(METEOR_CORE_DESTROYED,"meteor:first");
        emit(activity(partner,METEOR_CORE_DESTROYED,"meteor:second",Map.of("hits","2")));
        var p=current();assertEquals("COMPLETED",p.state());assertEquals(20,p.progress());assertEquals(10,p.personal());assertEquals("AVAILABLE",p.caravanState());
        assertEquals(500,n("SELECT stock_units FROM core_journey_settlements"));assertEquals(1000000,n("SELECT treasury_cents FROM core_journey_settlements"));
        for(String t:List.of("core_key_inbox","core_economy_ledger","core_pass_awards","core_pass_deliveries"))assertEquals(0,n("SELECT COUNT(*) FROM "+t));
    }
    @Test void outsiderAndRemovedMemberNeverIncreaseProgress(){
        settlement("FORGE");session(EventType.METEORY);
        emit(activity(UUID.randomUUID(),METEOR_CORE_DESTROYED,"meteor:outsider",Map.of("hits","3")));assertTrue(repository.view(plot,player).join().isEmpty());
        project(new PlotsState(Map.of(plot,new PlotsState.Plot(plot,player.toString(),"Tester",world.toString(),500,64,500,1,0,0,0,0,0,Map.of(),Map.of(),Map.of(),null))));
        emit(activity(partner,METEOR_CORE_DESTROYED,"meteor:removed",Map.of("hits","3")));assertTrue(repository.view(plot,player).join().isEmpty());
        emit(METEOR_CORE_DESTROYED,"meteor:owner");assertEquals(10,current().progress());
    }
    @Test void changingMembershipCannotCreditSamePumpkinToTwoSettlements(){
        settlement("WATCH");session(EventType.HALLOWEEN);String originalPlot=plot;
        emit(activity(player,HALLOWEEN_PUMPKIN_RESOLVED,"pumpkin:candy",Map.of("object","pumpkin","combat","false")));assertEquals(8,current().progress());
        String second=UUID.randomUUID().toString();var p=new PlotsState.Plot(second,player.toString(),"Tester",world.toString(),800,64,800,1,0,0,0,0,0,Map.of(),Map.of(),Map.of(),null);
        project(new PlotsState(Map.of(second,p)));plot=second;
        db.query(c->{try(var s=c.prepareStatement("INSERT INTO core_journey_settlements(plot_id,focus_kind) VALUES(?,'WATCH')")){s.setString(1,second);s.executeUpdate();}return null;}).join();
        emit(activity(player,HALLOWEEN_PUMPKIN_RESOLVED,"pumpkin:fight",Map.of("object","pumpkin","combat","true")));
        assertEquals(0,current().progress());assertEquals(8,repository.view(originalPlot,player).join().getFirst().progress());assertEquals(1,n("SELECT COUNT(*) FROM core_event_settlement_actions"));
    }
    @Test void storedTargetsAndCapsSurviveConfigChangeAndRestart(){
        settings(new EventDevelopmentSettings(true,true,true,true,100,10,Set.of(),Map.of()));settlement("FORGE");session(EventType.METEORY);
        emit(METEOR_CORE_DESTROYED,"meteor:one");emit(METEOR_CORE_DESTROYED,"meteor:two");assertEquals(10,current().progress());
        settings(new EventDevelopmentSettings(true,true,true,true,10,100,Set.of(),Map.of()));
        emit(METEOR_CORE_DESTROYED,"meteor:three");assertEquals(100,current().target());assertEquals(10,current().playerCap());assertEquals(10,current().progress());
    }
    @Test void duplicateAndFailureAfterProjectWriteAreAtomicWithSource()throws Exception{
        settlement("FORGE");session(EventType.METEORY);var a=activity(player,METEOR_CORE_DESTROYED,"meteor:once",Map.of("hits","2"));
        try(var ledger=new EventKeyBudgetLedger(folder,db)){
            ledger.begin(session).join();assertThrows(CompletionException.class,()->ledger.activity(player,session,2,(c,b,n)->{bridge.confirm(c,a);throw new SQLException("after project");}).join());
            assertTrue(repository.view(plot,player).join().isEmpty());assertEquals(0,n("SELECT COUNT(*) FROM core_event_settlement_actions"));assertEquals(0,n("SELECT COUNT(*) FROM core_key_inbox"));
            ledger.activity(player,session,2,bridge.hook(a)).join();assertThrows(CompletionException.class,()->ledger.activity(player,session,2,bridge.hook(a)).join());assertEquals(10,current().progress());
        }
    }
    @Test void completedProjectCannotRestartOrGrantAgainAfterOwnershipChange(){
        settlement("FORGE");session(EventType.METEORY);emit(METEOR_CORE_DESTROYED,"meteor:a");emit(METEOR_CORE_DESTROYED,"meteor:b");UUID id=current().id();
        project(new PlotsState(Map.of(plot,new PlotsState.Plot(plot,partner.toString(),"Partner",world.toString(),500,64,500,1,0,0,0,0,0,Map.of(),Map.of(),Map.of(),null))));
        emit(activity(partner,METEOR_CORE_DESTROYED,"meteor:c",Map.of("hits","4")));assertEquals(id,current().id());assertEquals(20,current().progress());assertEquals(1,n("SELECT COUNT(*) FROM core_event_settlement_projects"));
    }
    @Test void expiredAndNonContributingActionsNeverUnlockProject(){
        settlement("FORGE");session(EventType.METEORY);emit(activity(player,METEOR_CORE_DESTROYED,"meteor:passive",Map.of("hits","1")));assertTrue(repository.view(plot,player).join().isEmpty());
        emit(METEOR_CORE_DESTROYED,"meteor:real");clock.now.set(ends);assertThrows(CompletionException.class,()->emit(METEOR_CORE_DESTROYED,"meteor:late"));assertEquals("EXPIRED",current().displayState(clock.millis()));assertTrue(repository.workshopRights(player,plot).join().isEmpty());
    }
    @Test void themedCaravanUsesSameBudgetStatesRewardAndOnlyOneProjectAttempt(){
        settlement("FORGE");session(EventType.METEORY);emit(METEOR_CORE_DESTROYED,"meteor:a");emit(METEOR_CORE_DESTROYED,"meteor:b");var project=current();var caravans=new CaravanRepository(db);var run=run(player);
        caravans.start(run,project.id()).join();assertEquals(450,n("SELECT stock_units FROM core_journey_settlements"));assertEquals(925000,n("SELECT treasury_cents FROM core_journey_settlements"));assertEquals("STARTED",current().caravanState());
        assertThrows(CompletionException.class,()->caravans.start(run(partner),project.id()).join());
        caravans.advance(run.id(),player,"OUTBOUND",clock.millis()).join();caravans.advance(run.id(),player,"RETURN",clock.millis()).join();
        var before=new EconomyState();var after=new EconomyState(Map.of(player.toString(),new EconomyState.Account("Tester",0,75000)),List.of());
        db.query(c->{c.setAutoCommit(false);try{caravans.reward(run.id(),player,clock.millis()).write(c,before,after);c.commit();return null;}catch(SQLException|RuntimeException e){c.rollback();throw e;}}).join();
        assertEquals("DONE",current().caravanState());assertThrows(CompletionException.class,()->db.query(c->{c.setAutoCommit(false);try{caravans.reward(run.id(),player,clock.millis()).write(c,before,after);c.commit();return null;}catch(SQLException|RuntimeException e){c.rollback();throw e;}}).join());
        assertEquals(925000,n("SELECT treasury_cents FROM core_journey_settlements"));
    }
    @Test void failedStartRollsBackEntitlementAndOriginalDailyLimitStillApplies(){
        settlement("FORGE");session(EventType.METEORY);emit(METEOR_CORE_DESTROYED,"meteor:a");emit(METEOR_CORE_DESTROYED,"meteor:b");var project=current();var caravans=new CaravanRepository(db);
        db.query(c->{try(var s=c.createStatement()){s.execute("UPDATE core_journey_settlements SET stock_units=0");}return null;}).join();
        assertThrows(CompletionException.class,()->caravans.start(run(player),project.id()).join());assertEquals("AVAILABLE",current().caravanState());
        db.query(c->{try(var s=c.createStatement()){s.execute("UPDATE core_journey_settlements SET stock_units=500");}return null;}).join();
        for(int i=0;i<3;i++){var normal=run(player);caravans.start(normal).join();caravans.failRun(normal.id(),player,"normal fail").join();}
        assertThrows(CompletionException.class,()->caravans.start(run(player),project.id()).join());assertEquals("AVAILABLE",current().caravanState());
    }
    @Test void failedThemedRunRefundsOnlyOldPercentageAndDoesNotResetAttempt(){
        settlement("FORGE");session(EventType.METEORY);emit(METEOR_CORE_DESTROYED,"meteor:a");emit(METEOR_CORE_DESTROYED,"meteor:b");var id=current().id();var run=run(player);var caravans=new CaravanRepository(db);caravans.start(run,id).join();
        caravans.failRun(run.id(),player,"test").join();caravans.failRun(run.id(),player,"replay").join();assertEquals("FAILED",current().caravanState());assertEquals(962500,n("SELECT treasury_cents FROM core_journey_settlements"));assertEquals(450,n("SELECT stock_units FROM core_journey_settlements"));
        assertThrows(CompletionException.class,()->caravans.start(run(player),id).join());
    }
    @Test void everyThematicFocusConsumesItsVerifiedCompletionType(){
        Set<String> definitions=new HashSet<>();
        for(var def:SettlementEventCatalog.all()){
            clock.now.addAndGet(2000);if(plots!=null){db.query(c->{try(var s=c.createStatement()){s.execute("DELETE FROM core_journey_settlements");}return null;}).join();}
            plot=UUID.randomUUID().toString();plots=null;settlement(def.focus());session(def.event());var kind=def.weights().keySet().iterator().next();
            var metadata=kind==METEOR_CORE_DESTROYED?Map.of("hits","3"):kind==METEOR_WORKSHOP_COMPLETED?Map.of("recipe","map_meteor"):Map.<String,String>of();
            emit(activity(player,kind,UUID.randomUUID().toString(),metadata));assertEquals(def.id(),current().definition().id());definitions.add(def.id());
        }assertEquals(12,definitions.size());
    }
    @Test void featureDisablePreservesExistingProjectAndUnlocksWithoutNewCredit(){
        settlement("FORGE");session(EventType.METEORY);emit(METEOR_CORE_DESTROYED,"meteor:one");
        settings(new EventDevelopmentSettings(false,true,true,true,20,20,Set.of(),Map.of()));emit(METEOR_CORE_DESTROYED,"meteor:two");assertEquals(10,current().progress());
    }
    static final class ClockNow extends Clock {final AtomicLong now=new AtomicLong(System.currentTimeMillis());public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId z){return this;}public Instant instant(){return Instant.ofEpochMilli(millis());}public long millis(){return now.get();}}
    static final class Db implements DatabaseExecutor {
        final String url;Db(Path file){url="jdbc:sqlite:"+file.toAbsolutePath();}
        public SqlDialect dialect(){return new SqlDialect(DatabaseType.SQLITE);}
        public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> op){try(var c=DriverManager.getConnection(url)){try(var s=c.createStatement()){s.execute("PRAGMA busy_timeout=10000");}return CompletableFuture.completedFuture(op.run(c));}catch(SQLException|RuntimeException e){return CompletableFuture.failedFuture(e);}}
    }
}
