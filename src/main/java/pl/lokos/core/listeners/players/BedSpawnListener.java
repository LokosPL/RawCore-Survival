package pl.lokos.core.listeners.players;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerBedEnterEvent;
import com.destroystokyo.paper.event.player.PlayerSetSpawnEvent;
import pl.lokos.core.manager.RegionManager;
import pl.lokos.core.helpers.Messages;
/** Beds neither skip the night nor set a personal respawn point. */
public final class BedSpawnListener implements Listener {
 private final java.util.function.Predicate<Player> allowed;
 public BedSpawnListener(RegionManager regions,java.util.function.Predicate<Player> allowed){this.allowed=allowed;}
 @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)
 public void bed(PlayerBedEnterEvent event){
  event.setUseBed(Event.Result.DENY);
  if(allowed.test(event.getPlayer()))Messages.info(event.getPlayer(),"Spanie jest wyłączone. Po śmierci odrodzisz się na spawnie.");
 }
 @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)
 public void spawnPoint(PlayerSetSpawnEvent event){
  if(event.getCause()==PlayerSetSpawnEvent.Cause.BED){event.setCancelled(true);event.setNotifyPlayer(false);}
 }
}
