package pl.lokos.core.economy;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.*;
import pl.lokos.core.events.StateFile;
import pl.lokos.core.journey.*;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** Actual repositories and ledger projection against the complete migrated disposable schema. */
class IncomeBudgetIntegrationTest {
    @TempDir Path folder;
    final UUID player=UUID.randomUUID(),world=UUID.randomUUID();
    static final long INITIAL=1_000_000L;
    Db db;ExpeditionRepository repository;StateFile<EconomyState> ledger;

    @BeforeEach void setup()throws Exception {
        db=new Db(folder.resolve("income-integration.db"));
        Flyway.configure().dataSource(db.url,"","").table("core_schema_history")
                .locations("classpath:db/migration/sqlite").load().migrate();
        new SurvivalProgressRepository(db).load(player,"Tester",at(10,0)).join();
        repository=new ExpeditionRepository(db);ledger=openLedger();ledger.ready().join();
    }
    @AfterEach void close(){if(ledger!=null)ledger.close();}
    long at(int hour,int minute){return LocalDate.of(2026,11,17).atTime(hour,minute).atZone(IncomeBudget.ZONE).toInstant().toEpochMilli();}
    EconomyState initial(){return new EconomyState(Map.of(player.toString(),new EconomyState.Account("Tester",0,INITIAL)),List.of());}
    StateFile<EconomyState> openLedger()throws Exception {
        var projection=EconomyManager.class.getDeclaredMethod("projectLedger",Connection.class,EconomyState.class,EconomyState.class);
        projection.setAccessible(true);
        return new StateFile<>(folder,"EconomyState.json",EconomyState.class,this::initial,EconomyState::validate,db,
                (c,b,a)->{try{projection.invoke(null,c,b,a);}
                    catch(InvocationTargetException failure){
                        if(failure.getCause() instanceof SQLException sql)throw sql;
                        if(failure.getCause() instanceof RuntimeException runtime)throw runtime;
                        throw new SQLException(failure.getCause());
                    }catch(IllegalAccessException failure){throw new SQLException(failure);}});
    }
    Expedition run(long started){
        return new Expedition(UUID.randomUUID(),player,"Tester",world,0,64,0,
                List.of(new Expedition.Point("A",10,10,3),new Expedition.Point("B",20,20,3),new Expedition.Point("C",30,30,3)),
                0,0,"RUNNING",started,started+Expedition.DURATION,new byte[]{1,2,3},0);
    }
    String startKey(Expedition e){return "journey:expedition:start:"+e.id();}
    String rewardKey(Expedition e){return "journey:expedition:reward:"+e.id();}
    void start(Expedition e){
        ledger.updateCommitted(s->s.change(player,"Tester",false,-Expedition.FEE,false,startKey(e),"JOURNEY",e.started()),repository.start(e)).join();
    }
    void complete(Expedition e){
        for(int step=0;step<3;step++)repository.checkpoint(e.id(),player,step,e.started()+1000).join();
        repository.encounter(e.id(),player,"test:hostile",5,e.started()+2000).join();
        repository.extract(e.id(),player,e.started()+3000).join();
    }
    void reward(Expedition e,long now){
        ledger.updateCommitted(s->s.change(player,"Tester",false,Expedition.REWARD,false,rewardKey(e),"JOURNEY",now),repository.reward(e.id(),player,now)).join();
    }
    long number(String sql){return db.query(c->{try(var s=c.createStatement();var r=s.executeQuery(sql)){if(!r.next())throw new SQLException("No result");return r.getLong(1);}}).join();}
    void transaction(DatabaseManager.SqlOperation<Void> work){
        db.query(c->{c.setAutoCommit(false);try{work.run(c);c.commit();return null;}catch(SQLException|RuntimeException e){c.rollback();throw e;}}).join();
    }
    void fillServer(long now){
        transaction(c->{long left=IncomeBudget.SERVER_DAILY_CENTS;int i=0;
            while(left>0){long amount=Math.min(left,IncomeBudget.PLAYER_DAILY_CENTS);
                IncomeBudget.reserve(c,"other:"+i,UUID.randomUUID(),amount,now);left-=amount;i++;}
            return null;});
    }

    @Test void insufficientPersonalFundingRejectsStartWithoutChargingOrKeepingAReservation(){
        long now=at(10,0);
        transaction(c->{IncomeBudget.reserve(c,"earlier:reward",player,IncomeBudget.PLAYER_DAILY_CENTS,now);return null;});
        var e=run(now);
        assertThrows(CompletionException.class,()->start(e));
        assertEquals(INITIAL,ledger.get().account(player).moneyCents());
        assertEquals(INITIAL,number("SELECT money_cents FROM core_economy_balances"));
        assertEquals(0,number("SELECT COUNT(*) FROM core_economy_ledger"));
        assertEquals(0,number("SELECT COUNT(*) FROM core_journey_expeditions"));
        assertEquals(1,number("SELECT COUNT(*) FROM core_income_reservations"));
        assertEquals(IncomeBudget.PLAYER_DAILY_CENTS,number("SELECT reserved_cents FROM core_income_days"));
    }

