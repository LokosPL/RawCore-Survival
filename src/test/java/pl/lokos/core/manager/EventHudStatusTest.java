package pl.lokos.core.manager;

import org.junit.jupiter.api.Test;
import pl.lokos.core.events.EventCalendarState;
import pl.lokos.core.events.EventProgramme;
import pl.lokos.core.events.EventType;
import pl.lokos.core.quests.QuestRules;
import java.time.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class EventHudStatusTest {
    private static final ZoneId ZONE=ZoneId.of("Europe/Warsaw");
    private static long at(String date,String time){
        return LocalDate.parse(date).atTime(LocalTime.parse(time)).atZone(ZONE).toInstant().toEpochMilli();
    }
    @Test void expiredDailySlotsNeverReturnAsCurrentOrNextHeadlines(){
        long now=at("2026-11-15","19:00");
        var past=new EventCalendarState.Entry("past","meteory",now-7_200_000L,now-3_600_000L,false);
        var next=new EventCalendarState.Entry("future","lowy",now+3_600_000L,now+7_200_000L,false);
        var frames=EventHudStatus.events(List.of(past,next),List.of(),now,ZONE);
        assertEquals(1,frames.size());
        assertEquals(EventHudStatus.Kind.UPCOMING,frames.getFirst().kind());
        assertTrue(frames.getFirst().text().contains(EventType.LOWY.title()));
        assertFalse(frames.getFirst().text().contains(EventType.METEORY.title()));
    }
    @Test void aCalendarSlotIsNotProofThatTheEventActuallyStarted(){
        long now=at("2026-11-15","19:00");
        var planned=new EventCalendarState.Entry("planned","meteory",now,now+3_600_000L,false);
        var waiting=EventHudStatus.events(List.of(planned),List.of(),now,ZONE);
        assertTrue(waiting.stream().noneMatch(frame->frame.kind()==EventHudStatus.Kind.RUNNING));
        assertTrue(waiting.stream().anyMatch(frame->frame.kind()==EventHudStatus.Kind.WAITING));
        var live=new EventProgramme.Live(EventType.METEORY,now,now+3_600_000L);
        var actual=EventHudStatus.events(List.of(planned),List.of(live),now,ZONE);
        assertEquals(EventHudStatus.Kind.RUNNING,actual.getFirst().kind());
    }
    @Test void observedEndIsBriefAndDisappearsAtTheBoundary(){
        long finished=at("2026-11-15","19:00");
        assertNull(EventHudStatus.ended(EventType.LOWY,finished,finished-1));
        assertEquals(EventHudStatus.Kind.ENDED,EventHudStatus.ended(EventType.LOWY,finished,finished).kind());
        assertNotNull(EventHudStatus.ended(EventType.LOWY,finished,finished+59_999));
        assertNull(EventHudStatus.ended(EventType.LOWY,finished,finished+60_000));
    }
    @Test void nextEventAcrossMidnightShowsTomorrowRatherThanAPastToday(){
        long now=at("2026-11-15","23:59");
        long starts=at("2026-11-16","00:10");
        var next=new EventCalendarState.Entry("midnight","wedkowanie",starts,starts+3_600_000L,false);
        var frame=EventHudStatus.events(List.of(next),List.of(),now,ZONE).getFirst();
        assertTrue(frame.text().contains("jutro 00:10"));
        assertTrue(frame.text().contains("11 min"));
        assertEquals("dziś 00:10",EventHudStatus.at(starts,at("2026-11-16","00:01"),ZONE));
    }
    @Test void nightUsesTheActualPatronWindowOnBothSidesOfMidnight(){
        long now=at("2026-11-15","23:59");
        var source=QuestRules.active(now);
        var frames=EventHudStatus.night(now);
        assertTrue(frames.stream().anyMatch(frame->frame.text().contains(source.patron().title())
                &&frame.text().contains("×"+QuestRules.formatMultiplier(source.multiplier()))));
        assertTrue(frames.stream().anyMatch(frame->frame.text().contains("jutro 00:00")));
        long midnight=at("2026-11-16","00:00");
        var after=QuestRules.active(midnight);
        assertNotEquals(source.id(),after.id());
        assertTrue(EventHudStatus.night(midnight).getFirst().text().contains(after.patron().title()));
        assertTrue(EventHudStatus.night(midnight).getFirst().text().contains(
                "pieniądze ×1,5 · karnet ×"+QuestRules.formatMultiplier(after.multiplier())));
    }
}
