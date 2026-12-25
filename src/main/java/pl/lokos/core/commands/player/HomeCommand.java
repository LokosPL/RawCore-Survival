package pl.lokos.core.commands.player;
import java.util.*;
import io.papermc.paper.command.brigadier.*;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.homes.HomeService;
public final class HomeCommand implements BasicCommand {
    public enum Mode {OPEN,SET,DELETE}
    private final HomeService homes;private final Mode mode;private final boolean setting;
    public HomeCommand(HomeService homes,Mode mode){this.homes=homes;this.mode=mode;this.setting=mode==Mode.SET;}
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player p)){Messages.info(source.getSender(),"Domy są dostępne w grze.");return;}
        try{if(setting){if(args.length!=1){Messages.usage(p,"/ustawdom <nazwa>");return;}homes.set(p,args[0]);}
        else if(mode==Mode.DELETE){if(args.length==0)homes.manage(p);else if(args.length==1)homes.delete(p,args[0]);else Messages.usage(p,"/usundom <nazwa>");}
        else if(args.length==0)homes.open(p,null);
        else if(args.length==1&&args[0].equalsIgnoreCase("lista"))homes.manage(p);
        else if(args.length==1)homes.open(p,args[0]);
        else Messages.usage(p,"/dom [nazwa|lista]");}catch(IllegalArgumentException invalid){Messages.error(p,invalid.getMessage());}
    }
    /** /dom: "lista" and the player's own homes; /ustawdom and /usundom: existing names. Names come from a cache filled on join. */
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(args.length!=1||!(source.getSender() instanceof Player p))return List.of();
        List<String> out=new ArrayList<>();
        if(mode==Mode.OPEN)out.add("lista");
        out.addAll(homes.names(p.getUniqueId()));
        return out;
    }
}
