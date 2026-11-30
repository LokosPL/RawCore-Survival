package pl.lokos.core.quests;

import java.util.*;

/** Main-thread read coalescing. A post-mutation refresh must read AFTER an older in-flight read. */
public final class QuestReadQueue<S> {
    public static final class Read<S> {
        private final S session;
        private final List<Runnable> callbacks=new ArrayList<>(),next=new ArrayList<>();
        private Read(S session){this.session=session;}
        public S session(){return session;}
    }
    public record Completion<S>(List<Runnable> callbacks,Read<S> next){}
    private final Map<UUID,Read<S>> reads=new HashMap<>();
    public boolean loading(UUID player){return reads.containsKey(player);}
    /** null means the callback was joined to an existing read, not discarded. */
    public Read<S> request(UUID player,S session,Runnable callback,boolean fresh){
        Read<S> current=reads.get(player);
        if(current!=null&&current.session==session){
            (fresh?current.next:current.callbacks).add(callback);return null;
        }
        Read<S> read=new Read<>(session);read.callbacks.add(callback);reads.put(player,read);return read;
    }
    public Completion<S> finish(UUID player,Read<S> read){
        if(reads.get(player)!=read)return null;
        Read<S> next=null;
        if(read.next.isEmpty())reads.remove(player);
        else {next=new Read<>(read.session);next.callbacks.addAll(read.next);reads.put(player,next);}
        return new Completion<>(List.copyOf(read.callbacks),next);
    }
    public void forget(UUID player){reads.remove(player);}
    public void clear(){reads.clear();}
}
