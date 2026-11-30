package pl.lokos.core.listeners.players;

import com.destroystokyo.paper.event.player.PlayerAdvancementCriterionGrantEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerRecipeDiscoverEvent;

/**
 * No vanilla toasts in the corner: "Odblokowano nowe receptury" (recipe discovery) and "Postęp dokonany!"
 * (advancements). Crafting works without discovered recipes (/crafting shows the Core ones) and no Core feature
 * reads vanilla advancements.
 */
public final class NoToastListener implements Listener {
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void recipe(PlayerRecipeDiscoverEvent event) { event.setCancelled(true); }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void advancement(PlayerAdvancementCriterionGrantEvent event) { event.setCancelled(true); }
}
