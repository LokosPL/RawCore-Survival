package pl.lokos.core.market;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.economy.EconomyState;
import pl.lokos.core.economy.SqliteEconomyFixture;
import pl.lokos.core.events.StateFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.*;

/** Real SQL transactions and production ledger projector, no Paper server or live database. */
class CoinflipBankSqlTest {
    @TempDir Path directory;
    private static final long NOW=1_794_900_000_000L,INITIAL=6_000_000L;
    private SqliteEconomyFixture db;
    private StateFile<EconomyState> state;
    private UUID player;

    @BeforeEach void setup()throws Exception{
        db=new SqliteEconomyFixture(directory.resolve("coinflip.sqlite"));
        migration("V67__coinflip_rounds.sql");
        migration("V63__market_server_treasury.sql");
        migration("V66__piggybank_draws.sql");
        db.execute("CREATE TABLE core_edition_control(state_id INTEGER PRIMARY KEY,edition_number INTEGER NOT NULL)");
        db.execute("INSERT INTO core_edition_control VALUES(1,1)");
        migration("V154__finite_coinflip_bank.sql");
        player=UUID.randomUUID();
        state=db.economy(directory,new EconomyState(Map.of(player.toString(),
                new EconomyState.Account("Player",4321L,INITIAL)),List.of(),List.of()));
        state.ready().join();
    }
    @AfterEach void close(){if(state!=null)state.close();}
    private void migration(String name)throws Exception{
        try(var in=getClass().getClassLoader().getResourceAsStream("db/migration/sqlite/"+name)){
            assertNotNull(in,name);
            for(String part:new String(in.readAllBytes(),StandardCharsets.UTF_8).split(";"))
                if(!part.isBlank())db.execute(part);
        }
    }
    private CompletableFuture<Void> round(UUID id,long stake,boolean won){
        return state.updateCommitted(old->old.change(player,"Player",false,won?CoinflipRules.profit(stake):-stake,
                        false,"coinflip:"+id,"COINFLIP",NOW),
                CoinflipRepository.outcome(id,player,stake,"COAL",won?"COAL":"DIAMOND",NOW));
    }
    private long bank(){return db.number("SELECT balance_cents FROM core_coinflip_bank WHERE edition_number=1");}
    private long money(){return state.get().account(player).moneyCents();}

    @Test void winsAndLossesConserveMoneyIncludingFiniteBankAndDoNotRefillOnRestart()throws Exception{
        assertEquals(CoinflipRepository.BOOTSTRAP_CENTS,db.query(CoinflipRepository::available).join());
        assertEquals(0,db.number("SELECT COUNT(*) FROM core_coinflip_bank"),"GUI quote must not mint or write");
        round(UUID.randomUUID(),10_000,true).join();
        assertEquals(91_000,bank(),"The winner gets the stake without 5% of the pot");assertEquals(INITIAL+9_000,money());
        assertEquals(INITIAL+CoinflipRepository.BOOTSTRAP_CENTS,money()+bank());
        state.close();state=db.economy(directory,new EconomyState());state.ready().join();
        assertEquals(91_000,db.query(CoinflipRepository::available).join());
        db.execute("UPDATE core_coinflip_bank SET balance_cents=100000");
        round(UUID.randomUUID(),10_000,false).join();
        assertEquals(110_000,bank());assertEquals(INITIAL-1_000,money());
        assertEquals(4321,state.get().account(player).walletCents());
        assertEquals(2,db.number("SELECT COUNT(*) FROM core_coinflip_rounds WHERE bank_funded=1 AND bank_edition=1"));
    }

    @Test void insufficientBankRejectsWinsAndLossesWithoutChargeOrResultBias(){
        for(boolean won:List.of(true,false)){
            var error=assertThrows(CompletionException.class,()->round(UUID.randomUUID(),1_000_000,won).join());
            Throwable cause=error;while(cause.getCause()!=null)cause=cause.getCause();
            assertInstanceOf(CoinflipRepository.BankUnavailableException.class,cause);
            assertEquals(INITIAL,money());
            assertEquals(0,db.number("SELECT COUNT(*) FROM core_coinflip_rounds"));
            assertEquals(0,db.number("SELECT COUNT(*) FROM core_economy_ledger"));
            assertEquals(0,db.number("SELECT COUNT(*) FROM core_coinflip_bank"),"Even initialization rolls back");
        }
    }

