package pl.lokos.core.backup;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Messages;
import java.util.Objects;

/** /backup [player|status]: audited death history and protected restore. */
public final class BackupCommand implements BasicCommand {
    private final BackupHistoryMenu menu;
    private final FullInventoryBackups full;
    public BackupCommand(BackupHistoryMenu menu){this(menu,null);}
    public BackupCommand(BackupHistoryMenu menu,FullInventoryBackups full){this.menu=Objects.requireNonNull(menu);this.full=full;}
    @Override public boolean canUse(CommandSender sender){
        return sender instanceof Player player&&(menu.allowed(player)||full!=null&&full.consenting(player));
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        if(source.getSender() instanceof Player candidate&&full!=null&&full.execute(candidate,args))return;
        if(!(source.getSender() instanceof Player player)||!menu.allowed(player)){
            Messages.unknown(source.getSender());return;
        }
        if(args.length==2&&args[0].equalsIgnoreCase("rozlicz")){
            try{menu.reconcile(player,java.util.UUID.fromString(args[1]));}
            catch(IllegalArgumentException invalid){Messages.error(player,"Podaj poprawny UUID zgonu.");}return;
        }
        if(args.length>1){Messages.usage(player,"/backup [gracz|status] | rozlicz <UUID zgonu>");return;}
        if(args.length==1&&args[0].equalsIgnoreCase("status")){
            menu.status(player);return;
        }
        menu.open(player,args.length==0?player.getName():args[0]);
    }
    @Override public java.util.Collection<String> suggest(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)||args.length==0)return java.util.List.of();
        boolean history=menu.allowed(player),manage=full!=null&&full.authorized(player);
        java.util.List<String> out=new java.util.ArrayList<>();
        if(args.length==1){
            if(full!=null&&full.consenting(player))out.add("zgoda");
            if(history){out.add("status");out.add("rozlicz");out.addAll(pl.lokos.core.helpers.Suggest.players(player));}
            if(manage)out.addAll(java.util.List.of("zapis","lista","przywroc","rozliczpelny"));
        }else if(args.length==2&&manage&&(args[0].equalsIgnoreCase("zapis")||args[0].equalsIgnoreCase("lista")))
            out.addAll(pl.lokos.core.helpers.Suggest.players(player));
        else if(args.length==3&&manage&&args[0].equalsIgnoreCase("przywroc"))
            out.addAll(pl.lokos.core.helpers.Suggest.players(player));
        return out;
    }
}
