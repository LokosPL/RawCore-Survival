package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.gui.profile.PlayerProfileMenu;
import pl.lokos.core.helpers.Messages;
import java.util.*;

/** One /profil entrypoint; the profile GUI owns its click and drag listeners. */
public final class ProfileCommand implements BasicCommand {
    private final PlayerProfileMenu menu;
    public ProfileCommand(PlayerProfileMenu menu){this.menu=Objects.requireNonNull(menu);}
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)){
            Messages.info(source.getSender(),"Profil jest dostępny tylko w grze.");
            return;
        }
        if(args.length==1 && (args[0].equalsIgnoreCase("nick")
                ||args[0].equalsIgnoreCase("kolor"))){
            menu.openColors(player);
            return;
        }
        if(args.length!=0){Messages.usage(player,"/profil [nick|kolor]");return;}
        menu.open(player);
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        return args.length==1?List.of("nick","kolor").stream()
                .filter(s->s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList():List.of();
    }
}
