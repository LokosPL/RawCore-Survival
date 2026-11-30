package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.config.HotReloadService;
import pl.lokos.core.helpers.Messages;

import java.util.List;

/** /reload odświeża nazwę, adres WWW i zakres wersji z Config.json. */
public final class SidebarReloadCommand implements BasicCommand {
    private final JavaPlugin plugin;
    private final HotReloadService reload;

    private final pl.lokos.core.manager.RankManager ranks;
    public SidebarReloadCommand(JavaPlugin plugin,HotReloadService reload){this(plugin,reload,null);}
    public SidebarReloadCommand(JavaPlugin plugin,HotReloadService reload,pl.lokos.core.manager.RankManager ranks){
        this.ranks=ranks;
        this.plugin=java.util.Objects.requireNonNull(plugin);
        this.reload=java.util.Objects.requireNonNull(reload);
    }

    private static String message(String fallback){
        return fallback
                .replace("{command}","reload");
    }
    @Override
    public boolean canUse(org.bukkit.command.CommandSender sender){
        return pl.lokos.core.security.CoreAccess.admin(sender,ranks,"core.sidebar.admin");
    }

    @Override
    public void execute(CommandSourceStack source,String[] args){
        var sender=source.getSender();
        if(!canUse(sender)){
            Messages.error(sender,"Brak uprawnień do /reload.");
            return;
        }
        if(args.length!=0){
            Messages.usage(sender,"/reload");
            return;
        }
        reload.reload().whenComplete((message,error)->{
            if(!plugin.isEnabled())return;
            plugin.getServer().getScheduler().runTask(plugin,()->{
                if(error!=null){
                    plugin.getLogger().warning("Nie przeładowano wyglądu: "+error.getMessage());
                    Messages.error(sender,"Nie przeładowano Config.json. Sprawdź konsolę.");
                }else{
                    Messages.success(sender,message);
                }
            });
        });
    }

    @Override
    public java.util.Collection<String> suggest(CommandSourceStack source,String[] args){
        return List.of();
    }
}
