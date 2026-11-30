package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.crates.CrateManager;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.security.CoreAccess;
import java.util.*;

/** /klucze prints the key summary and opens the public crate catalog. */
public final class KeysCommand implements BasicCommand {
    private final CrateManager crates;
    private final RankManager ranks;
    private final String permission;
    public KeysCommand(CrateManager crates,RankManager ranks,String permission){
        this.crates=Objects.requireNonNull(crates);
        this.ranks=ranks;this.permission=permission;
    }
    private static String msg(String fallback){
        return fallback
                .replace("{command}","klucze");
    }
    @Override public String permission(){return permission;}
    @Override public boolean canUse(CommandSender sender){
        return CoreAccess.permitted(sender,ranks,permission);
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(!canUse(sender)){Messages.unknown(sender);return;}
        if(args.length!=0){Messages.error(sender,msg("Użycie: /{command}"));return;}
        if(!(sender instanceof Player player)){
            Messages.error(sender,msg("Klucze możesz obejrzeć tylko w grze."));return;
        }
        crates.keySummary(player);
        crates.browseMenu(player);
    }
}
