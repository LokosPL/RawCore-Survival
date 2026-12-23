package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.gui.market.MarketMenu;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.market.MarketCategory;
import pl.lokos.core.market.MarketService;
import pl.lokos.core.market.MarketSort;

import java.util.Collection;
import java.util.List;

/** Market front controller; text search is a prepared SQL LIKE, not chat commands. */
public final class MarketCommand implements BasicCommand {
    private final MarketService service;
    private final MarketMenu menu;
    public MarketCommand(MarketService service,MarketMenu menu){
        this.service=service;this.menu=menu;
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)){
            Messages.info(source.getSender(),"Rynek można otworzyć tylko w grze.");
            return;
        }
        if(!service.allowed(player))return;
        if(args.length==0){menu.open(player);return;}
        switch(args[0].toLowerCase(java.util.Locale.ROOT)){
            case "moje" -> {
                if(args.length!=1){usage(player);return;}
                menu.mine(player,0);
            }
            case "obserwowane" -> {
                if(args.length!=1){usage(player);return;}
                service.listWatches(player);
            }
            case "obserwuj" -> {
                if(args.length!=2){
                    service.message(player,"&#70D6E8/ah obserwuj <przedmiot>&#E8EEF6, np. &#70D6E8/ah obserwuj diamond");
                    return;
                }
                service.watch(player,args[1]);
            }
            case "skrzynka","odbierz" -> {
                if(args.length!=1){usage(player);return;}
                menu.inbox(player);
            }
            case "kupie","kup","zamow" -> buyOrder(player,args);
            case "zamowienia" -> {if(menu.orders()!=null)menu.orders().openOrders(player,0);}
            case "tydzien","popyt","skup","rotacja" -> {if(menu.orders()!=null)menu.orders().openDemand(player);}
            case "sklep","bloki" -> {
                if(args.length!=1){usage(player);return;}
                menu.openBuildingShop(player,false);
            }
            case "promocje" -> {
                if(args.length!=1){usage(player);return;}
                menu.openBuildingShop(player,true);
            }
            case "szukaj" -> {
                String text=String.join(" ",java.util.Arrays.copyOfRange(args,1,args.length)).strip();
                if(text.isBlank()||text.length()>40){
                    service.message(player,"&#70D6E8/ah szukaj <nazwa lub nick>&#E8EEF6, np. &#70D6E8/ah szukaj diament");
                    return;
                }
                menu.browse(player,MarketCategory.ALL,MarketSort.NEWEST,0,text);
            }
            default -> usage(player);
        }
    }
    /** /rynek kupie <przedmiot|reka> <ilość> <cena za sztukę> */
    private void buyOrder(Player player,String[] args){
        var orders=menu.orders();
        if(orders==null){service.message(player,"&#FF727FZamówienia kupna są teraz wyłączone.");return;}
        if(args.length!=4){
            service.message(player,"&#70D6E8/ah kupie <przedmiot|reka> <ilość> <cena za sztukę>");
            service.message(player,"&#BBC8D7Przykład: &#70D6E8/ah kupie diamond 64 9 &#BBC8D7(64 diamenty po 9 $)");
            return;
        }
        org.bukkit.Material material=args[1].equalsIgnoreCase("reka")||args[1].equalsIgnoreCase("ręka")
                ?player.getInventory().getItemInMainHand().getType()
                :org.bukkit.Material.matchMaterial(args[1]);
        int amount;long unit;
        try{
            amount=Integer.parseInt(args[2]);
            unit=pl.lokos.core.economy.EconomyManager.parseCents(args[3]);
        }catch(IllegalArgumentException wrong){
            service.message(player,"&#FF727FIlość to liczba, a cena to kwota za jedną sztukę, np. 9 albo 0,50.");
            return;
        }
        if(material==null||material.isAir()){
            service.message(player,"&#FF727FNie znam takiego przedmiotu. Wpisz nazwę z gry (np. diamond) albo „reka”.");
            return;
        }
        // Market owns the order lifecycle; the command only parses input.
        orders.service().create(player,material,amount,unit,null);
    }
    static final List<String> ACTIONS=List.of("moje","skrzynka","szukaj","kupie","zamowienia","sklep","promocje","skup","obserwuj","obserwowane");
    /** "reka" and every item with a Polish name, written as the game writes it. */
    static final List<String> ORDER_HINTS=java.util.stream.Stream.concat(java.util.stream.Stream.of("reka"),
            pl.lokos.core.market.MarketMaterialNames.known().stream().map(m->m.toLowerCase(java.util.Locale.ROOT)).sorted()).toList();
    /** Single words of the Polish names: /ah szukaj żel → żelaza. */
    static final List<String> SEARCH_WORDS=pl.lokos.core.market.MarketMaterialNames.known().stream()
            .flatMap(m->java.util.Arrays.stream(pl.lokos.core.market.MarketMaterialNames.name(m).split(" ")))
            .filter(word->word.length()>2).map(word->word.toLowerCase(java.util.Locale.ROOT)).distinct().sorted().toList();
    private void usage(Player player){
        service.message(player,"&#70D6E8/ah &#BBC8D7otwiera rynek. To samo robi &#70D6E8/rynek&#BBC8D7.");
        service.message(player,"&#70D6E8/ah moje &#BBC8D7• &#70D6E8/ah skrzynka &#BBC8D7• &#70D6E8/ah szukaj <nazwa>");
        service.message(player,"&#70D6E8/ah kupie <przedmiot> <ilość> <cena> &#BBC8D7• &#70D6E8/ah zamowienia");
        service.message(player,"&#70D6E8/ah sklep &#BBC8D7• &#70D6E8/ah promocje &#BBC8D7• &#70D6E8/ah skup &#BBC8D7• &#70D6E8/wystaw <ilość> <cena>");
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)||!service.allowed(player))return List.of();
        String action=args.length==0?"":args[0].toLowerCase(java.util.Locale.ROOT),typed=args.length==0?"":args[args.length-1];
        if(args.length<=1)return pl.lokos.core.helpers.Suggest.filter(ACTIONS,typed);
        return pl.lokos.core.helpers.Suggest.filter(switch(action){
            case "szukaj" -> {
                var hints=new java.util.ArrayList<>(SEARCH_WORDS);
                if(args.length==2)hints.addAll(pl.lokos.core.helpers.Suggest.players(player));
                yield hints;
            }
            case "kupie","kup","zamow" -> switch(args.length){
                case 2 -> ORDER_HINTS;
                case 3 -> List.of("16","32","64","128","256","576","2304");
                case 4 -> List.of("1","2","5","10","25","50","100");
                default -> List.<String>of();
            };
            case "obserwuj" -> args.length==2?MarketService.watchSuggestions():List.<String>of();
            default -> List.<String>of();
        },typed);
    }
}
