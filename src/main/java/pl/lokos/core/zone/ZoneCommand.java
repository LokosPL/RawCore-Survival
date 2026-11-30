package pl.lokos.core.zone;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Messages;

/** /strefa: where the zone is, the week's ranking and last week's winners. The zone sets itself from the spawn region. */
public final class ZoneCommand implements BasicCommand {
    private final ZoneService zone;

    public ZoneCommand(ZoneService zone) {
        this.zone = zone;
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        if (!(source.getSender() instanceof Player player)) {
            Messages.error(source.getSender(), "Komenda dla graczy.");
            return;
        }
        zone.info(player);
    }
}
