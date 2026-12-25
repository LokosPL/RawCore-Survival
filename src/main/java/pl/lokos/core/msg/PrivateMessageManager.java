package pl.lokos.core.msg;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.StateChanges;
import pl.lokos.core.events.StateFile;
import pl.lokos.core.database.DatabaseExecutor;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.UnaryOperator;
import java.util.function.Predicate;

/** Bez SQL i operacji plikowych na main thread po uruchomieniu serwera. */
public final class PrivateMessageManager implements AutoCloseable {
    /** Internal module settings/state; not a standalone configuration file. */
    public static final class Settings {
    private boolean enabled = true;
    private int cooldownMillis = 1500;
    private int maxLength = 240;
    private boolean protectAdminRanks = true;

    public boolean enabled(){return enabled;}
    public int cooldownMillis(){return cooldownMillis;}
    public int maxLength(){return maxLength;}
    public boolean protectAdminRanks(){return protectAdminRanks;}
    public void validate(){
        if(cooldownMillis<0 || cooldownMillis>60000)
            throw new IllegalArgumentException("Ustawienia MSG: cooldownMillis musi być w zakresie 0-60000.");
        if(maxLength<1 || maxLength>1024)
            throw new IllegalArgumentException("Ustawienia MSG: maxLength musi być w zakresie 1-1024.");
    }

    }

    private static final Gson GSON=new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private final JavaPlugin plugin;
    private volatile Settings config;
    private volatile PrivateMessageState state;
    private final StateFile<PrivateMessageState> sqlState;
    private final CompletableFuture<Void> sqlReady;
    private final Map<UUID,UUID> lastPartner=new HashMap<>();
    private final Map<UUID,Long> lastSent=new HashMap<>();
    private volatile boolean closing;
    private Predicate<UUID> loginBlocked=id->false;
    private volatile Predicate<UUID> staffChecking=id->false;
    public void setStaffChecking(Predicate<UUID> checking){
        staffChecking=checking==null?id->false:checking;
    }
    public boolean staffChecking(UUID player){return staffChecking.test(player);}


    public PrivateMessageManager(JavaPlugin plugin,Path folder,DatabaseExecutor database) throws IOException {
        this.plugin=plugin;
        StateFile<PrivateMessageState> saved=null;
        try {
            config=new Settings();
            config.validate();
            java.util.Objects.requireNonNull(database,"Stan Core wymaga SQL");

                saved=new StateFile<>(folder,"PrivateMessagesState.json",PrivateMessageState.class,
                        PrivateMessageState::new,PrivateMessageState::validate,database);
                state=saved.get();
                StateFile<PrivateMessageState> store=saved;
                sqlReady=store.ready().thenRun(()->state=store.get());

        }catch(IOException|RuntimeException failure){
            if(saved!=null)saved.close();
throw failure;
        }
        sqlState=saved;
    }
    public CompletableFuture<Void> ready(){return sqlReady;}
    public Settings config(){return config;}
    public PrivateMessageState state(){return state;}
    public void setLoginBlocked(Predicate<UUID> blocked){
        loginBlocked=blocked==null?id->false:blocked;
    }
    public boolean loginBlocked(UUID uuid){return loginBlocked.test(uuid);}

    public UUID partner(UUID uuid){return lastPartner.get(uuid);}
    public long lastSent(UUID uuid){return lastSent.getOrDefault(uuid,0L);}
    public void delivered(UUID sender,UUID receiver,long at){
        lastPartner.put(sender,receiver);lastPartner.put(receiver,sender);
        lastSent.put(sender,at);
    }
    public void leave(UUID uuid){
        lastPartner.remove(uuid);
        lastPartner.entrySet().removeIf(e->e.getValue().equals(uuid));
        lastSent.remove(uuid);
    }
    public synchronized CompletableFuture<Void> disable(UUID uuid,boolean disable){
        return mutate(s->{
            StateChanges.requireChange(s.disabled(uuid)==disable,
                    disable?"Prywatne wiadomości są już wyłączone.":"Prywatne wiadomości są już włączone.");
            return s.withDisabled(uuid,disable);
        });
    }
    /** /ac msg: written to SQL like every other setting, so it holds after a restart. */
    public final pl.lokos.core.commands.mod.PrivateMessageSwitch staffSwitch=new pl.lokos.core.commands.mod.PrivateMessageSwitch(){
        @Override public boolean closed(){return state.closed();}
        @Override public CompletableFuture<Void> close(boolean closed){
            return mutate(s->{
                StateChanges.requireChange(s.closed()==closed,
                        closed?"Prywatne wiadomości graczy są już wyłączone.":"Prywatne wiadomości graczy są już włączone.");
                return s.withClosed(closed);
            });
        }
        @Override public Map<UUID,String> blocked(){
            var out=new LinkedHashMap<UUID,String>();
            state.blocked().forEach((id,name)->out.put(UUID.fromString(id),name));
            return out;
        }
        @Override public CompletableFuture<Void> block(UUID player,String name,boolean blocked){
            return mutate(s->{
                StateChanges.requireChange(s.blocked(player)==blocked,
                        blocked?name+" ma już wyłączone prywatne wiadomości.":name+" ma już włączone prywatne wiadomości.");
                return s.withBlocked(player,name,blocked);
            });
        }
    };
    /** Switches the chimes of /msg and /r (the message itself is still delivered). */
    public synchronized CompletableFuture<Void> quiet(UUID uuid,boolean quiet){
        return mutate(s->{
            StateChanges.requireChange(s.quiet(uuid)==quiet,
                    quiet?"Dźwięki prywatnych wiadomości są już wyłączone.":"Dźwięki prywatnych wiadomości są już włączone.");
            return s.withQuiet(uuid,quiet);
        });
    }
    public synchronized CompletableFuture<Void> ignore(UUID owner,UUID target,String name,boolean ignored){
        return mutate(s->{
            StateChanges.requireChange(s.ignores(owner,target)==ignored,
                    ignored?"Już ignorujesz wiadomości od "+name+".":"Nie ignorujesz wiadomości od "+name+".");
            return s.withIgnore(owner,target,name,ignored);
        });
    }
    private synchronized CompletableFuture<Void> mutate(UnaryOperator<PrivateMessageState> modify){
        if(closing)return CompletableFuture.failedFuture(new IllegalStateException("Moduł MSG został wyłączony."));
        return sqlReady.thenCompose(v->sqlState.updateCommitted(modify))
                .thenRun(()->state=sqlState.get());
    }

    @Override public synchronized void close(){
        closing=true;
        if(sqlState!=null)sqlState.close();
    }
}
