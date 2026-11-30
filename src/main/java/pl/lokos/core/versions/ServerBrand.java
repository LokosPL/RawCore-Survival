package pl.lokos.core.versions;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.plugin.java.JavaPlugin;
import java.nio.charset.StandardCharsets;

/** Server brand in F3; the client's own Minecraft version cannot be changed by a server plugin. */
public final class ServerBrand implements Listener {
    public static final String VALUE="RAWCRAFT.PL";
    private final JavaPlugin plugin;
    public ServerBrand(JavaPlugin plugin){
        this.plugin=plugin;plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin,"minecraft:brand");
    }
    public static byte[] payload(){
        byte[] text=VALUE.getBytes(StandardCharsets.UTF_8),result=new byte[text.length+1];
        result[0]=(byte)text.length;System.arraycopy(text,0,result,1,text.length);return result;
    }
    private void send(Player expected){
        if(expected.isOnline()&&Bukkit.getPlayer(expected.getUniqueId())==expected)expected.sendPluginMessage(plugin,"minecraft:brand",payload());
    }
    @EventHandler(priority=EventPriority.MONITOR) public void join(PlayerJoinEvent event){
        var player=event.getPlayer();Bukkit.getScheduler().runTaskLater(plugin,()->send(player),1L);
        Bukkit.getScheduler().runTaskLater(plugin,()->send(player),40L);
    }
    @EventHandler(priority=EventPriority.MONITOR) public void world(PlayerChangedWorldEvent event){
        Bukkit.getScheduler().runTask(plugin,()->send(event.getPlayer()));
    }
}
