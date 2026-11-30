package pl.lokos.core.listeners.players;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SpawnDaylightTest {
    @Test void transitionsNeverAlterWorldTimeAndDoNotResendIdenticalState(){
        UUID id=UUID.randomUUID();List<String> calls=new ArrayList<>();Map<UUID,Boolean> states=new HashMap<>();
        Player player=(Player)Proxy.newProxyInstance(Player.class.getClassLoader(),new Class<?>[]{Player.class},(proxy,method,args)->switch(method.getName()){
            case "getUniqueId"->id;
            case "setPlayerTime"->{assertEquals(6000L,args[0]);assertEquals(false,args[1]);calls.add("day");yield null;}
            case "resetPlayerTime"->{calls.add("reset");yield null;}
            default->throw new AssertionError("Unexpected Bukkit API: "+method.getName());
        });
        RegionPlayerListener.applySpawnTime(player,false,states);
        RegionPlayerListener.applySpawnTime(player,false,states);
        RegionPlayerListener.applySpawnTime(player,true,states);
        RegionPlayerListener.applySpawnTime(player,true,states);
        RegionPlayerListener.applySpawnTime(player,false,states);
        RegionPlayerListener.applySpawnTime(player,false,states);
        assertEquals(List.of("reset","day","reset"),calls);
        // Respawn invalidates the connection's cached presentation even in the same region.
        states.remove(id);RegionPlayerListener.applySpawnTime(player,true,states);
        assertEquals(List.of("reset","day","reset","day"),calls);
        // Client world reload / world change invalidates the overlay even when
        // the last cached region state was already inside spawn.
        states.remove(id);RegionPlayerListener.applySpawnTime(player,true,states);
        states.remove(id);RegionPlayerListener.applySpawnTime(player,false,states);
        assertEquals(List.of("reset","day","reset","day","day","reset"),calls);
    }
}
