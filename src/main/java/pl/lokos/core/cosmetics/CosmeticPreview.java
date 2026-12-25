package pl.lokos.core.cosmetics;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerCamera;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import pl.lokos.core.cosmetics.CosmeticCatalog.Cosmetic;
import pl.lokos.core.cosmetics.CosmeticCatalog.Slot;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.ActionBarBridge;

/**
 * A short film about one cosmetic: a figure with the player's own skin and armour stands a few steps away, wears the item and
 * the camera circles around it. Only the viewer has these entities; the player stays where they are and their game mode does not
 * change (the client just looks through an invisible display). SHIFT, damage, a teleport or leaving ends it at once.
 */
public final class CosmeticPreview implements Listener {
    private static final String BAR="cosmetic-preview";
    private static final double HANG=1.8;
    private final JavaPlugin plugin;
    private final NamespacedKey marker;
    private final CosmeticEffects effects;
    private final Map<UUID,Film> films=new HashMap<>();
    private Predicate<Player> refused=player->false;

    private static final class Film{
        final Player viewer;final Cosmetic cosmetic;final Location stage;final double scale;final Runnable after;
        final List<Entity> actors=new ArrayList<>();
        Mannequin figure,victim;
        ItemDisplay camera;
        final List<ItemDisplay> wings=new ArrayList<>();
        ItemDisplay hat;
        BukkitTask task;
        int tick;
        float flap=20f;
        Film(Player viewer,Cosmetic cosmetic,Location stage,double scale,Runnable after){
            this.viewer=viewer;this.cosmetic=cosmetic;this.stage=stage;this.scale=scale;this.after=after;
        }
    }

    public CosmeticPreview(JavaPlugin plugin){
        this.plugin=plugin;
        marker=new NamespacedKey(plugin,"cosmetic_preview");
        effects=new CosmeticEffects(plugin);
    }
    /** Fighting, being checked by the staff and so on: no film then. */
    public void setRefused(Predicate<Player> check){refused=java.util.Objects.requireNonNull(check);}
    public boolean watching(UUID id){return films.containsKey(id);}
    public void close(){for(UUID id:List.copyOf(films.keySet()))stop(id,false);}

