package pl.lokos.core.manager;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.items.CoreItemModels;
import java.util.*;
import java.util.function.Predicate;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * A 3D model in the place of a block. No player is ever sent a false block instead of a real one, so a click, a hit or a
 * reloaded chunk cannot uncover anything. There are two ways to stand:
 * <ul><li>{@link #hull}: the model closes the whole block in itself and the block below stays what it is (plot devices),</li>
 * <li>{@link #show}: the block of the world is an invisible barrier and only players without the pack are sent something to
 * look at with {@link #standIn} (the safe of the bank, the piggy bank).</li></ul>
 */
public final class BlockModelDisplay implements AutoCloseable {
    /** A hull stands this much outside of the block, so that both never share a plane. */
    static final float HULL=1.012f;
    private static final BlockFace[] AROUND={BlockFace.UP,BlockFace.SOUTH,BlockFace.EAST,BlockFace.NORTH,BlockFace.WEST};
    private static final class Entry {
        final Location block;final ItemDisplay display;final Set<UUID> shown=new HashSet<>();String model;
        final Map<String,ItemDisplay> extras=new HashMap<>();final Set<String> bright=new HashSet<>();Display.Brightness light;
        /** Viewers close by who did not get the model at the last check; {@code heals}: how often it was made anew for them. */
        final Set<UUID> missing=new HashSet<>();long checked=System.currentTimeMillis();int heals;
        Entry(Location block,ItemDisplay display){this.block=block;this.display=display;}
    }
    private final JavaPlugin plugin;private final Map<String,Entry> entries=new HashMap<>();
    private final int range;
    private Predicate<Player> audience=p->false;
    public BlockModelDisplay(JavaPlugin plugin){this(plugin,64);}
    /** @param range blocks from which a player sees the model */
    public BlockModelDisplay(JavaPlugin plugin,int range){this.plugin=plugin;this.range=range;}
    public void audience(Predicate<Player> source){audience=Objects.requireNonNull(source);}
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
            var light=bright?new Display.Brightness(15,15):entry.light;
            extra=entry.display.getWorld().spawn(entry.display.getLocation(),ItemDisplay.class,d->{
                d.setPersistent(false);d.setVisibleByDefault(false);d.setInvulnerable(true);d.setGravity(false);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);d.setViewRange(2f);
                d.setBrightness(light);
                d.setItemStack(item(model));
            });
            entry.extras.put(id,extra);if(bright)entry.bright.add(id);else entry.bright.remove(id);
            for(UUID viewer:entry.shown){Player player=Bukkit.getPlayer(viewer);if(player!=null)player.showEntity(plugin,extra);}
        }
        return extra;
    }
    public void show(String key,Location block,String model){show(key,block,model,1f,0f);}
    /** {@code scale} enlarges the model around the block; {@code lift} moves it up (in blocks) so it keeps standing on the floor. */
    public void show(String key,Location block,String model,float scale,float lift){
        World world=block.getWorld();if(world==null||!world.isChunkLoaded(block.getBlockX()>>4,block.getBlockZ()>>4)){remove(key);return;}
        Entry entry=entries.get(key);
        if(entry==null||!entry.display.isValid()||!entry.block.equals(block)){
            remove(key);
            ItemDisplay display=world.spawn(block.clone().add(.5,.5,.5),ItemDisplay.class,d->{
                d.setPersistent(false);d.setVisibleByDefault(false);d.setInvulnerable(true);d.setGravity(false);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);d.setViewRange(2f);
                // No size: the game (and mods that skip hidden entities) may then never leave the model out because of the block inside it.
                d.setDisplayWidth(0f);d.setDisplayHeight(0f);
                if(scale!=1f||lift!=0f)d.setTransformation(new Transformation(new Vector3f(0f,lift,0f),new Quaternionf(),
                        new Vector3f(scale,scale,scale),new Quaternionf()));
            });
            entry=new Entry(block.clone(),display);entries.put(key,entry);
            Integer heals=lost.remove(key);if(heals!=null)entry.heals=heals;
        }
        if(!model.equals(entry.model)){entry.display.setItemStack(item(model));entry.model=model;}
        Set<UUID> visible=new HashSet<>();
        for(Player viewer:world.getPlayers()){
            if(!audience.test(viewer)||viewer.getLocation().distanceSquared(block)>(double)range*range)continue;
            visible.add(viewer.getUniqueId());
            if(entry.shown.add(viewer.getUniqueId())){
                viewer.showEntity(plugin,entry.display);
                for(ItemDisplay extra:entry.extras.values())if(extra.isValid())viewer.showEntity(plugin,extra);
            }
        }
        for(UUID id:new HashSet<>(entry.shown))if(!visible.contains(id)){conceal(entry,Bukkit.getPlayer(id));entry.shown.remove(id);}
        check(key,entry);
    }
    /** Every few seconds: does everybody nearby really have the model? The first miss sends it again, the second one makes it anew. */
    private void check(String key,Entry entry){
        long now=System.currentTimeMillis();
        if(now-entry.checked<CHECK_MS)return;
        entry.checked=now;
        Set<Player> tracked=entry.display.getTrackedBy();Set<UUID> missing=new HashSet<>();
        for(UUID id:entry.shown){
            Player viewer=Bukkit.getPlayer(id);
            if(viewer==null||viewer.isDead()||tracked.contains(viewer)||viewer.getLocation().distanceSquared(entry.block)>CHECK_RANGE*CHECK_RANGE)continue;
            missing.add(id);
        }
        boolean again=!Collections.disjoint(missing,entry.missing);
        entry.missing.clear();
        if(missing.isEmpty()){entry.heals=0;return;}
        if(!again){
            entry.missing.addAll(missing);
            for(UUID id:missing){conceal(entry,Bukkit.getPlayer(id));entry.shown.remove(id);} // the next call shows it again
            return;
        }
        if(entry.heals>=MAX_HEALS)return;
        int heals=entry.heals+1;
        if(now-warned>60_000L){
            warned=now;
            plugin.getLogger().warning("Model "+entry.model+" przy "+entry.block.getBlockX()+" "+entry.block.getBlockY()+" "+entry.block.getBlockZ()
                    +" nie dotarł do gracza stojącego obok. Stawiam go od nowa."+(heals==MAX_HEALS?" Sprawdź entity-tracking-range → display w spigot.yml.":""));
        }
        remove(key);
        lost.put(key,heals);
    }
    private static final long CHECK_MS=5_000L;
    private static final double CHECK_RANGE=16;
    private static final int MAX_HEALS=3;
    private long warned;
    private final Map<String,Integer> lost=new HashMap<>();
    /** A model that is closed on all six sides and hides the real block inside; it is as bright as the air around the block. */
    public void hull(String key,Location block,String model){
        show(key,block,model,HULL,0f);
        Entry entry=entries.get(key);if(entry==null)return;
        var light=light(block.getBlock());
        if(light.equals(entry.light))return;
        entry.light=light;entry.display.setBrightness(light);
        for(var extra:entry.extras.entrySet())if(!entry.bright.contains(extra.getKey())&&extra.getValue().isValid())extra.getValue().setBrightness(light);
    }
    /** There is no light inside of a solid block, so a model standing there would be black. */
    private static Display.Brightness light(Block block){
        int lamps=0,sky=0;
        for(BlockFace face:AROUND){
            Block beside=block.getRelative(face);
            if(!beside.getWorld().isChunkLoaded(beside.getX()>>4,beside.getZ()>>4))continue;
            lamps=Math.max(lamps,beside.getLightFromBlocks());sky=Math.max(sky,beside.getLightFromSky());
        }
        return new Display.Brightness(lamps,sky);
    }
    /** Players without the pack do not see the model; for them the barrier of the world looks like {@code seen}. */
    public void standIn(Location block,BlockData seen){
        World world=block.getWorld();if(world==null)return;
        for(Player viewer:world.getPlayers())
            if(!audience.test(viewer)&&viewer.getLocation().distanceSquared(block)<=(double)range*range)viewer.sendBlockChange(block,seen);
    }
    private void conceal(Entry entry,Player viewer){
        if(viewer==null)return;viewer.hideEntity(plugin,entry.display);for(ItemDisplay extra:entry.extras.values())viewer.hideEntity(plugin,extra);
    }
    public void retain(Set<String> active){for(String key:new HashSet<>(entries.keySet()))if(!active.contains(key))remove(key);}
    public void remove(String key){Entry entry=entries.remove(key);if(entry==null)return;entry.display.remove();for(ItemDisplay extra:entry.extras.values())extra.remove();}
    @Override public void close(){for(String key:new HashSet<>(entries.keySet()))remove(key);}
}
