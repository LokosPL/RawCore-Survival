package pl.lokos.core.mascots;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.economy.*;
import pl.lokos.core.events.StateFile;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CompletionException;
import static org.junit.jupiter.api.Assertions.*;
import static pl.lokos.core.mascots.MascotRules.*;

class MascotEconomyTest {
    @TempDir Path folder;SqliteEconomyFixture db;MascotRepository repo;StateFile<EconomyState> state;
    UUID player=UUID.randomUUID();final long now=1_793_750_000_000L;
    @BeforeEach void setup()throws Exception{
        db=new SqliteEconomyFixture(folder.resolve("economy.db"));
        try(var in=getClass().getClassLoader().getResourceAsStream("db/migration/sqlite/V130__rawcraft_mascots.sql")){
            String sql=new String(in.readAllBytes(),StandardCharsets.UTF_8).replaceAll("(?m)^--.*$","");
            for(String command:sql.split(";"))if(!command.isBlank())db.execute(command);
        }
        repo=new MascotRepository(db);
        state=db.economy(folder,new EconomyState(Map.of(player.toString(),new EconomyState.Account("Tester",0,0)),List.of(),List.of()));state.ready().join();
    }
    @AfterEach void close(){if(state!=null)state.close();}
    MascotRepository.Event event(EventKind kind){
        for(int i=0;i<100;i++)repo.pet(mascot("spawn",0),"spawn",UUID.randomUUID(),now,kind).join();
        return repo.poll(now).join().active();
    }
    @Test void piñataMoneyAndSpentReceiptCommitTogetherOrBothRollBack(){
        var event=event(EventKind.PINATA);var loot=repo.prepareLoot(event,0,50,50,now).join();String tx="mascot:"+loot.id();
        db.execute("CREATE TRIGGER fail_loot BEFORE UPDATE ON core_mascot_loot BEGIN SELECT RAISE(ABORT,'loot'); END");
        assertThrows(CompletionException.class,()->state.updateCommitted(old->old.change(player,"Tester",false,5000,false,tx,"MASCOT_PINATA",now),repo.moneyClaim(loot,player,now+1)).join());
        assertEquals(0,db.number("SELECT money_cents FROM core_economy_balances"));assertEquals(0,db.number("SELECT COUNT(*) FROM core_economy_ledger"));
        assertEquals(0,repo.findLoot(loot.id()).join().state());
        assertEquals(List.of(loot),new MascotRepository(db).pendingLoot(event.id(),now+1).join());
        db.execute("DROP TRIGGER fail_loot");
        state.updateCommitted(old->old.change(player,"Tester",false,5000,false,tx,"MASCOT_PINATA",now),repo.moneyClaim(loot,player,now+2)).join();
        assertEquals(5000,db.number("SELECT money_cents FROM core_economy_balances"));assertEquals(0,db.number("SELECT wallet_cents FROM core_economy_balances"));
        assertEquals(1,repo.findLoot(loot.id()).join().state());
        assertTrue(new MascotRepository(db).pendingLoot(event.id(),now+3).join().isEmpty());
        UUID thief=UUID.randomUUID();
        assertThrows(CompletionException.class,()->state.updateCommitted(old->old.change(thief,"Thief",false,5000,false,"other-tx","MASCOT_PINATA",now),repo.moneyClaim(loot,thief,now+3)).join());
        assertEquals(1,db.number("SELECT COUNT(*) FROM core_economy_ledger"));
    }
    @Test void walletBonusIsPartOfTheIdentifiedPaymentAndCannotBeAppliedTwice(){
        event(EventKind.PARTY);String tx="provider-payment-1";var quote=repo.quoteTopup(tx,player,10000,now).join();assertEquals(15000,quote.total());
        state.updateCommitted(old->old.change(player,"Tester",true,quote.total(),false,tx,"CONSOLE",now),repo.topupClaim(tx,player)).join();
        assertTrue(new MascotRepository(db).quoteTopup(tx,player,10000,now+1000).join().applied());
        assertEquals(15000,db.number("SELECT wallet_cents FROM core_economy_balances"));
        assertEquals(0,db.number("SELECT money_cents FROM core_economy_balances"));
        assertEquals(1,db.number("SELECT COUNT(*) FROM core_economy_ledger"));
    }
    @Test void oldPaymentFromBeforeMascotsNeverGetsASecondBonusAfterRestart(){
        String tx="old-payment";
        state.updateCommitted(old->old.change(player,"Tester",true,10000,false,tx,"CONSOLE",now-1000)).join();
        event(EventKind.PARTY);
        var quote=repo.quoteTopup(tx,player,10000,now).join();assertTrue(quote.applied());assertEquals(10000,quote.total());
        assertEquals(10000,db.number("SELECT wallet_cents FROM core_economy_balances"));
    }
    @Test void failedPaymentReceiptRollsBackBaseAndBonusTogether(){
        event(EventKind.PARTY);String tx="provider-2";long total=repo.quoteTopup(tx,player,10000,now).join().total();
        db.execute("CREATE TRIGGER fail_topup BEFORE UPDATE ON core_mascot_topups BEGIN SELECT RAISE(ABORT,'receipt'); END");
        assertThrows(CompletionException.class,()->state.updateCommitted(old->old.change(player,"Tester",true,total,false,tx,"CONSOLE",now),repo.topupClaim(tx,player)).join());
        assertEquals(0,db.number("SELECT wallet_cents FROM core_economy_balances"));assertFalse(repo.quoteTopup(tx,player,10000,now).join().applied());
    }
}
