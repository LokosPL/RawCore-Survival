package pl.lokos.core.listeners.regions;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.vehicle.*;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;
import pl.lokos.core.manager.RegionManager;
import pl.lokos.core.manager.PlayerStatusBar;

/** VehicleMoveEvent is not cancellable: stop, eject, and move the empty vehicle back. */
public final class VehicleBoundaryListener implements Listener {
    private final Plugin plugin;
    private final RegionManager regions;
    private final PlayerStatusBar status;
    private final Set<UUID> correcting=new HashSet<>();
    public VehicleBoundaryListener(Plugin plugin,RegionManager regions,PlayerStatusBar status){
        this.plugin=plugin;this.regions=regions;this.status=status;
    }
    private boolean blocked(Location at,double radius){
        for(double x:new double[]{-radius,0,radius})for(double z:new double[]{-radius,0,radius})
            if(regions.vehicleEntryProtected(at.clone().add(x,0,z)))return true;
        return false;
    }
    /** Check the swept footprint, including fast moves through a thin region. */
    Location lastSafe(Location from,Location to,double radius){
        if(from.getWorld()!=to.getWorld())return blocked(to,radius)?from:null;
        if(blocked(from,radius)&&!blocked(to,radius))return null;
        double dx=to.getX()-from.getX(),dz=to.getZ()-from.getZ();
        double distance=Math.max(Math.abs(dx),Math.abs(dz));
        if(!Double.isFinite(distance)||distance>512)return from;
        int steps=Math.max(1,(int)Math.ceil(distance*4));
        Location safe=from.clone();
        for(int i=0;i<=steps;i++){
            Location at=from.clone().add(dx*i/steps,(to.getY()-from.getY())*i/steps,dz*i/steps);
            if(blocked(at,radius))return safe;
            safe=at;
        }
        return null;
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void enter(VehicleEnterEvent event){
        if(event.getEntered() instanceof Player player&&blocked(event.getVehicle().getLocation(),radius(event.getVehicle()))){
            event.setCancelled(true);status.protectedArea(player);
        }
    }
    private static double radius(Vehicle vehicle){
        var box=vehicle.getBoundingBox();return Math.min(2,Math.max(box.getWidthX(),box.getWidthZ())/2+0.05);
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void move(VehicleMoveEvent event){
        Vehicle vehicle=event.getVehicle();UUID id=vehicle.getUniqueId();
        if(correcting.contains(id))return;
        Location safe=lastSafe(event.getFrom(),event.getTo(),radius(vehicle));
        if(safe==null)return;
        // Recover boats left inside the main spawn by older builds.
        var spawn=regions.mainSpawn();
        if(blocked(safe,radius(vehicle))&&spawn!=null&&spawn.world().equals(safe.getWorld().getUID())
                &&safe.getX()+radius(vehicle)>=spawn.minX()&&safe.getX()-radius(vehicle)<spawn.maxX()+1
                &&safe.getZ()+radius(vehicle)>=spawn.minZ()&&safe.getZ()-radius(vehicle)<spawn.maxZ()+1){
            double r=radius(vehicle)+0.1;
            double[] gap={Math.abs(safe.getX()-spawn.minX()),Math.abs(spawn.maxX()+1-safe.getX()),Math.abs(safe.getZ()-spawn.minZ()),Math.abs(spawn.maxZ()+1-safe.getZ())};
            int edge=0;for(int i=1;i<4;i++)if(gap[i]<gap[edge])edge=i;
            if(edge==0)safe.setX(spawn.minX()-r);else if(edge==1)safe.setX(spawn.maxX()+1+r);
            else if(edge==2)safe.setZ(spawn.minZ()-r);else safe.setZ(spawn.maxZ()+1+r);
        }
        correcting.add(id);
        try{
            for(Entity rider:List.copyOf(vehicle.getPassengers())){
                vehicle.removePassenger(rider);
                if(rider instanceof Player player)status.protectedArea(player);
            }
            vehicle.setVelocity(new Vector());
            if(!vehicle.teleport(safe)){
                Location retry=safe.clone();
                plugin.getServer().getScheduler().runTask(plugin,()->{if(vehicle.isValid()){vehicle.eject();vehicle.setVelocity(new Vector());vehicle.teleport(retry);}});
            }
        }finally{correcting.remove(id);}
    }
}
