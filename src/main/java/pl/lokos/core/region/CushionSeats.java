package pl.lokos.core.region;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.manager.RegionManager;
import java.util.*;
import java.util.function.Predicate;

/** Empty-hand right click on wool carpet in regions with cushions enabled. */
public final class CushionSeats implements Listener,AutoCloseable {
 private final RegionManager regions;private final Predicate<UUID> locked;
 private final Map<UUID,ArmorStand> seats=new HashMap<>();
 public CushionSeats(JavaPlugin plugin,RegionManager regions,Predicate<UUID> locked){
  this.regions=regions;this.locked=locked;
  Bukkit.getScheduler().runTaskTimer(plugin,()->{
   for(UUID id:List.copyOf(seats.keySet())){
    ArmorStand seat=seats.get(id);Player p=Bukkit.getPlayer(id);
    if(p==null||!p.isOnline()||!seat.isValid()||p.getVehicle()!=seat||locked.test(id)
      ||!Tag.WOOL_CARPETS.isTagged(seat.getLocation().add(0,.5,0).getBlock().getType())
      ||regions.protectedLocation(p,seat.getLocation().add(0,.5,0),RegionFlag.CUSHIONS))remove(id);
   }
  },20,20);
 }
 // Vanilla may pre-cancel an empty-hand carpet click because it has no vanilla action.
 @EventHandler(priority=EventPriority.HIGHEST) public void sit(PlayerInteractEvent e){
  Player p=e.getPlayer();var block=e.getClickedBlock();
  if(e.getHand()!=EquipmentSlot.HAND||e.getAction()!=org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK||block==null
    ||!Tag.WOOL_CARPETS.isTagged(block.getType())||p.isSneaking()||!p.getInventory().getItemInMainHand().getType().isAir()
    ||!p.getInventory().getItemInOffHand().getType().isAir())return;
  if(locked.test(p.getUniqueId())||!regions.ready()||regions.at(block.getLocation())==null
    ||regions.protectedLocation(p,block.getLocation(),RegionFlag.CUSHIONS)||!p.isOnGround()||p.isInsideVehicle()
    ||p.getLocation().distanceSquared(block.getLocation().add(.5,.1,.5))>9
    ||!block.getRelative(0,1,0).isPassable()||!block.getRelative(0,2,0).isPassable())return;
  Location at=block.getLocation().add(.5,-.45,.5);
  if(seats.values().stream().anyMatch(s->s.isValid()&&s.getWorld()==at.getWorld()&&s.getLocation().distanceSquared(at)<.25))return;
  e.setCancelled(true);remove(p.getUniqueId());
  ArmorStand seat=at.getWorld().spawn(at,ArmorStand.class,s->{s.setVisible(false);s.setSmall(true);s.setMarker(true);s.setGravity(false);s.setInvulnerable(true);s.setSilent(true);s.setPersistent(false);s.setCollidable(false);});
  if(seat.addPassenger(p))seats.put(p.getUniqueId(),seat);else seat.remove();
 }
 private void remove(UUID id){ArmorStand seat=seats.remove(id);if(seat!=null)seat.remove();}
 @EventHandler public void quit(PlayerQuitEvent e){remove(e.getPlayer().getUniqueId());}
 @EventHandler(ignoreCancelled=true,priority=EventPriority.MONITOR) public void teleport(PlayerTeleportEvent e){remove(e.getPlayer().getUniqueId());}
 @EventHandler public void death(PlayerDeathEvent e){remove(e.getEntity().getUniqueId());}
 @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void dismount(org.bukkit.event.entity.EntityDismountEvent e){if(e.getEntity() instanceof Player p&&seats.get(p.getUniqueId())==e.getDismounted())remove(p.getUniqueId());}
 public void close(){for(UUID id:List.copyOf(seats.keySet()))remove(id);}
}
