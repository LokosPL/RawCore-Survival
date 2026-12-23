package pl.lokos.core.rtp;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Messages;
import java.util.*;

/** Owner-only /rtpadmin gui, lista and safely issued SOLO/GROUP pad tokens. */
public final class RtpAdminCommand implements BasicCommand {
    private final RtpAdminMenu menu;
    private final RtpPadItemService items;
    public RtpAdminCommand(RtpAdminMenu menu,RtpPadItemService items){
        this.menu=Objects.requireNonNull(menu);
        this.items=items;
    }
    @Override public boolean canUse(CommandSender sender){
        return sender instanceof Player player&&menu.allowed(player);
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)||!menu.allowed(player)){
            Messages.unknown(source.getSender());return;
        }
        if(args.length==0||args.length==1&&args[0].equalsIgnoreCase("gui")){
            menu.open(player);return;
        }
        if(args.length==1&&args[0].equalsIgnoreCase("lista")){
            menu.list(player);return;
        }
        if(args.length==1&&args[0].equalsIgnoreCase("usun")){
            if(items==null)Messages.error(player,"Podpis RTP jest niedostępny.");
            else items.remove(player);
            return;
        }
        if(args.length==1&&args[0].equalsIgnoreCase("napraw")){
            if(items==null)Messages.error(player,"Podpis RTP jest niedostępny.");
            else items.repair(player);
            return;
        }
        if(args.length==2&&args[0].equalsIgnoreCase("wydaj")){
            if(items==null){
                Messages.error(player,"Wydawanie RTP jest wyłączone: brak klucza podpisu.");
                return;
            }
            RtpPadRepository.Mode mode;
            if(args[1].equalsIgnoreCase("solo"))mode=RtpPadRepository.Mode.SOLO;
            else if(args[1].equalsIgnoreCase("grupa")||args[1].equalsIgnoreCase("group"))
                mode=RtpPadRepository.Mode.GROUP;
            else{Messages.usage(player,"/rtpadmin wydaj solo|grupa");return;}
            items.issue(player,mode);
            return;
        }
        Messages.usage(player,"/rtpadmin [gui|lista|wydaj solo|grupa|usun|napraw]");
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(!canUse(source.getSender()))return List.of();
        if(args.length==1)return List.of("gui","lista","wydaj","usun","napraw");
        if(args.length==2&&args[0].equalsIgnoreCase("wydaj"))
            return List.of("solo","grupa");
        return List.of();
    }
}
