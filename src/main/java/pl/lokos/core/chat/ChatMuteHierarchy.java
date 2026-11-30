package pl.lokos.core.chat;

import pl.lokos.core.manager.RankSnapshot;
import java.util.*;
/** One consistent Minecraft chat-moderation hierarchy, smaller position means higher rank. */
public final class ChatMuteHierarchy {
    private ChatMuteHierarchy(){}
    public static boolean mayModerate(RankSnapshot ranks,UUID actor,UUID target){
        if(ranks==null||actor==null||target==null||actor.equals(target))return false;
        var a=ranks.forPlayer(actor);
        var t=ranks.forPlayer(target);
        if(a==null||t==null||a.position()==null||t.position()==null)return false;
        return Set.of("pomocnik","pomocnikplus","admin","wlasciciel").contains(
                    a.name().toLowerCase(Locale.ROOT))
                &&a.position()<t.position();
    }
}
