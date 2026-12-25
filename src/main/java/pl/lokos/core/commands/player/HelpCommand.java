package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.gui.guide.HelpMenu;
import pl.lokos.core.gui.guide.HelpTopics;
import pl.lokos.core.helpers.Messages;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;

/** The only public help entry point; all pages belong to the same reference. */
public final class HelpCommand implements BasicCommand {
    private final HelpMenu gui;
    private final Consumer<Player> commands;
    public HelpCommand(HelpMenu gui,Consumer<Player> commands){
        this.gui=Objects.requireNonNull(gui);this.commands=Objects.requireNonNull(commands);
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(!(sender instanceof Player player)){
            Messages.error(sender,"Panel pomocy jest dostępny tylko dla gracza.");return;
        }
        if(args.length==0){gui.open(player);return;}
        String topic=args[0].toLowerCase(Locale.ROOT);
        if(topic.equals("komendy"))commands.accept(player);
        else gui.open(player,switch(topic){
            case "swiat"->"podroz";case "dzialka"->"dzialki";
            case "ekipa"->"sojusze";case "ghasty"->"ghast";case "discord","reklamy"->"czat";
            case "premium","portfel","rangi"->"zakupy";case "smierc","walka"->"sojusze";default->topic;
        });
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(args.length!=1)return List.of();
        return java.util.stream.Stream.concat(java.util.stream.Stream.of("komendy"),HelpTopics.sections().stream().map(HelpTopics.Section::id))
                .filter(x->x.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
    }
}
