package pl.lokos.core.moderation;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyManager;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Recoverable post-payment processing, including payments committed immediately before a restart. */
public final class PaidUnbanService implements AutoCloseable {
    private final JavaPlugin plugin;private final EconomyManager economy;private final ModerationService moderation;
    private final PaidUnbanRepository repository;private final BukkitTask task;
    private boolean busy,closed;private long retryAt;
    public PaidUnbanService(JavaPlugin plugin,DatabaseExecutor db,EconomyManager economy,ModerationService moderation){
        this.plugin=plugin;this.economy=economy;this.moderation=moderation;repository=new PaidUnbanRepository(db);
        task=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,20,20);
    }
    private void main(Runnable action){if(!closed&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{if(!closed)action.run();});}
    private void tick(){
        if(closed||busy||System.currentTimeMillis()<retryAt||!economy.ready().isDone()||economy.ready().isCompletedExceptionally())return;
        busy=true;repository.pending().whenComplete((payments,error)->main(()->{
            if(error!=null){failed(error);return;}
            CompletableFuture<Void> chain=CompletableFuture.completedFuture(null);
            // Capture connection addresses only on the Paper thread; no Bukkit objects enter the SQL hook.
            Map<UUID,String> addresses=new HashMap<>();
            for(var payment:payments){Player p=Bukkit.getPlayer(payment.player());if(p!=null&&p.getAddress()!=null&&p.getAddress().getAddress()!=null)
                addresses.put(payment.player(),p.getAddress().getAddress().getHostAddress());}
            for(var payment:payments)chain=chain.thenCompose(v->economy.redeemPaidUnban(payment,addresses.get(payment.player())).thenAccept(changed->{
                if(changed)moderation.paidUnbanCommitted(payment.player());
            }));
            chain.whenComplete((v,failure)->main(()->{if(failure!=null)failed(failure);else busy=false;}));
        }));
    }
    private void failed(Throwable error){busy=false;retryAt=System.currentTimeMillis()+5000;
        plugin.getLogger().log(java.util.logging.Level.WARNING,"Nie zakończono rozliczenia unbana; trwałe pokwitowanie zostaje do ponowienia.",error);}
    @Override public void close(){closed=true;task.cancel();}
}
