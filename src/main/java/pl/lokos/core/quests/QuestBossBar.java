package pl.lokos.core.quests;

import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.bossbar.BossBar;
import static pl.lokos.core.quests.QuestData.*;
import pl.lokos.core.manager.HudMessages;

/** Read-only presentation of committed progress. Multiple goals alternate every five seconds. */
public final class QuestBossBar {
    private QuestBossBar(){}
    public record View(String title,float progress,BossBar.Color color){}
    public static View view(Job job,UUID player,long now){
        if(job==null||job.member(player)==null)return null;
        if(!job.state.equals("ACTIVE"))return new View(HudMessages.gradient("Zlecenie • "+job.patron().title()+" | Rezygnacja w rozliczeniu | /zlecenie",0xFFE47A,0xA8E6CF),0,BossBar.Color.YELLOW);
        Member member=job.member(player);
        var goals=job.goalsFor(member);int percent=job.percent(member);
        int index=(int)Math.floorMod(now/5000,goals.size());
        var goal=goals.get(index);
        String title=(job.teamTask()?"Zadanie zespołowe":"Zlecenie")+" • "+job.patron().title()+" → "+goal.label()+
                " "+Math.min(goal.target(),member.progress.getOrDefault(goal.key(),0))+"/"+goal.target()+
                (goals.size()>1?" ("+(index+1)+"/"+goals.size()+")":"")+" • "+percent+"%";
        String status;
        if(member.handedAt>0&&!job.handed())status="oddano • czekaj na partnera";
        else if(job.ready())status="gotowe • wróć na spawn";
        else if(member.finishedAt>0)status="Twój wkład gotowy • czekaj na partnera • "+(now>job.deadline?"po terminie":clock(job.deadline-now));
        else status=now>job.deadline?"po terminie • możesz dokończyć":clock(job.deadline-now);
        if(job.teamTask()&&!job.ready()){
            Member partner=job.members.stream().filter(m->!m.player.equals(member.player)).findFirst().orElseThrow();
            status+=" • partner "+job.percent(partner)+"%";
        }
        return new View(HudMessages.gradient(title+" | "+status+" | /zlecenie",job.ready()?0xA8E6CF:now>job.deadline?0xFF9999:0xFFE47A,0x9CF2FF),percent/100f,
                job.ready()?BossBar.Color.GREEN:now>job.deadline?BossBar.Color.RED:BossBar.Color.YELLOW);
    }
    static String clock(long millis){
        long seconds=Math.max(0,(millis+999)/1000);
        return String.format(Locale.ROOT,"%02d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60);
    }
}
