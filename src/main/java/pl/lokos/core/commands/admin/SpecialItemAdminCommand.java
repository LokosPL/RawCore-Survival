package pl.lokos.core.commands.admin;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import pl.lokos.core.helpers.CommandTexts;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.items.SpecialItemService;
import pl.lokos.core.gui.items.SpecialItemMenu;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;
import java.util.*;

/** Komenda administracyjna bez plugin.yml, bez SQL i bez ujawniania nicków ukrytych graczy. */
public final class SpecialItemAdminCommand implements BasicCommand {
    private final SpecialItemService items;
    private final SpecialItemMenu menu;
    private final RankManager ranks;
    private final String permission;
    public SpecialItemAdminCommand(SpecialItemService items,SpecialItemMenu menu,RankManager ranks,String permission){
        this.items=items;this.menu=menu;this.ranks=ranks;this.permission=permission;
    }
    @Override public String permission(){return permission;}
    @Override public boolean canUse(CommandSender sender){
        return CoreAccess.permitted(sender,ranks,permission);
    }
    @Override public void execute(CommandSourceStack source,String[] args) {
        CommandSender sender=source.getSender();
        if(!canUse(sender)){Messages.unknown(sender);return;}
        if(args.length==0){CommandTexts.help(sender,"przedmiot");return;}
        try{
            switch(args[0].toLowerCase(Locale.ROOT)){
                case "gui" -> {
                    if(args.length>2){CommandTexts.help(sender,"przedmiot");return;}
                    if(!(sender instanceof Player viewer)){
                        Messages.error(sender,"GUI wymaga gracza.");return;
                    }
                    Player recipient=args.length==2?Bukkit.getPlayerExact(args[1]):viewer;
                    if(recipient==null){Messages.error(sender,"Odbiorca musi być online.");return;}
                    menu.open(viewer,recipient);
                }
                case "lista" -> {
                    if(args.length!=1){CommandTexts.help(sender,"przedmiot");return;}
                    if(sender instanceof Player player)
                        menu.openCatalog(player);
                    else{
                        Messages.title(sender,"PRZEDMIOTY SPECJALNE");
                        menu.allIds().forEach(id->
                                Messages.info(sender,"&#FFE47A"+id));
                    }
                }
                case "info" -> {
                    if(args.length!=2){CommandTexts.help(sender,"przedmiot");return;}
                    String itemId=args[1].toLowerCase(Locale.ROOT);
                    if(!menu.known(itemId)){
                        Messages.error(sender,"Nie ma przedmiotu o tym identyfikatorze.");return;
                    }
                    if(pl.lokos.core.ghast.GhastBagItem.ID.equals(itemId)){Messages.info(sender,"Sakiewka z przypisanym Ghastem; odbiór w /odbierz.");return;}
                    var item=items.config().get(itemId);
                    var crateKey=pl.lokos.core.gui.items.SpecialItemMenu.crateKey(itemId);
                    if(crateKey!=null){
                        Messages.info(sender,"&#FFE47A"+itemId+" &#A8B7C9» Klucz: "+crateKey.title());
                        Messages.info(sender,"&#70D6E8Wydawanie: /przedmiot gui lub /przedmiot daj.");
                        return;
                    }
                    if(itemId.startsWith("abyss_")){
                        Messages.info(sender,"&#FFE47A"+itemId+
                                " &#A8B7C9» Oryginalny przedmiot Smoka Otchłani.");
                        Messages.info(sender,"&#70D6E8Wydawanie: /przedmiot gui lub /przedmiot daj.");
                        return;
                    }
                    Messages.info(sender,"&#FFE47A"+itemId+" &#A8B7C9» "+item.name());
                    var category=pl.lokos.core.items.SpecialItemCategory.of(args[1]);
                    Messages.info(sender,"Kategoria: &#70D6E8"+category.label());
                    if(category==pl.lokos.core.items.SpecialItemCategory.EVENTY)
                        Messages.info(sender,"Wydarzenie lub skrzynia eventowa: &#70D6E8"+item.eventName());
                    else if(category==pl.lokos.core.items.SpecialItemCategory.DZIALKI)
                        Messages.info(sender,"Źródło: &#70D6E8System działek i /crafting — to NIE event.");
                    else Messages.info(sender,"Źródło: &#70D6E8Survival i skrzynie; sprawdź /przedmioty.");
                    Messages.info(sender,"Opis: &#A8B7C9"+item.description());
                }
                case "daj" -> {
                    if(args.length<3||args.length>4){CommandTexts.help(sender,"przedmiot");return;}
                    Player target=Bukkit.getPlayerExact(args[1]);
                    if(target==null){Messages.error(sender,"Gracz musi być online.");return;}
                    String id=args[2].toLowerCase(Locale.ROOT);
                    int count=args.length==4?Integer.parseInt(args[3]):1;
                    if(count<1||count>16)throw new IllegalArgumentException("Liczba przedmiotów: 1-16.");
                    if(!menu.known(id))
                        throw new IllegalArgumentException("Nieznany przedmiot: "+id);
                    menu.issue(sender,target,id,count);
                }
                default -> CommandTexts.help(sender,"przedmiot");
            }
        }catch(NumberFormatException e){Messages.error(sender,"Podaj poprawną liczbę przedmiotów.");}
        catch(IllegalArgumentException e){Messages.error(sender,e.getMessage());}
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args) {
        if(!canUse(source.getSender())||args.length==0)return List.of();
        List<String> options=new ArrayList<>();
        if(args.length==1)options.addAll(List.of("daj","lista","info","gui"));
        else if(args.length==2){
            if(args[0].equalsIgnoreCase("daj")){
                for(Player p:Bukkit.getOnlinePlayers()){
                    if(!(source.getSender() instanceof Player viewer)||viewer.canSee(p))
                        options.add(p.getName());
                }
            }else if(args[0].equalsIgnoreCase("info"))options.addAll(menu.allIds());
            else if(args[0].equalsIgnoreCase("gui")){
                for(Player p:Bukkit.getOnlinePlayers())
                    if(!(source.getSender() instanceof Player viewer)||viewer.canSee(p))
                        options.add(p.getName());
            }
        }else if(args.length==3&&args[0].equalsIgnoreCase("daj"))
            options.addAll(menu.allIds());
        else if(args.length==4&&args[0].equalsIgnoreCase("daj"))
            options.addAll(List.of("1","2","4","8","16"));
        String typed=args[args.length-1].toLowerCase(Locale.ROOT);
        return options.stream().filter(s->s.toLowerCase(Locale.ROOT).startsWith(typed))
                .sorted().limit(60).toList();
    }
}
