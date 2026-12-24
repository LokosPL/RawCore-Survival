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
    public static Component settled(org.bukkit.entity.Player viewer,QuestCatalog.Patron patron,String money,int stage,boolean master){
        return Component.textOfChildren(icon(viewer,patron),Component.text(" "),
                Colors.color("&#FAFAF7"+(master?"Zlecenie mistrza rozliczone u ":"Zlecenie rozliczone u ")+patronName(patron)
                        +" &#687A8C» &#89E5B0+"+money+(master?"":" &#687A8C» &#BBC8D7poziom &#FAFAF7"+stage+"&#687A8C/50")));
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
        String done;
        if(job.master)done="Zlecenie mistrza u "+patronName;
        else if(job.bonus)done="Bonusowe zlecenie u "+patronName;
        else if(job.teamTask())done="Wspólne zlecenie u "+patronName;
        else done=switch(job.patron()){case FARMER->"Plony dostarczone dla ";case DRWAL->"Zamówienie gotowe dla ";case GORNIK->"Zlecenie ukończone dla ";
            case KOWAL,KARTOGRAF,WEDKARZ->"Zlecenie wykonane u ";}+patronName;
        var card=pl.lokos.core.helpers.ChatCard.titled(job.teamTask()?"Zlecenie zespołu":"Zlecenie").accent(pl.lokos.core.helpers.ChatCard.TIP).icon(icon(viewer,job.patron())).subject(names);
        boolean same=stages.values().stream().distinct().count()==1;
        if(job.master)return card.line(done).build();
        if(same)return card.line(done+" &#687A8C• &#FFE47A"+stages.values().iterator().next()+"&#687A8C/50").build();
        card.line(done);
        for(var member:job.members)
            card.line(Component.textOfChildren(Component.text(member.name).color(net.kyori.adventure.text.format.TextColor.color(0xFAFAF7)),
                    Colors.color("&#687A8C: &#FFE47A"+stages.get(UUID.fromString(member.player))+"&#687A8C/50")));
        return card.build();
    }
}
