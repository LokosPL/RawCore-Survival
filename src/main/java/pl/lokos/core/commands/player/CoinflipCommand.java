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
        if(source.getSender() instanceof Player player&&args.length==0)
            service.open(player);
        else Messages.info(source.getSender(),"Użycie: /coinflip w grze.");
    }
}
