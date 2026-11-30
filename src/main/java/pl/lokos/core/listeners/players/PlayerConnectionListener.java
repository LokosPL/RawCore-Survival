package pl.lokos.core.listeners.players;

import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import pl.lokos.core.manager.PlayerDataManager;

public final class PlayerConnectionListener implements Listener {
    private final PlayerDataManager playerData;

    public PlayerConnectionListener(PlayerDataManager playerData) {
        this.playerData = playerData;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        playerData.playerQuit(event.getPlayer());
    }
}
