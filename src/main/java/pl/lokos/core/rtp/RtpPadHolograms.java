package pl.lokos.core.rtp;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.NamespacedKey;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.StyledHologramText;

import java.util.*;
import java.util.logging.Level;

/**
 * Cosmetic labels for ACTIVE, physically signed RTP pads.
 * SQL is authoritative; absent/revoked rows and invalid PDC never render.
 * No chunks are loaded by this service and displays are not persisted.
 */
public final class RtpPadHolograms implements Listener,AutoCloseable {
    private final JavaPlugin plugin;
    private final RtpPadRepository repository;
    private final byte[] secret;
    private final NamespacedKey tokenKey=new NamespacedKey("core","rtp_pad_token");
    private final Map<UUID,TextDisplay> displays=new HashMap<>();
    private final Map<UUID,RtpPadRepository.Pad> verifiedPads=new HashMap<>();
    private final Map<UUID,Long> activationTimes=new HashMap<>();
    private boolean closed,refreshing;
    private java.util.function.Consumer<Block> groupActivator=block->{};
    private java.util.function.Predicate<org.bukkit.entity.Player> eligible=player->false;
    public void setEligibility(java.util.function.Predicate<org.bukkit.entity.Player> check){
        eligible=Objects.requireNonNull(check);
    }
    public void setGroupActivator(java.util.function.Consumer<Block> callback){
        groupActivator=Objects.requireNonNull(callback);
    }
    public RtpPadHolograms(JavaPlugin plugin,RtpPadRepository repository,byte[] key){
        this.plugin=Objects.requireNonNull(plugin);
        this.repository=Objects.requireNonNull(repository);
        if(key==null||key.length!=32)throw new IllegalArgumentException("Missing RTP key");
        secret=key.clone();
    }

    public void refresh(){
        if(closed||!plugin.isEnabled()||refreshing)return;
        refreshing=true;
        repository.active().whenComplete((pads,error)->{
            if(closed||!plugin.isEnabled())return;
            Bukkit.getScheduler().runTask(plugin,()->{
                refreshing=false;
                if(closed)return;
                if(error!=null||pads==null){
                    plugin.getLogger().log(Level.WARNING,
                            "RTP labels unavailable: SQL pad registry failed",error);
                    clear();
                    return;
                }
                Map<UUID,RtpPadRepository.Pad> valid=new HashMap<>();
                for(RtpPadRepository.Pad pad:pads){
                    if(valid.size()>=512)break; // predictable entity budget
                    World world=Bukkit.getWorld(pad.world());
                    if(world==null||!world.isChunkLoaded(pad.x()>>4,pad.z()>>4))
                        continue;
                    Block block=world.getBlockAt(pad.x(),pad.y(),pad.z());
                    String raw=RtpPadBlocks.read(block,tokenKey);
                    var token=RtpPadPermit.verify(secret,raw);
                    if(token.isEmpty())continue;
                    var observed=new RtpPadAttestation.Observed(
                            pad.id(),pad.owner(),pad.world(),pad.x(),pad.y(),pad.z(),
                            pad.mode(),true,true,true);
                    if(!RtpPadAttestation.authentic(pad,token.get(),observed))
                        continue;
                    valid.put(pad.id(),pad);
                    createOrUpdate(pad,world);
                }
                verifiedPads.clear();
                verifiedPads.putAll(valid);
                activationTimes.keySet().retainAll(valid.keySet());
                for(UUID id:new HashSet<>(displays.keySet()))
                    if(!valid.containsKey(id))remove(id);
            });
        });
    }

    /** Update participant counts every second without querying SQL each time.
     * Only pads that passed the previous signed-tile + SQL refresh are shown.
     */
    public void refreshCounters(){
        if(closed||!plugin.isEnabled())return;
        // Copy because removing a revoked or replaced pad must remove both
        // its current hologram AND the verification cache immediately.
        for(RtpPadRepository.Pad pad:new ArrayList<>(verifiedPads.values())){
            World world=Bukkit.getWorld(pad.world());
            if(world==null||!world.isChunkLoaded(pad.x()>>4,pad.z()>>4)){
                verifiedPads.remove(pad.id());
                remove(pad.id());
                continue;
            }
            Block block=world.getBlockAt(pad.x(),pad.y(),pad.z());
            if(!RtpPadMaterial.accepts(block.getType())){
                verifiedPads.remove(pad.id());
                remove(pad.id());
                continue;
            }
            String signature=RtpPadBlocks.read(block,tokenKey);
            var token=RtpPadPermit.verify(secret,signature);
            if(token.isEmpty()||!RtpPadAttestation.authentic(pad,token.get(),
                    new RtpPadAttestation.Observed(pad.id(),pad.owner(),pad.world(),
                            pad.x(),pad.y(),pad.z(),pad.mode(),true,true,true))){
                verifiedPads.remove(pad.id());
                remove(pad.id());
                continue;
            }
            if(pad.mode()==RtpPadRepository.Mode.GROUP){
                createOrUpdate(pad,world);
                Location center=new Location(world,pad.x()+.5,pad.y()+.5,pad.z()+.5);
                Location padOrigin=new Location(world,pad.x(),pad.y(),pad.z());
                long standing=world.getNearbyPlayers(center,7.0).stream()
                        .filter(p->p.isOnline()&&!p.isDead()
                                &&eligible.test(p)&&RtpTransferService.inGroupArea(p.getLocation(),padOrigin)).count();
                long now=System.currentTimeMillis();
                if(standing>=2&&now-activationTimes.getOrDefault(pad.id(),0L)>=8_000L){
                    activationTimes.put(pad.id(),now);
                    // One pad that cannot start must not freeze the counters of the pads after it.
                    try{groupActivator.accept(block);}
                    catch(RuntimeException failure){plugin.getLogger().log(Level.WARNING,"RTP: start grupy na płycie "+pad.id()+" nie powiódł się",failure);}
                }
            }
        }
    }

