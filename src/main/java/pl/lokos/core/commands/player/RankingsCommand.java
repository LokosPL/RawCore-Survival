package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.gui.top.TopRankingsMenu;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.plots.PlotsManager;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.rankings.TopRankingsQuery;

import java.sql.*;
import java.util.*;

/** Thin /top, /topki, /topkigraczy command; GUI and queries live separately. */
public final class RankingsCommand implements BasicCommand {
    private final TopRankingsMenu menu;
    private pl.lokos.core.rankings.TopAreaMenu placement;
    public RankingsCommand withPlacement(pl.lokos.core.rankings.TopAreaMenu value){placement=value;return this;}
    public RankingsCommand(PlotsManager plots){this(plots,null,null);}
    public RankingsCommand(PlotsManager plots,DatabaseExecutor database,JavaPlugin plugin){
        this.menu=new TopRankingsMenu(plots,database,plugin);
    }
    public TopRankingsMenu menu(){return menu;}
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)){
            Messages.info(source.getSender(),"TOP jest dostępne tylko w grze.");
            return;
        }
        if(args.length>0){
            if(args.length==1&&args[0].equalsIgnoreCase("gui")){
                if(placement==null)Messages.error(player,"Ustawianie topek jest niedostępne.");else placement.open(player);
            }else Messages.usage(player,"/topki lub /topki gui");
            return;
        }
        menu.open(player);
    }
    public void open(Player player){menu.open(player);}
    public static List<String> categories(){return TopRankingsMenu.categories();}
    public static String categoryForSlot(int slot){return TopRankingsMenu.categoryForSlot(slot);}
    public static TopRankingsQuery.Summary fetch(Connection c,String category,UUID viewer)throws SQLException{
        return TopRankingsQuery.fetch(c,category,viewer);
    }
    public static String score(String category,long amount){
        return TopRankingsMenu.score(category,amount);
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        return args.length==1&&placement!=null&&source.getSender() instanceof Player player&&placement.allowed(player)&&"gui".startsWith(args[0].toLowerCase(Locale.ROOT))?List.of("gui"):List.of();
    }
}
