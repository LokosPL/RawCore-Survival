package pl.lokos.core.teleport;

import java.util.*;

/** What the administration switched off with /ac tpa. Nobody is on it by default. */
public final class TeleportRequestState {
    public enum Refusal { NONE, EVERYBODY, PLAYER }
    private boolean closed;
    /** UUID to nick; the nick is only shown in /ac tpa status. */
    private Map<String,String> blocked=new LinkedHashMap<>();

    public boolean closed(){return closed;}
    public Map<String,String> blocked(){return blocked==null?Map.of():Collections.unmodifiableMap(blocked);}
    public boolean blocked(UUID player){return blocked().containsKey(player.toString());}
    /** May this player send a request? The team always may, so that it can reach players. */
    public Refusal refusal(UUID player,boolean team){
        if(team)return Refusal.NONE;
        return closed?Refusal.EVERYBODY:blocked(player)?Refusal.PLAYER:Refusal.NONE;
    }
    public TeleportRequestState withClosed(boolean value){return copy(value,blocked());}
    public TeleportRequestState withBlocked(UUID player,String name,boolean value){
        var users=new LinkedHashMap<>(blocked());
        if(value)users.put(player.toString(),name);else users.remove(player.toString());
        return copy(closed,users);
    }
    private static TeleportRequestState copy(boolean closed,Map<String,String> blocked){
        var next=new TeleportRequestState();next.closed=closed;next.blocked=new LinkedHashMap<>(blocked);next.validate();return next;
    }
    public void validate(){
        if(blocked().size()>10_000)throw new IllegalArgumentException("TeleportRequestState: nieprawidłowy stan.");
        blocked().forEach((id,name)->{
            try{UUID.fromString(id);}catch(RuntimeException broken){throw new IllegalArgumentException("TeleportRequestState: nieprawidłowy UUID.",broken);}
            if(name==null||!name.matches("[A-Za-z0-9_]{1,16}"))throw new IllegalArgumentException("TeleportRequestState: błędna nazwa gracza.");
        });
    }
}
