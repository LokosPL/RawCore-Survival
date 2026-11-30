package pl.lokos.core.events;

import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Messages;
import java.util.*;

/** Shared event display service; public roots remain independent commands. */
public final class EventInformation {
    private EventInformation(){}
    public static void open(EventManager events,EventType type,CommandSourceStack source,String[] args){
        events=events.owner(type);
        CommandSender sender=source.getSender();
        if(events.active()!=type){Messages.unknown(sender);return;}
        if(type==EventType.METEORY&&args.length==1){
            if(args[0].equalsIgnoreCase("gdzie")){events.meteors().sendHints(sender);return;}
            if(args[0].equalsIgnoreCase("namierz")){
                if(sender instanceof Player player)events.meteors().track(player);
                else Messages.error(sender,"Namierzanie wymaga gracza.");
                return;
            }
        }
        if(args.length!=0){
            Messages.error(sender,"Użycie: /{command}"+(type==EventType.METEORY?" [gdzie|namierz]":"")
                    .replace("{command}",type.id()));
            return;
        }
        if(!(sender instanceof Player player)){
            String title=type.title();
            String description=type.description();
            Messages.info(sender,"{title}: {description}"
                    .replace("{title}",title).replace("{description}",description));return;
        }
        events.open(player,type);
    }
    public static List<String> suggestions(EventType type,String[] args){
        if(type!=EventType.METEORY||args.length!=1)return List.of();
        String prefix=args[0].toLowerCase(Locale.ROOT);
        return List.of("gdzie","namierz").stream().filter(s->s.startsWith(prefix)).toList();
    }
}
