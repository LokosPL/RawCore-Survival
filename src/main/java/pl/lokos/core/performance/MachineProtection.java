package pl.lokos.core.performance;

import io.papermc.paper.command.brigadier.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.vehicle.VehicleCreateEvent;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;
import java.util.*;
import java.util.function.*;
import static pl.lokos.core.performance.MachineBudget.Kind.*;

/** Limits future machine work; never deletes existing builds, inventories or loot. */
public final class MachineProtection implements Listener,AutoCloseable {
    private final JavaPlugin plugin;private final MachineBudget budget;private final MachineGuardSettings settings;
    private final IntSupplier pressure;private final RankManager ranks;private final Predicate<UUID> locked;
    private final ArrayDeque<String> incidents=new ArrayDeque<>();private long lastLog=-200;
    public MachineProtection(JavaPlugin plugin,RankManager ranks,IntSupplier pressure,Predicate<UUID> locked){
        this.plugin=plugin;this.ranks=ranks;this.pressure=pressure;this.locked=locked;
        settings=pl.lokos.core.config.GeneralConfig.active().machineProtection();budget=new MachineBudget(settings);
    }
    public void tick(){budget.tick(pressure.getAsInt());}
    private boolean denied(Location at,MachineBudget.Kind kind,int cost){
        if(at==null||at.getWorld()==null)return false;
        var decision=budget.charge(at.getWorld().getUID(),at.getBlockX()>>4,at.getBlockZ()>>4,kind,cost);
        if(decision==MachineBudget.Decision.ALLOW)return false;
        if(budget.tick()-lastLog>=100){
            lastLog=budget.tick();String text=kind.label()+" • "+at.getWorld().getName()+" • chunk "+(at.getBlockX()>>4)+", "+(at.getBlockZ()>>4)+" • "+decision;
            if(incidents.size()==12)incidents.removeFirst();incidents.addLast(text);
            plugin.getLogger().warning("Ochrona maszyn: "+text+". Szczegóły: /core ochrona. Brak automatycznej kary dla gracza.");
        }
        return true;
    }
    @EventHandler(priority=EventPriority.LOW)public void redstone(BlockRedstoneEvent e){
        // Always permit a falling edge; freezing the old positive current can latch a clock ON.
        if(e.getNewCurrent()>0&&denied(e.getBlock().getLocation(),REDSTONE,1))e.setNewCurrent(0);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void extend(BlockPistonExtendEvent e){
        if(denied(e.getBlock().getLocation(),PISTON,1+e.getBlocks().size()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void retract(BlockPistonRetractEvent e){
        if(denied(e.getBlock().getLocation(),PISTON,1+e.getBlocks().size()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void hopper(InventoryMoveItemEvent e){
        Location source=e.getSource().getLocation(),target=e.getDestination().getLocation();
        boolean stop=denied(source,HOPPER,1);
        if(!stop&&target!=null&&(source==null||source.getWorld()!=target.getWorld()||(source.getBlockX()>>4)!=(target.getBlockX()>>4)||(source.getBlockZ()>>4)!=(target.getBlockZ()>>4)))stop=denied(target,HOPPER,1);
        if(stop)e.setCancelled(true); // Paper returns the item to the original inventory.
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void dispense(BlockDispenseEvent e){
        if(denied(e.getBlock().getLocation(),DISPENSER,1)
                ||e.getItem().getType()==Material.TNT&&denied(e.getBlock().getLocation(),EXPLOSIVE,1))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void tnt(TNTPrimeEvent e){
        if(denied(e.getBlock().getLocation(),EXPLOSIVE,1))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void gravity(EntityChangeBlockEvent e){
        // Paper fires this BEFORE replacing the source block and adding its
        // falling entity. Cancelling EntitySpawnEvent afterwards could lose sand.
        if(e.getEntity() instanceof FallingBlock&&(e.getTo().isAir()||e.getTo()==Material.WATER||e.getTo()==Material.LAVA)
                &&denied(e.getBlock().getLocation(),FALLING,1))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void explosiveCart(ExplosionPrimeEvent e){
        if(e.getEntity() instanceof org.bukkit.entity.minecart.ExplosiveMinecart&&denied(e.getEntity().getLocation(),EXPLOSIVE,1))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void vehicle(VehicleCreateEvent e){if(denied(e.getVehicle().getLocation(),VEHICLE,1))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void projectile(ProjectileLaunchEvent e){if(denied(e.getEntity().getLocation(),PROJECTILE,1))e.setCancelled(true);}
    public BasicCommand command(){return new BasicCommand(){
        public void execute(CommandSourceStack source,String[] args){
            var sender=source.getSender();if(!CoreAccess.admin(sender,ranks,"core.admin")||sender instanceof Player p&&locked.test(p.getUniqueId())){Messages.error(sender,"Brak dostępu do diagnostyki ochrony.");return;}
            Messages.info(sender,"Ochrona maszyn: "+(settings.enabled()?"włączona":"wyłączona")+" • progi "+settings.budgetPercent()+"% • przerwa "+settings.pauseSeconds()+" s.");
            Messages.info(sender,"Śledzone chunki: "+budget.trackedChunks()+"/"+settings.maximumChunks()+" • obszary: "+budget.trackedAreas()+" • profil obciążenia: "+pressure.getAsInt()+".");
            var counts=budget.blocked();for(var kind:MachineBudget.Kind.values())Messages.info(sender,kind.label()+": zablokowane zdarzenia "+counts.get(kind));
            if(incidents.isEmpty())Messages.info(sender,"Brak zapisanych zadziałań od startu Core.");else for(String line:incidents)Messages.info(sender,line);
            Messages.info(sender,"Limity dotyczą pracy maszyn, nie dowodzą winy właściciela. Config.json: machineProtection. Zmiany po restarcie.");
        }
    };}
    public void close(){budget.clear();incidents.clear();}
}
