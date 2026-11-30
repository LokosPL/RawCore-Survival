package pl.lokos.core.listeners.commands;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.command.UnknownCommandEvent;
import pl.lokos.core.helpers.Messages;

/** Nie przechwytuje składni istniejących poleceń innych pluginów. */
public final class UnknownCommandListener implements Listener {
    @EventHandler(priority=EventPriority.HIGHEST)
    public void unknown(UnknownCommandEvent event) {
        event.message(Messages.unknownComponent());
    }
}
