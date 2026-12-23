package pl.lokos.core.quests;

import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.*;
import pl.lokos.core.manager.RegionManager;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.region.RegionFlag;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** Real survival events. Player-placed blocks remain marked in chunk PDC across restarts. */
public final class QuestActivities implements Listener {
    private final JavaPlugin plugin;private final QuestService quests;private final RegionManager regions;private final PlotsManager plots;
    private final NamespacedKey furnaceOwner,fishBoost;private long ticks;
    private final Map<String,Long> naturalDrops=new HashMap<>();private final Map<UUID,Long> caveCooldown=new HashMap<>();
    private record AnvilQuote(String inputs,int base,int discounted){}
    private final Map<AnvilView,AnvilQuote> anvilQuotes=new WeakHashMap<>();
    public QuestActivities(JavaPlugin plugin,QuestService quests,RegionManager regions,PlotsManager plots){this.plugin=plugin;this.quests=quests;this.regions=regions;this.plots=plots;furnaceOwner=new NamespacedKey(plugin,"quest_furnace_owner");fishBoost=new NamespacedKey(plugin,"quest_fish_speed");}
    private String position(Block b){return b.getWorld().getUID()+":"+b.getX()+":"+b.getY()+":"+b.getZ();}
    private boolean tracked(Material type){return QuestBlockOrigin.tracked(type);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void place(BlockPlaceEvent e){
        Block b=e.getBlockPlaced();QuestBlockOrigin.mark(b);
        if(e instanceof BlockMultiPlaceEvent multi)for(var state:multi.getReplacedBlockStates())QuestBlockOrigin.mark(state.getBlock());
        if(b.getState() instanceof Furnace furnace){furnace.getPersistentDataContainer().set(furnaceOwner,PersistentDataType.STRING,e.getPlayer().getUniqueId().toString());furnace.update(false,false);}
    }
    // Moving even a naturally generated ore changes its provenance. Mark both ends,
    // so piston chains cannot launder a placed ore by overwriting a previous mark.
    private void piston(List<Block> blocks,org.bukkit.block.BlockFace direction){for(Block block:blocks)if(tracked(block.getType())){QuestBlockOrigin.mark(block);Block target=block.getRelative(direction);QuestBlockOrigin.mark(target);}}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void piston(BlockPistonExtendEvent e){piston(e.getBlocks(),e.getDirection());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void retract(BlockPistonRetractEvent e){piston(e.getBlocks(),e.getDirection());piston(e.getBlocks(),e.getDirection().getOppositeFace());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void form(BlockFormEvent e){
        Block block=e.getBlock();
        if(QuestBlockOrigin.replacesWithTrackedMaterial(block.getType(),e.getNewState().getType()))
            QuestBlockOrigin.mark(block);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void entityChange(org.bukkit.event.entity.EntityChangeBlockEvent e){
        Block block=e.getBlock();
        // Lighting redstone ore changes its block data without replacing the ore.
        if(QuestBlockOrigin.replacesWithTrackedMaterial(block.getType(),e.getTo()))
            QuestBlockOrigin.mark(block);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void mine(BlockBreakEvent e){
        Block block=e.getBlock();Player p=e.getPlayer();Material before=block.getType();
        String key=QuestBlockOrigin.miningKey(before);
        if(key==null||!e.isDropItems()||!quests.canAct(p)||quests.onSpawn(p)
                ||regions.inHalo(block.getLocation())||regions.protectedLocation(p,block.getLocation(),RegionFlag.BREAK))return;
        ItemStack tool=p.getInventory().getItemInMainHand();
        if(!tool.getType().name().endsWith("_PICKAXE")||!block.isPreferredTool(tool)
                ||QuestBlockOrigin.artificial(block))return;
        String source=position(block);
        // A cancelled/synthetic event that leaves the block in place cannot earn credit.
        Bukkit.getScheduler().runTask(plugin,()->{if(!e.isCancelled()&&block.getType()!=before&&quests.canAct(p)){QuestBlockOrigin.mark(block);quests.record(p,Set.of(key),1,source);}});
        if(key.equals("mine_IRON_ORE")||key.equals("mine_GOLD_ORE"))naturalDrops.put(source,System.currentTimeMillis()+2000);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void autoSmelt(BlockDropItemEvent e){
        Player p=e.getPlayer();Long until=naturalDrops.remove(position(e.getBlock()));
        if(until==null||until<System.currentTimeMillis()||!quests.canAct(p)||!quests.mastery(p.getUniqueId(),QuestCatalog.Patron.GORNIK)||p.getInventory().getItemInMainHand().containsEnchantment(org.bukkit.enchantments.Enchantment.SILK_TOUCH)||ThreadLocalRandom.current().nextDouble()>=0.05)return;
        for(Item dropped:e.getItems()){ItemStack item=dropped.getItemStack();Material result=item.getType()==Material.RAW_IRON?Material.IRON_INGOT:item.getType()==Material.RAW_GOLD?Material.GOLD_INGOT:null;if(result!=null)dropped.setItemStack(new ItemStack(result,item.getAmount()));}
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)
    public void crops(BlockGrowEvent e){
        if(!(e.getNewState().getBlockData() instanceof org.bukkit.block.data.Ageable crop)
                ||crop.getAge()>=crop.getMaximumAge()||ThreadLocalRandom.current().nextInt(4)!=0)return;
        Block block=e.getBlock();
        if(!Set.of(Material.WHEAT,Material.POTATOES,Material.CARROTS,Material.BEETROOTS,
                Material.NETHER_WART,Material.COCOA,Material.SWEET_BERRY_BUSH).contains(block.getType())
                ||regions.inHalo(block.getLocation()))return;
        for(Player player:block.getWorld().getNearbyPlayers(block.getLocation(),16)){
            var claim=plots.at(block.getLocation());
            if(!quests.employed(player.getUniqueId(),QuestCatalog.Patron.FARMER)||!quests.canAct(player)
                    ||claim!=null&&!claim.memberOrOwner(player.getUniqueId()))continue;
            crop.setAge(crop.getAge()+1);
            e.getNewState().setBlockData(crop);break;
        }
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)
    public void smith(FurnaceExtractEvent e){
        if(quests.canAct(e.getPlayer())&&quests.employed(e.getPlayer().getUniqueId(),QuestCatalog.Patron.KOWAL)){
            int xp=e.getExpToDrop();
            if(xp>0)e.setExpToDrop(xp+xp/4+(ThreadLocalRandom.current().nextInt(4)<xp%4?1:0));
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void smelt(FurnaceExtractEvent e){quests.record(e.getPlayer(),Set.of("smelt_"+e.getItemType().name()),e.getItemAmount(),UUID.randomUUID().toString());}
    @EventHandler(priority=EventPriority.HIGH)public void coffee(FurnaceStartSmeltEvent e){
        if(QuestRules.active(System.currentTimeMillis())==null||!(e.getBlock().getState() instanceof Furnace furnace))return;
        String owner=furnace.getPersistentDataContainer().get(furnaceOwner,PersistentDataType.STRING);if(owner==null)return;
        UUID id;try{id=UUID.fromString(owner);}catch(IllegalArgumentException invalid){return;}var b=quests.board(id);
        Player online=Bukkit.getPlayer(id);if(online!=null&&quests.canAct(online)&&b!=null&&b.account().patron.equals("kowal"))e.setTotalCookTime(Math.max(1,(int)Math.ceil(e.getTotalCookTime()*0.95)));
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void fish(PlayerFishEvent e){
        Player p=e.getPlayer();if(!quests.canAct(p))return;
        if(e.getState()==PlayerFishEvent.State.FISHING&&(quests.employed(p.getUniqueId(),QuestCatalog.Patron.WEDKARZ)||quests.mastery(p.getUniqueId(),QuestCatalog.Patron.WEDKARZ))&&!e.getHook().getPersistentDataContainer().has(fishBoost,PersistentDataType.BYTE)){
            var hook=e.getHook();hook.setWaitTime(Math.max(1,(int)Math.ceil(hook.getMinWaitTime()*0.9)),Math.max(1,(int)Math.ceil(hook.getMaxWaitTime()*0.9)));hook.getPersistentDataContainer().set(fishBoost,PersistentDataType.BYTE,(byte)1);
        }
        if(e.getState()!=PlayerFishEvent.State.CAUGHT_FISH||!(e.getCaught() instanceof Item item)||!Set.of(Material.COD,Material.SALMON,Material.TROPICAL_FISH,Material.PUFFERFISH).contains(item.getItemStack().getType()))return;
        Set<String> keys=new HashSet<>(Set.of("fish_any","fish_"+item.getItemStack().getType().name()));var at=e.getHook().getLocation();String biome=at.getBlock().getBiome().getKey().getKey();
        if(biome.contains("river"))keys.add("fish_river");if(biome.contains("ocean"))keys.add("fish_ocean");
        long time=at.getWorld().getTime();if(time>=13000&&time<=23000)keys.add("fish_night");if(at.getWorld().hasStorm()&&at.getWorld().getHighestBlockYAt(at)<=at.getBlockY())keys.add("fish_rain");
        if(quests.employed(p.getUniqueId(),QuestCatalog.Patron.WEDKARZ)){
            int grams=AnglerAlbum.weigh(p,item);
            if(grams>10000)keys.add("fish_heavy");
        }
        quests.record(p,keys,1,item.getUniqueId().toString());
    }
    @EventHandler(priority=EventPriority.HIGHEST)public void repair(PrepareAnvilEvent e){
        if(!(e.getView().getPlayer() instanceof Player p)||!quests.canAct(p)||!quests.mastery(p.getUniqueId(),QuestCatalog.Patron.KOWAL))return;
        ItemStack left=e.getInventory().getItem(0),right=e.getInventory().getItem(1),result=e.getResult();
        if(left==null||right==null||right.getType()==Material.ENCHANTED_BOOK||result==null||!(left.getItemMeta() instanceof Damageable before)||!(result.getItemMeta() instanceof Damageable after)||before.getDamage()<=after.getDamage())return;
        AnvilView view=e.getView();int base=view.getRepairCost();if(base<1)return;
        String signature=Base64.getEncoder().encodeToString(left.serializeAsBytes())+":"+Base64.getEncoder().encodeToString(right.serializeAsBytes());var previous=anvilQuotes.get(view);
        if(previous!=null&&previous.inputs().equals(signature)&&base==previous.discounted())return;
        int discounted=Math.max(1,(int)Math.ceil(base*0.9));anvilQuotes.put(view,new AnvilQuote(signature,base,discounted));view.setRepairCost(discounted);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void cave(PlayerMoveEvent e){
        if(e.getTo()==null||e.getTo().getBlockY()>=0||e.getFrom().getBlockY()<0&&e.getFrom().getWorld()==e.getTo().getWorld())return;
        Player p=e.getPlayer();if(!quests.canAct(p)||!quests.mastery(p.getUniqueId(),QuestCatalog.Patron.KARTOGRAF)||p.getWorld().getEnvironment()!=World.Environment.NORMAL||p.getWorld().getHighestBlockYAt(e.getTo())<e.getTo().getBlockY()+4)return;
        long now=System.currentTimeMillis();if(caveCooldown.getOrDefault(p.getUniqueId(),0L)>now)return;caveCooldown.put(p.getUniqueId(),now+60_000);
        PotionEffect existing=p.getPotionEffect(PotionEffectType.NIGHT_VISION);if(existing==null||existing.getDuration()<100)p.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION,100,0,true,false,false));
    }
    public void tick(){
        for(Player player:Bukkit.getOnlinePlayers()){
            if(!quests.canAct(player))continue;
            boolean wood=quests.employed(player.getUniqueId(),QuestCatalog.Patron.DRWAL);
            if(!wood&&!quests.employed(player.getUniqueId(),QuestCatalog.Patron.GORNIK))continue;
            if(!player.getInventory().getItemInMainHand().getType().name().endsWith(wood?"_AXE":"_PICKAXE"))continue;
            Block target=player.getTargetBlockExact(5);
            if(target==null||!(wood?org.bukkit.Tag.LOGS.isTagged(target.getType()):target.getType().name().endsWith("_ORE")))continue;
            if(!player.hasPotionEffect(PotionEffectType.HASTE))
                player.addPotionEffect(new PotionEffect(PotionEffectType.HASTE,30,0,true,false,false));
        }
        ticks++;if(ticks%2!=0)return;
        for(Player p:Bukkit.getOnlinePlayers()){
            if(!quests.canAct(p))continue;var b=quests.board(p.getUniqueId());if(b==null||b.job()==null||!b.job().state.equals("ACTIVE")||!b.job().patron.equals("kartograf"))continue;
            var at=p.getLocation();if(at.getWorld().getEnvironment()!=World.Environment.NORMAL||regions.at(at)!=null||regions.inHalo(at)||plots.at(at)!=null||at.distanceSquared(at.getWorld().getSpawnLocation())<128*128)continue;
            String biome=at.getBlock().getBiome().getKey().getKey();var keys=new HashSet<String>();keys.add("explore_any");
            for(String type:List.of("plains","forest","river","desert","taiga","beach"))if(biome.contains(type))keys.add("explore_"+type);
            if(biome.contains("peak")||biome.contains("mountain")||biome.contains("windswept"))keys.add("explore_mountain");if(at.getBlockY()<0)keys.add("explore_cave");
            quests.record(p,keys,1,at.getWorld().getUID()+":"+pl.lokos.core.border.Sectors.ofBlock(at.getBlockX())+":"+pl.lokos.core.border.Sectors.ofBlock(at.getBlockZ()));
        }
        if(ticks%60==0){long now=System.currentTimeMillis();naturalDrops.values().removeIf(until->until<now);caveCooldown.values().removeIf(until->until<now);}
    }
    @EventHandler public void quit(PlayerQuitEvent e){caveCooldown.remove(e.getPlayer().getUniqueId());}
}
