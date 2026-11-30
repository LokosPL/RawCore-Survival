package pl.lokos.core.items;

import org.bukkit.*;
import org.bukkit.block.Crafter;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import pl.lokos.core.events.*;
import pl.lokos.core.helpers.Messages;
import java.util.*;
import java.util.function.Predicate;

/** Cosmetic only. Signed souvenirs cannot be recycled as vanilla ingredients/tools/weapons. */
public final class EventWorkshopListener implements Listener,AutoCloseable {
    private final SpecialItemService items;private final EventManager events;private final Predicate<Player> allowed;
    private final Map<UUID,Long> cooldowns=new HashMap<>();
    public EventWorkshopListener(SpecialItemService items,EventManager events,Predicate<Player> allowed){this.items=items;this.events=events;this.allowed=allowed;}
    private boolean any(ItemStack[] stacks){return Arrays.stream(stacks).anyMatch(s->EventWorkshopItems.marked(s)!=null);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void use(PlayerInteractEvent e){
        String id=EventWorkshopItems.marked(e.getItem());if(id==null)return;
        e.setUseItemInHand(Event.Result.DENY);e.setUseInteractedBlock(Event.Result.DENY);
        if(e.getHand()!=EquipmentSlot.HAND)return;
        Player p=e.getPlayer();if(!e.getAction().name().startsWith("RIGHT_CLICK")||!allowed.test(p)||!items.isSpecial(e.getItem(),id))return;
        long now=System.currentTimeMillis();if(cooldowns.getOrDefault(p.getUniqueId(),0L)>now)return;cooldowns.put(p.getUniqueId(),now+15000);
        // Send existing server hints; never fabricate maps, bypass fragments, teleport or affect a fight.
        if(id.equals("event_pirate_compass")){
            var owner=events.owner(EventType.LATO);if(owner.active()==EventType.LATO)owner.seasonal().sendHints(p);else Messages.info(p,"Piracki Kompas jest pamiątką. Wskazówki pojawią się podczas letniego wydarzenia.");
        }else if(id.equals("event_star_compass"))events.owner(EventType.METEORY).meteors().track(p);
        else{
            Particle particle=id.equals("event_ghost_lantern")?Particle.SOUL_FIRE_FLAME:id.equals("event_rune_warmer")?Particle.FLAME:Particle.END_ROD;
            p.spawnParticle(particle,p.getLocation().add(0,1,0),12,.35,.35,.35,.01);
            p.playSound(p.getLocation(),Sound.BLOCK_AMETHYST_BLOCK_CHIME,.35f,1.4f);
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void place(BlockPlaceEvent e){if(EventWorkshopItems.marked(e.getItemInHand())!=null)e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void mine(BlockBreakEvent e){if(EventWorkshopItems.marked(e.getPlayer().getInventory().getItemInMainHand())!=null)e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void attack(EntityDamageByEntityEvent e){if(e.getDamager() instanceof Player p&&EventWorkshopItems.marked(p.getInventory().getItemInMainHand())!=null)e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST)public void prepare(PrepareItemCraftEvent e){if(any(e.getInventory().getMatrix()))e.getInventory().setResult(null);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void craft(CraftItemEvent e){if(any(e.getInventory().getMatrix()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void autoCraft(CrafterCraftEvent e){if(e.getBlock().getState() instanceof Crafter c&&any(c.getInventory().getContents()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST)public void anvil(PrepareAnvilEvent e){if(any(e.getInventory().getContents()))e.setResult(null);}
    @EventHandler(priority=EventPriority.HIGHEST)public void grind(PrepareGrindstoneEvent e){if(any(e.getInventory().getContents()))e.setResult(null);}
    @EventHandler(priority=EventPriority.HIGHEST)public void smith(PrepareSmithingEvent e){if(any(e.getInventory().getContents()))e.setResult(null);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void smelt(FurnaceSmeltEvent e){if(EventWorkshopItems.marked(e.getSource())!=null)e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void brew(BrewEvent e){if(any(e.getContents().getContents()))e.setCancelled(true);}
    @EventHandler public void quit(PlayerQuitEvent e){cooldowns.remove(e.getPlayer().getUniqueId());}
    @Override public void close(){cooldowns.clear();}
}
