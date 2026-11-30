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

/** Dedicated /wedkowanie entrypoint. */
public final class FishingEventCommand implements BasicCommand {
    public static final EventType EVENT=EventType.WEDKOWANIE;
    private final EventManager events;
    private final RankManager ranks;
    public FishingEventCommand(EventManager events,RankManager ranks){
        this.events=Objects.requireNonNull(events);this.ranks=ranks;
    }
    @Override public String permission(){return "core.event.info";}
    @Override public boolean canUse(CommandSender sender){
        return CoreAccess.permitted(sender,ranks,permission());
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!canUse(source.getSender())){Messages.unknown(source.getSender());return;}
        // The persistent atlas stays browsable even after the event has ended.
        if(args.length==1&&args[0].equalsIgnoreCase("atlas")){
            if(source.getSender() instanceof org.bukkit.entity.Player player)
                new pl.lokos.core.events.FishingCollectionMenu(events).open(player);
            else events.fishingDepths().sendHints(source.getSender());
            return;
        }
        if(events.active()!=EVENT||args.length>0){
            EventInformation.open(events,EVENT,source,args);
            return;
        }
        if(source.getSender() instanceof org.bukkit.entity.Player player)
            new pl.lokos.core.events.FishingCollectionMenu(events).open(player);
        else events.fishingDepths().sendHints(source.getSender());
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        return args.length==1?List.of("atlas"):List.of();
    }
}
