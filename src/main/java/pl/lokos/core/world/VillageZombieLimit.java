package pl.lokos.core.world;

import org.bukkit.World;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;

public final class VillageZombieLimit implements Listener {
    private static final int MAX_NEARBY_ZOMBIES = 8;

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent event) {
        var reason = event.getSpawnReason();
        if (reason != CreatureSpawnEvent.SpawnReason.VILLAGE_INVASION
                && reason != CreatureSpawnEvent.SpawnReason.REINFORCEMENTS) return;
        var location = event.getLocation();
        var world = location.getWorld();
        if (world.getEnvironment() != World.Environment.NORMAL || !(event.getEntity() instanceof Zombie)) return;

        int zombies = 0;
        for (var nearby : world.getNearbyEntities(location, 24, 12, 24)) {
            if (nearby instanceof Zombie && !nearby.isDead()
                    && ++zombies >= MAX_NEARBY_ZOMBIES) {
                event.setCancelled(true);
                return;
            }
        }
    }
}
