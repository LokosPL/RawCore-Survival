package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.economy.EconomyTransactions;
import pl.lokos.core.manager.RankManager;
import java.util.*;

/** /pieniadze: independent economy command; SQL/idempotency stays in EconomyTransactions. */
public final class MoneyCommand implements BasicCommand {
    public static final EconomyManager.Currency CURRENCY=EconomyManager.Currency.MONEY;
    private final EconomyTransactions transactions;
    private final String adminPermission;
    public MoneyCommand(JavaPlugin plugin,EconomyManager economy,RankManager ranks,String permission){
        this(plugin,economy,ranks,permission,player->false);
    }
    /** {@code packCoin}: players with the current pack see its coin instead of the 💰 emoji. */
    public MoneyCommand(JavaPlugin plugin,EconomyManager economy,RankManager ranks,String permission,
                        java.util.function.Predicate<org.bukkit.entity.Player> packCoin){
        transactions=new EconomyTransactions(plugin,economy,ranks);
        transactions.setPackCoin(packCoin);
        adminPermission=permission;
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        transactions.execute(source,args,CURRENCY,adminPermission);
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        return transactions.suggest(source,args,adminPermission);
    }
}
