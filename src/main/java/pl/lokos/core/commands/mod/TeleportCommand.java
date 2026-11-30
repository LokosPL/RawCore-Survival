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

/** /tp: independent command with shared business logic. */
public final class TeleportCommand implements BasicCommand {
    private final StaffActions actions;
    private final RankManager ranks;
    private final String node;
    public TeleportCommand(StaffActions actions,RankManager ranks,String permission){
        this.actions=actions;this.ranks=ranks;this.node=permission;
    }
    @Override public String permission(){return node;}
    @Override public boolean canUse(CommandSender sender){
        return CoreAccess.permitted(sender,ranks,node);
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(!canUse(sender)){Messages.unknown(sender);return;}
        audit(sender,args);
        try{actions.tp(sender,args);}
        catch(IllegalArgumentException error){Messages.error(sender,error.getMessage());}
    }
    /** Best-effort diagnostics must never prevent an authorized teleport. */
    private static void audit(CommandSender sender,String[] args){
        try{
            String origin=StackWalker.getInstance().walk(frames->frames.map(StackWalker.StackFrame::getClassName)
                    .filter(name->!name.startsWith("java.")&&!name.startsWith("jdk.")&&!name.startsWith("org.bukkit.")&&!name.startsWith("io.papermc.")&&!name.startsWith("net.minecraft.")&&!name.startsWith("com.mojang.")&&!name.startsWith("com.destroystokyo.")&&!name.startsWith("pl.lokos.core.commands.mod.TeleportCommand"))
                    .findFirst().orElse(sender.getClass().getSimpleName()));
            String request=String.join(" ",args).replaceAll("[\\p{Cntrl}]","");
            org.bukkit.Bukkit.getLogger().info("[Core TP] executor="+sender.getName().replaceAll("[\\p{Cntrl}]","")+" sender="+sender.getClass().getSimpleName()+" origin="+origin+" args="+request.substring(0,Math.min(160,request.length())));
        }catch(RuntimeException unavailable){
            // Logging is observational; permissions and teleport validation run independently.
        }
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(!canUse(source.getSender()))return List.of();
        return actions.suggest(StaffCompletions.Action.TP,source,args);
    }
}

