package pl.lokos.core.chat;

import pl.lokos.core.abyss.NetherAdmissionController;
import pl.lokos.core.abyss.NetherStatusText;
import pl.lokos.core.events.EventCalendarState;
import pl.lokos.core.events.EventProgramme;
import pl.lokos.core.manager.EventHudStatus;
import java.time.Instant;
import java.util.*;

/** Same committed schedule and live clocks as the HUD; no additional announcements timer. */
public final class LiveWorldAnnouncements {
    private static final String HEAD="&#FFB366",TEXT="&#E8EEF6",VALUE="&#FFE47A";
    private LiveWorldAnnouncements(){}
    public static List<List<String>> messages(List<EventCalendarState.Entry> programme,
            List<EventProgramme.Live> live,NetherAdmissionController.View nether,long now){
        List<List<String>> result=new ArrayList<>();
        if(nether!=null){
            String status=NetherStatusText.bossbar(nether.cause(),nether.clock(),Instant.ofEpochMilli(now));
            result.add(notice("OTCHŁAŃ • AKTUALNY DOSTĘP",status,
                    "Wejście prowadzi przez obsydianowy portal w Survivalu. Przygotuj ekwipunek i ekipę.","/otchlan"));
        }
        var nights=EventHudStatus.night(now);
        if(!nights.isEmpty()){
            var first=nights.getFirst();
            result.add(notice(first.id().startsWith("night-next:")?"NOCNE ZLECENIA • NAJBLIŻSZY BONUS":"NOCNE ZLECENIA • TERAZ",
                    first.text(),"Bonus obejmuje nowe zadania przyjęte u wskazanego NPC. Plan nocy jest w /wydarzenia.","/zlecenie"));
        }
        var frames=EventHudStatus.events(programme,live,now,pl.lokos.core.events.SeasonCalendar.ZONE);
        var selected=frames.stream().filter(frame->frame.kind()==EventHudStatus.Kind.RUNNING).findFirst()
                .orElseGet(()->frames.stream().filter(frame->frame.kind()==EventHudStatus.Kind.UPCOMING).findFirst()
                        .orElse(frames.isEmpty()?null:frames.getFirst()));
        if(selected!=null)result.add(notice(selected.kind()==EventHudStatus.Kind.RUNNING?"WYDARZENIA • TERAZ TRWA":"WYDARZENIA • NAJBLIŻSZY PLAN",
                selected.text(),"Pełny miesiąc, statusy dni i godziny Otchłani znajdziesz w kalendarzu.","/wydarzenia"));
        else result.add(notice("KALENDARZ WYDARZEŃ","W tej chwili nie ma potwierdzonego wydarzenia ani kolejnego opublikowanego terminu.",
                "Nocne bonusy i dostęp do Otchłani mają osobne zegary. Sprawdź miesięczny plan.","/wydarzenia"));
        return List.copyOf(result);
    }
    private static List<String> notice(String title,String first,String second,String command){
        return List.of(HEAD+"&l"+title,highlight(first),highlight(second)," ","&8➜ "+VALUE+command);
    }
    private static String highlight(String text){return TEXT+text.replaceAll("(\\d+)",VALUE+"$1"+TEXT);}
}

