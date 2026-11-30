package pl.lokos.core.market;

import java.util.*;
import java.util.random.RandomGenerator;

/** Auditable draw: each online player has one ticket plus one per sold item.
 * A single account is capped to prevent overflow, and only online UUIDs enter.
 */
public final class PiggybankRafflePolicy {
    private PiggybankRafflePolicy(){}
    public static UUID draw(Collection<UUID> online,Map<UUID,Long> soldItems,
                            RandomGenerator random){
        if(online==null||online.isEmpty()||soldItems==null||random==null)
            throw new IllegalArgumentException("Brak kandydatów do losowania.");
        List<UUID> candidates=new ArrayList<>(new LinkedHashSet<>(online));
        long total=0;
        for(UUID id:candidates)
            total=Math.addExact(total,weight(soldItems.getOrDefault(id,0L)));
        long ticket=random.nextLong(total);
        for(UUID id:candidates){
            ticket-=weight(soldItems.getOrDefault(id,0L));
            if(ticket<0)return id;
        }
        throw new IllegalStateException("Brak wyniku mimo istniejących kandydatów.");
    }
    public static long weight(long soldItems){
        return 1+Math.min(100_000,Math.max(0,soldItems));
    }
}
