package pl.lokos.core.quests;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import static pl.lokos.core.quests.QuestData.*;

/** Shared, factual instructions for the NPC cards and the dedicated sidebar. */
public final class QuestDetails {
    private QuestDetails(){}
    public static List<String> explanation(QuestCatalog.Patron patron){return switch(patron){
        case FARMER -> List.of("Zbierz plony i produkty gospodarstwa.","Przynieś je i oddaj Farmerowi na spawnie.");
        case DRWAL -> List.of("Przygotuj drewno i wyroby tartaku.","Przynieś i oddaj materiały u Drwala.");
        case GORNIK -> List.of("Zbierz i oddaj u Górnika.");
        case KOWAL -> List.of("Przygotuj i oddaj u Kowala.");
        case KARTOGRAF -> List.of("Odkrywaj tereny i wróć do Kartografa.","Sektor to obszar "+pl.lokos.core.border.Sectors.SIZE+" × "+pl.lokos.core.border.Sectors.SIZE+" bloków.");
        case WEDKARZ -> List.of("Złów i oddaj u Wędkarza.");
    };}
    public static String instruction(QuestCatalog.Goal goal){
        String key=goal.key();int count=goal.target();
        if(key.startsWith("explore_"))return "Odwiedź różne sektory ("+count+"): "+switch(key){
            case "explore_any" -> "dowolny teren";
            case "explore_plains" -> "równiny";
            case "explore_forest" -> "las";
            case "explore_river" -> "rzeka";
            case "explore_desert" -> "pustynia";
            case "explore_taiga" -> "tajga";
            case "explore_beach" -> "plaża";
            case "explore_mountain" -> "góry";
            case "explore_cave" -> "pod ziemią, poniżej Y=0";
            default -> throw new IllegalArgumentException("Nieznany cel eksploracji: "+key);
        }+".";
        if(key.startsWith("farm_"))return "Przygotuj i oddaj: "+goal.label()+" ×"+count+".";
        if(key.startsWith("timber_"))return "Przygotuj i oddaj: "+goal.label()+" ×"+count+".";
        if(key.startsWith("mine_"))return "Zbierz i oddaj&8: &f"+goal.label()+" ×"+count+".";
        if(key.startsWith("smelt_"))return "Odbierz z pieca "+count+" szt.: "+goal.label()+".";
        if(key.startsWith("fish_"))return "Złów wędką "+count+" szt.: "+goal.label()+".";
        throw new IllegalArgumentException("Nieznany cel zlecenia: "+key);
    }
    public static List<String> card(QuestCatalog.Patron patron,List<QuestCatalog.Goal> goals){
        List<String> lines=new ArrayList<>();
        explanation(patron).forEach(line->lines.add(" &8»  &7"+line));
        for(var goal:goals)lines.add(" &8»  &7Wymagane&8: &f"+goal.label()+" &7×&f"+goal.target());
        if(patron==QuestCatalog.Patron.KARTOGRAF){
            lines.add("Sektory sprawdzisz w /mapa.");
        }
        return List.copyOf(lines);
    }
    public static List<String> card(QuestCatalog.Patron patron,List<QuestCatalog.Goal> goals,String duration,String reward){
        var lines=new ArrayList<>(card(patron,goals));
        lines.add(" &8»  &7Czas&8: &e"+duration);
        String amount=reward.replaceFirst("^Wypłata: ","");
        lines.add(" &8»  &7Wypłata&8: &a"+amount);
        return List.copyOf(lines);
    }
    public static List<String> focused(Job job,UUID player,long now){
        List<String> lines=new ArrayList<>();
        lines.add(job.patron().color()+"ZLECENIE • "+job.patron().title());
        lines.add(job.master?"&#FFE47AZlecenie mistrza ×1,5":"&7Etap celu: &e"+job.number+"&7/50 &8• &f"+(job.teamTask()?"Zadanie zespołowe":job.bonus?"Bonus ×1,5":"SOLO"));
        lines.add(" ");
        if(!job.state.equals("ACTIVE")){
            lines.add("&eRezygnacja czeka na rozliczenie.");
            lines.add("&7Nie pobieraj materiałów drugi raz.");return List.copyOf(lines);
        }
        explanation(job.patron()).forEach(line->lines.add("&7"+line));
        for(var member:job.members)for(var goal:job.goalsFor(member)){
            String label=(job.teamTask()?(member.player.equals(player.toString())?"Ty":member.name)+": ":"")+goal.label();
            lines.add("&f"+label+" &e"+member.progress.getOrDefault(goal.key(),0)+"&7/&e"+goal.target());
        }
        lines.add(job.member(player).handedAt>0&&!job.handed()?"&aODDANO &7• czekaj na partnera":job.ready()?"&aGOTOWE &7• wróć na spawn":job.member(player).finishedAt>0?"&aTwój wkład gotowy &8• "+deadline(job,now):deadline(job,now));
        lines.add(QuestPresentation.quote(job,job.member(player),now));
        if(lines.size()>12)throw new IllegalStateException("Za dużo szczegółów zlecenia");
        return List.copyOf(lines);
    }
    private static String deadline(Job job,long now){
        if(now>job.deadline)return "&cPo terminie &7• nadal możesz dokończyć";
        long minutes=Math.max(0,(job.deadline-now+59_999)/60_000);
        return "&7Czas: &e"+(minutes/60)+" h "+(minutes%60)+" min";
    }
}