    @Test void competingWinsCannotSpendTheSameHouseFunds(){
        List<CompletableFuture<Void>> requests=new ArrayList<>();
        for(int i=0;i<8;i++)requests.add(round(UUID.randomUUID(),10_000,true));
        int accepted=0;
        for(var request:requests){try{request.join();accepted++;}catch(CompletionException expected){}}
        assertEquals(1,accepted,"After one win the bank is below ten smallest stakes");assertEquals(91_000,bank());
        assertEquals(INITIAL+9_000,money());
        assertEquals(1,db.number("SELECT COUNT(*) FROM core_coinflip_rounds"));
        assertThrows(CompletionException.class,()->round(UUID.randomUUID(),10_000,false).join(),
                "A depleted bank cannot accept just the losing half of random outcomes");
        assertEquals(INITIAL+9_000,money());
    }

    @Test void replayCannotChargeTheBankTwiceEvenAfterMemoryReceiptRotation(){
        UUID id=UUID.randomUUID();round(id,10_000,true).join();
        round(id,10_000,true).join();
        assertEquals(91_000,bank());assertEquals(INITIAL+9_000,money());
        state.updateCommitted(old->new EconomyState(old.accounts(),List.of(),old.ledger())).join();
        assertThrows(CompletionException.class,()->round(id,10_000,true).join());
        assertEquals(91_000,bank());assertEquals(INITIAL+9_000,money());
        assertEquals(1,db.number("SELECT COUNT(*) FROM core_coinflip_rounds"));
    }

    @Test void aGameOfTwoPlayersMovesTheStakeAndOnlyTheFeeReachesTheBank()throws Exception{
        migration("V196__coinflip_duels.sql");
        UUID rival=UUID.randomUUID(),game=UUID.randomUUID();long stake=1_000_00L;
        state.updateCommitted(old->old.change(rival,"Rival",false,5_000_00L,false,"start","TEST",NOW)).join();
        java.util.function.UnaryOperator<EconomyState> result=old->old.change(rival,"Rival",false,-stake,false,"coinflip:"+game+":przegrana","COINFLIP",NOW)
                .change(player,"Player",false,CoinflipRules.profit(stake),false,"coinflip:"+game+":wygrana","COINFLIP",NOW);
        state.updateCommitted(result,CoinflipRepository.duel(game,player,rival,"COAL",stake,NOW)).join();
        assertEquals(INITIAL+900_00L,money());assertEquals(4_000_00L,state.get().account(rival).moneyCents());
        assertEquals(CoinflipRepository.BOOTSTRAP_CENTS+100_00L,bank());
        assertEquals(1,db.number("SELECT COUNT(*) FROM core_coinflip_duels WHERE stake_cents=100000 AND fee_cents=10000"));
        // A result that does not match the balances is refused together with the money.
        UUID wrong=UUID.randomUUID();
        assertThrows(CompletionException.class,()->state.updateCommitted(old->old.change(rival,"Rival",false,-stake,false,"coinflip:"+wrong+":przegrana","COINFLIP",NOW),
                CoinflipRepository.duel(wrong,player,rival,"COAL",stake,NOW)).join());
        assertEquals(4_000_00L,state.get().account(rival).moneyCents());
        assertThrows(IllegalArgumentException.class,()->CoinflipRepository.duel(wrong,player,player,"COAL",stake,NOW));
    }

    @Test void theSurplusOfTheBankIsWonInThePiggybankAndOnlyOnce(){
        round(UUID.randomUUID(),10_000,false).join();
        db.execute("UPDATE core_coinflip_bank SET balance_cents=3000000");
        assertEquals(500_000L,db.query(c->CoinflipRepository.surplusToPiggybank(c,UUID.randomUUID(),CoinflipRules.SURPLUS,NOW)).join());
        assertEquals(CoinflipRules.SURPLUS,bank());
        assertEquals(500_000L,new PiggybankRepository(db).poolAt(NOW).join());
        assertEquals(0L,db.query(c->CoinflipRepository.surplusToPiggybank(c,UUID.randomUUID(),CoinflipRules.SURPLUS,NOW)).join());
        assertEquals(500_000L,new PiggybankRepository(db).poolAt(NOW).join());
    }

    @Test void failureToSaveRoundRollsBackPlayerAndBank(){
        round(UUID.randomUUID(),10_000,false).join();
        long previousMoney=money(),previousBank=bank();
        db.execute("CREATE TRIGGER deny_coinflip BEFORE INSERT ON core_coinflip_rounds BEGIN SELECT RAISE(ABORT,'injected failure'); END");
        assertThrows(CompletionException.class,()->round(UUID.randomUUID(),10_000,true).join());
        assertEquals(previousMoney,money());assertEquals(previousBank,bank());
        assertEquals(1,db.number("SELECT COUNT(*) FROM core_coinflip_rounds"));
        assertEquals(1,db.number("SELECT COUNT(*) FROM core_economy_ledger"));
    }

