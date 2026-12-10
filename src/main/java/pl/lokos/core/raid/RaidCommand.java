package pl.lokos.core.raid;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Messages;

/** /napad - opens the raid panel. */
public final class RaidCommand implements BasicCommand {
    private final RaidMenu menu;
    private final RaidService service;

    public RaidCommand(RaidMenu menu) {
        this(menu, null);
    }

    public RaidCommand(RaidMenu menu, RaidService service) {
        this.menu = menu;
        this.service = service;
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        if (!(source.getSender() instanceof Player player)) {
            Messages.error(source.getSender(), "Panel napadów otwiera gracz.");
            return;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("test")) {
            if (service == null || !(player.isOp() || player.hasPermission("core.raid.test"))) {
                Messages.error(player, "Nie masz uprawnień do testu napadu.");
                return;
            }
            int level = 0;
            if (args.length >= 2) {
                try {
                    level = Integer.parseInt(args[1]);
                } catch (NumberFormatException invalid) {
                    Messages.error(player, "Użycie: /napad test [poziom obrony 0-" + RaidRules.MAX_GUARD + "]");
                    return;
                }
            }
            service.demo(player, level);
            return;
        }
        menu.open(player);
    }

    @Override
    public java.util.Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (!(source.getSender() instanceof Player player) || !(player.isOp() || player.hasPermission("core.raid.test"))) return java.util.List.of();
        if (args.length <= 1) return java.util.List.of("test");
        if (args.length == 2 && args[0].equalsIgnoreCase("test")) return java.util.List.of("0", "1", "2", "3");
        return java.util.List.of();
    }
}
