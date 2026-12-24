package pl.lokos.core.production;

import java.util.*;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockDamageAbortEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import pl.lokos.core.manager.BlockModelDisplay;

/**
 * Placed plot blocks look like their items: a 3D machine is shown over the real barrel, furnace or lodestone. The block itself
 * never changes; players without the resource pack keep seeing it. Red lights and a still drill mean that a machine stands.
 */
public final class DeviceModels implements Listener,AutoCloseable {
    enum Look {
        GENERATOR(Material.BARREL,"core:block_generator","core:block_generator_stop"),
        PORT(Material.BARREL,"core:block_port","core:block_port_stop"),
        SELLER(Material.BLAST_FURNACE,"core:block_seller","core:block_seller_stop"),
        CORE(Material.LODESTONE,"core:block_core","core:block_core");
        final Material block;final String works,stands;
        Look(Material block,String works,String stands){this.block=block;this.works=works;this.stands=stands;}
    }
    private static final class Shown {
        final Look look;boolean works;long until;float yaw,angle;long turned;
        Shown(Look look){this.look=look;}
    }
    private static final int RANGE=40;
    /** A device that nobody reported for so long is gone. */
    private static final long LIFE=20_000L;
    private static final BlockFace[] SIDES={BlockFace.SOUTH,BlockFace.EAST,BlockFace.NORTH,BlockFace.WEST};
    private final JavaPlugin plugin;private final BlockModelDisplay models;private final Map<Block,Shown> devices=new HashMap<>();private final BukkitTask ticker;

