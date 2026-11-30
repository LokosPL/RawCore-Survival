package pl.lokos.core.quests;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Main-thread, session-only preference pinned to one job, never to a future task. */
public final class QuestFocusState {
    public enum Result { NO_TASK, NORMAL, FOCUSED }
    private final Map<UUID,String> selected=new HashMap<>();
    public Result toggle(UUID player,String activeJob){
        if(activeJob==null||activeJob.isBlank()){clear(player);return Result.NO_TASK;}
        if(activeJob.equals(selected.get(player))){clear(player);return Result.NORMAL;}
        selected.put(player,activeJob);return Result.FOCUSED;
    }
    public boolean focused(UUID player,String activeJob){
        if(activeJob!=null&&activeJob.equals(selected.get(player)))return true;
        clear(player);return false;
    }
    public void clear(UUID player){selected.remove(player);}
    public void clear(){selected.clear();}
}
