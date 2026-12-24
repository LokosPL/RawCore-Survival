package pl.lokos.core.market;

import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class BankScheduleTest {
    private static long at(String iso){
        return LocalDateTime.parse(iso).atZone(BankSchedule.ZONE).toInstant().toEpochMilli();
    }
    @Test void theBankIsSettledEveryDayAtSix(){
        assertEquals(at("2026-12-24T18:00:00"),BankSchedule.next(at("2026-12-24T17:59:59")));
        assertEquals(at("2026-12-25T18:00:00"),BankSchedule.next(at("2026-12-24T18:00:00")));
        assertEquals(at("2027-03-28T18:00:00"),BankSchedule.next(at("2027-03-27T20:00:00")),"The change to summer time keeps the hour");
    }
    @Test void theServerOnlyFillsAPoorBankAndTheSurplusGoesToThePlayers(){
        assertEquals(5_000_00L,BankSchedule.missing(0));
        assertEquals(1_00L,BankSchedule.missing(4_999_00L));
        assertEquals(0,BankSchedule.missing(5_000_00L));
        assertEquals(0,BankSchedule.surplus(25_000_00L));
        assertEquals(12_345_67L,BankSchedule.surplus(37_345_67L));
        for(long bank=0;bank<60_000_00L;bank+=777_00L)assertTrue(BankSchedule.missing(bank)==0||BankSchedule.surplus(bank)==0);
        assertTrue(BankSchedule.forecast(100).contains("dołoży"));
        assertTrue(BankSchedule.forecast(30_000_00L).contains("Skarbonki"));
        assertEquals("bez zmian",BankSchedule.forecast(10_000_00L));
    }
    @Test void timeLeftIsReadable(){
        assertEquals("za chwilę",BankSchedule.left(0));
        assertEquals("za 12 min",BankSchedule.left(12*60_000L));
        assertEquals("za 3 godz. 5 min",BankSchedule.left((3*60+5)*60_000L));
        assertEquals("za 1 dzień 2 godz.",BankSchedule.left((26*60)*60_000L));
    }
    @Test void theCalendarFoldsTheTopUpsOfOneDay(){
        var day=LocalDate.of(2026,12,11);
        var lines=BankSchedule.dayLines(List.of(new BankSchedule.Top(at("2026-12-11T21:19:00"),10_00L),
                new BankSchedule.Top(at("2026-12-11T22:21:00"),10_00L),new BankSchedule.Top(at("2026-12-10T21:00:00"),99_00L)),day);
        assertEquals(2,lines.size());
        assertTrue(lines.get(1).contains("Zasilono 2 razy, razem +20"),lines.get(1));
        assertTrue(BankSchedule.dayLines(List.of(),day).isEmpty());
        assertTrue(String.join(" ",BankSchedule.nowLines(at("2026-12-14T18:00:00"),500_000L,at("2026-12-14T12:00:00"))).contains("za 6 godz."));
    }
    @Test void theGameIsFairAndTheBankLivesFromItsFee(){
        for(long stake:CoinflipRules.TABLE_BETS){
            assertTrue(CoinflipRules.table(stake));
            assertEquals(2*stake,(stake+CoinflipRules.profit(stake))+CoinflipRules.fee(stake),"The pot is shared without a rest");
            assertEquals(2*stake/20,CoinflipRules.fee(stake),"5% of the pot");
        }
        assertFalse(CoinflipRules.table(99_00L));assertFalse(CoinflipRules.table(100_50L));assertFalse(CoinflipRules.table(50_001_00L));
        assertEquals(100_00L,CoinflipRules.bankerMax(CoinflipRepository.BOOTSTRAP_CENTS),"Even a new bank accepts the smallest stake");
        assertEquals(500_00L,CoinflipRules.bankerMax(CoinflipRules.RESERVE));
        assertEquals(10_000_00L,CoinflipRules.bankerMax(900_000_00L));
        assertEquals(0,CoinflipRules.bankerMax(-1));
        // A tenth of the bank at most: ten lost tosses in a row still leave it with more than a third of its money.
        long bank=CoinflipRules.RESERVE;
        for(int i=0;i<10;i++)bank-=CoinflipRules.profit(CoinflipRules.bankerMax(bank));
        assertTrue(bank>CoinflipRules.RESERVE/3,"zostało "+bank);
    }
}
