package pl.lokos.core.items;

import org.bukkit.*;
import org.bukkit.attribute.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.*;
import pl.lokos.core.crates.*;
import pl.lokos.core.gui.Celebration;
import pl.lokos.core.helpers.*;
import pl.lokos.core.items.sets.ArmorSet;
import pl.lokos.core.manager.RegionManager;
import pl.lokos.core.quests.*;
import pl.lokos.core.region.RegionFlag;
import pl.lokos.core.rewards.KeyInbox;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Armour sets on Survival: parts fall while a player mines, fights, fishes or explores, and worn parts give a bonus.
 * Progress is kept in the player's own data next to the inventory, so a part and its record are always saved together.
 */
public final class ArmorSetService implements Listener,AutoCloseable {
    private static final NamespacedKey REWARDED=new NamespacedKey("core","set_rewards"),STEP=new NamespacedKey("core","set_step"),FALL=new NamespacedKey("core","set_fall");
    private static final Set<Material> FISH=Set.of(Material.COD,Material.SALMON,Material.TROPICAL_FISH,Material.PUFFERFISH);
    private static final Set<EntityDamageEvent.DamageCause> HEAT=EnumSet.of(EntityDamageEvent.DamageCause.FIRE,EntityDamageEvent.DamageCause.FIRE_TICK,
            EntityDamageEvent.DamageCause.LAVA,EntityDamageEvent.DamageCause.HOT_FLOOR);
    private static final double DOUBLE=.15;
    private final JavaPlugin plugin;private final SpecialItemService items;private final QuestService quests;private final RegionManager regions;private final KeyInbox keys;
    private final Map<UUID,EnumMap<ArmorSet,Integer>> worn=new HashMap<>();
    private record Kill(Location at,long when){}
    private final Map<UUID,Kill> kills=new HashMap<>();private final Map<UUID,Long> casts=new HashMap<>();
    private final Map<Location,Long> doubled=new HashMap<>();
    public ArmorSetService(JavaPlugin plugin,SpecialItemService items,QuestService quests,RegionManager regions,KeyInbox keys){
        this.plugin=plugin;this.items=items;this.quests=quests;this.regions=regions;this.keys=keys;
    }

    // ---- progress --------------------------------------------------------------------------------------------------
    private static NamespacedKey key(ArmorSet set){return new NamespacedKey("core","set_hunt_"+set.id());}
    public ArmorSet.Hunt hunt(Player player,ArmorSet set){
        int[] data=player.getPersistentDataContainer().get(key(set),PersistentDataType.INTEGER_ARRAY);
        return data==null||data.length!=2?ArmorSet.Hunt.NONE:new ArmorSet.Hunt(data[0],data[1]);
    }
    /** Genuine parts of the set worn now (0–4), refreshed every second. */
    public int worn(Player player,ArmorSet set){var counts=worn.get(player.getUniqueId());return counts==null?0:counts.getOrDefault(set,0);}

