package pl.lokos.core.security;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Named startup dependencies; unlike allOf, a failure is reported immediately. */
public final class StartupReadiness {
    private final Map<String,String> states=new LinkedHashMap<>();
    private final long started=System.nanoTime();
    public synchronized <T> CompletableFuture<T> track(String name,CompletableFuture<T> future){
        states.put(name,"oczekuje");
        future.whenComplete((ok,error)->{synchronized(this){states.put(name,error==null?"gotowe":"BŁĄD: "+root(error).getClass().getSimpleName());}});
        return future;
    }
    private static Throwable root(Throwable error){while(error.getCause()!=null&&error.getCause()!=error)error=error.getCause();return error;}
    public static CompletableFuture<Void> failFast(Collection<? extends CompletableFuture<?>> futures){
        CompletableFuture<Void> result=new CompletableFuture<>();AtomicInteger left=new AtomicInteger(futures.size());
        if(futures.isEmpty()){result.complete(null);return result;}
        for(var future:futures)future.whenComplete((value,error)->{
            if(error!=null)result.completeExceptionally(error);
            else if(left.decrementAndGet()==0)result.complete(null);
        });return result;
    }
    public synchronized List<String> pending(){return states.entrySet().stream().filter(e->!e.getValue().equals("gotowe")).map(e->e.getKey()+": "+e.getValue()).toList();}
    public long seconds(){return Math.max(0,(System.nanoTime()-started)/1000000000L);}
}
