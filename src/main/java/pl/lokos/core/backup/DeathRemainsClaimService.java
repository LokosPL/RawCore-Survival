package pl.lokos.core.backup;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.config.GeneralConfig;
import pl.lokos.core.helpers.Messages;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * Opt-in, owner-only claim of an ALREADY-ESCROWED death inventory.
 *
 * Safety tradeoff: reserve and lock in SQL BEFORE touching items. An interrupted
 * reservation NEVER auto-reissues anything; staff must inspect the death ID,
 * local escrow file and the player's saved inventory. This favors no dupes
 * over automatic recovery after a power cut.
 */
public final class DeathRemainsClaimService {
    private final JavaPlugin plugin;
    private final DeathRecordRepository history;
    private final DeathEscrowReceipt escrow;
    private final DeathRemainsClaimRepository repository;
    private final Set<UUID> inFlight=new HashSet<>();
    /** Fail closed after restart until SQL reserved/delivered heads are
     * reconciled with their transient GUI StateFile definitions.
     */
    private volatile boolean initialClaimsReconciled;
    private Predicate<UUID> authenticated=id->false;
    private java.util.function.Consumer<UUID> settled=ignored->{};
    private java.util.function.Consumer<Set<UUID>> settledBatch=
            deaths->deaths.forEach(settled);

    public DeathRemainsClaimService(JavaPlugin plugin,DeathRecordRepository history,
                                    DeathEscrowReceipt escrow,
                                    DeathRemainsClaimRepository repository){
        this.plugin=Objects.requireNonNull(plugin);
        this.history=Objects.requireNonNull(history);
        this.escrow=Objects.requireNonNull(escrow);
        this.repository=Objects.requireNonNull(repository);
    }

