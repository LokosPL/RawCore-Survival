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

/** Dedicated /halloween entrypoint. */
public final class HalloweenEventCommand implements BasicCommand {
    public static final EventType EVENT=EventType.HALLOWEEN;
    private final EventManager events;
    private final RankManager ranks;
    public HalloweenEventCommand(EventManager events,RankManager ranks){
        this.events=Objects.requireNonNull(events);this.ranks=ranks;
    }
    @Override public String permission(){return "core.event.info";}
    @Override public boolean canUse(CommandSender sender){
        return CoreAccess.permitted(sender,ranks,permission());
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!canUse(source.getSender())){Messages.unknown(source.getSender());return;}
        EventInformation.open(events,EVENT,source,args);
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        return canUse(source.getSender())?EventInformation.suggestions(EVENT,args):List.of();
    }
}
