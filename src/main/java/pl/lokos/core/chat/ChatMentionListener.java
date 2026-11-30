package pl.lokos.core.chat;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.skins.PlayerCosmetics;
import java.time.Duration;
import java.util.*;

/**
 * Chat tab completions use Paper/Bukkit's custom chat completions rather than
 * a fake command. No nickname escapes from incognito or vanished players.
 */
public final class ChatMentionListener implements Listener {
    private final JavaPlugin plugin;
    private final PlayerCosmetics cosmetics;
    private final Map<UUID,Long> titleCooldown=new HashMap<>();
    public ChatMentionListener(JavaPlugin plugin,PlayerCosmetics cosmetics){
        this.plugin=Objects.requireNonNull(plugin);
        this.cosmetics=cosmetics;
    }
    public void refresh(){
        if(!plugin.isEnabled())return;
        for(Player viewer:Bukkit.getOnlinePlayers()){
            List<String> completions=new ArrayList<>();
            for(Player other:Bukkit.getOnlinePlayers()){
                if(!viewer.canSee(other)
                        ||cosmetics!=null&&cosmetics.hiddenFrom(viewer,other))continue;
                completions.add("@"+other.getName());
            }
            viewer.setCustomChatCompletions(completions);
        }
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void join(PlayerJoinEvent event){
        Bukkit.getScheduler().runTask(plugin,this::refresh);
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event){
        titleCooldown.remove(event.getPlayer().getUniqueId());
        Bukkit.getScheduler().runTask(plugin,this::refresh);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void notifyMentions(AsyncChatEvent event){
        String message=PlainTextComponentSerializer.plainText().serialize(event.message());
        // A nickname alone is enough ("LokosPL"), "@" stays optional.
        if(message.isBlank())return;
        UUID author=event.getPlayer().getUniqueId();
        List<UUID> recipients=new ArrayList<>();
        for(var audience:event.viewers()){
            if(!(audience instanceof Player player)
                    ||player.getUniqueId().equals(author)
                    ||cosmetics!=null&&cosmetics.hiddenFrom(event.getPlayer(),player))continue;
            if(ChatMentionFormat.mentions(message,player.getName()))
                recipients.add(player.getUniqueId());
        }
        if(recipients.isEmpty()||!plugin.isEnabled())return;
        String authorName=event.getPlayer().getName();
        Bukkit.getScheduler().runTask(plugin,()->{
            long now=System.currentTimeMillis();
            for(UUID id:recipients){
                Player target=Bukkit.getPlayer(id);
                if(target==null||!target.isOnline()
                        ||now-titleCooldown.getOrDefault(id,0L)<3000L)continue;
                titleCooldown.put(id,now);
                target.showTitle(net.kyori.adventure.title.Title.title(
                        Colors.color("&#89E5B0&lOZNACZONO CIĘ"),
                        Colors.color("&#BBC8D7"+authorName+" &#FFE47Awspomniał o Tobie"),
                        net.kyori.adventure.title.Title.Times.times(
                                Duration.ofMillis(250),Duration.ofSeconds(2),
                                Duration.ofMillis(500))));
                target.playSound(target.getLocation(),
                        org.bukkit.Sound.BLOCK_NOTE_BLOCK_PLING,0.6f,1.5f);
            }
        });
    }
}
