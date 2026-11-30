package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.quests.QuestService;

/** Read-only view toggle; accepting/handing in remains exclusively at the NPC. */
public final class QuestViewCommand implements BasicCommand {
    private final QuestService quests;
    public QuestViewCommand(QuestService quests){this.quests=java.util.Objects.requireNonNull(quests);}
    @Override public void execute(CommandSourceStack stack,String[] args){
        if(args.length!=0){Messages.usage(stack.getSender(),"/zlecenie");return;}
        if(!(stack.getSender() instanceof Player player)){Messages.info(stack.getSender(),"Ta komenda pokazuje własne zlecenie gracza w grze.");return;}
        quests.toggleSidebar(player);
    }
}
