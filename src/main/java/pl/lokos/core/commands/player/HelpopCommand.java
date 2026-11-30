package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.staff.StaffActions;
import pl.lokos.core.staff.StaffCompletions;
import pl.lokos.core.helpers.Messages;
import java.util.Collection;
import java.util.List;

/** /helpop: independent command with shared business logic. */
public final class HelpopCommand implements BasicCommand {
    private final StaffActions actions;
    private final RankManager ranks;
    private final String node;
    public HelpopCommand(StaffActions actions,RankManager ranks,String permission){
        this.actions=actions;this.ranks=ranks;this.node=permission;
    }
    @Override public String permission(){return node;}
    @Override public boolean canUse(CommandSender sender){
        return sender instanceof Player;
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(!canUse(sender)){Messages.unknown(sender);return;}
        try{actions.helpop(sender,args);}
        catch(IllegalArgumentException error){Messages.error(sender,error.getMessage());}
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(!canUse(source.getSender()))return List.of();
        return actions.suggest(StaffCompletions.Action.HELPOP,source,args);
    }
}
