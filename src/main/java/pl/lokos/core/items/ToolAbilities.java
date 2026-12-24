package pl.lokos.core.items;

import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.quests.QuestService;
import java.util.*;

/** Special tools that do what no enchantment can: fell a whole tree, dig 3 by 3, replant a field, pull in loot. Sneaking turns the area off. */
public final class ToolAbilities implements Listener {
    static final int TREE=64,TREE_RADIUS=6;
    private static final double MAGNET=6;
    private static final Map<Material,Material> SOIL=Map.of(Material.WHEAT,Material.FARMLAND,Material.CARROTS,Material.FARMLAND,Material.POTATOES,Material.FARMLAND,
            Material.BEETROOTS,Material.FARMLAND,Material.NETHER_WART,Material.SOUL_SAND);
    private final JavaPlugin plugin;private final SpecialItemService items;private final QuestService quests;private final PlotsManager plots;
    public ToolAbilities(JavaPlugin plugin,SpecialItemService items,QuestService quests,PlotsManager plots){this.plugin=plugin;this.items=items;this.quests=quests;this.plots=plots;}

    private String held(Player p){
        ItemStack tool=p.getInventory().getItemInMainHand();String id=items.identity(tool);
        return id!=null&&items.signaturesReady()&&items.isSpecial(tool.clone(),id)?id:"";
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void use(BlockBreakEvent e){
        Player p=e.getPlayer();Block block=e.getBlock();
        if(p.getGameMode()!=GameMode.SURVIVAL||!quests.canAct(p))return;
        Material type=block.getType();
        boolean crop=ripe(block),log=Tag.LOGS.isTagged(type),soft=Tag.MINEABLE_SHOVEL.isTagged(type)&&type!=Material.FARMLAND;
        if(!crop&&!log&&!soft)return;
        String id=held(p);boolean sweep=!p.isSneaking()&&!ToolSweep.active(p);
        if(crop&&(id.equals("motyka_rolnika")||id.equals("sierp_urodzaju"))){
            replant(block,type);
            if(sweep&&id.equals("sierp_urodzaju"))for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)
                if((x!=0||z!=0)&&ripe(block.getRelative(x,0,z))&&!ToolSweep.breakBlock(p,block.getRelative(x,0,z)))return;
        }else if(log&&sweep&&id.equals("topor_lesnika"))fell(p,block);
        else if(soft&&sweep&&id.equals("lopata_odkrywcy"))dig(p,block);
    }

