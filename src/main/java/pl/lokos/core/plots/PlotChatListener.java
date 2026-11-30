package pl.lokos.core.plots;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.Colors;


/** Prywatny kanał "! treść", nadal podlega globalnemu mute i cooldownowi czatu. */
public final class PlotChatListener implements Listener {
    private final JavaPlugin plugin;
    private final PlotsManager plots;
    public PlotChatListener(JavaPlugin plugin,PlotsManager plots){
        this.plugin=plugin;this.plots=plots;
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void privateMessage(AsyncChatEvent event){
        String msg=PlainTextComponentSerializer.plainText().serialize(event.message());
        if(!msg.startsWith("!"))return;
        // No plot: do not cancel or rebroadcast. The regular chat renderer
        // keeps the selected /profil nick colour and normal moderation.
        UUID senderId=event.getPlayer().getUniqueId();
        boolean member=plots.state().plots().values().stream()
                .anyMatch(p->p.memberOrOwner(senderId));
        if(!member)return;
        boolean alliance=msg.startsWith("!!");
        String value=msg.substring(alliance?2:1).strip();
        event.setCancelled(true);
        if(value.isEmpty())return;
        String nick=event.getPlayer().getName();
        Bukkit.getScheduler().runTask(plugin,()->{
            if(plots.memberPlot(event.getPlayer())==null)return;
            for(Player online:plots.channel(event.getPlayer(),alliance))
                online.sendMessage(Colors.color((alliance?
                        "&#FFE47A[Sojusz] ":"&#9CF2FF[Działka] ")
                        +"&#FFE47A"+nick+" &#687A8C» &#FAFAF7"+value.replace("&","")));
        });
    }
}
