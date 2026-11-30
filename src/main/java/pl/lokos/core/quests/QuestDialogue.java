package pl.lokos.core.quests;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import pl.lokos.core.helpers.Colors;
import static pl.lokos.core.quests.QuestData.*;
/** Authored NPC voices; dynamic names are literal Components, never formatting input. */
public final class QuestDialogue {
    private QuestDialogue(){}
    public static String operation(QuestCatalog.Patron patron,int number){
        int tier=Math.clamp((number-1)/10,0,4);
        return (switch(patron){
            case FARMER->List.of("Pierwsza grządka","Spiżarnia osady","Rozkwit gospodarstwa","Obfite dożynki","Dziedzictwo rolnika");
            case DRWAL->List.of("Pierwsze cięcia","Rozbudowa tartaku","Drewno z dalekich krain","Wielka odbudowa","Dziedzictwo mistrza");
            case GORNIK->List.of("Pierwszy szyb","Żyły pod osadą","Głęboki urobek","Skarby podziemi","Serce kopalni");
            case KOWAL->List.of("Rozpal palenisko","Warsztat osady","Precyzja i hart","Kunszt wielkiego pieca","Próba arcymistrza");
            case KARTOGRAF->List.of("Za horyzont","Szlaki kupców","Nieznane krainy","Atlas wypraw","Legenda szlaków");
            case WEDKARZ->List.of("Pierwszy zarzut","Rzeczne opowieści","Dalekie wybrzeża","Sekrety głębin","Legenda portu");
        }).get(tier);
    }
    public static String greeting(QuestCatalog.Patron patron,Board board){
        if(board!=null&&board.job()!=null&&board.job().patron()==patron)return board.job().ready()?"Dobra robota!|Pokaż zlecenie, sprawdzimy cele i rozliczymy nagrodę.":"Jak idzie praca?|Cele i termin czekają w moim notesie.";
        int completed=board==null?0:board.account().stats(patron).completed;
        if(completed>=50)return "Witaj, mistrzu!|Twój prefiks i cząsteczki czekają w /profil.";
        String hello=switch(patron){case FARMER->"Ziemia odpłaca temu, kto o nią dba!";case DRWAL->"Słyszysz stuk siekier?";case GORNIK->"Kopalnia czeka na śmiałków!";case KOWAL->"Palenisko już rozgrzane!";case KARTOGRAF->"Każdy szlak ma swoją historię!";case WEDKARZ->"Zarzucimy dziś wędkę?";};
        return hello+"|Operacja: "+operation(patron,completed+1)+" • porozmawiajmy o pracy.";
    }
    public static String completion(QuestCatalog.Patron patron){return switch(patron){
        case FARMER->"Piękne plony! Dzięki Tobie spiżarnia znów jest pełna.";
        case DRWAL->"Solidna robota! Tartak znów tętni życiem.";case GORNIK->"Taki urobek zasługuje na uczciwą zapłatę.";
        case KOWAL->"Dobra stal i pewna ręka. Dziękuję za pomoc.";case KARTOGRAF->"Dzięki Tobie na mapie jest mniej białych plam.";case WEDKARZ->"Piękny połów! W porcie będą o nim mówić.";};}
    public static Title local(QuestCatalog.Patron patron,String line){
        String[] parts=line.split("\\|",2);
        return Title.title(Colors.color(patron.color()+parts[0]),Colors.color(patron.color()+patron.title()+" &8» &7"+(parts.length>1?parts[1]:"")),
                Title.Times.times(java.time.Duration.ofMillis(200),java.time.Duration.ofMillis(2100),java.time.Duration.ofMillis(200)));
    }
    public static Title publicCompletion(Job job,Map<UUID,Integer> stages){
        Component names=Component.empty();
        for(var member:job.members){if(!names.equals(Component.empty()))names=names.append(Component.text(" i "));names=names.append(Component.text(member.name));}
        boolean master=!job.bonus&&stages.values().stream().anyMatch(n->n==50);
        String heading=master?"NOWE MISTRZOSTWO!":job.bonus?"OPERACJA SPECJALNA!":job.teamTask()?"WSPÓLNA MISJA!":"ZLECENIE WYKONANE!";
        return Title.title(Colors.color(job.patron().color()+heading),Colors.color(job.patron().color()+job.patron().title()+" &8» &f").append(names).append(Colors.color(master?" &7— witajcie wśród mistrzów!":job.bonus?" &7— operacja zakończona!":" &7— dziękuję za dobrą robotę!")),
                Title.Times.times(java.time.Duration.ofMillis(250),java.time.Duration.ofMillis(2800),java.time.Duration.ofMillis(450)));
    }
}
