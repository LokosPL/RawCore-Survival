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
        final Location block;final ItemDisplay display;final Set<UUID> shown=new HashSet<>();String model;
        final Map<String,ItemDisplay> extras=new HashMap<>();
        Entry(Location block,ItemDisplay display){this.block=block;this.display=display;}
    }
    private final JavaPlugin plugin;private final Map<String,Entry> entries=new HashMap<>();
    private Predicate<Player> audience=p->false;
    public BlockModelDisplay(JavaPlugin plugin){this.plugin=plugin;}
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
    /** A child display that is shown to exactly the same viewers; the caller animates it. */
    public ItemDisplay extra(String key,String id,String model){
        Entry entry=entries.get(key);if(entry==null||!entry.display.isValid())return null;
        ItemDisplay extra=entry.extras.get(id);
        if(extra==null||!extra.isValid()){
            extra=entry.display.getWorld().spawn(entry.display.getLocation(),ItemDisplay.class,d->{
                d.setPersistent(false);d.setVisibleByDefault(false);d.setInvulnerable(true);d.setGravity(false);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);d.setViewRange(2f);
                d.setBrightness(new Display.Brightness(15,15));d.setItemStack(item(model));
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
        Set<UUID> visible=new HashSet<>();
        for(Player viewer:world.getPlayers()){
            if(!audience.test(viewer)||viewer.getLocation().distanceSquared(block)>64*64)continue;
            visible.add(viewer.getUniqueId());
            if(entry.shown.add(viewer.getUniqueId())){
                viewer.showEntity(plugin,entry.display);
                for(ItemDisplay extra:entry.extras.values())if(extra.isValid())viewer.showEntity(plugin,extra);
            }
            // Invisible solid cover preserves the exact native block hitbox and click packets.
            // Re-send after chunk packets; no server block is replaced or made unbreakable.
            viewer.sendBlockChange(block,Material.BARRIER.createBlockData());
        }
        for(UUID id:new HashSet<>(entry.shown))if(!visible.contains(id)){restore(entry,Bukkit.getPlayer(id));entry.shown.remove(id);}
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
