package pl.lokos.core.journey.events;

import com.google.gson.Gson;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.abyss.AbyssReactors;
import pl.lokos.core.economy.EconomyState;
import pl.lokos.core.events.*;
import pl.lokos.core.journey.*;
import pl.lokos.core.plots.PlotsState;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static pl.lokos.core.events.integration.EventActivityKind.*;

/** Real repository and StateFile transactions; payload bytes are opaque SQL fixtures, not Paper items. */
class EventWorkshopRepositoryTest {
    @TempDir Path folder;
    SettlementEventRepositoryTest f; WorkshopRepository workshop;
    @BeforeEach void setup(){f=new SettlementEventRepositoryTest();f.folder=folder;f.setup();workshop=new WorkshopRepository(f.db);}
    void unlock(){f.settlement("FORGE");f.session(EventType.METEORY);f.emit(METEOR_CORE_DESTROYED,"m1");f.emit(METEOR_CORE_DESTROYED,"m2");}
    WorkshopRepository.Operation operation(String recipe){var r=WorkshopRecipes.get(recipe);int energy=f.db.query(c->new SettlementRepository(f.db).energy(c,f.plot,r.energy(),System.currentTimeMillis())).join();return new WorkshopRepository.Operation(UUID.randomUUID(),f.player,"Tester",f.plot,recipe,"","PREPARED",List.of(Base64.getEncoder().encodeToString(new byte[]{1,2})),new byte[]{3,4},r.fee(),energy,System.currentTimeMillis());}
    void tx(StateFile.SqlChangeHook<EconomyState> hook,EconomyState before,EconomyState after){f.db.query(c->{c.setAutoCommit(false);try{hook.write(c,before,after);c.commit();return null;}catch(SQLException|RuntimeException e){c.rollback();throw e;}}).join();}
    EconomyState money(long cents){return new EconomyState(Map.of(f.player.toString(),new EconomyState.Account("Tester",0,cents)),List.of());}
    void pay(WorkshopRepository.Operation op){workshop.prepare(op).join();workshop.acknowledge(op.id(),f.player,"INPUTS").join();tx(workshop.pay(op.id(),f.player),money(100000),money(75000));}
    @Test void completedProjectAndPersonalTrialAndCurrentManagerAreAllRequired(){
        f.settlement("FORGE");f.session(EventType.METEORY);f.emit(METEOR_CORE_DESTROYED,"m1");
        assertThrows(CompletionException.class,()->workshop.prepare(operation("event_star_compass")).join());
        f.emit(METEOR_CORE_DESTROYED,"m2");
        f.db.query(c->{try(var p=c.prepareStatement("UPDATE core_survival_progress SET payload_json='{}' WHERE player_uuid=?")){p.setString(1,f.player.toString());p.executeUpdate();}return null;}).join();
        assertThrows(CompletionException.class,()->workshop.prepare(operation("event_star_compass")).join());
        f.emit(METEOR_CORE_DESTROYED,"m3");
        var old=f.plots.plots().get(f.plot);f.project(new PlotsState(Map.of(f.plot,new PlotsState.Plot(f.plot,f.partner.toString(),"Partner",old.world(),500,64,500,1,0,0,0,0,0,Map.of(),Map.of(),Map.of(),null))));
        assertThrows(CompletionException.class,()->workshop.prepare(operation("event_star_compass")).join());assertEquals(0,f.n("SELECT COUNT(*) FROM core_event_workshop_crafts"));
    }
    @Test void energyOutputAndOneUseReceiptRollbackTogetherAndRetryAfterRestartExactlyOnce()throws Exception{
        unlock();var op=operation("event_star_compass");pay(op);
        try(var reactors=new StateFile<>(folder,"AbyssReactors.json",AbyssReactors.class,()->new AbyssReactors(Map.of(f.plot,new AbyssReactors.Reactor(1,100,"OBSERVATORY"))),AbyssReactors::validate,f.db)){
            reactors.ready().join();
            assertThrows(CompletionException.class,()->reactors.updateCommitted(s->s.change(f.plot,r->r.use(op.energy())),(c,b,a)->{workshop.finish(op.id(),f.player).write(c,b,a);throw new SQLException("lost DB operation before COMMIT");}).join());
            assertEquals(100,reactors.get().get(f.plot).energy());assertEquals(0,f.n("SELECT COUNT(*) FROM core_pass_deliveries"));assertEquals(1,f.n("SELECT COUNT(*) FROM core_event_workshop_crafts WHERE craft_state='RESERVED'"));
        }
        workshop=new WorkshopRepository(f.db);
        try(var reactors=new StateFile<>(folder,"AbyssReactors.json",AbyssReactors.class,AbyssReactors::new,AbyssReactors::validate,f.db)){
            reactors.ready().join();reactors.updateCommitted(s->s.change(f.plot,r->r.use(op.energy())),workshop.finish(op.id(),f.player)).join();
            assertEquals(100-op.energy(),reactors.get().get(f.plot).energy());assertEquals(1,f.n("SELECT COUNT(*) FROM core_pass_deliveries WHERE track='JOURNEY'"));assertEquals(1,f.n("SELECT COUNT(*) FROM core_event_workshop_crafts WHERE craft_state='DONE'"));
            assertThrows(CompletionException.class,()->reactors.updateCommitted(s->s.change(f.plot,r->r.use(op.energy())),workshop.finish(op.id(),f.player)).join());assertEquals(100-op.energy(),reactors.get().get(f.plot).energy());
        }
        assertThrows(CompletionException.class,()->workshop.prepare(operation("event_star_compass")).join());
        f.plot=UUID.randomUUID().toString();f.settlement("FORGE");f.emit(METEOR_CORE_DESTROYED,"second-plot-1");f.emit(METEOR_CORE_DESTROYED,"second-plot-2");
        assertEquals("COMPLETED",f.current().state());assertTrue(f.repository.workshopRights(f.player,f.plot).join().get("event_star_compass").alreadyCrafted());
        assertThrows(CompletionException.class,()->workshop.prepare(operation("event_star_compass")).join());
    }
    @Test void preparedCancellationReleasesEntitlementButUncertainRecoveryKeepsIt(){
        unlock();var op=operation("event_star_compass");workshop.prepare(op).join();workshop.acknowledge(op.id(),f.player,"CANCELLED").join();assertEquals(0,f.n("SELECT COUNT(*) FROM core_event_workshop_crafts"));
        var next=operation("event_star_compass");workshop.prepare(next).join();workshop.acknowledge(next.id(),f.player,"REVIEW").join();assertThrows(CompletionException.class,()->workshop.prepare(operation("event_star_compass")).join());assertEquals(1,f.n("SELECT COUNT(*) FROM core_event_workshop_crafts"));
    }
    @Test void paidCancellationRefundsOriginalInputsAndFeeOnceAndReleasesLimit(){
        unlock();var op=operation("event_star_compass");pay(op);tx(workshop.cancelPaid(op.id(),f.player),money(75000),money(100000));
        assertEquals(1,f.n("SELECT COUNT(*) FROM core_pass_deliveries"));assertEquals(0,f.n("SELECT COUNT(*) FROM core_event_workshop_crafts"));
        assertThrows(CompletionException.class,()->tx(workshop.cancelPaid(op.id(),f.player),money(75000),money(100000)));workshop.prepare(operation("event_star_compass")).join();
    }
    @Test void finishingAfterMembershipRemovalIsBlockedAndCanStillRefund(){
        unlock();var op=operation("event_star_compass");pay(op);f.project(new PlotsState());
        var before=new AbyssReactors(Map.of(f.plot,new AbyssReactors.Reactor(1,100,"OBSERVATORY")));var after=before.change(f.plot,r->r.use(op.energy()));
        assertThrows(CompletionException.class,()->f.db.query(c->{c.setAutoCommit(false);try{workshop.finish(op.id(),f.player).write(c,before,after);c.commit();return null;}catch(SQLException|RuntimeException e){c.rollback();throw e;}}).join());
        assertEquals(0,f.n("SELECT COUNT(*) FROM core_pass_deliveries"));tx(workshop.cancelPaid(op.id(),f.player),money(75000),money(100000));assertEquals(0,f.n("SELECT COUNT(*) FROM core_event_workshop_crafts"));
    }
    @Test void concurrentPrepareReservesOnlyOneOperation(){
        unlock();try(var pool=Executors.newFixedThreadPool(2)){
            var a=CompletableFuture.supplyAsync(()->workshop.prepare(operation("event_star_compass")).handle((v,e)->e==null).join(),pool);
            var b=CompletableFuture.supplyAsync(()->workshop.prepare(operation("event_star_compass")).handle((v,e)->e==null).join(),pool);
            assertNotEquals(a.join(),b.join());
        }assertEquals(1,f.n("SELECT COUNT(*) FROM core_journey_operations"));assertEquals(1,f.n("SELECT COUNT(*) FROM core_event_workshop_crafts"));
    }
    @Test void recipeAndFeeAreServerControlled(){
        unlock();var old=operation("event_star_compass");var wrong=new WorkshopRepository.Operation(old.id(),old.player(),old.name(),old.plot(),old.recipe(),old.parent(),old.state(),old.inputs(),old.output(),0,old.energy(),old.created());
        assertThrows(CompletionException.class,()->workshop.prepare(wrong).join());assertThrows(IllegalArgumentException.class,()->WorkshopRecipes.get("invented"));assertEquals(0,f.n("SELECT COUNT(*) FROM core_event_workshop_crafts"));
    }
    @Test void legendaryRequirementReadsOldAuthoritativeAtlasWithoutChangingBalance(){
        f.settlement("FARM");f.session(EventType.WEDKOWANIE);
        for(int i=0;i<20;i++)f.emit(f.activity(f.player,FISHING_SPECIES_CAUGHT,"fish"+i,Map.of("species","0")));
        assertEquals("COMPLETED",f.current().state());assertThrows(CompletionException.class,()->workshop.prepare(operation("event_leviathan_trophy")).join());
        var atlas=new FishingAtlasState(f.session,false,Map.of(f.player.toString(),new FishingAtlasState.FishRecord(List.of(0,0,0,0,0,1234))),Map.of());
        f.db.query(c->{try(var p=c.prepareStatement("INSERT INTO core_state_documents(module,document_key,payload_json,revision,updated_at) VALUES('FishingAtlas','root',?,1,1)")){p.setString(1,new Gson().toJson(atlas));p.executeUpdate();}return null;}).join();
        workshop.prepare(operation("event_leviathan_trophy")).join();assertEquals(1,f.n("SELECT COUNT(*) FROM core_event_workshop_crafts"));assertEquals(0,f.n("SELECT COUNT(*) FROM core_key_inbox"));
    }
}
