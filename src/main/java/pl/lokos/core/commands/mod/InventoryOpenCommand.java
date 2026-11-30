package pl.lokos.core.commands.mod;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.staff.StaffActions;
import pl.lokos.core.staff.StaffCompletions;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.security.CoreAccess;
import java.util.Collection;
import java.util.List;

/** /inventoryopen: independent command with shared business logic. */
public final class InventoryOpenCommand implements BasicCommand {
    private final StaffActions actions;
    private final RankManager ranks;
    private final String node;
    public InventoryOpenCommand(StaffActions actions,RankManager ranks,String permission){
        this.actions=actions;this.ranks=ranks;this.node=permission;
    }
    @Override public String permission(){return node;}
    @Override public boolean canUse(CommandSender sender){
        return CoreAccess.permitted(sender,ranks,node);
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(!canUse(sender)){Messages.unknown(sender);return;}
        try{actions.inventory(sender,args);}
        catch(IllegalArgumentException error){Messages.error(sender,error.getMessage());}
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(!canUse(source.getSender()))return List.of();
        return actions.suggest(StaffCompletions.Action.INVENTORYOPEN,source,args);
    }
}
