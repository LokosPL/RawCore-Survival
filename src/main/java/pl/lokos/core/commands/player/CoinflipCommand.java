package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.market.CoinflipService;
import pl.lokos.core.helpers.Messages;
import java.util.Objects;

public final class CoinflipCommand implements BasicCommand {
    private final CoinflipService service;
    public CoinflipCommand(CoinflipService service){this.service=Objects.requireNonNull(service);}
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)){Messages.info(source.getSender(),"Użycie: /coinflip w grze.");return;}
        if(args.length==0){service.open(player);return;}
        if(args.length>1){Messages.usage(player,"/coinflip [kwota]");return;}
        try{service.open(player,pl.lokos.core.economy.EconomyManager.parseCents(args[0]));}
        catch(IllegalArgumentException wrong){Messages.error(player,"Podaj kwotę, na przykład: /coinflip 2500");}
    }
    @Override public java.util.Collection<String> suggest(CommandSourceStack source,String[] args){
        return args.length>1?java.util.List.of():java.util.stream.Stream.of("100","500","1000","5000","10000","50000").filter(v->args.length==0||v.startsWith(args[0])).toList();
    }
}
