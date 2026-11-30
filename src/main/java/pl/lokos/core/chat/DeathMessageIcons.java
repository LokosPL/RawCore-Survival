package pl.lokos.core.chat;

import net.kyori.adventure.text.Component;
import org.bukkit.GameRule;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import pl.lokos.core.helpers.ChatIcons;

/**
 * Death messages are one component for everybody in vanilla; here, after every other plugin decided what (if
 * anything) to say, each player receives it with their own icons: the pack skull/sword for players with the pack,
 * the text symbols for the rest. Vanilla messages get the skull in front. A message hidden by another listener (null) stays hidden.
 */
public final class DeathMessageIcons implements Listener {
    @EventHandler(priority = EventPriority.MONITOR)
    public void death(PlayerDeathEvent event) {
        Component message = event.deathMessage();
        if (message == null) return;
        Player dead = event.getEntity();
        Boolean show = dead.getWorld().getGameRuleValue(GameRule.SHOW_DEATH_MESSAGES);
        if (Boolean.FALSE.equals(show)) return;
        event.deathMessage(null);
        String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(message).stripLeading();
        // Vanilla messages have no icon yet; ours (CombatManager) already start with the skull.
        if (!plain.startsWith(ChatIcons.DEATH))
            message = Component.text(ChatIcons.DEATH + " ", net.kyori.adventure.text.format.NamedTextColor.RED).append(message);
        ChatIcons.broadcast(message, viewer -> true);
    }
}
