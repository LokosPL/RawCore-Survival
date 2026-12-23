package pl.lokos.core.production;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Villager;
import org.bukkit.entity.memory.MemoryKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.VillagerCareerChangeEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Generators, warehouse ports and the AutoSprzedawca are barrels and blast furnaces, so the game treats them as
 * workplaces. A villager never takes a profession from them; ordinary barrels and furnaces keep working.
 */
public final class DeviceJobSites implements Listener {
    private final JavaPlugin plugin;
    public DeviceJobSites(JavaPlugin plugin){this.plugin=plugin;}

    private static boolean device(Location at){
        if(at==null||at.getWorld()==null||!at.getWorld().isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4))return false;
        Block block=at.getBlock();
        return RawStoneService.generator(block)||IndustryService.device(block);
    }
    private static boolean employedByDevice(Villager villager){
        return device(villager.getMemory(MemoryKey.JOB_SITE))||device(villager.getMemory(MemoryKey.POTENTIAL_JOB_SITE));
    }
    /** The villager looks for another workplace; the device stays taken in the game's list, so nobody asks for it again. */
    private static void forget(Villager villager){
        villager.setMemory(MemoryKey.JOB_SITE,null);
        villager.setMemory(MemoryKey.POTENTIAL_JOB_SITE,null);
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void career(VillagerCareerChangeEvent event){
        if(event.getReason()!=VillagerCareerChangeEvent.ChangeReason.EMPLOYED||!employedByDevice(event.getEntity()))return;
        event.setCancelled(true);
        Villager villager=event.getEntity();
        Bukkit.getScheduler().runTask(plugin,()->{if(villager.isValid()&&employedByDevice(villager))forget(villager);});
    }
    /** Villagers hired by a device before this rule lose the profession, unless someone has already traded with them. */
    @EventHandler
    public void loaded(EntitiesLoadEvent event){
        var villagers=event.getEntities().stream().filter(Villager.class::isInstance).map(Villager.class::cast).toList();
        if(villagers.isEmpty())return;
        Bukkit.getScheduler().runTaskLater(plugin,()->{
            for(Villager villager:villagers)if(villager.isValid()&&employedByDevice(villager)){
                forget(villager);
                if(villager.getVillagerExperience()==0&&villager.getVillagerLevel()==1)villager.setProfession(Villager.Profession.NONE);
            }
        },40L);
    }
}
