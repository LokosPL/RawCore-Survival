package pl.lokos.core.manager;

import pl.lokos.core.events.EventCalendarState;
import pl.lokos.core.events.EventProgramme;
import pl.lokos.core.events.EventType;
import pl.lokos.core.quests.QuestRules;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Pure public HUD selection. A timetable entry alone never proves an event is running. */
public final class EventHudStatus {
    public enum Kind { RUNNING, UPCOMING, WAITING, ENDED, NIGHT, INFORMATION }
    public record Frame(Kind kind,String id,String text) {}
    private static final DateTimeFormatter TIME=DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATE_TIME=DateTimeFormatter.ofPattern("dd.MM HH:mm");
    public static final long END_NOTICE_MILLIS=60_000L;
    private EventHudStatus(){}
    public static String at(long millis,long now,ZoneId zone){
        var date=Instant.ofEpochMilli(millis).atZone(zone);
        LocalDate today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        return date.toLocalDate().equals(today)?"dziś "+date.format(TIME):
                date.toLocalDate().equals(today.plusDays(1))?"jutro "+date.format(TIME):date.format(DATE_TIME);
    }
    public static List<Frame> events(List<EventCalendarState.Entry> programme,List<EventProgramme.Live> live,
                                      long now,ZoneId zone){
        List<Frame> result=new ArrayList<>();
        live.stream().filter(value->value.startedAt()<=now&&now<value.endsAt())
                .sorted(Comparator.comparingLong(EventProgramme.Live::endsAt)).forEach(value->
            result.add(new Frame(Kind.RUNNING,"live:"+value.type().id()+":"+value.startedAt(),
                    "Teraz: "+value.type().title()+" • koniec za "+EventProgramme.countdown(value.endsAt()-now)
                            +" • "+at(value.endsAt(),now,zone)+" • /"+value.type().id())));
        var next=EventProgramme.next(programme,now);
        if(next!=null)result.add(new Frame(Kind.UPCOMING,"next:"+next.id(),
                "Za "+EventProgramme.countdown(next.at()-now)+" rozpocznie się "+next.type().title()
                        +" • "+at(next.at(),now,zone)+" • /wydarzenia"));
        // A short pending state covers the scheduler tick; missed slots do not become permanent headlines.
        programme.stream().filter(value->value.at()<=now&&now<value.end()&&now-value.at()<90_000L)
                .filter(value->EventProgramme.status(value,now,live)==EventProgramme.Status.WAITING).limit(1).forEach(value->
            result.add(new Frame(Kind.WAITING,"pending:"+value.id(),"Plan: "+value.type().title()
                    +" • oczekiwanie na potwierdzony start • /wydarzenia")));
        return List.copyOf(result);
    }
    public static Frame ended(EventType type,long finishedAt,long now){
        if(now<finishedAt||now-finishedAt>=END_NOTICE_MILLIS)return null;
        return new Frame(Kind.ENDED,"ended:"+type.id()+":"+finishedAt,
                "Zakończono: "+type.title()+" • sprawdź swój wynik i nagrody • /wydarzenia");
    }
    public static List<Frame> night(long now){
        List<Frame> result=new ArrayList<>();
        var active=QuestRules.active(now);
        if(active!=null)result.add(new Frame(Kind.NIGHT,"night:"+active.id(),
                "Nocne zlecenia: "+active.patron().title()+" • pieniądze ×1,5 · karnet ×"+QuestRules.formatMultiplier(active.multiplier())
                        +" • do "+Instant.ofEpochMilli(active.ends()).atZone(QuestRules.ZONE).format(TIME)
                        +" • zostało "+EventProgramme.countdown(active.ends()-now)+" • /zlecenie"));
        LocalDate day=Instant.ofEpochMilli(now).atZone(QuestRules.ZONE).toLocalDate();
        var next=List.of(day.minusDays(1),day,day.plusDays(1)).stream().flatMap(date->QuestRules.night(date).stream())
                .filter(value->value.starts()>now).min(Comparator.comparingLong(QuestRules.Night::starts)).orElse(null);
        if(next!=null)result.add(new Frame(Kind.NIGHT,"night-next:"+next.id(),
                (active==null?"Nocny bonus":"Następny nocny NPC")+": "+next.patron().title()
                        +" • pieniądze ×1,5 · karnet ×"+QuestRules.formatMultiplier(next.multiplier())+" • za "+EventProgramme.countdown(next.starts()-now)
                        +" • "+at(next.starts(),now,QuestRules.ZONE)));
        if(active!=null)result.add(new Frame(Kind.INFORMATION,"night-how",
                "Premia pieniędzy ×1,5 i wskazany mnożnik karnetu • tylko nowe zlecenia właściwego NPC"));
        return List.copyOf(result);
    }
}
