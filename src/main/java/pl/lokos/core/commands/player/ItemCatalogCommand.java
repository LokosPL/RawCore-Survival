package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.gui.catalog.ItemCatalog;
import pl.lokos.core.items.SpecialItemCategory;
import pl.lokos.core.helpers.Messages;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Komenda /przedmioty: tylko argumenty i uprawnienia. GUI w gui/catalog. */
public final class ItemCatalogCommand implements BasicCommand {
    private final ItemCatalog gui;
    public ItemCatalogCommand(ItemCatalog gui){this.gui=Objects.requireNonNull(gui);}
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)){
            Messages.error(source.getSender(), "Ten panel jest dostępny tylko dla gracza.");
            return;
        }
        if(args.length==2&&args[0].equalsIgnoreCase("pokaz")){
            gui.openDetail(player,args[1].toLowerCase(Locale.ROOT));
            return;
        }
        if(args.length==1&&args[0].equalsIgnoreCase("zestawy")){
            if(!gui.openSets(player))Messages.info(player,"Zestawy zbroi zbierasz na Survivalu.");
            return;
        }
        SpecialItemCategory filter=args.length==0?SpecialItemCategory.WSZYSTKIE:
                args.length==1?SpecialItemCategory.parse(args[0]):null;
        if(filter==null){
            Messages.usage(player,
                    "/przedmioty [zestawy|wszystkie|dzialki|eventy|wyprawy|rzadkie|otchlan|kosmetyki] lub /przedmioty pokaz <id>");
            return;
        }
        gui.open(player,filter,0);
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(args.length==2&&args[0].equalsIgnoreCase("pokaz")){
            String prefix=args[1].toLowerCase(Locale.ROOT);
            return gui.detailIds().stream().filter(id->id.startsWith(prefix)).toList();
        }
        if(args.length!=1)return List.of();
        return java.util.stream.Stream.concat(
                        Arrays.stream(SpecialItemCategory.values()).map(SpecialItemCategory::id),
                        java.util.stream.Stream.of("zestawy","pokaz"))
                .filter(x->x.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
    }
}
