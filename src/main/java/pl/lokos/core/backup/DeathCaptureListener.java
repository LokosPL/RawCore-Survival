package pl.lokos.core.backup;

import org.bukkit.entity.Player;
import org.bukkit.Location;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.*;
import java.util.*;
import java.util.logging.Level;
import java.util.zip.GZIPOutputStream;

/**
 * Captures the complete pre-drop inventory at LOWEST, then records final death metadata.
 * Every ordinary snapshot has a durable local outbox and audited admin restore support.
 * Optional escrow changes normal drop behavior only after exact item reconciliation.
 */
public final class DeathCaptureListener implements Listener {
    private final JavaPlugin plugin;
    private final DeathRecordRepository repository;
    private final DeathEscrowReceipt escrow;
    public record Skin(String texture,String signature) {
        public Skin {
            if(texture!=null&&(texture.isBlank()||texture.length()>8192)
                    ||signature!=null&&signature.length()>8192)
                throw new IllegalArgumentException("Invalid death skin texture");
        }
    }
    public record Committed(DeathRecordRepository.Capture capture,Location at,
                            boolean escrowed,Skin skin,DeathHeadReason reason){}
    /** The head's place, or the raw death point together with the reason why there is no head. */
    public record Position(Location point,DeathHeadReason reason){
        public boolean renderable(){return reason==DeathHeadReason.GLOWKA;}
        Position because(DeathHeadReason why){return new Position(point,why);}
    }
    private java.util.function.BiFunction<UUID,Location,Position> headPlacement=(player,at)->new Position(at.clone(),DeathHeadReason.GLOWKA);
    private java.util.function.BiConsumer<Player,String> emptyKillTitle=(player,nickname)->{};
    public void setHeadPlacement(java.util.function.BiFunction<UUID,Location,Position> placement){
        headPlacement=Objects.requireNonNull(placement);
    }
    /** Heads that hold the dropped items (anyone may take them); null keeps ordinary ground drops. */
    private DeathLootService loot;
    public void setLoot(DeathLootService value){loot=value;}
    public void setEmptyKillTitle(java.util.function.BiConsumer<Player,String> action){
        emptyKillTitle=Objects.requireNonNull(action);
    }
    private static Skin captureSkin(Player player){
        try {
            var profile=player.getPlayerProfile();
            if(profile==null)return new Skin(null,null);
            for(var property:profile.getProperties()){
                if(property!=null&&"textures".equals(property.getName())
                        &&property.getValue()!=null&&!property.getValue().isBlank()
                        &&property.getValue().length()<=8192
                        &&(property.getSignature()==null||property.getSignature().length()<=8192))
                    return new Skin(property.getValue(),property.getSignature());
            }
        }catch(RuntimeException failure){pl.lokos.core.diagnostics.ErrorReport.report(DeathCaptureListener.class,"odczyt skina do głowy po śmierci",failure);}
        return new Skin(null,null);
    }
    private java.util.function.Consumer<Committed> committed=unused->{};
    public void setCommitted(java.util.function.Consumer<Committed> callback){
        committed=Objects.requireNonNull(callback);
    }
    private void published(DeathRecordRepository.Capture capture,Position position,
                           boolean escrowed,Skin skin){
        Location copy=position.point().clone();
        if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,
                ()->committed.accept(new Committed(capture,copy,escrowed,skin,
                        position.reason())));
    }
    private static final int MAX_SNAPSHOT_BYTES=16*1024*1024;
    private record Pending(DeathRecordRepository.Capture record,
                           DeathEscrowReceipt.Prepared prepared,
                           List<ItemStack> originalDrops,Position position,Skin skin){}
    private final Map<UUID,Pending> pending=new HashMap<>();

    public DeathCaptureListener(JavaPlugin plugin,DeathRecordRepository repository){
        this(plugin,repository,null);
    }
    public DeathCaptureListener(JavaPlugin plugin,DeathRecordRepository repository,
                                DeathEscrowReceipt escrow){
        this.plugin=Objects.requireNonNull(plugin);
        this.repository=Objects.requireNonNull(repository);
        this.escrow=escrow;
    }
    private static int slots(ItemStack[] contents){
        int n=0;
        for(ItemStack item:contents)
            if(item!=null&&!item.getType().isAir())n++;
        return n;
    }
    private static byte[] snapshot(PlayerInventory inventory)throws IOException{
        ItemStack[][] sections={
                inventory.getStorageContents().clone(),
                inventory.getArmorContents().clone(),
                inventory.getExtraContents().clone()
        };
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(DataOutputStream out=new DataOutputStream(new GZIPOutputStream(bytes))){
            out.writeInt(0x43534231);
            out.writeInt(inventory.getHeldItemSlot());
            out.writeInt(sections.length);
            for(ItemStack[] section:sections){
                out.writeInt(section.length);
                for(ItemStack item:section){
                    if(item==null||item.getType().isAir()){
                        out.writeInt(0);continue;
                    }
                    byte[] serialized=item.clone().serializeAsBytes();
                    if(serialized.length==0||serialized.length>MAX_SNAPSHOT_BYTES)
                        throw new IOException("Invalid serialized item length");
                    out.writeInt(serialized.length);out.write(serialized);
                    if(bytes.size()>MAX_SNAPSHOT_BYTES)
                        throw new IOException("Death snapshot too large");
                }
            }
        }
        if(bytes.size()>MAX_SNAPSHOT_BYTES)
            throw new IOException("Death snapshot too large");
        return bytes.toByteArray();
    }
    private static byte[] safeSnapshot(PlayerInventory inventory){
        try{return snapshot(inventory);}
        catch(IOException|RuntimeException invalid){
            // Pusty zapis później wyświetla się jako "nieczytelny": zostaw w logu prawdziwą przyczynę.
            Bukkit.getLogger().log(java.util.logging.Level.WARNING,
                    "BACKUP: nie udało się zapisać ekwipunku przy zgonie gracza (zapis będzie pusty): "+invalid,invalid);
            return new byte[0];
        }
    }
    private void recordReadOnly(DeathRecordRepository.Capture capture,Position position,Skin skin){
        if(escrow!=null)try{escrow.history(capture);}catch(IOException failure){
            plugin.getLogger().log(Level.SEVERE,"Death history disk outbox failed "+capture.id(),failure);
        }
        confirm("Death history SQL failed "+capture.id(),0,()->repository.record(capture).thenApply(id->null),
                ok->published(capture,ok?position:position.because(DeathHeadReason.SQL),false,skin));
    }
    private static final long[] SQL_RETRY_TICKS={20,60,120,1200,2400,6000,12000};
    private static final int SQL_QUICK_TRIES=3;
    /**
     * Repeats an SQL write that is safe to repeat. The result is reported once: as soon as SQL confirms, or as failed
     * after the quick tries, so the player never waits for a broken database. Slow tries go on in the background.
     */
    private void confirm(String problem,int attempt,java.util.function.Supplier<java.util.concurrent.CompletableFuture<Void>> write,
                         java.util.function.Consumer<Boolean> report){
        write.get().whenComplete((done,error)->{
            if(error==null){if(attempt<=SQL_QUICK_TRIES)report.accept(true);return;}
            plugin.getLogger().log(attempt==0?Level.SEVERE:Level.WARNING,problem+" (próba "+(attempt+1)+")",error);
            if(attempt==SQL_QUICK_TRIES)report.accept(false);
            if(attempt<SQL_RETRY_TICKS.length&&plugin.isEnabled())Bukkit.getScheduler().runTaskLater(plugin,
                    ()->confirm(problem,attempt+1,write,report),SQL_RETRY_TICKS[attempt]);
        });
    }

    private record Early(byte[] bytes,int slots){}
    private final Map<UUID,Early> early=new HashMap<>();
    @EventHandler(priority=EventPriority.LOWEST)
    public void beforeDeath(PlayerDeathEvent event){
        PlayerInventory inv=event.getEntity().getInventory();
        try{early.put(event.getEntity().getUniqueId(),new Early(snapshot(inv),
                slots(inv.getStorageContents())+slots(inv.getArmorContents())+slots(inv.getExtraContents())));}
        catch(IOException|RuntimeException failure){plugin.getLogger().log(Level.SEVERE,"Early death capture failed",failure);}
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void recordDeath(PlayerDeathEvent event){
        if(!plugin.isEnabled())return;
        Player player=event.getEntity();
        PlayerInventory inventory=player.getInventory();
        ItemStack[] storage=inventory.getStorageContents().clone();
        ItemStack[] armor=inventory.getArmorContents().clone();
        ItemStack[] extra=inventory.getExtraContents().clone();
        final byte[] serialized;
        Early first=early.remove(player.getUniqueId());
        try{serialized=first==null?snapshot(inventory):first.bytes();}
        catch(Exception error){
            plugin.getLogger().log(Level.SEVERE,"Death backup serialization failed",error);
            return;
        }
        EntityDamageEvent damage=player.getLastDamageCause();
        String cause=damage==null?"UNKNOWN":damage.getCause().name();
        Player killer=player.getKiller();
        var where=player.getLocation();
        // This is on the death event main thread, NOT the async SQL callback.
        // Never query Bukkit blocks or load chunks from a database worker.
        Position position=headPlacement.apply(player.getUniqueId(),where.clone());
        Skin skin=captureSkin(player);
        var capture=new DeathRecordRepository.Capture(UUID.randomUUID(),
                player.getUniqueId(),player.getName(),System.currentTimeMillis(),
                where.getWorld().getUID(),where.getWorld().getName(),
                where.getBlockX(),where.getBlockY(),where.getBlockZ(),cause,
                killer==null?null:"PLAYER",killer==null?null:killer.getName(),
                event.getKeepInventory(),first==null?slots(storage)+slots(armor)+slots(extra):first.slots(),
                serialized);
        ItemStack cursor=player.getItemOnCursor();
        boolean inventoryEmpty=DeathRemainsClaimPolicy.inventoryEmpty(
                slots(storage)==0,slots(armor)==0,slots(extra)==0,
                cursor==null||cursor.getType().isAir());
        if(DeathRemainsEmptyPolicy.visualLightning(capture.itemSlots())&&inventoryEmpty){
            // Cosmetic only: never use strikeLightning, which can hurt or burn.
            where.getWorld().strikeLightningEffect(where);
            if(DeathRemainsEmptyPolicy.killerTitle(capture.itemSlots(),killer!=null)
                    &&killer.isOnline())
                emptyKillTitle.accept(killer,player.getName());
        }
        // Empty inventories are never escrowed: no head, no stranded zero-slot lease.
        if(!DeathRemainsEmptyPolicy.createHead(capture.itemSlots())){
            recordReadOnly(capture,position,skin);
            return;
        }
        // A death with no head is collected by its owner at spawn (DeathPickupService), in every world.
        // Reserve its drops in the EXISTING disk+SQL escrow even if ordinary
        // on-ground escrow is disabled. Never mint a second copy of dropped items.
        boolean needsFallback=!position.renderable();
        if(escrow==null||(!pl.lokos.core.config.GeneralConfig.active().backupEscrowDropCapture()
                &&!needsFallback)||
                event.getKeepInventory()||
                !java.util.Arrays.equals(serialized,safeSnapshot(inventory))||
                !DeathEscrowReceipt.allDropsMatch(storage,armor,extra,event.getDrops())){
            // Not escrowed: the drops go into the head instead of the ground, where any player can take them.
            DeathLootService heads=loot;
            // No place for a head: they wait in the same store for the private pickup at spawn.
            if(heads!=null&&!event.getKeepInventory()&&!event.getDrops().isEmpty()){
                try{
                    long expires=position.renderable()?DeathRemainsWindow.expiresAt(capture.occurredAt())
                            :capture.occurredAt()+DeathRemainsWindow.PICKUP_MILLIS;
                    if(heads.capture(capture.id(),player,position.point(),new ArrayList<>(event.getDrops()),expires))
                        event.getDrops().clear();
                }catch(RuntimeException failure){
                    plugin.getLogger().log(Level.WARNING,"Łup z głowy niedostępny, zostają zwykłe dropy "+capture.id(),failure);
                }
            }
            recordReadOnly(capture,position,skin);
            return;
        }
        DeathEscrowReceipt.Prepared file;
        try{file=escrow.prepare(capture);}
        catch(IOException unsafe){
            plugin.getLogger().log(Level.WARNING,
                    "Escrow staging failed, regular death drops preserved.",unsafe);
            recordReadOnly(capture,position,skin);return;
        }
        // Only these exactly reconciled drops are now owned by Core's vault.
        List<ItemStack> originals=event.getDrops().stream()
                .map(ItemStack::clone).toList();
        event.getDrops().clear();
        pending.put(player.getUniqueId(),new Pending(capture,file,originals,position,skin));
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void finishCapture(PlayerDeathEvent event){
        Pending p=pending.remove(event.getEntity().getUniqueId());
        if(p==null)return;
        if(event.getKeepInventory()||!event.getDrops().isEmpty()){
            // Another plugin modified the drop decision after escrow staging.
            // Restore the ORIGINAL set, not an empty or partially modified
            // death list; the ordinary snapshot remains available for explicit admin rollback.
            if(!event.getKeepInventory()){
                event.getDrops().clear();
                p.originalDrops().forEach(item->event.getDrops().add(item.clone()));
            }
            escrow.discard(p.prepared());
            recordReadOnly(p.record(),p.position(),p.skin());
            plugin.getLogger().warning("Other plugin altered death drops after "+
                    "escrow staging: normal-drop history retained for "+p.record().id());
            return;
        }
        try{
            escrow.activate(p.prepared());
        }catch(IOException failed){
            // Recreate exact original drops if disk acknowledgement fails.
            event.getDrops().clear();
            p.originalDrops().forEach(item->event.getDrops().add(item.clone()));
            recordReadOnly(p.record(),p.position(),p.skin());
            escrow.discard(p.prepared());
            return;
        }
        // Only a LIVE death event can opt its exact escrow into the later LostFound transfer. Historical disk
        // reconciliation does not add eligibility for unapproved legacy snapshots.
        confirm("ESCROW durable file saved but SQL offline: "+p.record().id()+"; the receipt on disk is safe.",0,
                ()->repository.recordEscrow(p.record()).thenCompose(id->repository.markHeadEscrowEligible(
                        p.record().id(),p.record().player(),p.record().occurredAt())).thenApply(marked->null),
                ok->published(p.record(),ok?p.position():p.position().because(DeathHeadReason.SQL),true,p.skin()));
    }
}