    @Test void newEditionHasOneDistinctSeedAndPreservesPreviousBank(){
        round(UUID.randomUUID(),10_000,true).join();
        db.execute("UPDATE core_edition_control SET edition_number=2 WHERE state_id=1");
        assertEquals(100_000,db.query(CoinflipRepository::available).join());
        round(UUID.randomUUID(),10_000,false).join();
        assertEquals(91_000,bank());
        assertEquals(110_000,db.number("SELECT balance_cents FROM core_coinflip_bank WHERE edition_number=2"));
        assertEquals(200_000,db.number("SELECT SUM(bootstrap_cents) FROM core_coinflip_bank"));
    }

    @Test void piggybankPreservesOldLiabilitiesButNeverRefundsBankFundedLosses(){
        db.execute("INSERT INTO core_coinflip_rounds(round_id,player_uuid,chosen,landed,stake_cents,won,played_at) VALUES('legacy','"+player+"','COAL','DIAMOND',10000,0,"+NOW+")");
        db.execute("INSERT INTO core_market_treasury(listing_id,buyer_uuid,seller_uuid,gross_cents,fee_cents,received_at) VALUES('fee','"+player+"','"+player+"',10000,100,"+NOW+")");
        round(UUID.randomUUID(),10_000,false).join();
        var piggy=new PiggybankRepository(db);
        assertEquals(10_100,piggy.poolAt(NOW).join());
        state.updateCommitted(old->old.change(player,"Player",false,10_100,false,
                        "piggybank:20261117","SKARBONKA",NOW),
                piggy.payoutHook("2026-11-17",player,"Player",10_100,NOW,1)).join();
        assertEquals(0,piggy.poolAt(NOW).join());
        assertEquals(110_000,bank(),"Piggybank may not consume or recreate current house funds");
        assertEquals(1,db.number("SELECT COUNT(*) FROM core_coinflip_rounds WHERE bank_funded=1 AND draw_key IS NULL"));
        assertEquals(1,db.number("SELECT COUNT(*) FROM core_coinflip_rounds WHERE bank_funded=0 AND draw_key='2026-11-17'"));
    }

    @Test void actualMarketPurchaseAndPiggybankReturnPermanentlyBurnOnlyTwoPercent()throws Exception{
        migration("V13__global_market.sql");migration("V22__market_sale_notices.sql");
        // The columns player-market currencies added, and the mailbox the sale message goes to.
        db.execute("ALTER TABLE core_market_offers ADD COLUMN currency VARCHAR(12) NOT NULL DEFAULT 'MONEY'");
        db.execute("ALTER TABLE core_market_sale_notices ADD COLUMN currency VARCHAR(12) NOT NULL DEFAULT 'MONEY'");
        migration("V176__mailbox.sql");
        UUID listing=UUID.randomUUID(),seller=UUID.randomUUID();
        long now=System.currentTimeMillis();byte[] item={1,2,3};
        db.query(c->{try(var p=c.prepareStatement("INSERT INTO core_market_offers "+
                "(listing_id,seller_uuid,seller_name,item_bytes,item_sha256,material,search_name,category,quantity,base_price_cents,created_at,expires_at,status) "+
                "VALUES(?,?,?,?,?,'STONE','Kamien','BLOCKS',64,10000,?,?,'ACTIVE')")){
            p.setString(1,listing.toString());p.setString(2,seller.toString());p.setString(3,"Seller");
            p.setBytes(4,item);p.setString(5,MarketItemCodec.sha256(item));p.setLong(6,now);
            p.setLong(7,MarketPricing.expiry(now));p.executeUpdate();
        }return null;}).join();
        var market=new MarketRepository(db);
        state.updateCommitted(old->old.change(player,"Player",false,-10_000,false,
                        "market:"+listing+":debit","MARKET",now)
                        .change(seller,"Seller",false,9700,false,"market:"+listing+":credit","MARKET",now),
                market.checkoutHook(listing,player,10_000)).join();
        assertEquals(100,db.number("SELECT SUM(fee_cents) FROM core_market_treasury"));
        assertEquals(INITIAL-300,db.number("SELECT SUM(money_cents) FROM core_economy_balances"));
        var piggy=new PiggybankRepository(db);
        assertEquals(100,piggy.poolAt(Long.MAX_VALUE).join());
        state.updateCommitted(old->old.change(player,"Player",false,100,false,
                        "piggybank:20261117","SKARBONKA",now),
                piggy.payoutHook("2026-11-17",player,"Player",100,Long.MAX_VALUE,1)).join();
        assertEquals(INITIAL-200,db.number("SELECT SUM(money_cents) FROM core_economy_balances"));
        assertEquals(0,piggy.poolAt(Long.MAX_VALUE).join());
        assertEquals(1,db.number("SELECT COUNT(*) FROM core_market_inbox"));
    }
}
