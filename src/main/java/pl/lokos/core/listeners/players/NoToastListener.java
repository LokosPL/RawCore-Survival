package pl.lokos.core.listeners.players;

import com.destroystokyo.paper.event.player.PlayerAdvancementCriterionGrantEvent;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;

/**
 * No "Postęp dokonany!" advancement toasts. Recipes are different: cancelling their discovery left new players with
 * an empty recipe book, and the server then refused to craft recipes the player "did not know" (a pickaxe stayed
 * an empty result slot while OPs, who had them unlocked long ago, crafted normally). So every player gets all
 * Minecraft recipes at once when joining — one notice instead of a stream of toasts — and later single
 * discoveries are harmless.
 */
public final class NoToastListener implements Listener {
    private final Plugin plugin;
    private volatile List<NamespacedKey> vanilla;

    public NoToastListener(Plugin plugin) { this.plugin = plugin; }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void advancement(PlayerAdvancementCriterionGrantEvent event) {
        // Recipe unlocks are advancements too ("minecraft:recipes/..."); they must keep working.
        if (!event.getAdvancement().getKey().getKey().startsWith("recipes/")) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void join(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> unlockAll(player), 20L);
    }

    /** Unlocks every Minecraft recipe the player does not have yet. */
    public void unlockAll(Player player) {
        if (!player.isOnline()) return;
        List<NamespacedKey> missing = new ArrayList<>();
        for (NamespacedKey key : vanilla()) if (!player.hasDiscoveredRecipe(key)) missing.add(key);
        if (!missing.isEmpty()) player.discoverRecipes(missing);
    }

    private List<NamespacedKey> vanilla() {
        List<NamespacedKey> known = vanilla;
        if (known != null) return known;
        List<NamespacedKey> keys = new ArrayList<>();
        for (var it = Bukkit.recipeIterator(); it.hasNext(); ) {
            if (it.next() instanceof Keyed keyed && NamespacedKey.MINECRAFT.equals(keyed.getKey().getNamespace()))
                keys.add(keyed.getKey());
        }
        return vanilla = List.copyOf(keys);
    }
}
