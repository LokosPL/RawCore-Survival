package pl.lokos.core.teleport;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.UnaryOperator;
import java.util.logging.*;
import pl.lokos.core.commands.mod.PlayerSwitch;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.events.StateFile;
import pl.lokos.core.helpers.StateChanges;

/** /ac tpa: kept in SQL like /ac msg, so it holds after a restart. */
public final class TeleportRequestSwitch implements PlayerSwitch,AutoCloseable {
    private final StateFile<TeleportRequestState> store;private final CompletableFuture<Void> ready;private volatile TeleportRequestState state;private volatile boolean closing;
    public TeleportRequestSwitch(Path folder,DatabaseExecutor database,Logger logger) throws IOException {
        store=new StateFile<>(folder,"TeleportRequestState.json",TeleportRequestState.class,TeleportRequestState::new,TeleportRequestState::validate,database);
        state=store.get();ready=store.ready().thenRun(()->state=store.get());
        ready.whenComplete((ok,error)->{if(error!=null)logger.log(Level.SEVERE,"Nie wczytano ustawień /ac tpa. Prośby /tpa działają normalnie.",error);});
    }
    public TeleportRequestState state(){return state;}
    @Override public boolean closed(){return state.closed();}
    @Override public CompletableFuture<Void> close(boolean closed){
        return change(now->{StateChanges.requireChange(now.closed()==closed,closed?"Prośby /tpa graczy są już wyłączone.":"Prośby /tpa graczy są już włączone.");return now.withClosed(closed);});
    }
    @Override public Map<UUID,String> blocked(){var out=new LinkedHashMap<UUID,String>();state.blocked().forEach((id,name)->out.put(UUID.fromString(id),name));return out;}
    @Override public CompletableFuture<Void> block(UUID player,String name,boolean blocked){
        return change(now->{StateChanges.requireChange(now.blocked(player)==blocked,blocked?name+" ma już wyłączone /tpa.":name+" ma już włączone /tpa.");return now.withBlocked(player,name,blocked);});
    }
    private CompletableFuture<Void> change(UnaryOperator<TeleportRequestState> modify){
        if(closing)return CompletableFuture.failedFuture(new IllegalStateException("Moduł /tpa został wyłączony."));
        return ready.thenCompose(loaded->store.updateCommitted(modify)).thenRun(()->state=store.get());
    }
    @Override public void close(){closing=true;store.close();}
}