    public DeviceModels(JavaPlugin plugin,Predicate<Player> audience){
        this.plugin=plugin;models=new BlockModelDisplay(plugin,RANGE,4);models.audience(audience);
        ticker=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,60L,20L);
    }
    /** Reports a standing device and its state; call it regularly. */
    void show(Block block,Look look,boolean works){
        var device=devices.get(block);
        if(device==null||device.look!=look){device=new Shown(look);devices.put(block,device);}
        device.works=works;device.until=System.currentTimeMillis()+LIFE;
    }
    void hide(Block block){if(devices.remove(block)!=null)models.remove(key(block));}
    private static String key(Block block){return block.getWorld().getUID()+":"+block.getX()+":"+block.getY()+":"+block.getZ();}

    private void tick(){
        long now=System.currentTimeMillis();
        for(var entry:new ArrayList<>(devices.entrySet())){
            Block block=entry.getKey();var device=entry.getValue();String key=key(block);
            if(device.until<now){hide(block);continue;}
            if(!block.getWorld().isChunkLoaded(block.getX()>>4,block.getZ()>>4)||!near(block)){models.remove(key);continue;}
            if(block.getType()!=device.look.block){hide(block);continue;}
            if(now-device.turned>10_000L){device.turned=now;device.yaw=yaw(front(block,device.look));}
            models.show(key,block.getLocation(),device.works?device.look.works:device.look.stands);
            move(key,device);
            models.turn(key,device.yaw);
        }
    }
    private static boolean near(Block block){
        var at=block.getLocation();
        for(Player player:block.getWorld().getPlayers())if(player.getLocation().distanceSquared(at)<=RANGE*RANGE)return true;
        return false;
    }
    /** The drill of a working generator and the crystal of the plot turn; both are drawn around the middle of their own model. */
    private void move(String key,Shown device){
        if(device.look==Look.GENERATOR){
            ItemDisplay drill=models.extra(key,"drill","core:block_generator_drill",false);
            if(drill==null||!device.works&&placed(drill))return;
            if(device.works)device.angle=(device.angle+150f)%360f;
            turn(drill,0f,.2f/16f,4.6f/16f,device.angle);
        }else if(device.look==Look.CORE){
            ItemDisplay crystal=models.extra(key,"crystal","core:block_core_crystal",true);
            if(crystal==null)return;
            device.angle=(device.angle+40f)%360f;
            turn(crystal,0f,(4f+((int)(device.angle/40f)%2==0?.4f:-.2f))/16f,0f,device.angle);
        }
    }
    /** A fresh part still lies in the middle of the block; it must jump to its place instead of flying there. */
    private static boolean placed(ItemDisplay part){return part.getTransformation().getTranslation().lengthSquared()>0f;}
    private static void turn(ItemDisplay part,float x,float y,float z,float degrees){
        part.setInterpolationDelay(0);part.setInterpolationDuration(placed(part)?20:0);
        part.setTransformation(new Transformation(new Vector3f(x,y,z),new Quaternionf().rotateY((float)Math.toRadians(degrees)),new Vector3f(1,1,1),new Quaternionf()));
    }

    // ---- which side is the front ------------------------------------------------------------------------------------------
    private BlockFace front(Block block,Look look){
        if(look==Look.CORE)return BlockFace.SOUTH;
        var row=row(block,look);var votes=new EnumMap<BlockFace,Integer>(BlockFace.class);
        if(row.size()>1)for(Block at:row)for(BlockFace side:SIDES)if(room(at,side)>0)votes.merge(side,1,Integer::sum);
        return front(block.getBlockData() instanceof Directional directional?directional.getFacing():BlockFace.UP,side->room(block,side),votes);
    }
    private static int room(Block block,BlockFace side){
        int room=0;
        while(room<2&&block.getRelative(side,room+1).isPassable())room++;
        return room;
    }
    /** Machines of one kind that touch each other on the same floor. */
    private Set<Block> row(Block start,Look look){
        var row=new LinkedHashSet<Block>(List.of(start));var open=new ArrayDeque<Block>(row);
        while(!open.isEmpty()&&row.size()<32){
            Block now=open.poll();
            for(BlockFace side:SIDES){
                Block next=now.getRelative(side);var device=devices.get(next);
                if(device!=null&&device.look==look&&row.add(next))open.add(next);
            }
        }
        return row;
    }
    /**
     * A single machine looks where it was placed, or into the freest side when it is walled in or was placed from above. Machines
     * that touch vote: each one looks to its free side that most of them have, so a row never has a machine turned sideways at its end.
     */
    static BlockFace front(BlockFace own,ToIntFunction<BlockFace> room,Map<BlockFace,Integer> votes){
        boolean side=own.getModY()==0;
        if(votes.isEmpty()&&side&&room.applyAsInt(own)>0)return own;
        BlockFace best=side?own:BlockFace.SOUTH;int most=0;
        for(BlockFace face:SIDES){
            int free=room.applyAsInt(face);if(free==0)continue;
            int score=votes.getOrDefault(face,0)*3+free;
            if(score>most){most=score;best=face;}
        }
        return best;
    }
    static float yaw(BlockFace face){return switch(face){case WEST->90f;case NORTH->180f;case EAST->-90f;default->0f;};}

    // ---- the real block under the model -----------------------------------------------------------------------------------
    @EventHandler(priority=EventPriority.MONITOR)public void dig(BlockDamageEvent event){
        if(devices.containsKey(event.getBlock()))models.uncover(key(event.getBlock()),event.getPlayer(),12_000L);
    }
    @EventHandler(priority=EventPriority.MONITOR)public void stop(BlockDamageAbortEvent event){
        if(devices.containsKey(event.getBlock()))models.uncover(key(event.getBlock()),event.getPlayer(),1_000L);
    }
    /** The server answers a click with the real state of the block and of the one beside it. */
    @EventHandler(priority=EventPriority.MONITOR)public void click(PlayerInteractEvent event){
        Block block=event.getClickedBlock();
        if(event.getAction()!=Action.RIGHT_CLICK_BLOCK||block==null)return;
        for(Block at:List.of(block,block.getRelative(event.getBlockFace())))if(devices.containsKey(at)){
            Player player=event.getPlayer();
            Bukkit.getScheduler().runTaskLater(plugin,()->models.recover(key(at),player),2L);
        }
    }
    @Override public void close(){ticker.cancel();devices.clear();models.close();}
}
