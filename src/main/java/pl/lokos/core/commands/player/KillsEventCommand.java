package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import pl.lokos.core.events.EventInformation;
import pl.lokos.core.events.EventManager;
import pl.lokos.core.events.EventType;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.security.CoreAccess;
import java.util.*;

/** Dedicated /zabojstwa entrypoint. */
public final class KillsEventCommand implements BasicCommand {
    public static final EventType EVENT=EventType.ZABOJSTWA;
    private final EventManager events;
    private final RankManager ranks;
    public KillsEventCommand(EventManager events,RankManager ranks){
        this.events=Objects.requireNonNull(events);this.ranks=ranks;
    }
    @Override public String permission(){return "core.event.info";}
    @Override public boolean canUse(CommandSender sender){
        return CoreAccess.permitted(sender,ranks,permission());
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!canUse(source.getSender())){Messages.unknown(source.getSender());return;}
        if(events.active()!=EVENT){Messages.unknown(source.getSender());return;}
        if(args.length==1){
            String action=args[0].toLowerCase(Locale.ROOT);
            if(action.equals("ranking")){events.contracts().ranking(source.getSender());return;}
            if(source.getSender() instanceof org.bukkit.entity.Player player){
                if(action.equals("dolacz")){events.contracts().enter(player);return;}
                if(action.equals("opusc")){events.contracts().leave(player);return;}
            }
            if(action.equals("kontrakt")){events.contracts().sendStatus(source.getSender());return;}
        }
        EventInformation.open(events,EVENT,source,args);
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(!canUse(source.getSender())||events.active()!=EVENT||args.length!=1)return List.of();
        String typed=args[0].toLowerCase(Locale.ROOT);
        return List.of("dolacz","opusc","kontrakt","ranking").stream()
                .filter(x->x.startsWith(typed)).toList();
    }
}