    // ---- pickaxe of the Nether -------------------------------------------------------------------------------------
    /** What the pickaxe melts at once; everything else falls as it is. */
    static final Map<Material,Material> MELTED=Map.of(Material.RAW_IRON,Material.IRON_INGOT,Material.RAW_GOLD,Material.GOLD_INGOT,Material.RAW_COPPER,Material.COPPER_INGOT,
            Material.ANCIENT_DEBRIS,Material.NETHERITE_SCRAP);
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)public void melt(org.bukkit.event.block.BlockDropItemEvent e){
        Player p=e.getPlayer();
        if(p.isSneaking()||p.getGameMode()!=GameMode.SURVIVAL||e.getItems().stream().noneMatch(item->MELTED.containsKey(item.getItemStack().getType()))||!quests.canAct(p)||!held(p).equals("kilof_zaru"))return;
        for(Item item:e.getItems()){
            Material melted=MELTED.get(item.getItemStack().getType());
            if(melted!=null)item.setItemStack(new ItemStack(melted,item.getItemStack().getAmount()));
        }
        e.getBlock().getWorld().spawnParticle(Particle.FLAME,e.getBlock().getLocation().add(.5,.5,.5),8,.25,.25,.25,.01);
    }

    // ---- hoe and sickle --------------------------------------------------------------------------------------------
    private static boolean ripe(Block block){return SOIL.containsKey(block.getType())&&block.getBlockData() instanceof Ageable crop&&crop.getAge()>=crop.getMaximumAge();}
    private void replant(Block block,Material crop){
        Bukkit.getScheduler().runTask(plugin,()->{if(block.getType().isAir()&&block.getRelative(BlockFace.DOWN).getType()==SOIL.get(crop))block.setType(crop);});
    }

    // ---- axe -------------------------------------------------------------------------------------------------------
    /** Logs of the tree above and around the cut one, lowest first; empty when it is not a grown tree (no natural leaves). */
    static List<Block> tree(Block cut){
        Material wood=cut.getType();Set<Block> seen=new HashSet<>(Set.of(cut));Deque<Block> open=new ArrayDeque<>(List.of(cut));List<Block> logs=new ArrayList<>();int leaves=0;
        while(!open.isEmpty()&&logs.size()<TREE){
            Block now=open.poll();
            for(int x=-1;x<=1;x++)for(int y=-1;y<=1;y++)for(int z=-1;z<=1;z++){
                Block next=now.getRelative(x,y,z);
                if(next.getY()<cut.getY()||Math.abs(next.getX()-cut.getX())>TREE_RADIUS||Math.abs(next.getZ()-cut.getZ())>TREE_RADIUS||!seen.add(next))continue;
                if(next.getType()==wood){open.add(next);logs.add(next);}
                else if(next.getBlockData() instanceof Leaves leaf&&!leaf.isPersistent())leaves++;
            }
        }
        if(leaves<4)return List.of();
        logs.sort(java.util.Comparator.comparingInt(Block::getY));
        return logs;
    }
    private void fell(Player p,Block cut){
        var logs=tree(cut);if(logs.isEmpty())return;
        Material wood=cut.getType();var left=new ArrayDeque<>(logs);
        new BukkitRunnable(){@Override public void run(){
            for(int i=0;i<3;i++){
                Block log=left.poll();
                if(log==null||!p.isOnline()||p.isDead()||p.getWorld()!=log.getWorld()||p.getLocation().distanceSquared(log.getLocation())>900||!held(p).equals("topor_lesnika")){cancel();return;}
                if(log.getType()==wood&&!ToolSweep.breakBlock(p,log)){cancel();return;}
            }
        }}.runTaskTimer(plugin,1L,1L);
    }

    // ---- shovel ----------------------------------------------------------------------------------------------------
    private void dig(Player p,Block block){
        BlockFace face=p.getTargetBlockFace(6);if(face==null)return;
        float hardness=block.getType().getHardness();int rise=lowest(block.getY(),(int)Math.floor(p.getLocation().getY()+.2))-block.getY()+1;
        for(int a=-1;a<=1;a++)for(int b=-1;b<=1;b++){
            // Into a wall a is the height; down or up only the clicked layer is dug.
            Block next=face.getModY()!=0?block.getRelative(a,0,b):face.getModX()!=0?block.getRelative(0,a+rise,b):block.getRelative(b,a+rise,0);
            if(next.equals(block))continue;
            Material type=next.getType();
            if(!Tag.MINEABLE_SHOVEL.isTagged(type)||type==Material.FARMLAND||type.getHardness()>hardness+.2f)continue;
            if(!held(p).equals("lopata_odkrywcy")||!ToolSweep.breakBlock(p,next))return;
        }
    }

    /** The lowest of the three rows dug in a wall: around the clicked block, but never under it and never under the feet of the player. */
    static int lowest(int clicked,int feet){return clicked<=feet?clicked:Math.max(clicked-1,feet);}

    // ---- magnet ----------------------------------------------------------------------------------------------------
    /** Four times a second: loot without an owner that no other player is nearer to flies to the hand. */
    public void tick(){
        for(Player p:Bukkit.getOnlinePlayers()){
            ItemStack magnet=p.getInventory().getItemInOffHand();
            if(!"magnes_zbieracza".equals(items.identity(magnet))||p.getGameMode()!=GameMode.SURVIVAL||!quests.canAct(p)||quests.onSpawn(p)
                    ||!items.signaturesReady()||!items.isSpecial(magnet.clone(),"magnes_zbieracza"))continue;
            for(Entity near:p.getNearbyEntities(MAGNET,MAGNET,MAGNET))if(near instanceof Item item&&mine(p,item)){
                Vector pull=p.getLocation().add(0,.6,0).toVector().subtract(item.getLocation().toVector());
                if(pull.lengthSquared()>1)item.setVelocity(pull.normalize().multiply(.42).setY(pull.getY()*.3+.08));
            }
        }
    }
    private boolean mine(Player p,Item item){
        if(item.getPickupDelay()>0||!item.canPlayerPickup()||item.getThrower()!=null||item.getOwner()!=null&&!item.getOwner().equals(p.getUniqueId())
                ||!item.getPersistentDataContainer().isEmpty()||p.getInventory().firstEmpty()<0&&!p.getInventory().containsAtLeast(item.getItemStack(),1))return false;
        var plot=plots.at(item.getLocation());if(plot!=null&&!plot.memberOrOwner(p.getUniqueId()))return false;
        double mine=item.getLocation().distanceSquared(p.getLocation());
        for(Player other:item.getWorld().getNearbyPlayers(item.getLocation(),MAGNET+2))
            if(other!=p&&other.getGameMode()==GameMode.SURVIVAL&&other.getLocation().distanceSquared(item.getLocation())<mine)return false;
        return true;
    }
}
