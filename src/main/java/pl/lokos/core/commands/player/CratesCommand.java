package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.crates.CrateManager;
import pl.lokos.core.commands.admin.CrateAdminCommand;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;
import java.util.Collection;
import java.util.List;

/** Publiczne panele skrzyń i kluczy, bez tworzenia lub wydawania kluczy. */
public final class CratesCommand implements BasicCommand {
    private final CrateManager crates;
    private final RankManager ranks;
    private final String permission;
    private final CrateAdminCommand admin;
    public CratesCommand(CrateManager crates,RankManager ranks,String permission,
                              String adminPermission){
        this.crates=crates;this.ranks=ranks;this.permission=permission;
        this.admin=adminPermission==null?null:new CrateAdminCommand(crates,ranks,adminPermission);
    }
    @Override public String permission(){return permission;}
    @Override public boolean canUse(CommandSender sender){
        return CoreAccess.permitted(sender,ranks,permission);
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(!canUse(sender)){Messages.unknown(sender);return;}
        if(args.length!=0){
            if(admin!=null&&admin.canUse(sender)){admin.execute(source,args);return;}
            Messages.error(sender,"Użycie: /skrzynie");return;
        }
        if(!(sender instanceof Player player)){
            Messages.error(sender,"GUI dostępne tylko w grze.");return;
        }
        crates.browseMenu(player);
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(admin!=null&&admin.canUse(source.getSender()))
            return admin.suggest(source,args);
        return List.of();
    }
}
