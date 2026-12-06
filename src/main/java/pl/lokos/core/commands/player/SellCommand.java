package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.economy.TradeCurrency;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.market.MarketPricing;
import pl.lokos.core.market.MarketService;

import java.util.Collection;
import java.util.List;
import java.util.Locale;

/** /wystaw <ilość> <waluta> <łączna cena>. */
public final class SellCommand implements BasicCommand {
    private final MarketService service;
    public SellCommand(MarketService service){this.service=service;}
    private static String msg(String fallback){
        return fallback
                .replace("{command}","wystaw");
    }
    @Override public void execute(CommandSourceStack context,String[] args){
        if(!(context.getSender() instanceof Player player)){
            Messages.info(context.getSender(),msg("Wystawianie przedmiotów jest dostępne tylko w grze."));
            return;
        }
        if(!service.allowed(player))return;
        if(args.length<2||args.length>3){
            service.message(player,msg("&#FFE47AUżyj: /{command} <ilość> <rawcoins|portfel|pieniadze> <cena łączna>"));
            return;
        }
        try{
            int amount=Integer.parseInt(args[0]);
            TradeCurrency currency=args.length==3?TradeCurrency.parse(args[1]):TradeCurrency.MONEY;
            long price=EconomyManager.parseCents(args[args.length-1]);
            if(amount<1||amount>64||price<1||price>MarketPricing.MAX_CENTS)
                throw new IllegalArgumentException("Ilość 1-64; cena od 0,01.");
            service.list(player,amount,currency,price);
        }catch(IllegalArgumentException failure){
            service.message(player,msg("&#FF727FNieprawidłowe /{command}. Przykład: /{command} 32 rawcoins 2,50"));
        }
    }
    public static List<String> suggestions(List<String> choices,String prefix){
        if(prefix==null)return List.of();
        String normalized=prefix.toLowerCase(Locale.ROOT);
        return choices.stream().filter(s->s.startsWith(normalized)).toList();
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player p)||!service.allowed(p))return List.of();
        if(args.length==1)return suggestions(List.of("1","16","32","64"),args[0]);
        if(args.length==2)return TradeCurrency.options(args[1]);
        if(args.length==3)return suggestions(List.of("1","2,50","10","100"),args[2]);
        return List.of();
    }
}
