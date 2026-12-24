package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.gui.market.BuildingShopMenu;
import pl.lokos.core.gui.market.MarketOrdersMenu;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.helpers.Suggest;
import pl.lokos.core.market.MarketService;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/** /sklep: the server shop and its rotating demand, apart from the player market. */
public final class ShopCommand implements BasicCommand {
    static final List<String> ACTIONS=List.of("kup","rotacja","skarby","spawnery","promocje");
    private final MarketService market;
    private final BuildingShopMenu shop;
    private final Supplier<MarketOrdersMenu> rotation;

    public ShopCommand(MarketService market,BuildingShopMenu shop,Supplier<MarketOrdersMenu> rotation){
        this.market=market;this.shop=shop;this.rotation=rotation;
    }

    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)||!market.allowed(player))return;
        switch(args.length==0?"":args[0].toLowerCase(Locale.ROOT)){
            case "" -> shop.open(player);
            case "kup","bloki" -> shop.openCategories(player);
            case "skarby" -> shop.openTreasures(player);
            case "spawnery" -> shop.openSpawners(player);
            case "rotacja","skup" -> {
                var menu=rotation.get();
                if(menu!=null)menu.openDemand(player);
                else market.message(player,"&#FFB366Skup jest teraz wyłączony. Zajrzyj później.");
            }
            case "promocje" -> shop.openPromotions(player);
            default -> Messages.usage(player,"/sklep ["+String.join("|",ACTIONS)+"]");
        }
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        return args.length>1?List.of():Suggest.filter(ACTIONS,args.length==0?"":args[0]);
    }
}
