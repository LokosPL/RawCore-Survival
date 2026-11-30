package pl.lokos.core.listeners.players;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

final class StageOneDaylightRegressionTest {
    @Test void daylightIsIndividualIdempotentAndResetOnExit(){
        UUID id=UUID.randomUUID();List<String> calls=new ArrayList<>();
        Player player=(Player)Proxy.newProxyInstance(Player.class.getClassLoader(),new Class<?>[]{Player.class},(proxy,method,args)->{
            return switch(method.getName()){
                case "getUniqueId" -> id;
                case "setPlayerTime" -> {assertEquals(6000L,args[0]);assertEquals(false,args[1]);calls.add("day");yield null;}
                case "resetPlayerTime" -> {calls.add("reset");yield null;}
                default -> throw new AssertionError("Unexpected API/world mutation: "+method.getName());
            };
        });
        Map<UUID,Boolean> states=new HashMap<>();
        RegionPlayerListener.applySpawnTime(player,true,states);
        RegionPlayerListener.applySpawnTime(player,true,states);
        RegionPlayerListener.applySpawnTime(player,false,states);
        RegionPlayerListener.applySpawnTime(player,false,states);
        states.remove(id); // client-world reload invalidates only the overlay cache
        RegionPlayerListener.applySpawnTime(player,true,states);
        assertEquals(List.of("day","reset","day"),calls);
    }
}
