package pl.lokos.core.race;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/** /wyscig [tor]  ·  administrator: /wyscig nowy|brama|usun <tor> */
public final class GhastRaceCommand implements BasicCommand {
    private static final String ADMIN = "core.wyscig.admin";
    private final GhastRaceService races;
    private final RankManager ranks;

    public GhastRaceCommand(GhastRaceService races, RankManager ranks) {
        this.races = races;
        this.ranks = ranks;
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        if (!(source.getSender() instanceof Player player)) {
            Messages.error(source.getSender(), "Komenda dla graczy.");
            return;
        }
        String first = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        boolean admin = switch (first) {
            case "nowy", "brama", "usun" -> true;
            default -> false;
        };
        if (!admin) {
            races.info(player, first.isEmpty() ? null : first);
            return;
        }
        if (!CoreAccess.admin(player, ranks, ADMIN)) {
            Messages.unknown(player);
            return;
        }
        if (args.length < 2) {
            Messages.usage(player, "/wyscig " + first + " <tor>");
            return;
        }
        String track = args[1].toLowerCase(Locale.ROOT);
        switch (first) {
            case "nowy" -> races.createTrack(player, track);
            case "brama" -> races.addGate(player, track);
            default -> races.deleteTrack(player, track);
        }
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        List<String> out = new ArrayList<>(races.trackNames());
        if (args.length <= 1) {
            if (source.getSender() instanceof Player p && CoreAccess.admin(p, ranks, ADMIN)) out.addAll(List.of("nowy", "brama", "usun"));
            return out;
        }
        return args.length == 2 ? races.trackNames() : List.of();
    }
}
