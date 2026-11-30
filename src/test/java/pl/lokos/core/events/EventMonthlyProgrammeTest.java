package pl.lokos.core.events;

import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class EventMonthlyProgrammeTest {
    private static final ZoneId ZONE=SeasonCalendar.ZONE;
    private static long at(LocalDate date,int hour,int minute){
        return date.atTime(hour,minute).atZone(ZONE).toInstant().toEpochMilli();
    }

    @Test void publicationCoversTwoCompleteMonthsWithoutInventingPastDays(){
        LocalDate today=LocalDate.of(2026,11,15);
        long now=at(today,15,30);
        var state=new EventCalendarState().extend(today,ZONE,60,now);
        state.validate();
        assertEquals("2027-01-01",state.through());
        assertTrue(state.entries().stream().filter(row->!row.seasonal()).allMatch(row->row.at()>=now));
        var november=EventProgramme.month(state,true,null,YearMonth.of(2026,11));
        assertEquals(30,november.days().size());
        assertTrue(november.days().getFirst().events().isEmpty());
        var december=EventProgramme.month(state,true,null,YearMonth.of(2026,12));
        assertEquals(31,december.days().size());
        assertTrue(EventProgramme.published(state,december.month()));
        assertFalse(EventProgramme.published(state,YearMonth.of(2027,1)));
        assertNotNull(december.days().get(23).season());
        assertTrue(december.days().get(23).events().isEmpty());
        assertEquals(4,december.days().get(23).nights().size());
    }

    @Test void migrationAndRolloverNeverRerollPublishedDatesOrReceipts(){
        LocalDate today=LocalDate.of(2026,11,15);
        long start=at(today.plusDays(1),12,34);
        var published=new EventCalendarState.Entry("published:keep",EventType.METEORY.id(),start,start+3_600_000L,false);
        var legacy=new EventCalendarState(7,"2026-12-15",List.of(published),"preserve-receipt");
        var november=legacy.extend(today,ZONE,60);
        assertTrue(november.entries().contains(published));
        assertEquals("preserve-receipt",november.lastSeason());
        assertSame(november,november.extend(today,ZONE,60));
        var decemberPublished=EventProgramme.onDay(november.entries(),LocalDate.of(2026,12,15),ZONE);
        var december=november.extend(LocalDate.of(2026,12,1),ZONE,60);
        assertEquals("2027-02-01",december.through());
        assertTrue(december.entries().contains(published),"Keep genuine previous-month history for pinned viewers.");
        assertEquals(decemberPublished,EventProgramme.onDay(december.entries(),LocalDate.of(2026,12,15),ZONE));
        assertEquals(4,EventProgramme.onDay(december.entries(),LocalDate.of(2027,1,15),ZONE).size());
        december.validate();
    }

    @Test void randomizedDraftsAreDistinctSafeAndContainAllFourActivities(){
        LocalDate date=LocalDate.of(2026,11,15);
        assertNotEquals(EventRotationCalendar.draft(date,180,new Random(1)),
                EventRotationCalendar.draft(date,180,new Random(2)));
        for(int seed=0;seed<100;seed++){
            var slots=EventRotationCalendar.draft(date,180,new Random(seed));
            assertEquals(4,slots.size());
            assertEquals(4,slots.stream().map(EventRotationCalendar.Slot::event).distinct().count());
            for(int index=1;index<slots.size();index++)
                assertFalse(slots.get(index-1).time().plusMinutes(180).isAfter(slots.get(index).time()));
            assertFalse(slots.getLast().time().isAfter(LocalTime.of(21,0)));
        }
        assertTrue(EventRotationCalendar.draft(LocalDate.of(2026,12,24),60,new Random(1)).isEmpty());
    }

    @Test void weekPagesContainEveryMonthDateOnceIncludingSixWeekAndLeapMonths(){
        for(int year:List.of(2024,2026,2027))for(int month=1;month<=12;month++){
            YearMonth value=YearMonth.of(year,month);
            var visible=new ArrayList<LocalDate>();
            for(int page=0;page<EventMonthWeeks.pages(value);page++)
                visible.addAll(EventMonthWeeks.week(value,page).stream().filter(day->YearMonth.from(day).equals(value)).toList());
            assertEquals(value.atDay(1).datesUntil(value.plusMonths(1).atDay(1)).toList(),visible);
            assertEquals(visible.size(),visible.stream().distinct().count());
            for(LocalDate day:visible)assertTrue(EventMonthWeeks.week(value,EventMonthWeeks.page(value,day)).contains(day));
        }
    }

    @Test void plannedWindowCannotPretendToBeAnActualRunningSession(){
        LocalDate day=LocalDate.of(2026,11,15);
        long start=at(day,12,0);
        var entry=new EventCalendarState.Entry("test",EventType.METEORY.id(),start,start+3_600_000L,false);
        assertEquals(EventProgramme.Status.UPCOMING,EventProgramme.status(entry,start-1,List.of()));
        assertEquals(EventProgramme.Status.WAITING,EventProgramme.status(entry,start+1,List.of()));
        assertEquals(EventProgramme.Status.RUNNING,EventProgramme.status(entry,start+1000,
                List.of(new EventProgramme.Live(EventType.METEORY,start+1,entry.end()))));
        assertEquals(EventProgramme.Status.ENDED,EventProgramme.status(entry,entry.end(),List.of()));
        assertEquals(EventProgramme.Status.WAITING,EventProgramme.status(entry,start+1000,
                List.of(new EventProgramme.Live(EventType.ZNIWA,start+1,entry.end()))));
    }

    @Test void liveCardsShowNightAcrossMidnightWithoutDecorativeSeparators(){
        LocalDate day=LocalDate.of(2026,11,16);
        long now=at(day,1,0);
        var cards=EventDayDescription.cards(day,List.of(),null,true,List.of("Nether: zamknięty"),now,List.of());
        assertTrue(String.join("\n",cards.night()).contains("Teraz:"));
        assertTrue(cards.night().stream().anyMatch(line->line.contains("02:00")));
        assertFalse(String.join("\n",cards.flatten()).contains("━━━━"));
    }

    @Test void sharedScheduleKeepsAnnualStartsAndSuppressesDailyDuringTheSeason(){
        LocalDate day=LocalDate.of(2026,12,24);
        long start=at(day.minusDays(1),0,0),end=at(day.plusDays(2),0,0);
        var season=new EventCalendarState.Entry("season",EventType.ZIMA.id(),start,end,true);
        var daily=new EventCalendarState.Entry("daily",EventType.METEORY.id(),at(day,12,0),at(day,13,0),false);
        var state=new EventCalendarState(EventCalendarState.VERSION,"2027-02-01",List.of(daily,season),"");
        assertEquals(List.of(season),EventProgramme.schedule(state,true,null));
        assertEquals(EventProgramme.Status.WAITING,EventProgramme.status(season,at(day,12,0),List.of()));
        assertEquals(EventProgramme.Status.RUNNING,EventProgramme.status(season,at(day,12,0),
                List.of(new EventProgramme.Live(EventType.ZIMA,start-3_600_000L,end))));
        var month=EventProgramme.month(EventProgramme.schedule(state,true,null),true,YearMonth.from(day));
        assertEquals(season,month.days().get(day.getDayOfMonth()-1).season());
        assertTrue(month.days().get(day.getDayOfMonth()-1).events().isEmpty());
    }
}
