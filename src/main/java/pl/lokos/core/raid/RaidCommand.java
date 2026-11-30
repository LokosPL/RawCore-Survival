package pl.lokos.core.raid;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Messages;

/** /napad - opens the raid panel. */
public final class RaidCommand implements BasicCommand {
    private final RaidMenu menu;

    public RaidCommand(RaidMenu menu) {
        this.menu = menu;
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        if (!(source.getSender() instanceof Player player)) {
            Messages.error(source.getSender(), "Panel napadów otwiera gracz.");
            return;
        }
        menu.open(player);
    }
}
