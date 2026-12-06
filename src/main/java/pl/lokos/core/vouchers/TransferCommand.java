package pl.lokos.core.vouchers;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.Collection;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import pl.lokos.core.economy.TradeCurrency;
import pl.lokos.core.helpers.Messages;

/** /przelej &lt;nick&gt; &lt;kwota&gt; */
public final class TransferCommand implements BasicCommand {
    private final MoneyTransferService service;
    public TransferCommand(MoneyTransferService service){this.service=service;}
    @Override public String permission(){return null;}
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)){
            Messages.error(source.getSender(),"Ta komenda działa tylko w grze.");return;
        }
        if(args.length<2||args.length>3){Messages.info(player,"Użycie: "+MoneyTransferService.usage());return;}
        try{
            TradeCurrency currency=args.length==3?TradeCurrency.parse(args[1]):TradeCurrency.MONEY;
            long cents=MoneyTransferService.parseCents(args[args.length-1]);
            if(cents<0)throw new IllegalArgumentException("Niepoprawna kwota. Przykład: /przelej Kuba rawcoins 2,50");
            service.transfer(player,args[0],currency,cents);
        }catch(IllegalArgumentException invalid){Messages.error(player,invalid.getMessage());}
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(args.length==1){
            String p=args[0].toLowerCase(java.util.Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                    .filter(n->n.toLowerCase(java.util.Locale.ROOT).startsWith(p)).limit(30).toList();
        }
        if(args.length==2)return TradeCurrency.options(args[1]);
        return args.length==3?List.of("1","2,50","10","100"):List.of();
    }
}
