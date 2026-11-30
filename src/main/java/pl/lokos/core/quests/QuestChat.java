package pl.lokos.core.quests;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;
import pl.lokos.core.helpers.Colors;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import static pl.lokos.core.quests.QuestData.*;

/** Pure Adventure presentation; dynamic nicknames are text, never formatting input. */
public final class QuestChat {
    private QuestChat(){}
    public static Component combine(Component pass,Component quests){
        if(pass.equals(Component.empty()))return quests;
        if(quests.equals(Component.empty()))return pass;
        return pass.append(Component.newline()).append(Component.newline()).append(quests);
    }
    public static Component hover(Board board){
        if(board==null)return Component.empty();
        Component result=Component.empty();
        var patron=QuestCatalog.Patron.parse(board.account().patron);
        if(patron!=null){
            var stats=board.account().stats.get(patron.id());int completed=stats==null?0:stats.completed;
            result=completed>=50?Component.empty()
                    :Colors.color("&#A8B7C9⚒ Aktywna profesja\n    "+patron.color()+patron.title()+" &#687A8C• &#A8B7C9Etap &#FFE47A"+completed+"&#687A8C/50");
        }
        if(Arrays.stream(QuestCatalog.Patron.values()).anyMatch(p->board.appearance().unlocked().contains(p.id()))){
            Component mastery=Colors.color("&#A8B7C9★ Mistrzostwa");
            for(var npc:QuestCatalog.Patron.values())if(board.appearance().unlocked().contains(npc.id()))
                mastery=mastery.append(Colors.color("\n    "+npc.color()+npc.master().replace("★","").strip()+" &#687A8C• &#89E5B050/50"));
            result=combine(result,mastery);
        }
        return result;
    }
    public static boolean announcementVisible(Job job,Predicate<UUID> publicIdentity){
        return !job.members.isEmpty()&&job.members.stream().allMatch(m->publicIdentity.test(UUID.fromString(m.player)));
    }
    /** Gradient of each profession (start, end) used in quest chat lines. */
    public static int[] gradient(QuestCatalog.Patron patron){
        return switch(patron){
            case FARMER->new int[]{0xF7D96B,0x8FD174};
            case DRWAL->new int[]{0xE0A96D,0x8FD174};
            case GORNIK->new int[]{0xFFE47A,0xD4AF37};
            case KOWAL->new int[]{0xFFBE70,0xFF727F};
            case KARTOGRAF->new int[]{0x9CF2FF,0x89E5B0};
            case WEDKARZ->new int[]{0x9CF2FF,0x58B8FF};
        };
    }
    /** "Farmera" in the profession gradient. */
    public static String patronName(QuestCatalog.Patron patron){
        int[] g=gradient(patron);
        return pl.lokos.core.manager.HudMessages.gradient(patron.genitive(),g[0],g[1]);
    }
    /** Pack icon of a profession for one viewer; a coloured unicode fallback without the pack. */
    public static Component icon(org.bukkit.entity.Player viewer,QuestCatalog.Patron patron){
        String fallback=switch(patron){case FARMER->"&#F7D96B🌾";case DRWAL->"&#E0A96D🪓";case GORNIK->"&#FFE47A⛏";
            case KOWAL->"&#FF9D63⚒";case KARTOGRAF->"&#9CF2FF🗺";case WEDKARZ->"&#58B8FF🎣";};
        return pl.lokos.core.chat.ChatEmotes.badge(viewer,"["+patron.id()+"]",fallback);
    }
    /** Personal line after a quest is settled: icon, profession gradient, payout and stage. */
    public static Component settled(org.bukkit.entity.Player viewer,QuestCatalog.Patron patron,String money,int stage){
        return Component.textOfChildren(icon(viewer,patron),Component.text(" "),
                Colors.color("&#FAFAF7Zlecenie rozliczone u "+patronName(patron)
                        +" &#687A8C» &#89E5B0+"+money+" &#687A8C» &#BBC8D7poziom &#FAFAF7"+stage+"&#687A8C/50"));
    }
    public static Component announcement(Job job,Map<UUID,Integer> stages,Function<UUID,Component> hover){
        return announcement(job,stages,hover,null);
    }
    public static Component announcement(Job job,Map<UUID,Integer> stages,Function<UUID,Component> hover,org.bukkit.entity.Player viewer){
        Component names=Component.empty();
        for(var member:job.members){
            UUID id=UUID.fromString(member.player);if(!stages.containsKey(id))throw new IllegalArgumentException("Brak rozliczonego etapu");
            if(!names.equals(Component.empty()))names=names.append(Colors.color(" &7oraz "));
            Component nick=Component.text(member.name).color(net.kyori.adventure.text.format.TextColor.color(0xFAFAF7));
            Component info=hover.apply(id);if(!info.equals(Component.empty()))nick=nick.hoverEvent(HoverEvent.showText(info));
            names=names.append(nick);
        }
        String patronName=patronName(job.patron());
        Component badge=Component.textOfChildren(icon(viewer,job.patron()),Component.text(" "));
        Component result;
        if(job.bonus){
            result=Component.textOfChildren(badge,Colors.color(job.teamTask()?"&#70D6E8Zespół &#687A8C» ":""),names,
                    Colors.color(" &#BBC8D7"+(job.teamTask()?"wykonali":"wykonał")+" "
                            +pl.lokos.core.manager.HudMessages.gradient("bonusowe zlecenie",0xC9A7FF,0xFF8FD6)+" &#BBC8D7u "+patronName+"&#FAFAF7!"));
        }else if(job.teamTask()){
            result=Component.textOfChildren(badge,Colors.color("&#70D6E8Zespół &#687A8C» "),names,
                    Colors.color(" &#BBC8D7ukończyli wspólne zlecenie u "+patronName+"&#FAFAF7!"));
        }else{
            String verb=switch(job.patron()){case FARMER->"dostarczył plony dla ";case DRWAL->"przygotował zamówienie dla ";case GORNIK->"ukończył zlecenie dla ";case KOWAL->"zrealizował zlecenie u ";case KARTOGRAF->"wypełnił zlecenie u ";case WEDKARZ->"sfinalizował zlecenie u ";};
            result=Component.textOfChildren(badge,names,Colors.color(" &#BBC8D7"+verb+patronName));
        }
        boolean same=stages.values().stream().distinct().count()==1;
        if(same)return result.append(Colors.color(" &#687A8C» &#BBC8D7poziom &#FAFAF7"+stages.values().iterator().next()+"&#687A8C/50"));
        result=result.append(Colors.color(" &#687A8C» "));
        for(int i=0;i<job.members.size();i++){
            var member=job.members.get(i);if(i>0)result=result.append(Colors.color(" &#687A8C• "));
            result=result.append(Component.text(member.name).color(net.kyori.adventure.text.format.TextColor.color(0xFAFAF7)))
                    .append(Colors.color("&#687A8C: &#FAFAF7"+stages.get(UUID.fromString(member.player))+"&#687A8C/50"));
        }
        return result;
    }
}
