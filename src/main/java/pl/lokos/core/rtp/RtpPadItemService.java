package pl.lokos.core.rtp;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RegionManager;
import pl.lokos.core.region.RegionFlag;
import pl.lokos.core.plots.PlotsManager;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/**
 * Never accept client-supplied pad material alone. An owner's signed item,
 * a durable SQL row and an authenticated physical block proof must all agree.
 *
 * First placement reserves SQL without removing an item or modifying the
 * world. After commit a new BlockPlaceEvent checks external protection again.
 * Only the verified synthetic placement consumes the signed item.
 */
public final class RtpPadItemService implements Listener {
    private static final long PREPARED_TTL=120_000L;
    private final JavaPlugin plugin;
    private final RtpPadRepository repo;
    private final RegionManager regions;
    private final PlotsManager plots;
    private final byte[] secret;
    private final java.util.function.Predicate<Player> canAdminPad;
    private final NamespacedKey tokenKey=new NamespacedKey("core","rtp_pad_token");
    private final Set<UUID> inFlight=new HashSet<>();
    private final Set<UUID> removingPads=new HashSet<>();
    private final Map<UUID,Prepared> prepared=new HashMap<>();
    private record Prepared(RtpPadRepository.Pad pad,long expiresAt) {
        boolean matches(RtpPadPermit.Token token,Player actor,Block target,long now){
            RtpPadRepository.Pad pad=this.pad;
            return now<expiresAt
                    &&pad.id().equals(token.id())
                    &&pad.owner().equals(actor.getUniqueId())
                    &&pad.world().equals(target.getWorld().getUID())
                    &&pad.x()==target.getX()&&pad.y()==target.getY()&&pad.z()==target.getZ()
                    &&pad.mode()==token.mode();
        }
    }
    public RtpPadItemService(JavaPlugin plugin,RtpPadRepository repo,
                             RegionManager regions,PlotsManager plots,byte[] key,
                             java.util.function.Predicate<Player> canAdminPad){
        this.plugin=Objects.requireNonNull(plugin);
        this.repo=Objects.requireNonNull(repo);
        this.regions=Objects.requireNonNull(regions);
        this.plots=Objects.requireNonNull(plots);
        if(key==null||key.length!=32)throw new IllegalArgumentException("Missing RTP key");
        this.secret=key.clone();
        this.canAdminPad=Objects.requireNonNull(canAdminPad);
    }
    public void issue(Player owner,RtpPadRepository.Mode mode) {
        if(!plugin.isEnabled()||!owner.isOnline()||!canAdminPad.test(owner))return;
        if(owner.getInventory().firstEmpty()<0){
            Messages.error(owner,"Zwolnij miejsce w ekwipunku na blok losowego teleportu.");return;
        }
        var token=new RtpPadPermit.Token(UUID.randomUUID(),owner.getUniqueId(),mode);
        ItemStack item=new ItemStack(RtpPadMaterial.CURRENT,1);
        ItemMeta meta=item.getItemMeta();
        meta.displayName(pl.lokos.core.helpers.ItemStyle.itemName(mode==RtpPadRepository.Mode.GROUP
                ?"&#9CF2FF&lLOSOWY TELEPORT GRUPOWY"
                 :"&#FFE47A&lLOSOWY TELEPORT"));
        String[] info=pl.lokos.core.helpers.StyledHologramText.rtp(mode)
                .split("\\n");
        meta.lore(pl.lokos.core.helpers.GuiTheme.lore(
                info[1],info[2],
                "&#B9C5D2Postaw blok i poczekaj na potwierdzenie aktywacji.",
                "&#FFE47APrzedmiot tylko dla właściciela."));
        meta.lore(pl.lokos.core.helpers.ItemStyle.lore(meta.lore()));
        meta.getPersistentDataContainer().set(tokenKey,PersistentDataType.STRING,
                RtpPadPermit.issue(secret,token));
        item.setItemMeta(meta);
        if(!owner.getInventory().addItem(item).isEmpty()){
            // Defensive fail closed; never throw an extra signed item on the ground.
            plugin.getLogger().warning("RTP issue: no inventory slot for "+owner.getUniqueId());
            return;
        }
        Messages.info(owner,"Odebrano blok losowego teleportu. Postaw go i poczekaj na potwierdzenie.");
    }
    public Optional<RtpPadPermit.Token> signed(ItemStack item){
        if(item==null||!RtpPadMaterial.accepts(item.getType())||!item.hasItemMeta())
            return Optional.empty();
        String raw=item.getItemMeta().getPersistentDataContainer()
                .get(tokenKey,PersistentDataType.STRING);
        return RtpPadPermit.verify(secret,raw);
    }
    private String raw(ItemStack item){
        return item!=null&&item.hasItemMeta()
                ?item.getItemMeta().getPersistentDataContainer()
                        .get(tokenKey,PersistentDataType.STRING)
                :null;
    }
    private boolean approvedLocation(Player actor,Block target){
        if(!regions.ready()||!plots.ready().isDone()
                ||plots.ready().isCompletedExceptionally())return false;
        var at=target.getLocation();
        return !regions.protectedLocation(actor,at,RegionFlag.BUILD)
                &&plots.at(at)==null;
    }
    private void onMain(Runnable runnable){
        if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,runnable);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)
    public void prepare(BlockPlaceEvent event){
        ItemStack item=event.getItemInHand();
        String permit=raw(item);
        if(permit==null)return; // Ordinary vanilla block; not a pad.
        var signed=RtpPadPermit.verify(secret,permit);
        Player actor=event.getPlayer();
        Block block=event.getBlockPlaced();
        if(signed.isEmpty()||!canAdminPad.test(actor)
                ||!signed.get().issuedTo().equals(actor.getUniqueId())
                ||!RtpPadMaterial.accepts(item.getType())
                ||!approvedLocation(actor,block)){
            event.setCancelled(true);
            Messages.error(actor,"Nie można postawić losowego teleportu w tym miejscu.");
            return;
        }
        if(event.isCancelled())return; // Respect other plugins/claims.
        RtpPadPermit.Token token=signed.get();
        long now=System.currentTimeMillis();
        Prepared existing=prepared.get(token.id());
        if(existing!=null&&existing.matches(token,actor,block,now)){
            // SQL was already acknowledged on the previous placement attempt.
            // MONITOR signs the exact block position only if protection allows it.
            return;
        }
        event.setCancelled(true); // No block/item mutation before SQL commit.
        if(!inFlight.add(token.id()))return;
        RtpPadRepository.Pad desired=new RtpPadRepository.Pad(
                token.id(),actor.getUniqueId(),block.getWorld().getUID(),
                block.getX(),block.getY(),block.getZ(),token.mode(),now);
        repo.find(token.id()).thenCompose(stored->{
            if(stored!=null)return CompletableFuture.completedFuture(stored);
            return repo.register(desired).thenApply(ignored->desired);
        }).whenComplete((stored,error)->onMain(()->{
            inFlight.remove(token.id());
            if(error!=null){
                plugin.getLogger().log(Level.WARNING,"RTP SQL reservation failed "+token.id(),error);
                if(actor.isOnline())Messages.error(actor,
                        "Nie udało się aktywować teleportu. Przedmiot pozostaje u Ciebie.");
                return;
            }
            if(!desired.id().equals(stored.id())
                    ||!desired.owner().equals(stored.owner())
                    ||!desired.world().equals(stored.world())
                    ||desired.x()!=stored.x()||desired.y()!=stored.y()||desired.z()!=stored.z()
                    ||desired.mode()!=stored.mode()){
                plugin.getLogger().warning("RTP signed item attempted pad relocation "+token.id());
                if(actor.isOnline())Messages.error(actor,"Ten podpisany pad ma już inną lokalizację.");
                return;
            }
            prepared.put(token.id(),new Prepared(stored,
                    System.currentTimeMillis()+PREPARED_TTL));
            if(!actor.isOnline()||!canAdminPad.test(actor)
                    ||actor.getWorld()!=block.getWorld()
                    ||actor.getLocation().distanceSquared(block.getLocation())>64.0
                    ||!approvedLocation(actor,block)||!block.getType().isAir()){
                prepared.remove(token.id());
                repo.remove(token.id(),System.currentTimeMillis());
                if(actor.isOnline())Messages.error(actor,
                        "Nie można aktywować teleportu w tym miejscu. Zachowano przedmiot.");
                return;
            }
            ItemStack held=event.getHand()==org.bukkit.inventory.EquipmentSlot.OFF_HAND
                    ?actor.getInventory().getItemInOffHand()
                    :actor.getInventory().getItemInMainHand();
            if(held==null||held.getAmount()<1||!Objects.equals(raw(held),permit)){
                prepared.remove(token.id());
                repo.remove(token.id(),System.currentTimeMillis());
                Messages.error(actor,"Trzymaj blok teleportu w tej samej ręce do zakończenia aktywacji.");
                return;
            }
            org.bukkit.block.BlockState before=block.getState();
            block.setType(held.getType(),false);
            BlockPlaceEvent replay=new BlockPlaceEvent(block,before,
                    event.getBlockAgainst(),held.clone(),actor,true,event.getHand());
            try{
                Bukkit.getPluginManager().callEvent(replay);
                if(replay.isCancelled()||!Objects.equals(permit,signedTile(block))){
                    if(Objects.equals(permit,signedTile(block)))RtpPadBlocks.clear(block,tokenKey);
                    before.update(true,false);
                    prepared.remove(token.id());
                    repo.remove(token.id(),System.currentTimeMillis());
                    Messages.error(actor,"Ochrona terenu nie pozwala na teleport w tym miejscu. Przedmiot zachowano.");
                    return;
                }
                ItemStack next=held.clone();
                next.setAmount(held.getAmount()-1);
                if(next.getAmount()==0)next=new ItemStack(Material.AIR);
                if(event.getHand()==org.bukkit.inventory.EquipmentSlot.OFF_HAND)
                    actor.getInventory().setItemInOffHand(next);
                else actor.getInventory().setItemInMainHand(next);
                // SQL and the physical signed tile exist; flush the decremented
                // inventory before claiming success. Never regrant on ambiguity.
                actor.saveData();
                Messages.success(actor,"Losowy teleport jest aktywny.");
            }catch(RuntimeException failure){
                plugin.getLogger().log(Level.SEVERE,"RTP placement uncertain "+
                        token.id()+"; check SQL and physical pad",failure);
                if(!Objects.equals(permit,signedTile(block))){RtpPadBlocks.clear(block,tokenKey);before.update(true,false);}
                prepared.remove(token.id());
                Messages.error(actor,"Nie udało się potwierdzić aktywacji teleportu. Zgłoś to administracji.");
            }
        }));
    }
    private String signedTile(Block block){
        return RtpPadBlocks.read(block,tokenKey);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void signPlacedBlock(BlockPlaceEvent event){
        String tokenString=raw(event.getItemInHand());
        if(tokenString==null){RtpPadBlocks.clear(event.getBlockPlaced(),tokenKey);return;}
        var signed=RtpPadPermit.verify(secret,tokenString);
        if(signed.isEmpty())return;
        Prepared p=prepared.get(signed.get().id());
        Block block=event.getBlockPlaced();
        if(p==null||!p.matches(signed.get(),event.getPlayer(),
                block,System.currentTimeMillis()))return;
        if(RtpPadBlocks.write(block,tokenKey,tokenString)){
            prepared.remove(signed.get().id());
            return;
        }
        // A plain unsigned BARREL cannot activate a pad. Log so staff may
        // reconcile a SQL row without ever manufacturing a second signed item.
        plugin.getLogger().severe("RTP physical PDC attestation failed at "
                +block.getLocation()+" for pad "+signed.get().id());
    }
    /**
     * Owner-only removal. Revoke the durable ACTIVE SQL row before mutating the
     * block. No item is returned: old signed creative copies stay unusable.
     */
    /**
     * Admin repair: turns the pad block being looked at into a working, freshly registered and signed pad, whatever
     * state it was in (invalid signature, missing or mismatched SQL record). Old records of this pad and any other
     * record at the same position are retired first. Admin only.
     */
    public void repair(Player admin){
        if(!canAdminPad.test(admin)){Messages.unknown(admin);return;}
        Block block=admin.getTargetBlockExact(8);
        if(block==null||!RtpPadMaterial.accepts(block.getType())){
            Messages.error(admin,"Spójrz na blok losowego teleportu.");return;
        }
        String raw=signedTile(block);
        RtpPadRepository.Mode mode=RtpPadRepository.Mode.SOLO;
        UUID oldId=null;
        if(raw!=null){
            String[] parts=raw.split(":",-1);
            if(parts.length>=5&&"rtp".equals(parts[0]))try{
                oldId=UUID.fromString(parts[2]);
                mode=RtpPadRepository.Mode.valueOf(parts[4]);
            }catch(IllegalArgumentException ignored){}
        }
        final RtpPadRepository.Mode padMode=mode;
        final UUID stale=oldId;
        final UUID worldId=block.getWorld().getUID();
        final int x=block.getX(),y=block.getY(),z=block.getZ();
        repo.active().thenCompose(pads->{
            long now=System.currentTimeMillis();
            CompletableFuture<?> chain=CompletableFuture.completedFuture(null);
            Set<UUID> retire=new HashSet<>();
            if(stale!=null)retire.add(stale);
            for(var pad:pads)
                if(pad.world().equals(worldId)&&pad.x()==x&&pad.y()==y&&pad.z()==z)retire.add(pad.id());
            for(UUID id:retire)chain=chain.thenCompose(v->repo.remove(id,now));
            UUID fresh=UUID.randomUUID();
            var desired=new RtpPadRepository.Pad(fresh,admin.getUniqueId(),worldId,x,y,z,padMode,now);
            return chain.thenCompose(v->repo.register(desired)).thenApply(v->desired);
        }).whenComplete((pad,error)->onMain(()->{
            if(error!=null||pad==null){
                plugin.getLogger().log(Level.WARNING,"RTP repair failed",error);
                if(admin.isOnline())Messages.error(admin,"Nie udało się naprawić teleportu (błąd bazy). Spróbuj ponownie.");
                return;
            }
            if(!RtpPadMaterial.accepts(block.getType())){
                repo.remove(pad.id(),System.currentTimeMillis());
                if(admin.isOnline())Messages.error(admin,"Blok zmienił się w międzyczasie.");
                return;
            }
            var token=new RtpPadPermit.Token(pad.id(),pad.owner(),pad.mode());
            if(RtpPadBlocks.write(block,tokenKey,RtpPadPermit.issue(secret,token))){
                plugin.getLogger().warning("RTP pad naprawiony przez "+admin.getName()+": "+pad.id());
                if(admin.isOnline())Messages.success(admin,"Naprawiono teleport. Działa od razu.");
            }else{
                repo.remove(pad.id(),System.currentTimeMillis());
                if(admin.isOnline())Messages.error(admin,"Nie udało się zapisać podpisu w bloku.");
            }
        }));
    }

    public void remove(Player owner){
        if(!canAdminPad.test(owner)){
            Messages.unknown(owner);return;
        }
        Block block=owner.getTargetBlockExact(8);
        if(block==null||signedTile(block)==null){
            Messages.error(owner,"Spójrz na postawiony blok losowego teleportu.");return;
        }
        revoke(owner,block);
    }

    /**
     * Both /rtp usun and breaking a signed pad revoke SQL BEFORE changing
     * the world. A cancelled vanilla break may not drop/duplicate an item.
     */
    private void revoke(Player owner,Block block){
        String raw=signedTile(block);
        var signed=RtpPadPermit.verify(secret,raw);
        if(signed.isEmpty()){
            Messages.error(owner,"Nie można potwierdzić tego teleportu. Zgłoś to administracji.");return;
        }
        var token=signed.get();
        if(!removingPads.add(token.id()))return; // prevent double-break racing SQL
        repo.find(token.id()).whenComplete((existing,error)->onMain(()->{
            if(!owner.isOnline()||!canAdminPad.test(owner)){
                removingPads.remove(token.id());
                return;
            }
            if(error!=null||existing==null
                    ||!existing.id().equals(token.id())
                    ||!existing.world().equals(block.getWorld().getUID())
                    ||existing.x()!=block.getX()||existing.y()!=block.getY()
                    ||existing.z()!=block.getZ()||existing.mode()!=token.mode()
                    ||!existing.owner().equals(token.issuedTo())){
                removingPads.remove(token.id());
                Messages.error(owner,"Dane tego teleportu są niespójne. Zgłoś to administracji.");return;
            }
            repo.remove(token.id(),System.currentTimeMillis())
                    .whenComplete((removed,failure)->onMain(()->{
                if(failure!=null||!Boolean.TRUE.equals(removed)){
                    plugin.getLogger().log(Level.SEVERE,
                            "RTP remove SQL unresolved for "+token.id(),failure);
                    removingPads.remove(token.id());
                    if(owner.isOnline())Messages.error(owner,
                            "Nie udało się potwierdzić usunięcia teleportu. Zgłoś to administracji.");
                    return;
                }
                // The SQL row is revoked even if another plugin replaced the
                // tile in the meantime; in that case NEVER delete their block.
                {
                    String now=signedTile(block);
                    if(Objects.equals(raw,now)){
                        RtpPadBlocks.clear(block,tokenKey);
                        block.setType(Material.AIR,false);
                        removingPads.remove(token.id());
                        if(owner.isOnline())Messages.success(owner,"Usunięto losowy teleport.");
                        return;
                    }
                }
                removingPads.remove(token.id());
                plugin.getLogger().warning("RTP revoked, physical tile changed "+token.id());
                if(owner.isOnline())Messages.info(owner,
                        "Teleport wyłączono, ale jego blok wymaga sprawdzenia przez administrację.");
            }));
        }));
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void preventUnsignedPadBreak(BlockBreakEvent event){
        String stored=signedTile(event.getBlock());
        if(stored!=null){
            event.setCancelled(true);
            // The authorized owner/admin can simply break the block.
            // It disappears only after the matching SQL pad is revoked.
            // Other players cannot break it or receive a signed item drop.
            if(canAdminPad.test(event.getPlayer()))
                revoke(event.getPlayer(),event.getBlock());
        }
    }

    private boolean protectedPad(Block block){return RtpPadPermit.verify(secret,signedTile(block)).isPresent();}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void explosion(EntityExplodeEvent e){e.blockList().removeIf(this::protectedPad);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void explosion(BlockExplodeEvent e){e.blockList().removeIf(this::protectedPad);if(protectedPad(e.getBlock()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void piston(BlockPistonExtendEvent e){
        if(e.getBlocks().stream().anyMatch(b->protectedPad(b)||protectedPad(b.getRelative(e.getDirection()))))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void piston(BlockPistonRetractEvent e){
        if(e.getBlocks().stream().anyMatch(b->protectedPad(b)||protectedPad(b.getRelative(e.getDirection()))))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void burn(BlockBurnEvent e){if(protectedPad(e.getBlock()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void fade(BlockFadeEvent e){if(protectedPad(e.getBlock()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void fluid(BlockFromToEvent e){if(protectedPad(e.getToBlock()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void entityChange(EntityChangeBlockEvent e){if(protectedPad(e.getBlock()))e.setCancelled(true);}

}