    private void act(Player player,ArmorSet set){
        if(!items.signaturesReady())return;
        var before=hunt(player,set);var random=ThreadLocalRandom.current();
        var result=set.act(before,random.nextDouble(),random.nextDouble());
        if(!result.hunt().equals(before))player.getPersistentDataContainer().set(key(set),PersistentDataType.INTEGER_ARRAY,new int[]{result.hunt().since(),result.hunt().found()});
        if(before.equals(ArmorSet.Hunt.NONE)&&result.find()==null)
            Messages.info(player,"Zbierasz części zestawu "+set.title()+". Postęp zobaczysz w /przedmioty zestawy.");
        if(result.find()!=null)found(player,set,result.hunt(),result.find());
    }
    private void found(Player player,ArmorSet set,ArmorSet.Hunt now,ArmorSet.Find find){
        String id=set.parts().get(find.part());ItemStack part=items.create(id);
        String name=ItemStyle.visibleName(items.config().get(id).name());
        for(ItemStack rest:player.getInventory().addItem(part).values()){
            Item dropped=player.getWorld().dropItem(player.getLocation(),rest);dropped.setOwner(player.getUniqueId());dropped.setUnlimitedLifetime(true);
        }
        boolean complete=find.fresh()&&now.complete();
        Celebration.play(player,complete?"CAŁY ZESTAW!":find.fresh()?"CZĘŚĆ ZESTAWU":"DRUGA SZTUKA",find.fresh()?name+" • "+now.count()+" z 4":name,complete);
        var card=ChatCard.titled(complete?"Cały zestaw":"Część zestawu").accent(complete?ChatCard.TIP:ChatCard.EVENT).icon(player,"[prezent]")
                .line("Masz: "+ChatCard.VALUE+name+ChatCard.TEXT+".");
        if(!find.fresh())card.line("Ten zestaw masz już cały. Drugą sztukę możesz sprzedać na rynku.");
        else if(complete)card.line("Załóż wszystkie cztery części. "+set.four());
        else card.line("Masz "+now.count()+" z 4 części. Noś dwie, a dostaniesz pierwszą premię.");
        player.sendMessage(card.command("/przedmioty zestawy").build());
        if(complete)reward(player);
    }
    /** A key for each complete set and a better one for all four; every reward is paid once. */
    private void reward(Player player){
        var data=player.getPersistentDataContainer();int paid=data.getOrDefault(REWARDED,PersistentDataType.INTEGER,0),due=0,complete=0;
        for(ArmorSet set:ArmorSet.values())if(hunt(player,set).complete()){complete++;due|=1<<bit(set);}
        if(complete==ArmorSet.values().length)due|=1<<ALL;
        due&=~paid;
        for(int bit=0;bit<=ArmorSet.values().length;bit++)if((due&1<<bit)!=0)pay(player,bit,bit==ALL?CrateType.SPECJALNA:CrateType.PREMIUM);
    }
    /** The bit of "all sets" was fixed when there were four of them, so sets added later skip it. */
    private static final int ALL=4;
    static int bit(ArmorSet set){return set.ordinal()<ALL?set.ordinal():set.ordinal()+1;}
    private void pay(Player player,int bit,CrateType type){
        var data=player.getPersistentDataContainer();
        data.set(REWARDED,PersistentDataType.INTEGER,data.getOrDefault(REWARDED,PersistentDataType.INTEGER,0)|1<<bit);
        keys.award(player.getUniqueId(),type,1).whenComplete((done,error)->{if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{
            if(error==null){Messages.success(player,"Nagroda za zestaw: "+type.keyName()+". Odbierz w /odbierz.");return;}
            plugin.getLogger().log(java.util.logging.Level.WARNING,"Nie zapisano klucza za zestaw zbroi: "+player.getUniqueId(),error);
            data.set(REWARDED,PersistentDataType.INTEGER,data.getOrDefault(REWARDED,PersistentDataType.INTEGER,0)&~(1<<bit)); // paid again at the next login
        });});
    }

    // ---- hunting ---------------------------------------------------------------------------------------------------
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void mine(BlockBreakEvent e){
        Block block=e.getBlock();Player p=e.getPlayer();
        if(!block.getType().name().endsWith("_ORE")||!e.isDropItems()||!quests.canAct(p)||quests.onSpawn(p)||regions.inHalo(block.getLocation())
                ||regions.protectedLocation(p,block.getLocation(),RegionFlag.BREAK))return;
        ItemStack tool=p.getInventory().getItemInMainHand();
        // Only ore the world itself made, dug with a proper pickaxe.
        if(!tool.getType().name().endsWith("_PICKAXE")||!block.isPreferredTool(tool)||QuestBlockOrigin.artificial(block))return;
        if(worn(p,ArmorSet.GORNIK)==4&&ThreadLocalRandom.current().nextDouble()<DOUBLE)doubled.put(block.getLocation(),System.currentTimeMillis()+2000);
        // Quartz and nether gold lie in huge open veins: an hour there would be worth a week of mining.
        if(!block.getType().name().startsWith("NETHER_"))act(p,ArmorSet.GORNIK);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void drops(BlockDropItemEvent e){
        Long until=doubled.remove(e.getBlock().getLocation());
        if(until==null||until<System.currentTimeMillis())return;
        for(Item item:e.getItems())item.getWorld().dropItemNaturally(e.getBlock().getLocation(),item.getItemStack().clone());
        e.getPlayer().playSound(e.getBlock().getLocation(),Sound.BLOCK_AMETHYST_BLOCK_CHIME,.6f,1.5f);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void kill(EntityDeathEvent e){
        LivingEntity mob=e.getEntity();Player p=mob.getKiller();
        if(!(mob instanceof Enemy)||mob instanceof Boss||p==null||!night(mob.getWorld())||!quests.canAct(p)||quests.onSpawn(p)
                ||!MobKeyDropRules.natural(mob.getEntitySpawnReason().name(),mob.fromMobSpawner())
                ||!(mob.getLastDamageCause() instanceof EntityDamageByEntityEvent hit)||!p.equals(attacker(hit.getDamager())))return;
        // A dark room farm keeps its owner in one place; a hunter walks from fight to fight.
        long now=System.currentTimeMillis();Location at=p.getLocation();var last=kills.get(p.getUniqueId());
        if(last!=null&&now-last.when()<60_000&&(last.at().getWorld()!=at.getWorld()?false:last.at().distanceSquared(at)<36))return;
        kills.put(p.getUniqueId(),new Kill(at,now));
        act(p,ArmorSet.NOC);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void fish(PlayerFishEvent e){
        Player p=e.getPlayer();
        if(e.getState()!=PlayerFishEvent.State.CAUGHT_FISH||!(e.getCaught() instanceof Item item)||!quests.canAct(p))return;
        long now=System.currentTimeMillis();
        if(now-casts.getOrDefault(p.getUniqueId(),0L)<4_000)return;
        casts.put(p.getUniqueId(),now);
        Material caught=item.getItemStack().getType();
        if(worn(p,ArmorSet.OTCHLAN)==4&&FISH.contains(caught)&&ThreadLocalRandom.current().nextDouble()<DOUBLE){
            p.getWorld().dropItem(p.getLocation(),new ItemStack(caught)).setOwner(p.getUniqueId());
            p.playSound(p.getLocation(),Sound.ENTITY_FISHING_BOBBER_SPLASH,.5f,1.4f);
        }
        act(p,ArmorSet.OTCHLAN);
    }
    /** A sector of the map saved as discovered; every sector counts once in the whole edition. */
    public void explored(UUID id){
        Player p=Bukkit.getPlayer(id);
        if(p!=null&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{if(quests.canAct(p))act(p,ArmorSet.WEDROWIEC);});
    }

    /** A leader of a building in the Nether fell, and this player fought. */
    public void lair(Player p){if(quests.canAct(p))act(p,ArmorSet.PIEKLO);}

    // ---- bonuses ---------------------------------------------------------------------------------------------------
    static boolean night(World world){return world.getEnvironment()==World.Environment.NORMAL&&world.getTime()>=13_000&&world.getTime()<=23_000;}
    private static Player attacker(Entity damager){
        if(damager instanceof Projectile shot&&shot.getShooter() instanceof Entity shooter)damager=shooter;
        return damager instanceof Player player?player:null;
    }
    private static boolean monster(Entity entity){
        if(entity instanceof Projectile shot&&shot.getShooter() instanceof Entity shooter)entity=shooter;
        return entity instanceof Enemy&&!(entity instanceof Boss)&&!(entity instanceof Player);
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)public void fight(EntityDamageByEntityEvent e){
        Player attacker=attacker(e.getDamager());
        if(attacker!=null&&monster(e.getEntity())&&worn(attacker,ArmorSet.NOC)==4)e.setDamage(e.getDamage()*1.2);
        else if(e.getEntity() instanceof Player victim&&monster(e.getDamager())&&worn(victim,ArmorSet.NOC)==4)e.setDamage(e.getDamage()*.8);
        if(e.getEntity() instanceof Player victim&&victim.getWorld().getEnvironment()==World.Environment.NETHER&&monster(e.getDamager())&&worn(victim,ArmorSet.PIEKLO)>=2)e.setDamage(e.getDamage()*.85);
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)public void heat(EntityDamageEvent e){
        if(!HEAT.contains(e.getCause())||!(e.getEntity() instanceof Player p))return;
        if(worn(p,ArmorSet.GORNIK)>=2)e.setDamage(e.getDamage()*.6);
        if(worn(p,ArmorSet.PIEKLO)<4)return;
        if(e.getCause()==EntityDamageEvent.DamageCause.LAVA)e.setDamage(e.getDamage()*.5);else e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)public void hunger(FoodLevelChangeEvent e){
        if(e.getEntity() instanceof Player p&&e.getFoodLevel()<p.getFoodLevel()&&worn(p,ArmorSet.WEDROWIEC)>=2&&ThreadLocalRandom.current().nextBoolean())e.setCancelled(true);
    }
    /** Once a second. */
    public void tick(){
        long now=System.currentTimeMillis();doubled.values().removeIf(until->until<now);
        for(Player p:Bukkit.getOnlinePlayers()){
            var counts=new EnumMap<ArmorSet,Integer>(ArmorSet.class);
            if(items.signaturesReady()&&quests.canAct(p))for(ItemStack piece:p.getInventory().getArmorContents()){
                String id=items.identity(piece);var set=id==null?null:ArmorSet.of(id);
                if(set!=null&&items.isSpecial(piece.clone(),id))counts.merge(set,1,Integer::sum);
            }
            worn.put(p.getUniqueId(),counts);
            if(counts.getOrDefault(ArmorSet.NOC,0)>=2&&night(p.getWorld()))effect(p,PotionEffectType.NIGHT_VISION,320,260);
            if(p.isInWater()){
                if(counts.getOrDefault(ArmorSet.OTCHLAN,0)>=2)effect(p,PotionEffectType.DOLPHINS_GRACE,60,30);
                if(counts.getOrDefault(ArmorSet.OTCHLAN,0)==4)effect(p,PotionEffectType.CONDUIT_POWER,60,30);
            }
            boolean light=counts.getOrDefault(ArmorSet.WEDROWIEC,0)==4;
            modifier(p,Attribute.STEP_HEIGHT,STEP,light?.4:0);modifier(p,Attribute.SAFE_FALL_DISTANCE,FALL,light?5:0);
        }
    }
    private static void effect(Player p,PotionEffectType type,int ticks,int fresh){
        var now=p.getPotionEffect(type);
        if(now==null||!now.isInfinite()&&now.getAmplifier()==0&&now.getDuration()<=fresh)p.addPotionEffect(new PotionEffect(type,ticks,0,true,false,true));
    }
    private static void modifier(Player p,Attribute attribute,NamespacedKey key,double amount){
        var instance=p.getAttribute(attribute);if(instance==null)return;
        boolean has=instance.getModifier(key)!=null;
        if(amount==0){if(has)instance.removeModifier(key);}
        else if(!has)instance.addTransientModifier(new AttributeModifier(key,amount,AttributeModifier.Operation.ADD_NUMBER));
    }
    @EventHandler public void join(PlayerJoinEvent e){Bukkit.getScheduler().runTaskLater(plugin,()->{if(e.getPlayer().isOnline()&&quests.canAct(e.getPlayer()))reward(e.getPlayer());},200L);}
    @EventHandler public void quit(PlayerQuitEvent e){
        UUID id=e.getPlayer().getUniqueId();worn.remove(id);kills.remove(id);casts.remove(id);
        modifier(e.getPlayer(),Attribute.STEP_HEIGHT,STEP,0);modifier(e.getPlayer(),Attribute.SAFE_FALL_DISTANCE,FALL,0);
    }
    @Override public void close(){
        for(Player p:Bukkit.getOnlinePlayers()){modifier(p,Attribute.STEP_HEIGHT,STEP,0);modifier(p,Attribute.SAFE_FALL_DISTANCE,FALL,0);}
        worn.clear();kills.clear();casts.clear();doubled.clear();
    }
}
