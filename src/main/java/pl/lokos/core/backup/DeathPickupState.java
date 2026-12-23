package pl.lokos.core.backup;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Deaths without a head: who may collect the items at spawn, until when and why there is no head. One JSON document
 * through StateFile, so no SQL migration. The items themselves stay in the escrow or in DeathLoot, never here.
 */
public record DeathPickupState(Map<String,Pickup> entries,Map<String,Case> cases) {
    static final int MAX_CASES=100;
    public DeathPickupState {
        entries=entries==null?Map.of():Map.copyOf(entries);
        cases=cases==null?Map.of():Map.copyOf(cases);
    }
    public DeathPickupState(){this(Map.of(),Map.of());}

    public record Pickup(String owner,String nickname,long occurredAt,long opensAt,long expires,boolean escrowed,DeathHeadReason reason) {
        public boolean active(long now){return now<expires;}
        public boolean open(long now){return now>=opensAt&&now<expires;}
        Pickup opened(long now,DeathHeadReason why){
            return new Pickup(owner,nickname,occurredAt,Math.min(opensAt,now),expires,escrowed,why);
        }
    }
    /** One line of history for /glowkadiag. */
    public record Case(String owner,String nickname,long at,String world,int x,int y,int z,DeathHeadReason reason,int tries,String result) {
        Case with(String next){return new Case(owner,nickname,at,world,x,y,z,reason,tries,next);}
    }

    public Pickup pickup(UUID death){return death==null?null:entries.get(death.toString());}
    public DeathPickupState with(UUID death,Pickup pickup){
        Map<String,Pickup> next=new HashMap<>(entries);
        if(pickup==null)next.remove(death.toString());else next.put(death.toString(),pickup);
        return new DeathPickupState(next,cases);
    }
    public DeathPickupState noted(UUID death,Case value){
        Map<String,Case> next=new HashMap<>(cases);
        next.put(death.toString(),value);
        while(next.size()>MAX_CASES)
            next.remove(next.entrySet().stream().min(java.util.Comparator.comparingLong(e->e.getValue().at())).orElseThrow().getKey());
        return new DeathPickupState(entries,next);
    }
    public DeathPickupState withoutExpired(long now){
        Map<String,Pickup> next=new HashMap<>(entries);
        next.values().removeIf(p->!p.active(now));
        return next.size()==entries.size()?this:new DeathPickupState(next,cases);
    }
    public void validate(){
        for(var e:entries.entrySet()){
            UUID.fromString(e.getKey());
            Pickup p=e.getValue();
            if(p==null||p.owner()==null||p.nickname()==null||p.reason()==null||p.expires()<=p.occurredAt())
                throw new IllegalArgumentException("Odbiór po śmierci: błędny wpis "+e.getKey());
            UUID.fromString(p.owner());
        }
    }
}
