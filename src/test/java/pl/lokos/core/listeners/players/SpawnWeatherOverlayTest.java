package pl.lokos.core.listeners.players;

import org.bukkit.WeatherType;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Personal rendering/ownership tests; not a substitute for a client weather test. */
class SpawnWeatherOverlayTest {
    static final class FakePlayer {
        final UUID id=UUID.randomUUID();
        final Player player;
        WeatherType personal;
        int clears,resets;
        boolean fail;
        FakePlayer(WeatherType initial){
            personal=initial;
            player=(Player)Proxy.newProxyInstance(Player.class.getClassLoader(),
                    new Class<?>[]{Player.class},(proxy,method,args)->switch(method.getName()){
                case "getUniqueId"->id;
                case "getPlayerWeather"->personal;
                case "setPlayerWeather"->{
                    clears++;
                    if(fail)throw new IllegalStateException("injected weather failure");
                    personal=(WeatherType)args[0];yield null;
                }
                case "resetPlayerWeather"->{
                    resets++;
                    if(fail)throw new IllegalStateException("injected weather reset failure");
                    personal=null;yield null;
                }
                case "equals"->proxy==args[0];
                case "hashCode"->System.identityHashCode(proxy);
                default->throw new UnsupportedOperationException(method.getName());
            });
        }
    }
    @Test void inSpawnHasClearWeatherAndExitRestoresActualWorldWeather(){
        var overlay=new SpawnWeatherOverlay();
        var player=new FakePlayer(null);
        overlay.update(player.player,false);
        assertNull(player.personal);
        assertEquals(0,player.clears);
        overlay.update(player.player,true);
        assertEquals(WeatherType.CLEAR,player.personal);
        assertEquals(1,player.clears);
        for(int i=0;i<300;i++)overlay.update(player.player,true);
        assertEquals(1,player.clears,"No per-tick weather packets while unchanged");
        overlay.update(player.player,false);
        assertNull(player.personal);
        assertEquals(1,player.resets);
        overlay.update(player.player,false);
        assertEquals(1,player.resets);
    }
    @Test void previousPersonalWeatherIsRestoredForOtherPlugins(){
        var overlay=new SpawnWeatherOverlay();
        var player=new FakePlayer(WeatherType.DOWNFALL);
        overlay.update(player.player,true);
        assertEquals(WeatherType.CLEAR,player.personal);
        overlay.update(player.player,false);
        assertEquals(WeatherType.DOWNFALL,player.personal);
        assertEquals(0,player.resets);
    }
    @Test void clientWorldReloadRespawnAndTeleportReapplyClearWeather(){
        var overlay=new SpawnWeatherOverlay();
        var player=new FakePlayer(null);
        overlay.update(player.player,true);
        overlay.invalidate(player.player);
        overlay.invalidate(player.player);
        overlay.update(player.player,true);
        overlay.update(player.player,true);
        assertEquals(2,player.clears);
        overlay.update(player.player,false);
        assertNull(player.personal);
    }
    @Test void failedWeatherApplicationDoesNotClaimOwnership(){
        var overlay=new SpawnWeatherOverlay();
        var player=new FakePlayer(WeatherType.DOWNFALL);
        player.fail=true;
        assertThrows(IllegalStateException.class,()->overlay.update(player.player,true));
        player.fail=false;
        overlay.update(player.player,true);
        overlay.remove(player.player);
        assertEquals(WeatherType.DOWNFALL,player.personal);
    }
    @Test void leavingOnQuitAndPluginDisableCannotLeakOwnedOverrides(){
        var overlay=new SpawnWeatherOverlay();
        var first=new FakePlayer(null);
        var second=new FakePlayer(WeatherType.DOWNFALL);
        var outside=new FakePlayer(null);
        overlay.update(first.player,true);
        overlay.update(second.player,true);
        overlay.update(outside.player,false);
        overlay.invalidate(first.player);
        overlay.remove(first.player);
        overlay.resetAll(id->Map.of(second.id,second.player).get(id));
        assertNull(first.personal);
        assertEquals(WeatherType.DOWNFALL,second.personal);
        assertEquals(0,outside.clears);
        overlay.resetAll(id->{fail("All records must have been cleared");return null;});
    }
    @Test void shutdownRestoresOtherPlayersEvenIfOneResetFails(){
        var overlay=new SpawnWeatherOverlay();
        var first=new FakePlayer(null);
        var second=new FakePlayer(null);
        overlay.update(first.player,true);
        overlay.update(second.player,true);
        first.fail=true;
        assertThrows(IllegalStateException.class,()->overlay.resetAll(
                id->id.equals(first.id)?first.player:second.player));
        assertNull(second.personal);
        overlay.resetAll(id->{fail("Cleanup must clear all tracked weather");return null;});
    }
}
