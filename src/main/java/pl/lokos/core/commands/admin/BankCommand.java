package pl.lokos.core.commands.admin;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.market.BankSafeService;
import java.util.*;
import java.util.function.Predicate;

/** /bank stworz • usun • zasil &lt;kwota&gt;: only for administrators. Players use /coinflip or the safe itself. */
public final class BankCommand implements BasicCommand {
    private final BankSafeService service;
    private final Predicate<Player> admin;
    public BankCommand(BankSafeService service,Predicate<Player> admin){
        this.service=Objects.requireNonNull(service);
        this.admin=Objects.requireNonNull(admin);
    }
    @Override public String permission(){return null;}
    @Override public boolean canUse(CommandSender sender){
        return !(sender instanceof Player player)||admin.test(player);
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)){
            Messages.info(source.getSender(),"Bank serwera jest dostępny w grze.");
            return;
        }
        if(!admin.test(player)){Messages.unknown(player);return;}
        if(args.length==0){
            Messages.info(player,"/bank stworz • /bank usun • /bank zasil <kwota>");
            return;
        }
        switch(args[0].toLowerCase(Locale.ROOT)){
            case "stworz","stwórz"->service.open(player);
            case "usun","usuń"->service.unset(player);
            case "zasil"->{
                if(args.length<2){Messages.usage(player,"/bank zasil <kwota>");return;}
                long cents;
                try{cents=EconomyManager.parseCents(args[1]);}
                catch(RuntimeException invalid){Messages.error(player,"Podaj kwotę, np. /bank zasil 2500.");return;}
                service.manualTopUp(player,cents);
            }
            default->Messages.info(player,"/bank stworz • /bank usun • /bank zasil <kwota>");
        }
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(args.length!=1||!(source.getSender() instanceof Player player)||!admin.test(player))return List.of();
        return List.of("stworz","usun","zasil").stream()
                .filter(choice->choice.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
    }
}
