package pl.lokos.core.events.integration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.*;
import pl.lokos.core.events.*;
import pl.lokos.core.events.contracts.*;
import pl.lokos.core.quests.QuestCatalog.Patron;
import pl.lokos.core.journey.WorldCampaignRepository;
import pl.lokos.core.journey.*;
import pl.lokos.core.journey.events.*;
import pl.lokos.core.plots.*;
import pl.lokos.core.lostfound.LostFoundRepository;
import java.nio.file.Path;
import java.net.URI;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Explicit empty QA schema only. No clean/drop and no production connection fallback. */
class MySqlLivingWorldTest {
    @TempDir Path folder;
    @Test void realMysqlTransactionsAndConcurrentPublicWithdrawal()throws Exception{
        String url=System.getenv("RAWCORE_QA_MYSQL_URL");
        assumeTrue(url!=null&&"isolated-test-schema".equals(System.getenv("RAWCORE_QA_MYSQL_ALLOW_MIGRATE")),
                "NOT RUN: no isolated MySQL/MariaDB QA schema provided");
        assertTrue(url.startsWith("jdbc:mysql://"));URI uri=URI.create(url.substring(5));assertNull(uri.getUserInfo());
        assertNotNull(uri.getPath());assertTrue(uri.getPath().matches("/rawcore_qa_[a-zA-Z0-9_]+"));
        String user=Objects.requireNonNull(System.getenv("RAWCORE_QA_MYSQL_USER"));
        String password=Objects.requireNonNullElse(System.getenv("RAWCORE_QA_MYSQL_PASSWORD"),"");
        try(var c=DriverManager.getConnection(url,user,password);var s=c.createStatement();var r=s.executeQuery("SHOW FULL TABLES")){
            assertFalse(r.next(),"Refusing populated schema before any writes");
        }
        Flyway.configure().dataSource(url,user,password).table("core_schema_history").locations("classpath:db/migration/mysql").load().migrate();
        DatabaseExecutor db=new DatabaseExecutor(){
            public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> operation){
                try(var c=DriverManager.getConnection(url,user,password)){return CompletableFuture.completedFuture(operation.run(c));}
                catch(SQLException|RuntimeException e){return CompletableFuture.failedFuture(e);}
            }
        };
        long now=System.currentTimeMillis(),session=now-1000;UUID player=UUID.randomUUID();
        try(var state=new StateFile<>(folder,"EventState.json",EventState.class,()->new EventState("meteory",session,now+600000,Map.of()),EventState::validate,db);
            var ledger=new EventKeyBudgetLedger(folder,db)){
            state.ready().join();ledger.begin(session).join();new WorldCampaignRepository(db).tick(now,5).join();
            String plot=UUID.randomUUID().toString();UUID world=UUID.randomUUID();
            var memberPlot=new PlotsState.Plot(plot,player.toString(),"Tester",world.toString(),500,64,500,1,1,0,0,0,0,Map.of(),Map.of(),Map.of(),null);
            try(var plots=new StateFile<>(folder,"PlotsState.json",PlotsState.class,()->new PlotsState(Map.of(plot,memberPlot)),PlotsState::validate,db,PlotMembershipProjection::project)){plots.ready().join();}
            db.query(c->{try(var p=c.prepareStatement("INSERT INTO core_journey_settlements(plot_id,focus_kind,level_number,stock_units,treasury_cents) VALUES(?,'FORGE',1,500,1000000)")){p.setString(1,plot);p.executeUpdate();}return null;}).join();
            var development=new EventDevelopmentSettings(true,true,true,true,20,20,Set.of(),Map.of());
            var projects=new SettlementEventRepository(db,development);
            var bridge=new EventProgressBridge(db,EventIntegrationSettings.defaults(),EventContractSettings.defaults(),development);
            var activity=new EventActivityConfirmed(player,"Tester",false,session,"meteor:"+UUID.randomUUID(),EventActivityKind.METEOR_CORE_DESTROYED,1,now,Map.of("hits","2"));
            assertEquals(3,ledger.activity(player,session,3,bridge.hook(activity)).join());
            assertThrows(CompletionException.class,()->ledger.activity(player,session,3,bridge.hook(activity)).join());
            assertEquals(3,ledger.state().available(player,session));
            var contracts=new EventContractRepository(db,EventContractSettings.defaults());
            var contract=contracts.accept(player,Patron.KOWAL,new EventContractRepository.Session(false,EventType.METEORY,session,now+600000),"meteor_alloy").join();
            var workshop=new EventActivityConfirmed(player,"Tester",false,session,"workshop:"+UUID.randomUUID(),EventActivityKind.METEOR_WORKSHOP_COMPLETED,1,System.currentTimeMillis(),Map.of("recipe","map_meteor"));
            ledger.activity(player,session,0,bridge.hook(workshop)).join();
            assertEquals("READY",contracts.list(player).join().getFirst().state());
            try(var pool=Executors.newFixedThreadPool(2)){
                var first=CompletableFuture.supplyAsync(()->contracts.claim(player,contract.id(),Patron.KOWAL).join(),pool);
                var second=CompletableFuture.supplyAsync(()->contracts.claim(player,contract.id(),Patron.KOWAL).join(),pool);
                assertNotEquals(first.get(),second.get());
            }
            assertEquals(1,contracts.badges(player,0).join().size());
            assertFalse(contracts.claim(player,contract.id(),Patron.KOWAL).join());
            assertEquals(3,ledger.state().available(player,session));
            var project=projects.view(plot,player).join().getFirst();assertEquals("COMPLETED",project.state());assertEquals(20,project.progress());
            var recipes=new WorkshopRepository(db);int energy=db.query(c->new SettlementRepository(db).energy(c,plot,50,System.currentTimeMillis())).join();
            try(var pool=Executors.newFixedThreadPool(2)){
                java.util.function.Supplier<Boolean> prepare=()->recipes.prepare(new WorkshopRepository.Operation(UUID.randomUUID(),player,"Tester",plot,"event_star_compass","","PREPARED",List.of("AQI="),new byte[]{3},25000,energy,System.currentTimeMillis())).handle((v,e)->e==null).join();
                var first=CompletableFuture.supplyAsync(prepare,pool);var second=CompletableFuture.supplyAsync(prepare,pool);assertNotEquals(first.join(),second.join());
            }
            assertTrue(projects.workshopRights(player,plot).join().get("event_star_compass").alreadyCrafted());
            var caravans=new CaravanRepository(db);
            try(var pool=Executors.newFixedThreadPool(2)){
                java.util.function.Supplier<Boolean> start=()->{long time=System.currentTimeMillis();return caravans.start(new Caravan(UUID.randomUUID(),player,"Tester",plot,world,500.5,65,500.5,0,64,0,"OUTBOUND",75000,37500,8,time,time+Caravan.DURATION),project.id()).handle((v,e)->e==null).join();};
                var first=CompletableFuture.supplyAsync(start,pool);var second=CompletableFuture.supplyAsync(start,pool);assertNotEquals(first.join(),second.join());
            }
            assertEquals("STARTED",projects.view(plot,player).join().getFirst().caravanState());
            var run=caravans.active(player).join();caravans.failRun(run.id(),player,"QA").join();caravans.failRun(run.id(),player,"repeat QA").join();assertEquals("FAILED",projects.view(plot,player).join().getFirst().caravanState());
        }
        var depot=new LostFoundRepository(db);UUID entity=UUID.randomUUID();depot.capture(entity,new byte[]{1},"Original",1,now,100).join();
        try(var pool=Executors.newFixedThreadPool(2)){
            var first=CompletableFuture.supplyAsync(()->depot.take(entity,player,now).join(),pool);
            var second=CompletableFuture.supplyAsync(()->depot.take(entity,UUID.randomUUID(),now).join(),pool);
            assertEquals(1,(first.get()==null?0:1)+(second.get()==null?0:1));
        }
        assertEquals(Set.of(entity),new LostFoundRepository(db).captured(List.of(entity)).join());
        assertEquals(0,depot.page(0).join().size());
        var finale=new pl.lokos.core.journey.comet.CometRepository(db);String campaign=UUID.randomUUID().toString();UUID owner=UUID.randomUUID();long finaleNow=System.currentTimeMillis();
        var finaleSettings=new pl.lokos.core.journey.comet.CometSettings(true,Set.of(),4,10,100,0,4,3,3,1200,3,12,10,7,8,10,3,180,45,60,3);
        db.query(c->{c.setAutoCommit(false);try{pl.lokos.core.journey.comet.CometRepository.enqueue(c,false,new pl.lokos.core.journey.WorldCampaign(campaign,finaleNow,3,0,200,7,finaleNow+60000),finaleNow,finaleSettings);c.commit();return null;}catch(SQLException|RuntimeException e){c.rollback();throw e;}}).join();
        assertNotNull(finale.start(campaign,owner,new pl.lokos.core.journey.comet.CometRepository.Spot(UUID.randomUUID(),500,70,500),finaleNow).join());
        var hit=new pl.lokos.core.journey.comet.CometRepository.Action(UUID.randomUUID(),player,"Tester",pl.lokos.core.journey.comet.CometRepository.Kind.HIT,8000,null,finaleNow);
        try(var pool=Executors.newFixedThreadPool(2)){
            var first=CompletableFuture.supplyAsync(()->finale.frame(campaign,owner,List.of(hit),finaleNow).join(),pool);var second=CompletableFuture.supplyAsync(()->finale.frame(campaign,owner,List.of(hit),finaleNow).join(),pool);assertEquals(1,first.join().applied().size()+second.join().applied().size());
        }
        for(int i=0;i<2;i++)finale.frame(campaign,owner,List.of(new pl.lokos.core.journey.comet.CometRepository.Action(UUID.randomUUID(),player,"Tester",pl.lokos.core.journey.comet.CometRepository.Kind.HIT,8000,null,finaleNow)),finaleNow).join();
        assertEquals("DEFEATED",finale.get(campaign).join().state());assertEquals("DEFEATED",finale.frame(campaign,owner,List.of(hit),finaleNow).join().encounter().state());assertEquals(1,finale.rewards(player).join().size());
        try(var pool=Executors.newFixedThreadPool(2)){
            var first=CompletableFuture.supplyAsync(()->finale.claim(player,"Tester",campaign,new byte[]{1},finaleNow).join(),pool);var second=CompletableFuture.supplyAsync(()->finale.claim(player,"Tester",campaign,new byte[]{1},finaleNow).join(),pool);assertNotEquals(first.join(),second.join());
        }
    }
}
