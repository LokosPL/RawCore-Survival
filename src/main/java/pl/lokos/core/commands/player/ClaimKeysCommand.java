package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.pass.RewardsInboxMenu;
import java.util.Objects;

/** Thin /odbierz entrypoint; durable SQL reservation stays in KeyInbox. */
public final class ClaimKeysCommand implements BasicCommand {
    private final RewardsInboxMenu menu;
    private java.util.function.Consumer<Player> ghasts=p->{};
    private java.util.function.Predicate<Player> ghastReady=p->false;
    public ClaimKeysCommand(RewardsInboxMenu menu,java.util.function.Consumer<Player> ghasts,java.util.function.Predicate<Player> ready){this(menu,ghasts);this.ghastReady=Objects.requireNonNull(ready);}
    public ClaimKeysCommand(RewardsInboxMenu menu,java.util.function.Consumer<Player> ghasts){this(menu);this.ghasts=Objects.requireNonNull(ghasts);}
    public ClaimKeysCommand(RewardsInboxMenu menu){this.menu=Objects.requireNonNull(menu);}
    private static String msg(String fallback){
        return fallback
                .replace("{command}","odbierz");
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)){
            Messages.info(source.getSender(),msg("Komenda /{command} jest dostępna tylko w grze."));
            return;
        }
        if(args.length==1&&args[0].equalsIgnoreCase("ghast")){menu.openGhasts(player);return;}
        if(args.length!=0){Messages.info(player,msg("Użycie: /{command}"));return;}
        menu.open(player,0);
    }
    @Override public java.util.Collection<String> suggest(CommandSourceStack source,String[] args){
        if(args.length>1)return java.util.List.of();
        String prefix=args.length==0?"":args[0].toLowerCase(java.util.Locale.ROOT);
        return java.util.List.of("ghast").stream().filter(v->v.startsWith(prefix)).toList();
    }
}
