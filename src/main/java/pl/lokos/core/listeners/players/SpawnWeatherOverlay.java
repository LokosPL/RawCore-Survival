package pl.lokos.core.listeners.players;

import org.bukkit.WeatherType;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.Function;

/**
 * Player-local clear skies exclusively inside the configured main-spawn region.
 * Unlike World#setStorm or World#setClearWeatherDuration, this does not change
 * rainfall, weather events, crops, or storms elsewhere in the world.
 * Owns only overrides installed by this service and restores any override that
 * existed before entering spawn, including another plugin's custom weather.
 * All methods run on Paper's primary thread.
 */
public final class SpawnWeatherOverlay {
    private final Set<UUID> owned = new HashSet<>();
    private final Map<UUID,WeatherType> before = new HashMap<>();
    private final Set<UUID> invalidated = new HashSet<>();

    public void update(Player player,boolean inSpawn){
        UUID id=player.getUniqueId();
        if(inSpawn){
            if(!owned.contains(id)){
                WeatherType previous=player.getPlayerWeather();
                // Apply before taking ownership, so a failed API call can retry.
                player.setPlayerWeather(WeatherType.CLEAR);
                if(previous==null)before.remove(id);else before.put(id,previous);
                owned.add(id);
            }else if(invalidated.contains(id)||player.getPlayerWeather()!=WeatherType.CLEAR){
                // Re-apply after client world load/respawn even if location is unchanged.
                player.setPlayerWeather(WeatherType.CLEAR);
            }
        }else if(owned.contains(id)){
            restore(player,id);
            owned.remove(id);
            before.remove(id);
        }
        invalidated.remove(id);
    }

    public void invalidate(Player player){
        invalidated.add(player.getUniqueId());
    }

    private void restore(Player player,UUID id){
        WeatherType previous=before.get(id);
        if(previous==null)player.resetPlayerWeather();
        else player.setPlayerWeather(previous);
    }

    public void remove(Player player){
        UUID id=player.getUniqueId();
        try{
            if(owned.contains(id))restore(player,id);
        }finally{
            owned.remove(id);before.remove(id);invalidated.remove(id);
        }
    }

    /** Roll back personal weather on plugin disable, including during reloads. */
    public void resetAll(Function<UUID,Player> online){
        RuntimeException first=null;
        try{
            for(UUID id:owned){
                try{
                    Player player=online.apply(id);
                    if(player!=null)restore(player,id);
                }catch(RuntimeException error){
                    if(first==null)first=error;
                    else if(first!=error)first.addSuppressed(error);
                }
            }
        }finally{
            owned.clear();before.clear();invalidated.clear();
        }
        if(first!=null)throw first;
    }
}
