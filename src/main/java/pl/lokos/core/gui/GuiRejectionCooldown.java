package pl.lokos.core.gui;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Opt-in throttling for deterministic GUI rejections, never for confirmed payments or SQL errors. */
public final class GuiRejectionCooldown {
    private final long intervalMillis;
    private final Map<UUID,Map<String,Long>> shown=new HashMap<>();
    public GuiRejectionCooldown(long intervalMillis){
        if(intervalMillis<1)throw new IllegalArgumentException("Cooldown must be positive");
        this.intervalMillis=intervalMillis;
    }
    public boolean allow(UUID player,String reason,long now){
        Objects.requireNonNull(player);Objects.requireNonNull(reason);
        var messages=shown.computeIfAbsent(player,id->new HashMap<>());
        Long previous=messages.get(reason);
        if(previous!=null){
            if(now<previous){messages.put(reason,now);return false;}
            if(now-previous<intervalMillis)return false;
        }
        messages.put(reason,now);return true;
    }
    public void forget(UUID player){shown.remove(player);}
}
