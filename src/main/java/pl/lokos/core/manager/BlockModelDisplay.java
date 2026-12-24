package pl.lokos.core.manager;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.items.CoreItemModels;
import java.util.*;
import java.util.function.Predicate;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Packet-only furniture cover: the signed physical block, collision and interactions stay authoritative. */
public final class BlockModelDisplay implements AutoCloseable {
    private static final class Entry {
        final Location block;final ItemDisplay display;final Set<UUID> shown=new HashSet<>();String model;int beat;
        final Map<String,ItemDisplay> extras=new HashMap<>();
        /** Players who are digging the block: until then they get the real one, because an invisible cover cannot be broken. */
        final Map<UUID,Long> open=new HashMap<>();
        Entry(Location block,ItemDisplay display){this.block=block;this.display=display;}
    }
    private final JavaPlugin plugin;private final Map<String,Entry> entries=new HashMap<>();
    private final int range,resend;
    private Predicate<Player> audience=p->false;
    public BlockModelDisplay(JavaPlugin plugin){this(plugin,64,1);}
    /** @param range blocks from which a player sees the model; @param resend the cover is sent again at every n-th refresh */
    public BlockModelDisplay(JavaPlugin plugin,int range,int resend){this.plugin=plugin;this.range=range;this.resend=Math.max(1,resend);}
    public void audience(Predicate<Player> source){audience=Objects.requireNonNull(source);}
    public void show(String key,Location block,String model){show(key,block,model,1f,0f);}
    /** Model id "core:name" is used as an item_model directly; any other id comes from the generated registry. */
    private static ItemStack item(String model){
        if(model.startsWith("core:")){
            ItemStack stack=new ItemStack(Material.PAPER);
            var meta=stack.getItemMeta();
            meta.setItemModel(NamespacedKey.fromString(model));
            stack.setItemMeta(meta);
            return stack;
        }
        return CoreItemModels.apply(new ItemStack(Material.PAPER),model);
    }
    /** The model display itself (null until {@link #show} created it). */
    public ItemDisplay display(String key){Entry entry=entries.get(key);return entry==null||!entry.display.isValid()?null:entry.display;}
    /** Turns the model with all its parts; at 0 the front drawn towards +z looks south, like the yaw of a player. */
    public void turn(String key,float yaw){
        Entry entry=entries.get(key);if(entry==null)return;
        if(Math.abs(entry.display.getYaw()-yaw)>.01f)entry.display.setRotation(yaw,0);
        for(ItemDisplay extra:entry.extras.values())if(extra.isValid()&&Math.abs(extra.getYaw()-yaw)>.01f)extra.setRotation(yaw,0);
    }
    /** A child display that is shown to exactly the same viewers; the caller animates it. */
    public ItemDisplay extra(String key,String id,String model){return extra(key,id,model,true);}
    /** {@code bright}: always fully lit; otherwise it is lit like the model it belongs to. */
    public ItemDisplay extra(String key,String id,String model,boolean bright){
        Entry entry=entries.get(key);if(entry==null||!entry.display.isValid())return null;
        ItemDisplay extra=entry.extras.get(id);
        if(extra==null||!extra.isValid()){
            extra=entry.display.getWorld().spawn(entry.display.getLocation(),ItemDisplay.class,d->{
                d.setPersistent(false);d.setVisibleByDefault(false);d.setInvulnerable(true);d.setGravity(false);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);d.setViewRange(2f);
                if(bright)d.setBrightness(new Display.Brightness(15,15));
                d.setItemStack(item(model));
            });
            entry.extras.put(id,extra);
            for(UUID viewer:entry.shown){Player player=Bukkit.getPlayer(viewer);if(player!=null)player.showEntity(plugin,extra);}
        }
        return extra;
    }
    /** {@code scale} enlarges the model around the block; {@code lift} moves it up (in blocks) so it keeps standing on the floor. */
    public void show(String key,Location block,String model,float scale,float lift){
        World world=block.getWorld();if(world==null||!world.isChunkLoaded(block.getBlockX()>>4,block.getBlockZ()>>4)){remove(key);return;}
        Entry entry=entries.get(key);
        if(entry==null||!entry.display.isValid()||!entry.block.equals(block)){
            remove(key);
            ItemDisplay display=world.spawn(block.clone().add(.5,.5,.5),ItemDisplay.class,d->{
                d.setPersistent(false);d.setVisibleByDefault(false);d.setInvulnerable(true);d.setGravity(false);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);d.setViewRange(2f);
                d.setDisplayWidth(1.6f*scale);d.setDisplayHeight(1.6f*scale);
                if(scale!=1f||lift!=0f)d.setTransformation(new Transformation(new Vector3f(0f,lift,0f),new Quaternionf(),
                        new Vector3f(scale,scale,scale),new Quaternionf()));
            });
            entry=new Entry(block.clone(),display);entries.put(key,entry);
        }
        if(!model.equals(entry.model)){entry.display.setItemStack(item(model));entry.model=model;}
        long now=System.currentTimeMillis();entry.open.values().removeIf(until->until<now);
        boolean again=entry.beat++%resend==0;
        Set<UUID> visible=new HashSet<>();
        for(Player viewer:world.getPlayers()){
            if(!audience.test(viewer)||viewer.getLocation().distanceSquared(block)>(double)range*range)continue;
            visible.add(viewer.getUniqueId());
            boolean fresh=entry.shown.add(viewer.getUniqueId());
            if(fresh){
                viewer.showEntity(plugin,entry.display);
                for(ItemDisplay extra:entry.extras.values())if(extra.isValid())viewer.showEntity(plugin,extra);
            }
            // Invisible solid cover preserves the exact native block hitbox and click packets.
            // Re-send after chunk packets; no server block is replaced or made unbreakable.
            if((fresh||again)&&!entry.open.containsKey(viewer.getUniqueId()))cover(entry,viewer);
        }
        for(UUID id:new HashSet<>(entry.shown))if(!visible.contains(id)){restore(entry,Bukkit.getPlayer(id));entry.shown.remove(id);}
    }
    private static void cover(Entry entry,Player viewer){viewer.sendBlockChange(entry.block,Material.BARRIER.createBlockData());}
    /** Does this player see the model instead of the block? */
    public boolean covers(String key,Player viewer){Entry entry=entries.get(key);return entry!=null&&entry.shown.contains(viewer.getUniqueId());}
    /** Gives the player the real block for a moment, so that it can be broken; the model stays in its place. */
    public void uncover(String key,Player viewer,long millis){
        Entry entry=entries.get(key);if(entry==null||!entry.shown.contains(viewer.getUniqueId()))return;
        entry.open.put(viewer.getUniqueId(),System.currentTimeMillis()+millis);
        viewer.sendBlockChange(entry.block,entry.block.getBlock().getBlockData());
    }
    /** The server confirms every click with the real block; this puts the cover back at once. */
    public void recover(String key,Player viewer){
        Entry entry=entries.get(key);
        if(entry!=null&&viewer.isOnline()&&entry.shown.contains(viewer.getUniqueId())&&!entry.open.containsKey(viewer.getUniqueId()))cover(entry,viewer);
    }
    private void restore(Entry entry,Player viewer){
        if(viewer==null)return;viewer.hideEntity(plugin,entry.display);for(ItemDisplay extra:entry.extras.values())viewer.hideEntity(plugin,extra);
        if(viewer.getWorld().equals(entry.block.getWorld())&&entry.block.getWorld().isChunkLoaded(entry.block.getBlockX()>>4,entry.block.getBlockZ()>>4))
            viewer.sendBlockChange(entry.block,entry.block.getBlock().getBlockData());
    }
    public void retain(Set<String> active){for(String key:new HashSet<>(entries.keySet()))if(!active.contains(key))remove(key);}
    public void remove(String key){Entry entry=entries.remove(key);if(entry==null)return;for(UUID id:entry.shown)restore(entry,Bukkit.getPlayer(id));entry.display.remove();for(ItemDisplay extra:entry.extras.values())extra.remove();}
    @Override public void close(){for(String key:new HashSet<>(entries.keySet()))remove(key);}
}
