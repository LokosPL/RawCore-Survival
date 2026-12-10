package pl.lokos.core.quests;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.Colors;
import java.util.*;
/** One temporary label per master, sparse particles and visibility respecting incognito. */
public final class QuestVisuals implements AutoCloseable {
 private final JavaPlugin plugin;private final QuestService quests;private final Map<UUID,TextDisplay> tags=new HashMap<>();
 public QuestVisuals(JavaPlugin plugin,QuestService quests){this.plugin=plugin;this.quests=quests;}
 /** Pass tier and masteries per player (PlayerBadges); set by CorePlugin, empty until the pass module is ready. */
 private java.util.function.Function<UUID,pl.lokos.core.chat.PlayerBadges.Set> badges=id->pl.lokos.core.chat.PlayerBadges.Set.EMPTY;
 private Runnable changed=()->{};
 private final Map<UUID,String> lastKeys=new HashMap<>();
 private final Map<UUID,TextDisplay> plain=new HashMap<>();
 public void setBadges(java.util.function.Function<UUID,pl.lokos.core.chat.PlayerBadges.Set> source,Runnable onChange){badges=Objects.requireNonNull(source);changed=Objects.requireNonNull(onChange);}
 private pl.lokos.core.chat.PlayerBadges.Set badges(UUID id){try{var set=badges.apply(id);return set==null?pl.lokos.core.chat.PlayerBadges.Set.EMPTY:set;}catch(RuntimeException unavailable){return pl.lokos.core.chat.PlayerBadges.Set.EMPTY;}}
 private TextDisplay display(Map<UUID,TextDisplay> store,Player target){
  var display=store.get(target.getUniqueId());
  if(display==null||!display.isValid()||display.getWorld()!=target.getWorld()){
   if(display!=null)display.remove();
   display=target.getWorld().spawn(target.getLocation().add(0,2.65,0),TextDisplay.class,d->{d.setPersistent(false);d.setVisibleByDefault(false);d.setBillboard(Display.Billboard.CENTER);d.setShadowed(true);d.setSeeThrough(false);d.setViewRange(0.7f);d.setLineWidth(260);d.setDefaultBackground(false);d.setBackgroundColor(org.bukkit.Color.fromARGB(0,0,0,0));d.setTeleportDuration(2);});
   store.put(target.getUniqueId(),display);
  }
  return display;
 }
 /** Shimmering icons above the head: one display for viewers with the pack (bitmaps), one without (symbols). */
 public void tick(){
  Set<UUID> live=new HashSet<>();int count=0;long now=System.currentTimeMillis();boolean refresh=false;
  for(var target:Bukkit.getOnlinePlayers()){
   var set=badges(target.getUniqueId());
   String key=set.key();if(!key.equals(lastKeys.put(target.getUniqueId(),key)))refresh=true;
   if(set.empty()||!quests.canAct(target)||quests.hidden(target,target))continue;if(count++>=128)break;live.add(target.getUniqueId());
   var at=target.getLocation().add(0,2.65,0);
   var pack=display(tags,target);var other=display(plain,target);
   pack.text(pl.lokos.core.chat.PlayerBadges.icons(set,true,now));pack.teleport(at);
   other.text(pl.lokos.core.chat.PlayerBadges.icons(set,false,-1));other.teleport(at);
   for(var viewer:Bukkit.getOnlinePlayers()){
    boolean near=viewer.getWorld()==target.getWorld()&&viewer.getLocation().distanceSquared(target.getLocation())<=32*32&&!quests.hidden(viewer,target)&&!viewer.equals(target);
    boolean withPack=pl.lokos.core.gui.CoreSounds.packLoaded(viewer);
    if(near&&withPack)viewer.showEntity(plugin,pack);else viewer.hideEntity(plugin,pack);
    if(near&&!withPack)viewer.showEntity(plugin,other);else viewer.hideEntity(plugin,other);
   }
  }
  for(UUID id:new HashSet<>(tags.keySet()))if(!live.contains(id)){tags.remove(id).remove();}
  for(UUID id:new HashSet<>(plain.keySet()))if(!live.contains(id)){plain.remove(id).remove();}
  lastKeys.keySet().removeIf(id->Bukkit.getPlayer(id)==null);
  if(refresh)try{changed.run();}catch(RuntimeException ignored){/* name tags refresh on their own timer too */}
 }
 public void particles(){
  for(var target:Bukkit.getOnlinePlayers()){
   if(!quests.canAct(target))continue;String effect=quests.appearance(target.getUniqueId()).particle();
   Particle particle=switch(effect){case "farmer"->Particle.HAPPY_VILLAGER;case "drwal"->Particle.COMPOSTER;case "gornik"->Particle.CRIT;case "kowal"->Particle.FLAME;case "kartograf"->Particle.ENCHANT;case "wedkarz"->Particle.SPLASH;default->null;};if(particle==null)continue;
   // Cosmetic sparks stay around the feet, away from the first-person camera. They must not cover a menu.
   var at=target.getLocation().add(0,0.35,0);
   for(var viewer:Bukkit.getOnlinePlayers()){
    var holder=viewer.getOpenInventory().getTopInventory().getHolder();
    if(holder!=null&&holder.getClass().getName().startsWith("pl.lokos.core."))continue;
    if(viewer.getWorld()==target.getWorld()&&viewer.getLocation().distanceSquared(at)<=24*24&&!quests.hidden(viewer,target))
     viewer.spawnParticle(particle,at,3,0.28,0.12,0.28,0.01);
   }
  }
 }
 /** Colours a firework star in the mastery colour (instead of the grey default) and adds a glint when selected. */
 public static org.bukkit.inventory.ItemStack tint(org.bukkit.inventory.ItemStack item,String hex,boolean glint){
  if(item==null||!(item.getItemMeta() instanceof org.bukkit.inventory.meta.FireworkEffectMeta meta))return item;
  int rgb;try{rgb=Integer.parseInt(hex.replace("&#","").replace("#",""),16);}catch(NumberFormatException invalid){rgb=0xFFE47A;}
  meta.setEffect(FireworkEffect.builder().withColor(Color.fromRGB(rgb)).build());
  meta.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
  if(glint)meta.setEnchantmentGlintOverride(true);
  item.setItemMeta(meta);return item;
 }
 public static String effectName(String id){
  return switch(id){case "farmer"->"zielone iskry plonów";case "drwal"->"liście i zieleń";case "gornik"->"iskry kilofa";case "kowal"->"płomienie kuźni";case "kartograf"->"magiczne runy";case "wedkarz"->"krople wody";default->"brak";};
 }
 public void close(){tags.values().forEach(TextDisplay::remove);tags.clear();plain.values().forEach(TextDisplay::remove);plain.clear();}
}
