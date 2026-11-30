package pl.lokos.core.quests;

import java.util.*;

/** Main-thread coalescing for at most one tick; retries retain exact journal IDs.
 * Successful exploration sources are remembered only for their active job. */
public final class QuestActivityBuffer {
    public record Event(UUID player,String name,String job,String source,String key,int amount,long at){
        public String id(){return job+":"+player+":"+source+":"+key;}
        public String group(){return player+":"+job;}
        public QuestRepository.Activity activity(){return new QuestRepository.Activity(source,key,amount,at);}
    }
    public record Batch(String group,List<Event> events){public Batch{events=List.copyOf(events);}}
    private final Map<String,Event> pending=new LinkedHashMap<>();
    private final Set<String> active=new HashSet<>();
    private final Map<String,Long> retry=new HashMap<>();
    private final Map<UUID,LinkedHashSet<String>> exploration=new HashMap<>();
    public boolean offer(Event event){
        if(pending.containsKey(event.id())||exploration.getOrDefault(event.player(),new LinkedHashSet<>()).contains(event.id()))return true;
        if(pending.size()>=4096)return false;pending.put(event.id(),event);return true;
    }
    public List<Batch> ready(long now){
        Map<String,List<Event>> groups=new LinkedHashMap<>();
        for(var event:pending.values()){
            if(active.contains(event.group())||retry.getOrDefault(event.group(),0L)>now)continue;
            var group=groups.get(event.group());
            if(group==null){if(groups.size()+active.size()>=16)continue;group=new ArrayList<>();groups.put(event.group(),group);}
            if(group.size()<64)group.add(event);
        }
        List<Batch> result=new ArrayList<>();groups.forEach((key,events)->{active.add(key);result.add(new Batch(key,events));});return List.copyOf(result);
    }
    public void completed(Batch batch,boolean committed,long now){
        active.remove(batch.group());
        if(!committed){retry.put(batch.group(),now+1000);return;}
        retry.remove(batch.group());
        for(var event:batch.events()){
            pending.remove(event.id(),event);
            if(event.key().startsWith("explore_")){
                var known=exploration.computeIfAbsent(event.player(),id->new LinkedHashSet<>());known.add(event.id());
                while(known.size()>256)known.remove(known.iterator().next());
            }
        }
    }
    public boolean pending(){return !pending.isEmpty();}
    public int size(){return pending.size();}
    public void forgetExploration(UUID player){exploration.remove(player);}
    public void clear(){pending.clear();active.clear();retry.clear();exploration.clear();}
}
