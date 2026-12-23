package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.crates.CrateBattles;
import pl.lokos.core.helpers.Messages;
import java.util.Objects;

/** Dedicated /walka command; lifecycle, GUI and settlements remain in CrateBattles. */
public final class CrateBattleCommand implements BasicCommand {
    private final CrateBattles battles;
    public CrateBattleCommand(CrateBattles battles){this.battles=Objects.requireNonNull(battles);}
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)){
            Messages.error(source.getSender(),"Komenda /walka jest dostępna tylko w grze.");
            return;
        }
        if(args.length==2&&args[0].equalsIgnoreCase("dolacz")){
            battles.joinAtSpawn(player,args[1]);return;
        }
        if(args.length!=0){Messages.info(player,"Użycie: /walka");return;}
        battles.openCurrent(player);
    }
}
