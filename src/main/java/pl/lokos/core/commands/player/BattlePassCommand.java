package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.*;
import org.bukkit.entity.Player;
import org.bukkit.command.CommandSender;
import pl.lokos.core.pass.BattlePassService;
import pl.lokos.core.helpers.Messages;
import java.util.*;

public final class BattlePassCommand implements BasicCommand {
    private final BattlePassService pass;
    public BattlePassCommand(BattlePassService pass){this.pass=pass;}
    @Override public String permission(){return "core.commands.pass";}
    @Override public boolean canUse(CommandSender sender){return sender instanceof Player;}
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player))return;
        if(args.length==0){pass.open(player,-1);return;}
        if(args.length==1){
            switch(args[0].toLowerCase(Locale.ROOT)){
                case "odbierz"->pass.openInbox(player);
                case "premium"->pass.menu().premium(player);
                case "wymien","wymień"->pass.exchange(player);
                default->Messages.info(player,"/karnet | /karnet odbierz | /karnet premium | /karnet wymien");
            }
        }else Messages.info(player,"/karnet | /karnet odbierz | /karnet premium | /karnet wymien");
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        return args.length==1?List.of("odbierz","premium","wymien").stream().filter(s->s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList():List.of();
    }
}
