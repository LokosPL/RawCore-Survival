package pl.lokos.core.events.contracts;

import com.google.gson.Gson;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.abyss.AbyssReactors;
import pl.lokos.core.economy.EconomyState;
import pl.lokos.core.events.*;
import pl.lokos.core.events.integration.*;
import pl.lokos.core.journey.*;
import pl.lokos.core.plots.PlotsState;
import pl.lokos.core.quests.*;
import pl.lokos.core.quests.QuestCatalog.Patron;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletionException;
import static org.junit.jupiter.api.Assertions.*;

class EventContractProducerTest {
    @TempDir Path folder;EventContractRepositoryTest f;
    @BeforeEach void setup(){f=new EventContractRepositoryTest();f.folder=folder;f.setup();f.clock.time.set(System.currentTimeMillis());}
    @Test void actualWorkshopFinishCommitsOutputEnergyAndContractTogetherAndRecoversAfterRollback()throws Exception{
        var s=f.session(EventType.METEORY,false);var contract=f.accept("meteor_alloy",s);String plot=UUID.randomUUID().toString();UUID op=UUID.randomUUID();
        new WorldCampaignRepository(f.db).tick(f.clock.millis(),5).join();
        f.db.query(c->{try(var p=c.prepareStatement("INSERT INTO core_journey_operations(operation_id,player_uuid,last_name,plot_id,recipe_id,parent_relic,operation_state,input_json,output_payload,fee_cents,energy_cost,created_at) VALUES(?,?,?,?,'map_meteor','','PAID','[]',?,50000,50,?)")){
            p.setString(1,op.toString());p.setString(2,f.player.toString());p.setString(3,"Tester");p.setString(4,plot);p.setBytes(5,new byte[]{1,2,3});p.setLong(6,f.clock.millis());p.executeUpdate();}return null;}).join();
        var before=new AbyssReactors(Map.of(plot,new AbyssReactors.Reactor(1,500,"OBSERVATORY")));
        var after=new AbyssReactors(Map.of(plot,new AbyssReactors.Reactor(1,450,"OBSERVATORY")));
        var hook=new WorkshopRepository(f.db).finish(op,f.player);
        try(var state=new StateFile<>(folder,"AbyssReactors.json",AbyssReactors.class,()->before,x->{},f.db)){
            assertThrows(CompletionException.class,()->state.updateCommitted(old->after,(c,b,n)->{hook.write(c,b,n);throw new SQLException("after workshop integration");}).join());
            assertEquals(500,state.get().get(plot).energy());assertEquals(0,f.count("core_pass_deliveries"));assertEquals("ACTIVE",f.row(contract.id()).state());
            state.updateCommitted(old->after,hook).join();assertEquals(450,state.get().get(plot).energy());assertEquals(1,f.count("core_pass_deliveries"));
            assertEquals("READY",f.row(contract.id()).state());
            assertThrows(CompletionException.class,()->state.confirmCommitted(old->old,hook).join());assertEquals(1,f.count("core_pass_deliveries"));
            long points=f.db.query(c->{try(var p=c.createStatement();var r=p.executeQuery("SELECT progress_units FROM core_world_campaigns WHERE singleton_key=1")){r.next();return r.getLong(1);}}).join();
            assertEquals(10,points);assertEquals(1,f.count("core_event_activity_receipts"));
        }
    }
    private QuestData.Job materialJob(boolean member,EventContractRepository.Session session){
        String plotId=UUID.randomUUID().toString();UUID owner=UUID.randomUUID();
        var plot=new PlotsState.Plot(plotId,owner.toString(),"Owner",UUID.randomUUID().toString(),0,64,0,1,1,0,0,0,0,Map.of(),Map.of(),member?Map.of(f.player.toString(),PlotsState.Member.defaults()):Map.of(),null);
        var plots=new PlotsState(Map.of(plotId,plot));var json=new Gson();
        var job=new QuestData.Job();job.id=UUID.randomUUID().toString();job.patron="drwal";job.number=1;job.nightMultiplier=100;job.acceptedAt=f.clock.millis()-10000;job.deadline=f.clock.millis()+60000;job.inventoryDelivery=true;
        job.goals=List.of(new QuestCatalog.Goal("timber_OAK_LOG","Kłody dębowe","OAK_LOG",32));
        var m=new QuestData.Member();m.player=f.player.toString();m.name="Tester";m.progress.put("timber_OAK_LOG",32);m.itemsDelivered=true;m.finishedAt=f.clock.millis();m.handedAt=f.clock.millis();m.quote=1000;m.fullQuote=1000;m.recoveryPercent=100;job.members.add(m);
        var account=new QuestData.Account();account.player=f.player.toString();account.name="Tester";account.patron="drwal";account.active=job.id;
        f.db.query(c->{
            try(var p=c.prepareStatement("INSERT INTO core_state_documents(module,document_key,payload_json,revision,updated_at) VALUES('PlotsState','root',?,1,?)")){p.setString(1,json.toJson(plots));p.setLong(2,f.clock.millis());p.executeUpdate();}
            pl.lokos.core.plots.PlotMembershipProjection.project(c,null,plots);
            try(var p=c.prepareStatement("INSERT INTO core_journey_settlements(plot_id,focus_kind) VALUES(?,'FARM')")){p.setString(1,plotId);p.executeUpdate();}
            try(var p=c.prepareStatement("INSERT INTO core_quest_accounts(player_uuid,payload_json) VALUES(?,?)")){p.setString(1,f.player.toString());p.setString(2,json.toJson(account));p.executeUpdate();}
            try(var p=c.prepareStatement("INSERT INTO core_quest_jobs(job_id,payload_json,job_state,created_at) VALUES(?,?,'ACTIVE',?)")){p.setString(1,job.id);p.setString(2,json.toJson(job));p.setLong(3,f.clock.millis());p.executeUpdate();}return null;
        }).join();return job;
    }
    private void settle(QuestData.Job job){
        var before=new EconomyState();var after=new EconomyState(Map.of(f.player.toString(),new EconomyState.Account("Tester",0,1000)),List.of());
        var hook=new QuestRepository(f.db).settle(job.id,Map.of(f.player,1000L),false,Map.of(),System.currentTimeMillis());
        f.db.query(c->{c.setAutoCommit(false);try{hook.write(c,before,after);c.commit();return null;}catch(SQLException|RuntimeException e){c.rollback();throw e;}}).join();
    }
    @Test void actualDrwalMaterialSettlementAdvancesOnlyCurrentFarmMemberWithoutSecondPayout(){
        var s=f.session(EventType.ZNIWA,false);var contract=f.accept("harvest_granary",s);var job=materialJob(true,s);settle(job);
        assertEquals("READY",f.row(contract.id()).state());assertEquals(1,f.count("core_pass_awards"));
        assertTrue(f.repository.claim(f.player,contract.id(),Patron.DRWAL).join());assertEquals(1,f.count("core_event_contract_badges"));
        assertEquals(0,f.count("core_key_inbox"));
        long paid=f.db.query(c->{try(var p=c.createStatement();var r=p.executeQuery("SELECT paid_cents FROM core_survival_daily_budget")){r.next();return r.getLong(1);}}).join();assertEquals(1000,paid);
        assertThrows(CompletionException.class,()->settle(job));assertEquals(1,f.count("core_event_activity_receipts"));
    }
    @Test void outsiderCannotAdvanceFarmSupplyContractEvenWhenNormalMaterialJobPays(){
        var s=f.session(EventType.ZNIWA,false);var contract=f.accept("harvest_granary",s);var job=materialJob(false,s);settle(job);
        assertEquals("ACTIVE",f.row(contract.id()).state());assertEquals(0,f.count("core_event_activity_receipts"));assertEquals(1,f.count("core_pass_awards"));
    }
    @Test void graceExchangeStillSucceedsAfterEventEndButDoesNotAdvanceExpiredContract()throws Exception{
        var s=f.session(EventType.WIELKANOC,false);var contract=f.accept("easter_harvest",s);
        var a=f.action(s,EventActivityKind.EASTER_EXCHANGE_COMPLETED,"exchange:before-end",Map.of());
        try(var baskets=new EasterBasketLedger(folder,f.db)){
            baskets.begin(s.started(),f.clock.millis()).join();baskets.claim(f.player,s.started()).join();
            for(int i=0;i<3;i++)baskets.collect(f.player,5,s.started()).join();
            baskets.finish(s.started(),s.ends()).join();f.clock.time.set(s.ends()+1);
            assertTrue(baskets.exchange(f.player,12,1,s.started(),f.clock.millis(),false,(c,b,n)->f.bridge.confirmIfCurrent(c,a)).join());
            assertEquals(3,baskets.balance(f.player));assertEquals(1,f.count("core_key_inbox"));assertEquals(0,f.count("core_event_activity_receipts"));
            assertEquals("EXPIRED",f.row(contract.id()).state());
        }
    }
    @Test void activeExchangeKeepsExistingBasketDebitAndSingleKeyWhileAdvancingOnlyExchangeGoal()throws Exception{
        var s=f.session(EventType.WIELKANOC,false);var contract=f.accept("easter_harvest",s);
        var a=f.action(s,EventActivityKind.EASTER_EXCHANGE_COMPLETED,"exchange:active",Map.of());
        try(var baskets=new EasterBasketLedger(folder,f.db)){
            baskets.begin(s.started(),f.clock.millis()).join();baskets.claim(f.player,s.started()).join();
            for(int i=0;i<3;i++)baskets.collect(f.player,5,s.started()).join();
            assertTrue(baskets.exchange(f.player,12,1,s.started(),f.clock.millis(),true,(c,b,n)->f.bridge.confirmIfCurrent(c,a)).join());
            assertEquals(3,baskets.balance(f.player));assertEquals(Set.of("exchange"),f.row(contract.id()).progress().seen().keySet());
            assertEquals(1,f.count("core_event_activity_receipts"));assertEquals(1,f.count("core_key_inbox"));
        }
    }
}
