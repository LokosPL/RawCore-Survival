package pl.lokos.core.commands.admin;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.market.PiggybankService;
import pl.lokos.core.helpers.Messages;
import java.util.*;

public final class PiggybankCommand implements BasicCommand {
    private final PiggybankService service;
    public PiggybankCommand(PiggybankService service){this.service=Objects.requireNonNull(service);}
    @Override public String permission(){return null;}
    @Override public boolean canUse(CommandSender sender){
        return !(sender instanceof Player player)||service.admin(player);
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)){
            Messages.info(source.getSender(),"Skarbonka jest dostępna w grze.");
            return;
        }
        if(args.length==0){service.open(player);return;}
        switch(args[0].toLowerCase(Locale.ROOT)){
            case "usun"->{if(service.admin(player))service.unset(player);
                          else Messages.unknown(player);}
            default -> Messages.info(player,"/skarbonka"+
                    (service.admin(player)?" • /skarbonka usun":""));
        }
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(args.length!=1)return List.of();
        List<String> choices=new ArrayList<>();
        if(source.getSender() instanceof Player player&&service.admin(player))
            choices.add("usun");
        return choices.stream().filter(s->s.startsWith(args[0].toLowerCase(Locale.ROOT)))
                .toList();
    }
}