    /** Starts the film; {@code after} opens the window again when it ends. Says why when it cannot start. */
    public boolean start(Player viewer,Cosmetic cosmetic,Runnable after){
        if(viewer==null||cosmetic==null||!viewer.isOnline()||viewer.isDead()||films.containsKey(viewer.getUniqueId()))return false;
        if(refused.test(viewer)){Messages.error(viewer,"Podgląd zobaczysz, gdy skończy się walka.");return false;}
        if(viewer.getGameMode()==GameMode.SPECTATOR){Messages.error(viewer,"Podgląd nie działa w trybie widza.");return false;}
        if(viewer.isInsideVehicle()||!viewer.isOnGround()||viewer.isInWater()||viewer.isInLava()){
            Messages.error(viewer,"Stań na ziemi, a pokażemy Ci podgląd.");return false;
        }
        double reach=CosmeticStage.reach(cosmetic.slot());
        double[] clear={0};
        Location stage=stage(viewer,reach,clear);
        if(stage==null){
            Messages.error(viewer,"Za mało miejsca na podgląd. Wyjdź na otwartą przestrzeń albo podejdź do NPC Garderoba na spawnie.");
            return false;
        }
        Film film=new Film(viewer,cosmetic,stage,Math.min(1,clear[0]/reach),after);
        films.put(viewer.getUniqueId(),film);
        viewer.closeInventory();
        try{
            build(film);
            // The client has to know the display before it can look through it.
            film.task=Bukkit.getScheduler().runTaskTimer(plugin,()->step(film),4L,1L);
        }catch(RuntimeException failure){
            plugin.getLogger().log(Level.WARNING,"Podgląd kosmetyku nie ruszył",failure);
            stop(viewer.getUniqueId(),false);
            Messages.error(viewer,"Nie udało się teraz pokazać podglądu. Spróbuj za chwilę.");
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------------------------ the place
    /** The nearest flat spot with room for the camera, a few steps from the player; {@code clear} gets the free radius. */
    private static Location stage(Player viewer,double reach,double[] clear){
        Location from=viewer.getLocation();
        Location best=null;
        for(double distance:new double[]{6,5,7,4})for(int turn:new int[]{0,30,-30,60,-60,90,-90,135,-135,180}){
            double yaw=Math.toRadians(from.getYaw()+turn);
            Location spot=ground(from.clone().add(-Math.sin(yaw)*distance,0,Math.cos(yaw)*distance));
            if(spot==null)continue;
            double free=clearance(spot,reach);
            if(free<=clear[0]||free<2)continue;
            // The figure looks at the player.
            var back=from.toVector().subtract(spot.toVector());
            spot.setYaw((float)Math.toDegrees(Math.atan2(-back.getX(),back.getZ())));spot.setPitch(0);
            clear[0]=free;best=spot;
            if(free>=reach)return best;
        }
        return best;
    }
    private static Location ground(Location at){
        if(!at.getWorld().isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4))return null;
        for(int dy=1;dy>=-3;dy--){
            Block feet=at.getBlock().getRelative(0,dy,0);
            if(!feet.isPassable()||feet.isLiquid()||!feet.getRelative(0,1,0).isPassable()||feet.getRelative(0,1,0).isLiquid())continue;
            Block floor=feet.getRelative(0,-1,0);
            if(floor.isPassable()||floor.isLiquid())continue;
            return new Location(at.getWorld(),feet.getX()+.5,floor.getY()+Math.max(.0625,floor.getBoundingBox().getHeight()),feet.getZ()+.5);
        }
        return null;
    }
    private static double clearance(Location spot,double reach){
        double free=reach;
        for(double height:new double[]{1.5,2.2})for(int step=0;step<16;step++){
            double angle=step*Math.PI/8;
            var hit=spot.getWorld().rayTraceBlocks(spot.clone().add(0,height,0),new Vector(Math.sin(angle),0,Math.cos(angle)),reach+.4,
                    org.bukkit.FluidCollisionMode.NEVER,true);
            if(hit!=null)free=Math.min(free,Math.max(0,hit.getHitPosition().distance(spot.toVector().setY(spot.getY()+height))-.4));
            if(free<2)return free;
        }
        return free;
    }

    // ------------------------------------------------------------------------------------ the actors
    private <T extends Entity> T actor(Film film,Location at,Class<T> type,java.util.function.Consumer<T> dress){
        T entity=film.stage.getWorld().spawn(at,type,made->{
            made.setPersistent(false);
            made.setVisibleByDefault(false);
            made.setInvulnerable(true);
            made.setGravity(false);
            made.setSilent(true);
            made.getPersistentDataContainer().set(marker,PersistentDataType.BYTE,(byte)1);
            dress.accept(made);
        });
        film.actors.add(entity);
        film.viewer.showEntity(plugin,entity);
        return entity;
    }
    private Mannequin figure(Film film,Location at,boolean self){
        return actor(film,at,Mannequin.class,made->{
            made.setImmovable(true);
            made.setCollidable(false);
            pl.lokos.core.npc.NpcNameplatePolicy.apply(made);
            if(self)made.setProfile(io.papermc.paper.datacomponent.item.ResolvableProfile.resolvableProfile(film.viewer.getPlayerProfile()));
            made.setRotation(at.getYaw(),0);
            made.setBodyYaw(at.getYaw());
        });
    }
    private void build(Film film){
        var slot=film.cosmetic.slot();
        var stage=film.stage;
        boolean arrives=slot==Slot.JOIN_FX;
        if(!arrives)film.figure=dressed(film);
        Location start=lens(film,0);
        film.camera=actor(film,start,ItemDisplay.class,made->made.setTeleportDuration(2));
        if(slot==Slot.HAT)film.hat=display(film,CosmeticIcons.base(film.cosmetic,true,0),CosmeticService.hatPose(film.cosmetic,stage.getYaw(),0,0,film.cosmetic.offsetZ(),false,false));
        if(slot==Slot.WINGS)for(String side:List.of("r","l"))
            film.wings.add(display(film,CosmeticIcons.half(film.cosmetic,side,true),wing(film,side.equals("l"),film.flap)));
        if(slot==Slot.KILL_FX)victim(film);
        var viewer=film.viewer;
        viewer.showTitle(Title.title(Colors.color("&"+film.cosmetic.color()+"&l"+film.cosmetic.title()),
                Colors.color("&#BBC8D7"+film.cosmetic.slot().title()+" &#687A8C• "+film.cosmetic.source().color()+film.cosmetic.source().title()),
                Title.Times.times(Duration.ofMillis(400),Duration.ofMillis(2600),Duration.ofMillis(700))));
        viewer.playSound(viewer.getLocation(),Sound.BLOCK_AMETHYST_BLOCK_CHIME,.8f,1.2f);
    }
    /** The player's copy: own skin, armour and the item in hand; the previewed part replaces what would cover it. */
    private Mannequin dressed(Film film){
        var figure=figure(film,film.stage,true);
        var worn=film.viewer.getInventory();
        var equipment=figure.getEquipment();
        if(film.cosmetic.slot()!=Slot.HAT)equipment.setHelmet(worn.getHelmet());
        equipment.setChestplate(worn.getChestplate());
        equipment.setLeggings(worn.getLeggings());
        equipment.setBoots(worn.getBoots());
        equipment.setItemInMainHand(worn.getItemInMainHand());
        return figure;
    }
    private void victim(Film film){
        var ahead=film.stage.getDirection().setY(0).normalize().multiply(2.1);
        Location at=film.stage.clone().add(ahead);
        at.setYaw(film.stage.getYaw()+180);
        film.victim=figure(film,at,false);
    }
    private ItemDisplay display(Film film,ItemStack item,Transformation pose){
        Location at=film.stage.clone().add(0,HANG,0);
        at.setYaw(0);at.setPitch(0);
        return actor(film,at,ItemDisplay.class,made->{
            made.setItemStack(item);
            made.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            made.setTransformation(pose);
        });
    }
    private static Transformation wing(Film film,boolean left,float fold){
        return CosmeticService.wingPose(film.cosmetic,film.stage.getYaw(),0,left,fold,false,false);
    }

    // ------------------------------------------------------------------------------------ the film
    private static Location lens(Film film,double at){
        var shot=CosmeticStage.frame(film.cosmetic.slot(),at);
        Location middle=film.stage.clone();
        // The middle of a fight is between the two figures.
        if(film.cosmetic.slot()==Slot.KILL_FX)middle.add(film.stage.getDirection().setY(0).normalize().multiply(1.05));
        double angle=Math.toRadians(film.stage.getYaw()+shot.angle()),radius=shot.radius()*film.scale;
        Location camera=middle.clone().add(-Math.sin(angle)*radius,shot.height(),Math.cos(angle)*radius);
        float[] aim=CosmeticStage.aim(middle.getX()-camera.getX(),middle.getY()+shot.look()-camera.getY(),middle.getZ()-camera.getZ());
        camera.setYaw(aim[0]);camera.setPitch(aim[1]);
        return camera;
    }
    private void step(Film film){
        var viewer=film.viewer;
        if(!viewer.isOnline()||viewer.isDead()||!film.camera.isValid()){stop(viewer.getUniqueId(),false);return;}
        int length=CosmeticStage.length(film.cosmetic.slot());
        if(film.tick>length){stop(viewer.getUniqueId(),true);return;}
        if(film.tick==0)look(viewer,film.camera.getEntityId());
        film.camera.teleport(lens(film,film.tick/(double)length));
        if(film.tick%20==0)ActionBarBridge.send(viewer,"&#BBC8D7Podgląd &#687A8C• &#FFE47ASHIFT &#BBC8D7kończy",BAR);
        try{act(film);}catch(RuntimeException failure){
            plugin.getLogger().log(Level.WARNING,"Podgląd kosmetyku przerwany",failure);
            stop(viewer.getUniqueId(),true);return;
        }
        film.tick++;
    }
    private void act(Film film){
        int t=film.tick;
        switch(film.cosmetic.slot()){
            case HAT->{
                if(t%2!=0)break;
                // The head looks around a little, and the hat goes with it.
                float turn=(float)Math.sin(t/26.0)*22f,nod=(float)Math.sin(t/17.0)*9f,yaw=film.stage.getYaw()+turn;
                film.figure.setRotation(yaw,nod);
                film.figure.setBodyYaw(film.stage.getYaw());
                boolean halo=film.cosmetic.id().equals("hat_halo");
                move(film.hat,CosmeticService.hatPose(film.cosmetic,yaw,nod,halo?(float)Math.toRadians(t*3L%360):0f,halo?0f:film.cosmetic.offsetZ(),false,false),2);
            }
            case WINGS->{
                if(t%2!=0)break;
                // Calm on the ground first, then the wide strokes of flight.
                boolean fly=t>70;
                float fold=(fly?26f:14f)+(fly?26f:8f)*(float)Math.sin(t/(fly?14.0:60.0)*2*Math.PI);
                film.flap+=(fold-film.flap)*.6f;
                for(int i=0;i<film.wings.size();i++)move(film.wings.get(i),wing(film,i==1,film.flap),2);
            }
            case DISCO_ARMOR->{
                if(t%4!=0)break;
                double phase=t/48.0;
                var equipment=film.figure.getEquipment();
                equipment.setHelmet(dyed(Material.LEATHER_HELMET,DiscoNick.rgb(phase)));
                equipment.setChestplate(dyed(Material.LEATHER_CHESTPLATE,DiscoNick.rgb(phase+.12)));
                equipment.setLeggings(dyed(Material.LEATHER_LEGGINGS,DiscoNick.rgb(phase+.24)));
                equipment.setBoots(dyed(Material.LEATHER_BOOTS,DiscoNick.rgb(phase+.36)));
                if(t%24==0)film.viewer.spawnParticle(org.bukkit.Particle.NOTE,film.stage.clone().add(0,2.2,0),1,.3,.1,.3,1);
            }
            case DISCO_NICK->{
                if(t%3!=0)break;
                film.figure.customName(Colors.color(DiscoNick.format(film.viewer.getName(),t/2)));
                if(!film.figure.isCustomNameVisible())film.figure.setCustomNameVisible(true);
            }
            case KILL_FX->{
                int part=t%74;
                if(part==0&&t>0&&film.victim==null)victim(film);
                if(part==22||part==32)strike(film);
                if(part==42&&film.victim!=null){
                    strike(film);
                    Location at=film.victim.getLocation();
                    film.actors.remove(film.victim);film.victim.remove();film.victim=null;
                    effects.kill(film.cosmetic,at,film.viewer);
                }
            }
            case JOIN_FX->{
                if(t!=16&&t!=88)break;
                if(film.figure!=null){film.actors.remove(film.figure);film.figure.remove();}
                film.figure=dressed(film);
                if(film.cosmetic.id().equals("join_lightning"))lightning(film);
                effects.join(film.cosmetic,film.stage,()->films.get(film.viewer.getUniqueId())==film,film.viewer);
            }
        }
    }
    private static void move(ItemDisplay display,Transformation pose,int ticks){
        display.setInterpolationDelay(0);
        display.setInterpolationDuration(ticks);
        display.setTransformation(pose);
    }
    private static void strike(Film film){
        if(film.victim==null)return;
        film.figure.swingMainHand();
        film.victim.playHurtAnimation(0);
        film.viewer.playSound(film.victim.getLocation(),Sound.ENTITY_PLAYER_ATTACK_STRONG,.7f,1f);
    }
    private static ItemStack dyed(Material material,int rgb){
        ItemStack item=new ItemStack(material);
        var meta=(LeatherArmorMeta)item.getItemMeta();
        meta.setColor(Color.fromRGB(rgb));
        item.setItemMeta(meta);
        return item;
    }
    /** A bolt only this client sees. */
    private static void lightning(Film film){
        var at=film.stage;
        PacketEvents.getAPI().getPlayerManager().sendPacket(film.viewer,new WrapperPlayServerSpawnEntity(
                io.github.retrooper.packetevents.util.SpigotReflectionUtil.generateEntityId(),Optional.of(UUID.randomUUID()),EntityTypes.LIGHTNING_BOLT,
                new Vector3d(at.getX(),at.getY(),at.getZ()),0f,0f,0f,0,Optional.empty()));
    }
    private static void look(Player viewer,int entity){
        PacketEvents.getAPI().getPlayerManager().sendPacket(viewer,new WrapperPlayServerCamera(entity));
    }

    // ------------------------------------------------------------------------------------ the end
    private void stop(UUID id,boolean window){
        Film film=films.remove(id);
        if(film==null)return;
        if(film.task!=null)film.task.cancel();
        // Back to the player's own eyes before the camera disappears.
        if(film.viewer.isOnline()){
            try{look(film.viewer,film.viewer.getEntityId());}
            catch(RuntimeException|LinkageError failure){plugin.getLogger().log(Level.WARNING,"Kamera podglądu",failure);}
            film.viewer.clearTitle();
            ActionBarBridge.clear(film.viewer,BAR);
        }
        for(Entity actor:film.actors)if(actor.isValid())actor.remove();
        if(window&&film.after!=null&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{if(film.viewer.isOnline()&&!film.viewer.isDead())film.after.run();});
    }
    @EventHandler public void sneak(PlayerToggleSneakEvent event){if(event.isSneaking())stop(event.getPlayer().getUniqueId(),true);}
    @EventHandler public void quit(PlayerQuitEvent event){stop(event.getPlayer().getUniqueId(),false);}
    @EventHandler public void death(PlayerDeathEvent event){stop(event.getPlayer().getUniqueId(),false);}
    @EventHandler public void world(PlayerChangedWorldEvent event){stop(event.getPlayer().getUniqueId(),false);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void teleport(PlayerTeleportEvent event){stop(event.getPlayer().getUniqueId(),false);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void hurt(EntityDamageEvent event){
        if(event.getEntity() instanceof Player player&&films.containsKey(player.getUniqueId())){
            stop(player.getUniqueId(),false);
            Messages.info(player,"Podgląd przerwany, bo ktoś Cię zaatakował albo coś Cię zraniło.");
        }
    }
    // The client clicks at what the camera sees, so nothing may happen in the world while a film is on.
    private boolean busy(Player player){return films.containsKey(player.getUniqueId());}
    @EventHandler(priority=EventPriority.LOWEST) public void use(PlayerInteractEvent event){if(busy(event.getPlayer()))event.setCancelled(true);}
    @EventHandler(priority=EventPriority.LOWEST) public void useEntity(PlayerInteractEntityEvent event){if(busy(event.getPlayer()))event.setCancelled(true);}
    @EventHandler(priority=EventPriority.LOWEST) public void dig(BlockDamageEvent event){if(busy(event.getPlayer()))event.setCancelled(true);}
    @EventHandler(priority=EventPriority.LOWEST) public void broken(BlockBreakEvent event){if(busy(event.getPlayer()))event.setCancelled(true);}
    @EventHandler(priority=EventPriority.LOWEST) public void place(BlockPlaceEvent event){if(busy(event.getPlayer()))event.setCancelled(true);}
    @EventHandler(priority=EventPriority.LOWEST) public void drop(PlayerDropItemEvent event){if(busy(event.getPlayer()))event.setCancelled(true);}
    @EventHandler(priority=EventPriority.LOWEST) public void hit(EntityDamageByEntityEvent event){
        if(event.getDamager() instanceof Player player&&busy(player)||event.getEntity().getPersistentDataContainer().has(marker,PersistentDataType.BYTE))event.setCancelled(true);
    }
}
