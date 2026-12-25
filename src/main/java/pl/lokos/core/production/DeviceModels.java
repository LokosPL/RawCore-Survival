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
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import pl.lokos.core.manager.BlockModelDisplay;

/**
 * Placed plot blocks look like their items: a 3D machine closed on all sides stands around the real barrel, furnace or
 * lodestone, so hitting, clicking or breaking it never shows the block inside. Players without the resource pack keep seeing
 * the block. Red lights and a still drill mean that a machine stands.
 */
public final class DeviceModels implements AutoCloseable {
    enum Look {
        GENERATOR(Material.BARREL,"core:block_generator","core:block_generator_stop"),
        PORT(Material.BARREL,"core:block_port","core:block_port_stop"),
        SELLER(Material.BLAST_FURNACE,"core:block_seller","core:block_seller_stop"),
        TREASURY(Material.BARREL,"core:block_treasury","core:block_treasury"),
        CORE(Material.LODESTONE,"core:block_core","core:block_core");
        final Material block;final String works,stands;
        Look(Material block,String works,String stands){this.block=block;this.works=works;this.stands=stands;}
    }
    private static final class Shown {
        final Look look;boolean works;long until;float angle;
        Shown(Look look){this.look=look;}
    }
    private static final int RANGE=56;
    /** A device that nobody reported for so long is gone. One that is taken down is hidden at once. */
    private static final long LIFE=300_000L;
    private static final BlockFace[] SIDES={BlockFace.SOUTH,BlockFace.EAST,BlockFace.NORTH,BlockFace.WEST};
    private final JavaPlugin plugin;private final BlockModelDisplay models;private final Map<Block,Shown> devices=new HashMap<>();private final BukkitTask ticker;

    public DeviceModels(JavaPlugin plugin,Predicate<Player> audience){
        this.plugin=plugin;models=new BlockModelDisplay(plugin,RANGE);models.audience(audience);
        ticker=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,60L,20L);
    }
    /** Reports a standing device and its state; call it regularly. */
    void show(Block block,Look look,boolean works){
        var device=devices.get(block);
        boolean fresh=device==null||device.look!=look;
        if(fresh){device=new Shown(look);devices.put(block,device);}
        long now=System.currentTimeMillis();
        device.works=works;device.until=now+LIFE;
        if(fresh)draw(block,device,now); // a device that was just placed must not be a barrel for a moment
    }
    void hide(Block block){if(devices.remove(block)!=null)models.remove(key(block));}
    private static String key(Block block){return block.getWorld().getUID()+":"+block.getX()+":"+block.getY()+":"+block.getZ();}

    private void tick(){
        long now=System.currentTimeMillis();
        for(var entry:new ArrayList<>(devices.entrySet()))draw(entry.getKey(),entry.getValue(),now);
    }
    /** One machine that cannot be drawn must never stop the others. */
    private void draw(Block block,Shown device,long now){
        try{render(block,device,now);}
        catch(RuntimeException error){
            models.remove(key(block));
            if(now-warned<60_000L)return;
            warned=now;
            plugin.getLogger().log(java.util.logging.Level.WARNING,"Model "+device.look+" przy "+block.getX()+" "+block.getY()+" "+block.getZ()+" nie wczytał się, ponowię.",error);
        }
    }
    private long warned;
    private void render(Block block,Shown device,long now){
        String key=key(block);
        if(device.until<now){hide(block);return;}
        if(!block.getWorld().isChunkLoaded(block.getX()>>4,block.getZ()>>4)||!near(block)){models.remove(key);return;}
        if(block.getType()!=device.look.block){hide(block);return;}
        models.hull(key,block.getLocation(),device.works?device.look.works:device.look.stands);
        move(key,device);
        models.turn(key,yaw(front(block,device.look)));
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
            turn(drill,0f,.6f/16f,8.5f/16f,device.angle);
        }else if(device.look==Look.CORE){
            ItemDisplay crystal=models.extra(key,"crystal","core:block_core_crystal",true);
            if(crystal==null)return;
            device.angle=(device.angle+40f)%360f;
            turn(crystal,0f,(14.6f+((int)(device.angle/40f)%2==0?.4f:-.2f))/16f,0f,device.angle);
        }
    }
    /** A fresh part still lies in the middle of the block; it must jump to its place instead of flying there. */
    private static boolean placed(ItemDisplay part){return part.getTransformation().getTranslation().lengthSquared()>0f;}
    private static void turn(ItemDisplay part,float x,float y,float z,float degrees){
        part.setInterpolationDelay(0);part.setInterpolationDuration(placed(part)?20:0);
        part.setTransformation(new Transformation(new Vector3f(x,y,z),new Quaternionf().rotateY((float)Math.toRadians(degrees)),new Vector3f(1,1,1),new Quaternionf()));
    }

    // ---- which side is the front ------------------------------------------------------------------------------------------
    /** The front is the side of the real block. It is written down there, so nothing that is built around a machine ever turns it. */
    private BlockFace front(Block block,Look look){
        if(look==Look.CORE||!(block.getBlockData() instanceof Directional data))return BlockFace.SOUTH;
        BlockFace face=front(data.getFacing(),side->room(block,side));
        if(face!=data.getFacing())save(block,data,face);
        return face;
    }
    private static void save(Block block,Directional data,BlockFace face){data.setFacing(face);block.setBlockData(data,false);}
    private static int room(Block block,BlockFace side){
        int room=0;
        while(room<2&&block.getRelative(side,room+1).isPassable())room++;
        return room;
    }
    /** A machine placed from above or below has no front yet and takes its freest side, once. Any other keeps the side it has. */
    static BlockFace front(BlockFace own,ToIntFunction<BlockFace> room){
        if(own.getModY()==0)return own;
        BlockFace best=BlockFace.SOUTH;int most=0;
        for(BlockFace face:SIDES){int free=room.applyAsInt(face);if(free>most){most=free;best=face;}}
        return best;
    }
    /** A machine that was just placed looks at the player, also when he looked at the floor. */
    static void placed(Block block,Player player){
        if(block.getBlockData() instanceof Directional data&&data.getFacing().getModY()!=0)save(block,data,player.getFacing().getOppositeFace());
    }
    /** Turns a machine to its next side; false for blocks without a front. */
    boolean turn(Block block){
        var device=devices.get(block);
        if(device==null||!(block.getBlockData() instanceof Directional data))return false;
        save(block,data,next(data.getFacing()));
        draw(block,device,System.currentTimeMillis());
        return true;
    }
    static BlockFace next(BlockFace face){
        for(int i=0;i<SIDES.length;i++)if(SIDES[i]==face)return SIDES[(i+3)%SIDES.length];
        return BlockFace.SOUTH;
    }
    static float yaw(BlockFace face){return switch(face){case WEST->90f;case NORTH->180f;case EAST->-90f;default->0f;};}

    @Override public void close(){ticker.cancel();devices.clear();models.close();}
}
