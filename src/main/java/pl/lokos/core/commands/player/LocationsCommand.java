package pl.lokos.core.commands.player;

import pl.lokos.core.helpers.Messages;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.CommandTexts;
import pl.lokos.core.listeners.commands.CoreCommandVisibilityListener;
import pl.lokos.core.gui.regions.RegionMenuFactory;
import pl.lokos.core.manager.RegionManager;

public final class LocationsCommand implements BasicCommand {
    private final RegionManager regions;
    private final RegionMenuFactory menus;
    private final String commandPermission;
    public LocationsCommand(RegionManager regions,RegionMenuFactory menus,String permission) {
        this.regions=regions;this.menus=menus;this.commandPermission=permission;
    }
    @Override public String permission() {return commandPermission;}
    @Override public boolean canUse(org.bukkit.command.CommandSender sender){
        return sender instanceof Player player &&
                CoreCommandVisibilityListener.allowed(player,regions.ranks(),commandPermission);
    }
    @Override public void execute(CommandSourceStack source,String[] args) {
        if(!(source.getSender() instanceof Player player)) {
            CommandTexts.error(source.getSender(),"lokalizacje","onlyPlayer");return;
        }
        if(!CoreCommandVisibilityListener.allowed(player,regions.ranks(),commandPermission)) {
            Messages.unknown(player);return;
        }
        if(args.length!=0) {Messages.usage(player,"/lokalizacje");return;}
        if(!regions.ready()) {CommandTexts.error(player,"lokalizacje","notReady");return;}
        menus.locations(player,0);
    }
}