    @Test void exhaustedServerPoolAlsoRejectsBeforeFeeAndRollsBackAllStartWrites(){
        long now=at(10,0);fillServer(now);
        assertThrows(CompletionException.class,()->start(run(now)));
        assertEquals(INITIAL,ledger.get().account(player).moneyCents());
        assertEquals(0,number("SELECT COUNT(*) FROM core_economy_ledger"));
        assertEquals(0,number("SELECT COUNT(*) FROM core_journey_expeditions"));
        assertEquals(IncomeBudget.SERVER_DAILY_CENTS,number("SELECT reserved_cents FROM core_income_days"));
        assertEquals(0,number("SELECT COUNT(*) FROM core_income_player_days WHERE player_uuid='"+player+"'"));
    }

    @Test void failedAndExpiredRunsReleaseFundingWhileTheirEntryFeesRemainSpent(){
        var first=run(at(10,0));start(first);
        assertEquals(Expedition.REWARD-Expedition.FEE,number("SELECT reserved_cents FROM core_income_days"));
        repository.failActive(player,"Rezygnacja").join();
        assertEquals(0,number("SELECT reserved_cents FROM core_income_days"));
        assertEquals(INITIAL-Expedition.FEE,ledger.get().account(player).moneyCents());
        var second=run(at(11,0));start(second);
        assertTrue(repository.due(second.expires()).join().isEmpty());
        assertEquals(0,number("SELECT reserved_cents FROM core_income_days"));
        assertEquals(2,number("SELECT COUNT(*) FROM core_income_reservations WHERE reservation_state='RELEASED'"));
        assertEquals(2,number("SELECT COUNT(*) FROM core_journey_expeditions WHERE session_state='FAILED'"));
        assertEquals(INITIAL-2*Expedition.FEE,ledger.get().account(player).moneyCents());
        assertEquals(0,number("SELECT COUNT(*) FROM core_pass_deliveries"));
    }

    @Test void fundedRewardSurvivesMidnightRestartAndACompletelyReservedFollowingDay()throws Exception {
        var e=run(at(23,55));start(e);complete(e);
        long nextDay=at(23,55)+10*60_000L;fillServer(nextDay);
        ledger.close();ledger=openLedger();ledger.ready().join();repository=new ExpeditionRepository(db);
        reward(e,nextDay);reward(e,nextDay+1);
        assertEquals(INITIAL+Expedition.REWARD-Expedition.FEE,ledger.get().account(player).moneyCents());
        assertEquals(2,number("SELECT COUNT(*) FROM core_economy_ledger"));
        assertEquals(1,number("SELECT COUNT(*) FROM core_pass_deliveries WHERE track='JOURNEY'"));
        assertEquals(Expedition.REWARD-Expedition.FEE,number("SELECT paid_cents FROM core_income_days WHERE day_key='2026-11-17'"));
        assertEquals(0,number("SELECT reserved_cents FROM core_income_days WHERE day_key='2026-11-17'"));
        assertEquals(IncomeBudget.SERVER_DAILY_CENTS,number("SELECT reserved_cents FROM core_income_days WHERE day_key='2026-11-18'"));
        assertEquals(0,number("SELECT paid_cents FROM core_income_days WHERE day_key='2026-11-18'"));
    }

    @Test void transactionFailuresRollbackStartAndRewardTogetherAndRetryPaysExactlyOnce(){
        var e=run(at(10,0));
        assertThrows(CompletionException.class,()->ledger.updateCommitted(
                s->s.change(player,"Tester",false,-Expedition.FEE,false,startKey(e),"JOURNEY",e.started()),
                (c,b,a)->{repository.start(e).write(c,b,a);throw new SQLException("simulated failure after start reserve");}).join());
        assertEquals(INITIAL,ledger.get().account(player).moneyCents());
        assertEquals(0,number("SELECT COUNT(*) FROM core_journey_expeditions"));
        assertEquals(0,number("SELECT COUNT(*) FROM core_income_reservations"));
        start(e);complete(e);long paidAt=e.started()+4000;
        assertThrows(CompletionException.class,()->ledger.updateCommitted(
                s->s.change(player,"Tester",false,Expedition.REWARD,false,rewardKey(e),"JOURNEY",paidAt),
                (c,b,a)->{repository.reward(e.id(),player,paidAt).write(c,b,a);throw new SQLException("simulated failure after reward receipt");}).join());
        assertEquals(INITIAL-Expedition.FEE,ledger.get().account(player).moneyCents());
        assertEquals(1,number("SELECT COUNT(*) FROM core_journey_expeditions WHERE session_state='EXTRACTED'"));
        assertEquals(Expedition.REWARD-Expedition.FEE,number("SELECT reserved_cents FROM core_income_days"));
        assertEquals(0,number("SELECT COUNT(*) FROM core_pass_deliveries"));
        reward(e,paidAt);reward(e,paidAt+1);
        assertEquals(INITIAL+Expedition.REWARD-Expedition.FEE,ledger.get().account(player).moneyCents());
        assertEquals(1,number("SELECT COUNT(*) FROM core_pass_deliveries"));
        assertEquals(0,number("SELECT reserved_cents FROM core_income_days"));
    }

    static final class Db implements DatabaseExecutor {
        final String url;Db(Path path){url="jdbc:sqlite:"+path.toAbsolutePath();}
        public SqlDialect dialect(){return new SqlDialect(DatabaseType.SQLITE);}
        public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> op){
            try(var c=DriverManager.getConnection(url)){
                try(var s=c.createStatement()){s.execute("PRAGMA busy_timeout=10000");}
                return CompletableFuture.completedFuture(op.run(c));
            }catch(SQLException|RuntimeException e){return CompletableFuture.failedFuture(e);}
        }
    }
}
