package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.crafting.CraftingManager;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;
import java.util.Collection;
import java.util.List;

public final class CraftingCommand implements BasicCommand {
    private final CraftingManager crafting;
    private final RankManager ranks;
    private final String permission;
    public CraftingCommand(CraftingManager crafting,RankManager ranks,String permission){
        this.crafting=crafting;this.ranks=ranks;this.permission=permission;
    }
    @Override public String permission(){return permission;}
    @Override public boolean canUse(CommandSender sender){
        return CoreAccess.permitted(sender,ranks,permission);
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(!canUse(sender)){Messages.unknown(sender);return;}
        if(args.length!=0){Messages.error(sender,"Użycie: /crafting");return;}
        if(!(sender instanceof Player player)){
            Messages.error(sender,"Crafting jest dostępny tylko w grze.");return;
        }
        crafting.open(player);
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        return List.of();
    }
}
