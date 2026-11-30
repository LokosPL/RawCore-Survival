package pl.lokos.core.teleport;

import java.util.Locale;
import java.util.UUID;
import pl.lokos.core.manager.RankSnapshot;

/** Recipient privacy: /tpa may never target a server administrator or owner.
 * Rank identity is authoritative, not appearance, prefix or mutable permissions.
 * An operator is also treated as protected (often the server owner).
 */
public final class TeleportRequestPolicy {
    private TeleportRequestPolicy(){}

    public static boolean protectedRank(String name){
        if(name==null)return false;
        return switch(name.strip().toLowerCase(Locale.ROOT)){
            case "admin","administrator","wlasciciel","właściciel","owner" -> true;
            default -> false;
        };
    }

    public static boolean protectedTarget(RankSnapshot snapshot,UUID uuid,boolean operator){
        if(operator)return true;
        if(snapshot==null||uuid==null)return false;
        RankSnapshot.Rank rank=snapshot.forPlayer(uuid);
        return rank!=null&&protectedRank(rank.name());
    }
}
