package pl.lokos.core.registry;

import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.config.CoreConfig;
import pl.lokos.core.registry.CommandCatalog;
import pl.lokos.core.database.*;
import pl.lokos.core.helpers.PermissionCatalog;
import pl.lokos.core.manager.*;
import pl.lokos.core.region.Region;
import pl.lokos.core.region.SurvivalSpawnRegion;

/**
 * Jawny skład zależności: serwisy mają wyłącznie potrzebne im obiekty.
 * Utworzenie nowych modułów nie wymaga rozbudowywania klasy JavaPlugin.
 * Bez refleksji i nadmiarowego kontenera DI.
 */
public final class PluginServiceFactory {
    private PluginServiceFactory() {}

    public record Core(DatabaseManager database, PlayerRepository players,
                       PlayerDataManager playerData, RankManager ranks,
                       RankVisualManager tab, RegionManager regions,
                       RegionTeleportManager teleports) {}

    public static Core create(JavaPlugin plugin, ConfigRegistry definitions,
                              CoreConfig config, ServiceRegistry services) {
        return create(plugin,definitions,config,services,null);
    }
    public static Core create(JavaPlugin plugin, ConfigRegistry definitions,
                              CoreConfig config, ServiceRegistry services,
                              CommandCatalog modules) {
        if (!config.database().enabled())
            return new Core(null, null, null, null, null, null, null);
        DatabaseManager database = services.register(DatabaseManager.class,
                new DatabaseManager(plugin, config.database()));
        services.register(DatabaseExecutor.class, database);
        try{
            definitions.definitions().attachSql(database);
        }catch(java.io.IOException failure){
            throw new IllegalStateException(
                    "Nie można przygotować definicji rang i regionów w MySQL.",failure);
        }

        PlayerRepository players = services.register(PlayerRepository.class,
                new PlayerRepository(services.require(DatabaseExecutor.class)));
        PlayerDataManager playerData = services.register(PlayerDataManager.class,
                new PlayerDataManager(plugin, players));
        RankRepository rankRepository = services.register(RankRepository.class,
                new RankRepository(services.require(DatabaseExecutor.class)));
        RankManager ranks = services.register(RankManager.class,
                new RankManager(plugin, rankRepository, definitions.definitions()));
        if(modules!=null)ranks.setCommandDefaults(modules.defaultPublicPermissions());
        PermissionCatalog catalog=new PermissionCatalog(definitions.commands(),modules);
        ranks.setManagedPermissions(catalog.managedNodes());
        ranks.setAdminPermissions(catalog.administrativeNodes());
        RankVisualManager tab = services.register(RankVisualManager.class,
                new RankVisualManager(plugin, ranks, config.ranks()));
        ranks.setVisuals(tab);

        RegionManager regions = null;
        RegionTeleportManager teleports = null;
        if (config.regions().enabled()) {
            RegionRepository regionRepository = services.register(RegionRepository.class,
                    new RegionRepository(services.require(DatabaseExecutor.class)));
            regions = services.register(RegionManager.class,
                    new RegionManager(plugin, regionRepository, ranks, definitions.definitions()));
            var overworld = plugin.getServer().getWorlds().stream()
                    .filter(world -> world.getEnvironment() == org.bukkit.World.Environment.NORMAL)
                    .findFirst().orElseThrow(() -> new IllegalStateException("Brak głównego świata Survivalu."));
            var worldSpawn = overworld.getSpawnLocation();
            if (Math.abs((long) worldSpawn.getBlockX()) > SurvivalSpawnRegion.EDGE
                    || Math.abs((long) worldSpawn.getBlockZ()) > SurvivalSpawnRegion.EDGE) {
                worldSpawn.setX(.5);
                worldSpawn.setZ(.5);
                worldSpawn.setY(overworld.getHighestBlockYAt(0, 0, org.bukkit.HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1);
            }
            var worldId = overworld.getUID();
            var fallback = new Region.Spawn(worldSpawn.getX(), worldSpawn.getY(), worldSpawn.getZ(),
                    worldSpawn.getYaw(), worldSpawn.getPitch());
            regions.setStartupRegions(file -> SurvivalSpawnRegion.reconcile(file, worldId, fallback));
            regions.setRegionAdminPermission(definitions.commands().region().permission());
            teleports = services.register(RegionTeleportManager.class,
                    new RegionTeleportManager(plugin, regions, ranks, config.regions()));
        }
        return new Core(database, players, playerData, ranks, tab, regions, teleports);
    }
}
