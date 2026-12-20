package pl.lokos.core.market;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class BankScheduleTest {
    private static long at(String iso){
        return LocalDateTime.parse(iso).atZone(BankSchedule.ZONE).toInstant().toEpochMilli();
    }
    @Test void nextTopUpIsTwoToFiveDaysAhead_at18(){
        long from=at("2026-12-11T20:30:00");
        for(int days=2;days<=5;days++){
            var next=Instant.ofEpochMilli(BankSchedule.planNext(from,days)).atZone(BankSchedule.ZONE);
            assertEquals(LocalDate.of(2026,12,11).plusDays(days),next.toLocalDate());
            assertEquals(18,next.getHour());
            assertEquals(0,next.getMinute());
        }
        // out-of-range requests are pulled into 2..5
        assertEquals(BankSchedule.planNext(from,2),BankSchedule.planNext(from,0));
        assertEquals(BankSchedule.planNext(from,5),BankSchedule.planNext(from,9));
    }
    @Test void everyRollGivesBetween500And10000WholeDollars(){
        assertEquals(500_00L,BankSchedule.amountCents(0));
        assertEquals(10_000_00L,BankSchedule.amountCents(9_500));
        assertEquals(500_00L,BankSchedule.amountCents(-5));
        assertEquals(10_000_00L,BankSchedule.amountCents(99_999));
        for(int roll=0;roll<=9_500;roll+=37){
            long cents=BankSchedule.amountCents(roll);
            assertTrue(BankSchedule.valid(cents));
            assertEquals(0,cents%100);
        }
        assertFalse(BankSchedule.valid(499_99L));
        assertFalse(BankSchedule.valid(10_000_01L));
    }
    @Test void daysAreAlwaysTwoToFive(){
        for(int roll=-20;roll<200;roll++){
            int days=BankSchedule.daysFor(roll);
            assertTrue(days>=2&&days<=5,""+days);
        }
    }
    @Test void countdownTextIsPolish(){
        assertEquals("za chwilę",BankSchedule.left(0));
        assertEquals("za 12 min",BankSchedule.left(12*60_000L));
        assertEquals("za 3 godz. 5 min",BankSchedule.left((3*60+5)*60_000L));
        assertEquals("za 1 dzień 2 godz.",BankSchedule.left((26*60)*60_000L));
        assertEquals("za 3 dni",BankSchedule.left(3*24*60*60_000L));
    }
    @Test void dayCardMentionsPlannedAndFinishedTopUps(){
        long next=at("2026-12-14T18:00:00"),now=at("2026-12-11T20:30:00");
        var planned=BankSchedule.dayLines(next,List.of(),LocalDate.of(2026,12,14),now);
        assertTrue(planned.stream().anyMatch(l->l.contains("18:00")));
        assertTrue(planned.stream().anyMatch(l->l.contains("500–10 000 $")));
        assertTrue(BankSchedule.dayLines(next,List.of(),LocalDate.of(2026,12,13),now).isEmpty());
        var done=BankSchedule.dayLines(next,List.of(new BankSchedule.Top(at("2026-12-10T18:00:00"),1_234_00L)),LocalDate.of(2026,12,10),now);
        assertTrue(done.stream().anyMatch(l->l.contains("+1")&&l.contains("234")),done.toString());
    }
    @Test void nowCardShowsBalanceAndCountdown(){
        long now=at("2026-12-11T20:30:00");
        var lines=BankSchedule.nowLines(at("2026-12-14T18:00:00"),500_000L,now);
        assertTrue(lines.stream().anyMatch(l->l.contains("5")&&l.contains("000")));
        assertTrue(lines.stream().anyMatch(l->l.contains("za 2 dni")));
    }
    @Test void manyTopUpsOfOneDayBecomeOneLineInTheCardStyle(){
        long now=at("2026-12-11T23:00:00");
        var day=LocalDate.of(2026,12,11);
        var lines=BankSchedule.dayLines(0,List.of(new BankSchedule.Top(at("2026-12-11T21:19:00"),10_00L),
                new BankSchedule.Top(at("2026-12-11T22:21:00"),10_00L),new BankSchedule.Top(at("2026-12-11T21:24:00"),10_00L),
                new BankSchedule.Top(at("2026-12-10T21:00:00"),99_00L)),day,now);
        assertEquals(2,lines.size(),lines.toString());
        assertEquals("&#FFB366&lBank serwera",lines.get(0));
        assertTrue(lines.get(1).startsWith("&#E8EEF6Zasilono 3 razy, razem +"),lines.get(1));
        assertTrue(lines.get(1).endsWith("(ostatnio 22:21)"),lines.get(1));
        // One colour per line, like "Wojna o Strefę".
        for(String line:lines.subList(1,lines.size()))assertEquals(1,line.split("&#",-1).length-1,line);
    }
}
