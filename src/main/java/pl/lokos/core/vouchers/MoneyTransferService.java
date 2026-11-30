package pl.lokos.core.vouchers;

import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.economy.EconomyManager.Currency;
import pl.lokos.core.helpers.Messages;

/** /przelej: przelew pieniędzy survivalu (MONEY) między graczami, z dziennikiem w core_transfers. */
public final class MoneyTransferService {
    public static final long MIN_CENTS=1_00L,MAX_CENTS=1_000_000_00L;
    private final JavaPlugin plugin;
    private final VoucherRepository repo;
    private final EconomyManager economy;
    private final java.util.Set<UUID> busy=java.util.concurrent.ConcurrentHashMap.newKeySet();

    public MoneyTransferService(JavaPlugin plugin,VoucherRepository repo,EconomyManager economy){
        this.plugin=plugin;this.repo=repo;this.economy=economy;
    }
    /** Kwota z "12", "12.5", "12,50" w groszach, albo -1 gdy niepoprawna. */
    public static long parseCents(String raw){
        if(raw==null)return -1;
        String s=raw.strip().replace(',','.');
        if(!s.matches("\\d{1,9}(\\.\\d{1,2})?"))return -1;
        String[] p=s.split("\\.");
        long whole=Long.parseLong(p[0]);
        long frac=p.length==1?0:Long.parseLong((p[1]+"0").substring(0,2));
        return whole*100+frac;
    }
    public void start(){
        repo.pendingTransfers().thenAccept(list->{
            for(var t:list)run(t,null);
        }).exceptionally(e->{plugin.getLogger().log(Level.WARNING,"Transfer recovery failed",e);return null;});
    }
    public void transfer(Player from,String targetName,long cents){
        if(cents<MIN_CENTS||cents>MAX_CENTS){
            Messages.error(from,"Kwota musi być od 1 do 1 000 000.");return;
        }
        UUID target=economy.resolveKnown(targetName);
        if(target==null){Messages.error(from,"Nie znam gracza "+targetName+".");return;}
        if(target.equals(from.getUniqueId())){Messages.error(from,"Nie możesz przelać sobie.");return;}
        if(!busy.add(from.getUniqueId())){Messages.info(from,"Poprzedni przelew jeszcze trwa.");return;}
        if(economy.money(from.getUniqueId())<cents){
            busy.remove(from.getUniqueId());Messages.error(from,"Masz za mało pieniędzy.");return;
        }
        UUID id=UUID.randomUUID();
        repo.createTransfer(id,from.getUniqueId(),target,cents).whenComplete((ok,e)->{
            if(e!=null||!Boolean.TRUE.equals(ok)){
                busy.remove(from.getUniqueId());
                Bukkit.getScheduler().runTask(plugin,()->Messages.error(from,"Nie udało się zapisać przelewu."));
                return;
            }
            run(new VoucherRepository.Transfer(id,from.getUniqueId(),target,cents),from);
        });
    }
    private void run(VoucherRepository.Transfer t,Player sender){
        String fromName=sender!=null?sender.getName():economy.knownName(t.from());
        String toName=economy.knownName(t.to());
        CompletableFuture<?> out;
        try{out=economy.change(t.from(),fromName,Currency.MONEY,-t.cents(),false,"transfer:"+t.id()+":out","TRANSFER");}
        catch(RuntimeException e){out=CompletableFuture.failedFuture(e);}
        out.whenComplete((r1,e1)->{
            if(e1!=null){
                if(business(e1)){
                    repo.finishTransfer(t.id(),"FAILED");
                    release(t,sender,"Masz za mało pieniędzy.");
                }else{
                    plugin.getLogger().log(Level.SEVERE,"Transfer debit failed, stays PENDING: "+t.id(),e1);
                    release(t,sender,"Przelew się opóźnił, dokończy się automatycznie. Nic nie tracisz.");
                }
                return;
            }
            CompletableFuture<?> in;
            try{in=economy.change(t.to(),toName,Currency.MONEY,t.cents(),false,"transfer:"+t.id()+":in","TRANSFER");}
            catch(RuntimeException e){in=CompletableFuture.failedFuture(e);}
            in.whenComplete((r2,e2)->{
                if(e2==null){
                    repo.finishTransfer(t.id(),"DONE");
                    Bukkit.getScheduler().runTask(plugin,()->{
                        release(t,sender,"Przelano "+VoucherItems.money(t.cents())+" $ graczowi "+toName+".");
                        Player to=Bukkit.getPlayer(t.to());
                        if(to!=null)Messages.success(to,fromName+" przelał Ci "+VoucherItems.money(t.cents())+" $.");
                    });
                }else if(business(e2)){
                    // The recipient cannot take it: refund first, and only then tell the sender what happened.
                    CompletableFuture<?> refund;
                    try{refund=economy.change(t.from(),fromName,Currency.MONEY,t.cents(),false,"transfer:"+t.id()+":refund","TRANSFER");}
                    catch(RuntimeException e){refund=CompletableFuture.failedFuture(e);}
                    refund.whenComplete((r3,e3)->{
                        if(e3==null){
                            repo.finishTransfer(t.id(),"FAILED");
                            release(t,sender,"Konto odbiorcy nie może przyjąć tej kwoty. Pieniądze wróciły na Twoje konto.");
                        }else{
                            // Stays PENDING: the idempotent refund is retried automatically at the next start.
                            plugin.getLogger().log(Level.SEVERE,"Transfer refund failed, stays PENDING: "+t.id(),e3);
                            release(t,sender,"Konto odbiorcy nie może przyjąć tej kwoty. Zwrot się opóźnił i dokończy się automatycznie; nic nie tracisz.");
                        }
                    });
                }else{
                    plugin.getLogger().log(Level.SEVERE,"Transfer credit failed, stays PENDING: "+t.id(),e2);
                    release(t,sender,"Przelew się opóźnił, dokończy się automatycznie.");
                }
            });
        });
    }
    private void release(VoucherRepository.Transfer t,Player sender,String message){
        busy.remove(t.from());
        if(sender!=null)Bukkit.getScheduler().runTask(plugin,()->{
            if(sender.isOnline())Messages.info(sender,message);
        });
    }
    private static boolean business(Throwable e){
        Throwable c=e;
        while(c instanceof CompletionException&&c.getCause()!=null)c=c.getCause();
        return c instanceof IllegalArgumentException;
    }
    public static String usage(){return "/przelej <nick> <kwota>";}
    public static String normalize(String name){return name==null?"":name.toLowerCase(Locale.ROOT);}
}
