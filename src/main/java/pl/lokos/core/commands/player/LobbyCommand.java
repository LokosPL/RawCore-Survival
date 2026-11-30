package pl.lokos.core.commands.player;

import java.util.UUID;
import java.util.function.Predicate;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.network.PlayerSessionAccess;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.network.NetworkRoute;

public final class LobbyCommand implements BasicCommand {
    private final PlayerSessionAccess auth;
    private final Predicate<UUID> restricted;
    public LobbyCommand(PlayerSessionAccess auth,Predicate<UUID> restricted){this.auth=auth;this.restricted=restricted;}
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)){Messages.info(source.getSender(),"Komenda dostępna w grze.");return;}
        if(args.length!=0){Messages.info(player,"Użycie: /lobby");return;}
        if(restricted.test(player.getUniqueId())){Messages.error(player,"Nie możesz przejść do Lobby podczas walki lub sprawdzania.");return;}
        if(!auth.authenticated(player.getUniqueId()))return;
        var core=org.bukkit.plugin.java.JavaPlugin.getProvidingPlugin(LobbyCommand.class);
        player.sendPluginMessage(core,NetworkRoute.CHANNEL,new byte[]{NetworkRoute.SWITCH_SERVER});
    }
}
