package pl.lokos.core.border;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.color.Color;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.waypoint.EmptyWaypointInfo;
import com.github.retrooper.packetevents.protocol.world.waypoint.TrackedWaypoint;
import com.github.retrooper.packetevents.protocol.world.waypoint.Vec3iWaypointInfo;
import com.github.retrooper.packetevents.protocol.world.waypoint.WaypointIcon;
import com.github.retrooper.packetevents.util.Either;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWaypoint;
import org.bukkit.entity.Player;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * The target as a fixed point on the vanilla locator bar (1.21.6+). Only this player receives the packet; the
 * waypoint is a position, never an entity, so nothing moves in the world. The {@code locator_bar} gamerule only
 * controls the server's own player waypoints; a packet sent by the plugin is independent of it.
 */
public final class MapLocatorWaypoint {
    private static final int GOLD=0xFFE47A;
    private MapLocatorWaypoint(){}
    /** /core test: a temporary point 100 blocks north of the player, removed after 10 s. */
    public static boolean testPoint(Player player,org.bukkit.plugin.Plugin plugin){
        UUID test=UUID.nameUUIDFromBytes(("rawcore-selftest:"+player.getUniqueId()).getBytes(StandardCharsets.UTF_8));
        var at=player.getLocation();
        boolean sent=send(player,WrapperPlayServerWaypoint.Operation.TRACK,new TrackedWaypoint(Either.createLeft(test),
                new WaypointIcon(WaypointIcon.ICON_STYLE_DEFAULT,new Color(GOLD)),new Vec3iWaypointInfo(new Vector3i(at.getBlockX(),at.getBlockY(),at.getBlockZ()-100))));
        if(sent)org.bukkit.Bukkit.getScheduler().runTaskLater(plugin,()->send(player,WrapperPlayServerWaypoint.Operation.UNTRACK,
                new TrackedWaypoint(Either.createLeft(test),new WaypointIcon(WaypointIcon.ICON_STYLE_DEFAULT,null),EmptyWaypointInfo.EMPTY)),200L);
        return sent;
    }
    static UUID id(UUID player){return UUID.nameUUIDFromBytes(("rawcore-atlas:"+player).getBytes(StandardCharsets.UTF_8));}
    /** True when the packet was handed to this player's connection. */
    static boolean track(Player player,int x,int y,int z){
        return send(player,WrapperPlayServerWaypoint.Operation.TRACK,new TrackedWaypoint(Either.createLeft(id(player.getUniqueId())),
                new WaypointIcon(WaypointIcon.ICON_STYLE_DEFAULT,new Color(GOLD)),new Vec3iWaypointInfo(new Vector3i(x,y,z))));
    }
    static void untrack(Player player){
        send(player,WrapperPlayServerWaypoint.Operation.UNTRACK,new TrackedWaypoint(Either.createLeft(id(player.getUniqueId())),
                new WaypointIcon(WaypointIcon.ICON_STYLE_DEFAULT,null),EmptyWaypointInfo.EMPTY));
    }
    private static boolean send(Player player,WrapperPlayServerWaypoint.Operation operation,TrackedWaypoint waypoint){
        try{
            var api=PacketEvents.getAPI();if(api==null||player==null||!player.isOnline())return false;
            var user=api.getPlayerManager().getUser(player);
            if(user==null||user.getClientVersion()==null||!user.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_6))return false;
            api.getPlayerManager().sendPacket(player,new WrapperPlayServerWaypoint(operation,waypoint));return true;
        }catch(RuntimeException|LinkageError unavailable){return false;}
    }
}
