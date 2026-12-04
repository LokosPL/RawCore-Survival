package pl.lokos.core.journey.events;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.events.StateFile;
import pl.lokos.core.plots.*;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletionException;
import static org.junit.jupiter.api.Assertions.*;

class EventDevelopmentPersistenceTest {
    @TempDir Path folder;
    SettlementEventRepositoryTest fixture(){var f=new SettlementEventRepositoryTest();f.folder=folder;f.setup();f.settlement("FORGE");return f;}
    @Test void existingSqlPlotsBootstrapProjectionBeforeReadinessAndRestartDoesNotOverwrite()throws Exception{
        var f=fixture();
        try(var old=new StateFile<>(folder,"PlotsState.json",PlotsState.class,()->f.plots,PlotsState::validate,f.db)){old.ready().join();}
        f.db.query(c->{try(var s=c.createStatement()){s.executeUpdate("DELETE FROM core_plot_event_members");}return null;}).join();
        try(var next=new StateFile<>(folder,"PlotsState.json",PlotsState.class,PlotsState::new,PlotsState::validate,f.db,PlotMembershipProjection::project)){
            next.ready().join();assertEquals(2,f.n("SELECT COUNT(*) FROM core_plot_event_members"));
            next.updateCommitted(s->new PlotsState(Map.of(f.plot,s.plots().get(f.plot).withMember(f.partner,null)))).join();
        }
        try(var restored=new StateFile<>(folder,"PlotsState.json",PlotsState.class,PlotsState::new,PlotsState::validate,f.db,PlotMembershipProjection::project)){
            restored.ready().join();assertEquals(1,f.n("SELECT COUNT(*) FROM core_plot_event_members"));assertNull(restored.get().plots().get(f.plot).member(f.partner));
        }
    }
    @Test void membershipAndRootDocumentRollbackTogetherAndManagerRightsFollowActualPlot()throws Exception{
        var f=fixture();try(var state=new StateFile<>(folder,"PlotsState.json",PlotsState.class,()->f.plots,PlotsState::validate,f.db,PlotMembershipProjection::project)){
            state.ready().join();long revision=f.n("SELECT revision FROM core_state_documents WHERE module='PlotsState'");
            assertThrows(CompletionException.class,()->state.updateCommitted(s->new PlotsState(Map.of(f.plot,s.plots().get(f.plot).withMember(f.partner,null))),(c,b,a)->{throw new SQLException("rollback membership");}).join());
            assertEquals(revision,f.n("SELECT revision FROM core_state_documents WHERE module='PlotsState'"));assertEquals(2,f.n("SELECT COUNT(*) FROM core_plot_event_members"));
            state.updateCommitted(s->new PlotsState(Map.of(f.plot,s.plots().get(f.plot).withMember(f.partner,PlotsState.Member.defaults().toggle("zarzadzaj"))))).join();
            assertTrue(f.db.query(c->PlotMembershipProjection.member(c,true,f.partner,f.plot,false).manager()).join());
        }
    }
    @Test void unrelatedWarehouseEditsDoNotRewriteNarrowMembershipRows()throws Exception{
        var f=fixture();try(var state=new StateFile<>(folder,"PlotsState.json",PlotsState.class,()->f.plots,PlotsState::validate,f.db,PlotMembershipProjection::project)){
            state.ready().join();f.db.query(c->{try(var s=c.createStatement()){s.execute("CREATE TRIGGER reject_member_rewrite BEFORE DELETE ON core_plot_event_members BEGIN SELECT RAISE(ABORT,'unnecessary rewrite'); END");}return null;}).join();
            state.updateCommitted(s->new PlotsState(Map.of(f.plot,s.plots().get(f.plot).withWarehouse(Map.of("DIAMOND",3))))).join();assertEquals(2,f.n("SELECT COUNT(*) FROM core_plot_event_members"));assertEquals(3,state.get().plots().get(f.plot).warehouse().get("DIAMOND"));
        }
    }
    @Test void upgrade124To125PreservesContractsBadgesCampaignStockAndLegacyWorkshop()throws Exception{
        String url="jdbc:sqlite:"+folder.resolve("upgrade124.db");
        Flyway.configure().dataSource(url,"","").table("core_schema_history").locations("classpath:db/migration/sqlite").target("124").load().migrate();
        try(var c=DriverManager.getConnection(url);var s=c.createStatement()){
            s.execute("INSERT INTO core_event_contracts(contract_id,player_uuid,patron,event_type,seasonal,session_id,definition_id,definition_json,progress_json,contract_state,active_slot,accepted_at,expires_at) VALUES('old','player','KOWAL','meteory',0,1000,'meteor_alloy','{}','{}','ACTIVE','old-slot',1000,2000)");
            s.execute("INSERT INTO core_event_contract_badges VALUES('badge','player','legacy','Odznaka',1234)");
            s.execute("INSERT INTO core_world_campaigns(campaign_id,singleton_key,started_at,phase_number,progress_units,target_units,success_mask,ends_at) VALUES('original',1,1000,2,123,777,3,2000)");
            s.execute("INSERT INTO core_journey_settlements(plot_id,focus_kind,stock_units,treasury_cents) VALUES('old-plot','FORGE',432,98765)");
            s.execute("INSERT INTO core_journey_operations(operation_id,player_uuid,last_name,plot_id,recipe_id,parent_relic,operation_state,input_json,output_payload,fee_cents,energy_cost,created_at) VALUES('old-op','player','Name','old-plot','map_meteor','','PAID','[]',X'010203',50000,50,1000)");
        }
        var latest=Flyway.configure().dataSource(url,"","").table("core_schema_history").locations("classpath:db/migration/sqlite").load();int pending=latest.info().pending().length;assertTrue(pending>=35);assertEquals(pending,latest.migrate().migrationsExecuted);latest.validate();assertEquals(0,latest.migrate().migrationsExecuted);
        try(var c=DriverManager.getConnection(url);var s=c.createStatement()){
            try(var r=s.executeQuery("SELECT active_slot,contract_state FROM core_event_contracts")){assertTrue(r.next());assertEquals("old-slot",r.getString(1));assertEquals("ACTIVE",r.getString(2));}
            try(var r=s.executeQuery("SELECT badge_title FROM core_event_contract_badges")){assertTrue(r.next());assertEquals("Odznaka",r.getString(1));}
            try(var r=s.executeQuery("SELECT progress_units,target_units,success_mask FROM core_world_campaigns")){assertTrue(r.next());assertEquals(123,r.getInt(1));assertEquals(777,r.getInt(2));assertEquals(3,r.getInt(3));}
            try(var r=s.executeQuery("SELECT stock_units,treasury_cents FROM core_journey_settlements")){assertTrue(r.next());assertEquals(432,r.getInt(1));assertEquals(98765,r.getLong(2));}
            try(var r=s.executeQuery("SELECT operation_state,output_payload FROM core_journey_operations")){assertTrue(r.next());assertEquals("PAID",r.getString(1));assertArrayEquals(new byte[]{1,2,3},r.getBytes(2));}
        }
    }
}
