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
                    service.message(player,"&#FFE47A/market obserwuj <DIAMOND|MINERALS>");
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
                    service.message(player,"&#FFE47AUżyj: /market szukaj <nazwa lub nick>");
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
            service.message(player,"&#FFE47AUżyj: /rynek kupie <przedmiot|reka> <ilość> <cena za sztukę>");
            service.message(player,"&#A8B7C9Przykład: &f/rynek kupie diamond 64 9 &#A8B7C9(64 diamenty po 9 $)");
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
    private static final List<String> ORDER_HINTS=List.of("reka","diamond","iron_ingot","gold_ingot",
            "emerald","coal","redstone","lapis_lazuli","obsidian","oak_log","wheat","sugar_cane");
    private void usage(Player player){
        service.message(player,"&#FFE47A/market, /market moje, "+
                "/market skrzynka, /market szukaj <tekst>, /market obserwuj <typ>");
        service.message(player,"&#FFE47A/market kupie <przedmiot> <ilość> <cena>, /market zamowienia, /market tydzien");
        service.message(player,"&#FFE47A/market sklep, /market promocje, /market skup");
    }
    public static List<String> filterSuggestions(Collection<String> candidates,String input){
        if(input==null)return List.of();
        String prefix=input.toLowerCase(java.util.Locale.ROOT);
        return candidates.stream().filter(s->s.toLowerCase(java.util.Locale.ROOT)
                .startsWith(prefix)).distinct().sorted().toList();
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)||!service.allowed(player))return List.of();
        if(args.length==1)return filterSuggestions(
                List.of("moje","skrzynka","szukaj","obserwuj","obserwowane","kupie","zamowienia","skup","rotacja","tydzien","sklep","promocje"),args[0]);
        if(args.length==2&&args[0].equalsIgnoreCase("kupie"))return filterSuggestions(ORDER_HINTS,args[1]);
        if(args.length==3&&args[0].equalsIgnoreCase("kupie"))return filterSuggestions(List.of("16","32","64","128","256"),args[2]);
        if(args.length==4&&args[0].equalsIgnoreCase("kupie"))return filterSuggestions(List.of("1","5","10"),args[3]);
        if(args.length==2&&args[0].equalsIgnoreCase("obserwuj"))
            return filterSuggestions(MarketService.watchSuggestions(),args[1]);
        return List.of();
    }
}
