package pl.lokos.core.chat;

import org.junit.jupiter.api.Test;
import pl.lokos.core.abyss.*;
import pl.lokos.core.events.*;
import pl.lokos.core.quests.QuestRules;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LiveWorldAnnouncementsTest {
    private static long at(int hour){return LocalDate.of(2026,11,15).atTime(hour,0).atZone(SeasonCalendar.ZONE).toInstant().toEpochMilli();}
    @Test void timetableAloneNeverClaimsThatTheEventIsActuallyRunning(){
        long now=at(13);
        var planned=new EventCalendarState.Entry("scheduled",EventType.METEORY.id(),now-30_000,now+3_600_000,false);
        var messages=LiveWorldAnnouncements.messages(List.of(planned),List.of(),null,now);
        String event=String.join(" ",messages.getLast());
        assertTrue(event.contains("oczekiwanie na potwierdzony start"));
        assertFalse(event.contains("Teraz: "+EventType.METEORY.title()));
    }
    @Test void confirmedEventIsPrioritisedOverTheFuturePlan(){
        long now=at(13);
        var planned=new EventCalendarState.Entry("next",EventType.WEDKOWANIE.id(),now+3_600_000,now+7_200_000,false);
        var running=new EventProgramme.Live(EventType.METEORY,now-60_000,now+60_000);
        var messages=LiveWorldAnnouncements.messages(List.of(planned),List.of(running),null,now);
        String event=String.join(" ",messages.getLast());
        assertTrue(event.contains("TERAZ TRWA"));assertTrue(event.contains(EventType.METEORY.title()));
        assertFalse(event.contains("rozpocznie się "+EventType.WEDKOWANIE.title()));
    }
    @Test void afterMidnightTheCorrectNightPatronAndBonusAreUsed(){
        long now=LocalDate.of(2026,11,16).atTime(1,0).atZone(QuestRules.ZONE).toInstant().toEpochMilli();
        var active=QuestRules.active(now);assertNotNull(active);
        var text=String.join(" ",LiveWorldAnnouncements.messages(List.of(),List.of(),null,now).getFirst());
        assertTrue(text.contains(active.patron().title()));
        assertTrue(text.contains("NOCNE ZLECENIA • TERAZ"));
    }
    @Test void technicalGateWinsOverAnOpenClock(){
        long now=at(19);var instant=Instant.ofEpochMilli(now);
        var clock=new NetherScheduleService.Snapshot(true,false,instant.plusSeconds(3600),null,NetherScheduleService.Mode.AUTO);
        var gate=new NetherAdmissionController.View(NetherAvailability.Cause.NOT_PREPARED,clock,Map.of());
        var text=String.join(" ",LiveWorldAnnouncements.messages(List.of(),List.of(),gate,now).getFirst());
        assertTrue(text.contains("niedostępna"));assertFalse(text.contains("Otchłań otwarta"));
        assertTrue(text.contains("dostęp wstrzymany"));
    }
    @Test void customAnnouncementsRemainIntactAndAllLiveClocksAppear(){
        var configured=List.of(List.of("moje ogłoszenie"));
        var live=List.of(List.of("Otchłań"),List.of("Noc"),List.of("Event"));
        var merged=AutoAnnouncementCatalog.mergeLive(configured,live);
        assertEquals(6,merged.size());
        assertEquals(List.of("Otchłań"),merged.get(0));
        assertEquals(List.of("Noc"),merged.get(2));
        assertEquals(List.of("Event"),merged.get(4));
        assertEquals(List.of("moje ogłoszenie"),merged.get(1));
        assertEquals(List.of(List.of("moje ogłoszenie")),configured);
        assertThrows(UnsupportedOperationException.class,()->merged.add(List.of("zmiana")));
    }
}

