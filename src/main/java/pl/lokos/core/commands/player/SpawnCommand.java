package pl.lokos.core.commands.player;

import pl.lokos.core.helpers.Messages;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.CommandTexts;
import pl.lokos.core.manager.RegionManager;
import pl.lokos.core.manager.RegionTeleportManager;

/** /spawn używa dokładnie tego samego silnika teleportacji, co /lokalizacje. */
public final class SpawnCommand implements BasicCommand {
    private final RegionManager regions;
    private final RegionTeleportManager teleport;
    public SpawnCommand(RegionManager regions,RegionTeleportManager teleport) {
        this.regions=regions;this.teleport=teleport;
    }
    @Override public String permission() { return "core.spawn"; }
    @Override public boolean canUse(org.bukkit.command.CommandSender sender){
        return sender instanceof Player player &&
                pl.lokos.core.security.CoreAccess.allowed(player,regions.ranks(),permission(),false);
    }
    @Override public void execute(CommandSourceStack stack,String[] args) {
        if(!(stack.getSender() instanceof Player player)) {
            Messages.error(stack.getSender(),"Ta komenda jest dostępna tylko w grze.");return;
        }
        if(!pl.lokos.core.security.CoreAccess.allowed(player,regions.ranks(),permission(),false)) {
            Messages.unknown(player);return;
        }
        if(args.length!=0) {Messages.usage(player,"/spawn");return;}
        if(!regions.ready()) {CommandTexts.error(player,"spawn","notReady");return;}
        var main = regions.mainSpawn();
        if(main==null || main.spawn()==null) {
            CommandTexts.error(player,"spawn","notSet");
            Messages.hint(player,"Administrator może ustawić główną lokalizację przez /region.");return;
        }
        teleport.start(player,main.name());
    }
}
