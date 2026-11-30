package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.events.EventManager;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/** Publiczny panel eventów bez możliwości zarządzania wydarzeniami. */
public final class EventsCommand implements BasicCommand {
    private final EventManager events;
    private final RankManager ranks;
    private final String permission;
    public EventsCommand(EventManager events,RankManager ranks,String permission){
        this.events=events;this.ranks=ranks;this.permission=permission;
    }
    @Override public String permission(){return permission;}
    @Override public boolean canUse(CommandSender sender){
        return CoreAccess.permitted(sender,ranks,permission);
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(!canUse(sender)){Messages.unknown(sender);return;}
        if(args.length>1||args.length==1
                &&!List.of("wyzwania","terminarz","gui","status")
                        .contains(args[0].toLowerCase(Locale.ROOT))){
            Messages.error(sender,"Użycie: /wydarzenia [gui|wyzwania|terminarz|status]");return;
        }
        String action=args.length==0?"gui":args[0].toLowerCase(Locale.ROOT);
        if(action.equals("status")){
            events.sendActiveStatus(sender);
            Messages.info(sender,events.rotationStatus());
            return;
        }
        if(!(sender instanceof Player player)){
            Messages.info(sender,events.rotationStatus());
            Messages.info(sender,"GUI wydarzeń dostępne tylko w grze.");
            return;
        }
        if(action.equals("wyzwania"))events.openChallenges(player);
        else if(action.equals("terminarz"))events.openCalendar(player);
        else events.openHub(player);
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(canUse(source.getSender())&&args.length==1)
            return List.of("gui","status","wyzwania","terminarz").stream()
                    .filter(s->s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        return List.of();
    }
}