    public void setAuthenticated(Predicate<UUID> predicate){
        authenticated=Objects.requireNonNull(predicate);
    }
    public void onSettled(java.util.function.Consumer<UUID> callback){
        settled=Objects.requireNonNull(callback);
    }
    public void onSettledBatch(java.util.function.Consumer<Set<UUID>> callback){
        settledBatch=Objects.requireNonNull(callback);
    }
    /** The existing escrow feature defaults to OFF. No silent opt-in. */
    public boolean enabled(){
        return GeneralConfig.active().backupEscrowDropCapture();
    }
    public boolean canOffer(UUID claimant,DeathRemainsService.Remains remains){
        return initialClaimsReconciled && remains!=null
                && DeathRemainsClaimPolicy.allowed(enabled(),
                remains.escrowed(),remains.keepInventory(),remains.owner(),claimant,
                remains.expires(),System.currentTimeMillis());
    }
    private void main(Runnable runnable){
        if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,runnable);
    }
    private boolean valid(Player player,DeathRemainsService.Remains remains){
        if(!plugin.isEnabled()||!player.isOnline()||player.isDead()
                ||!authenticated.test(player.getUniqueId())
                ||!canOffer(player.getUniqueId(),remains))return false;
        Location at=player.getLocation();
        return at.getWorld()!=null && at.getWorld().getUID().equals(remains.world())
                &&at.distanceSquared(remains.point(at.getWorld()))<=49.0;
    }
    private static boolean empty(ItemStack[] contents){
        for(ItemStack stack:contents)
            if(stack!=null&&!stack.getType().isAir())return false;
        return true;
    }
    private static boolean inventoryEmpty(Player player){
        var inv=player.getInventory();
        var cursor=player.getItemOnCursor();
        return DeathRemainsClaimPolicy.inventoryEmpty(
                empty(inv.getStorageContents()),empty(inv.getArmorContents()),
                empty(inv.getExtraContents()),cursor==null||cursor.getType().isAir());
    }
    private static ItemStack[][] snapshotItems(DeathInventoryCodec.View view,
                                               PlayerInventory current)throws IOException{
        if(view.sections().size()!=3||view.sections().get(0).size()!=36
                ||view.sections().get(1).size()!=4
                ||view.sections().get(2).size()!=current.getExtraContents().length
                ||view.selectedHotbarSlot()<0||view.selectedHotbarSlot()>8
                ||!view.unreadableSlots().isEmpty())
            throw new IOException("Nieobsługiwany układ starego ekwipunku: sekcje "
                    +view.sections().stream().map(List::size).toList()+", offhand teraz "+current.getExtraContents().length
                    +", nieczytelne sloty "+view.unreadableSlots());
        ItemStack[][] groups=new ItemStack[3][];
        for(int group=0;group<3;group++){
            List<ItemStack> source=view.sections().get(group);
            groups[group]=new ItemStack[source.size()];
            for(int i=0;i<source.size();i++)
                groups[group][i]=source.get(i)==null?null:source.get(i).clone();
        }
        return groups;
    }
    private void manualReview(UUID death,String cause,Throwable error){
        plugin.getLogger().log(Level.SEVERE,
                "DEATH REMAINS CLAIM HELD (NO AUTO-RETRY): death="+death
                +" reason="+cause+". Check SQL REMAINS_RESERVED, "
                +"core_death_restore_audit, backup-escrow and the player's inventory.",error);
    }
    public void claim(Player player,DeathRemainsService.Remains remains){
        Objects.requireNonNull(player);
        if(!valid(player,remains)){
            Messages.error(player,"Odbiór możliwy tylko dla właściciela aktywnego depozytu.");
            return;
        }
        UUID claimant=player.getUniqueId(),death=remains.death();
        if(!inFlight.add(claimant)){
            Messages.info(player,"Odbiór jest już przetwarzany.");return;
        }
        history.inventory(death,claimant).whenComplete((bytes,fetchError)->main(()->{
            if(fetchError!=null||bytes==null||!valid(player,remains)){
                inFlight.remove(claimant);
                Messages.error(player,"Depozyt niedostępny lub wygasł; nie wydano przedmiotów.");
                return;
            }
            final DeathInventoryCodec.View view;
            final ItemStack[][] items;
            final byte[] before,after;
            try {
                view=DeathInventoryCodec.read(bytes);
                items=snapshotItems(view,player.getInventory());
                if(!inventoryEmpty(player)){
                    inFlight.remove(claimant);
                    Messages.error(player,"Aby odebrać cały depozyt, opróżnij ekwipunek, "
                            +"zbroję, drugą rękę oraz kursor.");
                    return;
                }
                // Disk receipt MUST match the exact SQL snapshot before reserving.
                if(!escrow.matches(death,claimant,bytes)){
                    inFlight.remove(claimant);
                    Messages.error(player,"Depozyt nie ma zgodnego potwierdzenia na dysku.");
                    return;
                }
                before=BackupInventorySeal.capture(player);
                after=BackupInventorySeal.fingerprint(items,view.selectedHotbarSlot(),null);
            }catch(IOException|RuntimeException invalid){
                inFlight.remove(claimant);
                Messages.error(player,"Nie można zweryfikować całego depozytu ("+BackupRestoreService.reason(invalid)+").");
                plugin.getLogger().log(Level.WARNING,"Death head claim preflight "+death,invalid);
                return;
            }
            // A SQL reservation is a one-way barrier to any further auto-grant.
            repository.reserve(death,claimant,System.currentTimeMillis())
                    .whenComplete((reserved,reserveError)->main(()->{
                        if(reserveError!=null||!Boolean.TRUE.equals(reserved)){
                            inFlight.remove(claimant);
                            Messages.error(player,"Depozyt zarezerwowany wcześniej "
                                    +"lub trwa przywracanie backupu. Nie wydano rzeczy.");
                            if(reserveError!=null)
                                plugin.getLogger().log(Level.WARNING,
                                        "Death head claim reservation "+death,reserveError);
                            return;
                        }
                        // Hide this head after SQL custody was consumed; never
                        // offer a second player a stale view as claimable.
                        settled.accept(death);
                        if(!valid(player,remains)||!inventoryEmpty(player)
                                ||!BackupInventorySeal.matches(player,before)){
                            inFlight.remove(claimant);
                            manualReview(death,"Player changed after SQL reservation",null);
                            Messages.error(player,"Operację zablokowano do ręcznego "
                                    +"rozliczenia; nie wydano rzeczy.");
                            return;
                        }
                        try {
                            // Move the durable receipt BEFORE touching the live inventory.
                            escrow.claimed(death);
                            PlayerInventory destination=player.getInventory();
                            destination.setStorageContents(items[0]);
                            destination.setArmorContents(items[1]);
                            destination.setExtraContents(items[2]);
                            destination.setHeldItemSlot(view.selectedHotbarSlot());
                            player.updateInventory();
                            if(!BackupInventorySeal.matches(player,after))
                                throw new IOException("Claim inventory verification mismatch");
                            player.saveData();
                        }catch(IOException|RuntimeException failed){
                            inFlight.remove(claimant);
                            manualReview(death,"Inventory or local receipt application failed",failed);
                            Messages.error(player,"Odbiór wymaga sprawdzenia przez administrację. "
                                    +"Nie próbuj odbierać ponownie.");
                            return;
                        }
                        repository.complete(death,claimant,System.currentTimeMillis())
                                .whenComplete((completed,completeError)->main(()->{
                                    inFlight.remove(claimant);
                                    if(completeError!=null||!Boolean.TRUE.equals(completed)){
                                        manualReview(death,"Inventory applied; SQL finalization failed",completeError);
                                        Messages.error(player,"Przedmioty zapisano, ale audyt "
                                                +"wymaga rozliczenia przez administrację.");
                                        return;
                                    }
                                    Messages.success(player,"Odebrano depozyt po śmierci. "
                                            +"Operację zapisano w SQL.");
                                }));
                    }));
        }));
    }

    /** After SQL recovery, clear any stale head from a previous reservation.
     * Only affects the presentation StateFile, never the escrow receipt.
     */
    public void reconcileDisplayedHeads(){
        repository.settledRecent(System.currentTimeMillis()).whenComplete((deaths,error)->{
            if(error!=null){
                plugin.getLogger().log(Level.WARNING,
                        "Nie udało się odświeżyć zarezerwowanych główek",error);
                return;
            }
            main(()->{
                // Suppress all reserved/delivered UUIDs before allowing a
                // single new owner claim to be offered after restart.
                settledBatch.accept(deaths);
                initialClaimsReconciled=true;
            });
        });
    }
    public void warnUnresolved(){
        repository.unresolvedCount().whenComplete((count,error)->{
            if(error!=null){
                plugin.getLogger().log(Level.WARNING,
                        "Nie można sprawdzić rezerwacji główek w SQL",error);
            }else if(count!=null&&count>0){
                plugin.getLogger().severe("DEATH REMAINS: "+count
                        +" nierozliczonych REMAINS_RESERVED. "
                        +"Nie uruchamiaj ponownego wydawania; sprawdź SQL i depozyty.");
            }
        });
    }
}
