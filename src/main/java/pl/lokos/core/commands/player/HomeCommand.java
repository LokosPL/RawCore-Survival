package pl.lokos.core.commands.player;
import java.util.*;
import io.papermc.paper.command.brigadier.*;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.homes.HomeService;
public final class HomeCommand implements BasicCommand {
    private final HomeService homes;private final boolean setting;
    public HomeCommand(HomeService homes,boolean setting){this.homes=homes;this.setting=setting;}
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player p)){Messages.info(source.getSender(),"Domy są dostępne w grze.");return;}
        try{if(setting){if(args.length!=1){Messages.usage(p,"/ustawdom <nazwa>");return;}homes.set(p,args[0]);}
        else if(args.length==0)homes.open(p,null);
        else if(args.length==1&&args[0].equalsIgnoreCase("lista"))homes.manage(p);
        else if(args.length==1)homes.open(p,args[0]);
        else Messages.usage(p,"/dom [nazwa|lista]");}catch(IllegalArgumentException invalid){Messages.error(p,invalid.getMessage());}
    }
    /** /dom: "lista" and the player's own homes; /ustawdom: existing names (to move one). Names come from a cache filled on join. */
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(args.length!=1||!(source.getSender() instanceof Player p))return List.of();
        List<String> out=new ArrayList<>();
        if(!setting)out.add("lista");
        out.addAll(homes.names(p.getUniqueId()));
        return out;
    }
}
