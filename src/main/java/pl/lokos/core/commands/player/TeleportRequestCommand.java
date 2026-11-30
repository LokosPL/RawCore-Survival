package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.Collection;
import java.util.List;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.teleport.PlayerTeleportRequests;

public final class TeleportRequestCommand implements BasicCommand {
  private final PlayerTeleportRequests requests;
  private final boolean accepting;

  public TeleportRequestCommand(PlayerTeleportRequests requests, boolean accepting) {
    this.requests = requests;
    this.accepting = accepting;
  }

  @Override
  public void execute(CommandSourceStack source, String[] args) {
    if (!(source.getSender() instanceof Player player)) {
      Messages.info(source.getSender(), "Teleportacja jest dostępna w grze.");
      return;
    }
    if (args.length > 1 || !accepting && args.length != 1) {
      Messages.usage(player, accepting ? "/akceptuje [nick|*]" : "/tpa <nick>");
      return;
    }
    if (accepting) requests.accept(player, args.length == 0 ? null : args[0]);
    else requests.request(player, args[0]);
  }

  @Override
  public Collection<String> suggest(CommandSourceStack source, String[] args) {
    return args.length <= 1 && source.getSender() instanceof Player player
        ? requests.suggestions(player, accepting)
        : List.of();
  }
}
