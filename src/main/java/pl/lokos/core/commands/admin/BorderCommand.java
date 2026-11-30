package pl.lokos.core.commands.admin;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.border.BorderManager;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;
import java.util.*;

/** Administracyjne wymuszenia, zwykli gracze widzą jedynie bossbar rozrostu. */
public final class BorderCommand implements BasicCommand {
    private final JavaPlugin plugin;
    private final BorderManager border;
    private final RankManager ranks;
    private final String permission;
    public BorderCommand(JavaPlugin plugin,BorderManager border,RankManager ranks,String permission){
        this.plugin=plugin;this.border=border;this.ranks=ranks;this.permission=permission;
    }
    @Override public String permission(){return null;}
    // Public root; every mutating operation is individually permission-gated.
    @Override public boolean canUse(CommandSender sender){return true;}
    private boolean admin(CommandSender sender){
        return CoreAccess.permitted(sender,ranks,permission);
    }
    private void help(CommandSender sender){
        Messages.title(sender,"GRANICA ŚWIATA");
        Messages.line(sender,"&#FFAA42Granica świata ogranicza teren eksploracji i budowania.");
        Messages.line(sender,"&#BBC8D7Rozrasta się wraz z aktywnością graczy na serwerze.");
        Messages.line(sender,"&#BBC8D7Wzrost nie usuwa istniejących działek ani postępów graczy.");
        Messages.line(sender,"&#FFBE70/granica status &#BBC8D7— zobacz aktualną wielkość.");
        if(admin(sender)){
            Messages.line(sender,"&#FFBE70/granica rozbuduj <bloki> &#BBC8D7— powiększ");
            Messages.line(sender,"&#FFBE70/granica pauza &#BBC8D7— wstrzymaj wzrost");
            Messages.line(sender,"&#FFBE70/granica wznow &#BBC8D7— wznów wzrost");
        }
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        try{
            if(args.length==0||args.length==1&&args[0].equalsIgnoreCase("pomoc")){
                help(sender);return;
            }
            if(args.length==1&&args[0].equalsIgnoreCase("status")){
                Messages.info(sender,border.status());return;
            }
            if(!admin(sender)){Messages.unknown(sender);return;}
            String action=args[0].toLowerCase(Locale.ROOT);
            if(args.length==1&&(action.equals("pauza")||action.equals("wznow"))){
                border.pause(action.equals("pauza")).whenComplete((v,error)->{
                    if(!plugin.isEnabled())return;
                    Bukkit.getScheduler().runTask(plugin,()->{
                        if(error==null)Messages.success(sender,"Zapisano stan ekspansji.");
                        else Messages.error(sender,"Nie zapisano stanu ekspansji.");
                    });
                });return;
            }
            if(args.length==2&&action.equals("rozbuduj")){
                int size=Integer.parseInt(args[1]);
                border.expand(size).whenComplete((ignored,error)->{
                    if(!plugin.isEnabled())return;
                    Bukkit.getScheduler().runTask(plugin,()->{
                        if(error==null)
                            Messages.success(sender,"Powiększono granicę o "+size+" bloków.");
                        else
                            Messages.error(sender,"Nie zatwierdzono rozbudowy granicy."
                                    +" Sprawdź stan zapisywania danych.");
                    });
                });
                return;
            }
            help(sender);
        }catch(NumberFormatException error){Messages.error(sender,"Niepoprawna liczba bloków.");}
        catch(IllegalArgumentException error){Messages.error(sender,error.getMessage());}
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(args.length==0)return List.of();
        List<String> options=new ArrayList<>();
        if(args.length==1){
            options.addAll(List.of("status","pomoc"));
            if(admin(source.getSender()))options.addAll(List.of("rozbuduj","pauza","wznow"));
        }
        if(admin(source.getSender())&&args.length==2&&args[0].equalsIgnoreCase("rozbuduj"))
            options.addAll(List.of("100","250","500","1000"));
        String typed=args[args.length-1].toLowerCase(Locale.ROOT);
        return options.stream().filter(s->s.startsWith(typed)).toList();
    }
}