    /**
     * Who is counted on the sign. A session is renewed over the network every few seconds; during a short gap in the
     * renewal the player still stands there, so the sign must not drop to 0. The teleport itself checks strictly.
     */
    private final Map<UUID,Long> confirmed=new HashMap<>();
    private boolean present(org.bukkit.entity.Player player){
        long now=System.currentTimeMillis();
        if(eligible.test(player)){confirmed.put(player.getUniqueId(),now);return true;}
        return now-confirmed.getOrDefault(player.getUniqueId(),0L)<30_000L;
    }
    @EventHandler public void forget(org.bukkit.event.player.PlayerQuitEvent event){confirmed.remove(event.getPlayer().getUniqueId());}

    private void createOrUpdate(RtpPadRepository.Pad pad,World world){
        TextDisplay display=displays.get(pad.id());
        Location at=new Location(world,pad.x()+0.5,pad.y()+2.05,pad.z()+0.5);
        if(display==null||!display.isValid()||display.getWorld()!=world
                ||display.getLocation().distanceSquared(at)>0.25){
            remove(pad.id());
            try{
                display=world.spawn(at,TextDisplay.class,d->{
                    d.setPersistent(false);
                    d.setGravity(false);
                    d.setInvulnerable(true);
                    d.setBillboard(Display.Billboard.CENTER);
                    d.setSeeThrough(false);
                    d.setShadowed(true);
                    d.setDefaultBackground(false);
                    d.setBackgroundColor(org.bukkit.Color.fromARGB(0,0,0,0));
                    // TextDisplay uses full-sized text by default; its huge
                    // label covered half the spawn. Keep four lines but scale
                    // them for a readable sign directly above the block.
                    d.setTransformation(new org.bukkit.util.Transformation(
                            new org.joml.Vector3f(0f,0f,0f),
                            new org.joml.Quaternionf(),
                            new org.joml.Vector3f(0.76f,0.76f,0.76f),
                            new org.joml.Quaternionf()));
                    d.setLineWidth(210);
                    d.setViewRange(1.2f);
                });
                displays.put(pad.id(),display);
            }catch(RuntimeException unavailable){
                plugin.getLogger().warning("Cannot display RTP pad "+pad.id());
                return;
            }
        }
        String label=StyledHologramText.rtp(pad.mode());
        if(pad.mode()==RtpPadRepository.Mode.GROUP){
            Location center=new Location(world,pad.x()+.5,pad.y()+.5,pad.z()+.5);
            Location origin=new Location(world,pad.x(),pad.y(),pad.z());
            long nearby=world.getNearbyPlayers(center,7.0).stream()
                    .filter(p->p.isOnline()&&!p.isDead()
                            &&present(p)&&RtpTransferService.inGroupArea(p.getLocation(),origin)).count();
            label+="\n&#FFE47AW obszarze: &#89E5B0"+Math.min(25,nearby)+"&#BBC8D7/25";
        }
        var text=Colors.color(label);
        if(!text.equals(display.text()))display.text(text);
    }
    private void remove(UUID id){
        TextDisplay entity=displays.remove(id);
        if(entity!=null&&entity.isValid())entity.remove();
    }
    private void clear(){
        verifiedPads.clear();
        for(UUID id:new HashSet<>(displays.keySet()))remove(id);
    }
    @EventHandler public void onChunkUnload(ChunkUnloadEvent e){
        for(var entry:new HashMap<>(displays).entrySet()){
            TextDisplay display=entry.getValue();
            if(!display.isValid()||(display.getWorld()==e.getWorld()&&
                    (display.getLocation().getBlockX()>>4)==e.getChunk().getX()&&
                    (display.getLocation().getBlockZ()>>4)==e.getChunk().getZ()))
                remove(entry.getKey());
        }
    }
    @EventHandler public void onPluginDisable(PluginDisableEvent e){
        if(e.getPlugin()==plugin)close();
    }
    @Override public void close(){
        closed=true;
        clear();
        java.util.Arrays.fill(secret,(byte)0);
    }
}
