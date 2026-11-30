package pl.lokos.core.registry;

import org.bukkit.NamespacedKey;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.commands.admin.RegionCommand;
import pl.lokos.core.commands.player.LocationsCommand;
import pl.lokos.core.commands.player.SpawnCommand;
import pl.lokos.core.config.*;
import pl.lokos.core.gui.regions.RegionMenuFactory;
import pl.lokos.core.manager.*;
import pl.lokos.core.region.RegionSelection;

public final class RegionCommandRegistry {
    private final JavaPlugin plugin;
    private final CommandCatalog modules;
    public RegionCommandRegistry(JavaPlugin plugin){this(plugin,null);}
    public RegionCommandRegistry(JavaPlugin plugin,CommandCatalog modules){
        this.plugin=plugin;this.modules=modules;
    }
    private void register(String id,String desc,java.util.List<String> aliases,
                    io.papermc.paper.command.brigadier.BasicCommand handler){
        if(modules==null)plugin.registerCommand(id,desc,aliases,handler);
        else modules.register(plugin,id,handler);
    }
    public void register(RegionManager regions,RegionSelection selection,RegionMenuFactory menus,
                         RankManager ranks,CoreConfig.Regions settings,NamespacedKey wandKey,
                         CommandCatalog commands,RegionTeleportManager teleports){
        register(regions,selection,menus,ranks,settings,wandKey,commands,teleports,null);
    }
    public void register(RegionManager regions,RegionSelection selection,RegionMenuFactory menus,
                         RankManager ranks,CoreConfig.Regions settings,NamespacedKey wandKey,
                         CommandCatalog commands,RegionTeleportManager teleports,
                         pl.lokos.core.warps.WarpService warps){
        register(regions,selection,menus,ranks,settings,wandKey,commands,teleports,warps,null);
    }
    public void register(RegionManager regions,RegionSelection selection,RegionMenuFactory menus,
                         RankManager ranks,CoreConfig.Regions settings,NamespacedKey wandKey,
                         CommandCatalog commands,RegionTeleportManager teleports,
                         pl.lokos.core.warps.WarpService warps,
                         pl.lokos.core.region.SpawnTrailService trails){
        if(commands.region().enabled()){
            permit(commands.region().permission(),PermissionDefault.OP);
            register("region",commands.region().description(),commands.region().aliases(),
                    new RegionCommand(plugin,regions,selection,menus,ranks,settings,wandKey,
                            commands.region().permission(),warps).withTrails(trails));
        }
        if(commands.lokalizacje().enabled()){
            permit(commands.lokalizacje().permission(),PermissionDefault.FALSE);
            register("lokalizacje",commands.lokalizacje().description(),
                    commands.lokalizacje().aliases(),
                    new LocationsCommand(regions,menus,commands.lokalizacje().permission()));
        }
        permit("core.lokalizacje.instant",PermissionDefault.FALSE);
        permit("core.spawn",PermissionDefault.TRUE);
        register("spawn","Teleportacja do głównego spawnu",java.util.List.of(),
                new SpawnCommand(regions,teleports));
    }
    private void permit(String name,PermissionDefault value){
        if(plugin.getServer().getPluginManager().getPermission(name)==null)
            plugin.getServer().getPluginManager().addPermission(new Permission(name,value));
    }
}
