package pl.lokos.core.manager;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What counts as playing. A pressed key, a turned camera, a message or another slot in a window is a person. Clicking the
 * same spot, a held key or being carried by water can be a weight on the mouse, a clicker or an AFK pool: it keeps the
 * player active only for a while after the last sign of a person.
 */
public final class IdleClock {
    public static final long PERSON_MILLIS=15*60_000L;
    static final float TURN=4f;
    private static final class Times { volatile long person,anything; volatile float yaw=Float.NaN,pitch; volatile int slot=Integer.MIN_VALUE; }
    private final Map<UUID,Times> players=new ConcurrentHashMap<>();
    private Times of(UUID player,long now){return players.computeIfAbsent(player,id->{var t=new Times();t.person=t.anything=now;return t;});}
    public void start(UUID player,long now){players.remove(player);of(player,now);}
    public void forget(UUID player){players.remove(player);}
    /** A sign of a person. */
    public void person(UUID player,long now){Times t=of(player,now);t.person=now;t.anything=now;}
    /** Something happened, but a machine could have done it. */
    public void anything(UUID player,long now){of(player,now).anything=now;}
    /** True when the camera really turned; slow turning adds up. */
    public boolean camera(UUID player,float yaw,float pitch,long now){
        Times t=of(player,now);
        if(Float.isNaN(t.yaw)){t.yaw=yaw;t.pitch=pitch;return false;}
        float turned=Math.abs(yaw-t.yaw)%360;if(turned>180)turned=360-turned;
        if(turned<TURN&&Math.abs(pitch-t.pitch)<TURN)return false;
        t.yaw=yaw;t.pitch=pitch;t.person=t.anything=now;return true;
    }
    public void slot(UUID player,int slot,long now){
        Times t=of(player,now);
        if(t.slot!=slot)t.person=now;
        t.slot=slot;t.anything=now;
    }
    /** Moment since which the player counts as away. */
    public long lastActive(UUID player,long now){
        Times t=players.get(player);
        if(t==null)return now;
        return t.anything>t.person&&now-t.person<PERSON_MILLIS?t.anything:t.person;
    }
    public boolean known(UUID player){return players.containsKey(player);}
}
