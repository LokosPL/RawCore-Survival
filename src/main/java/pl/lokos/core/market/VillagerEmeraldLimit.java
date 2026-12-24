package pl.lokos.core.market;

import io.papermc.paper.event.player.PlayerTradeEvent;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.persistence.PersistentDataType;
import pl.lokos.core.economy.IncomeBudget;
import pl.lokos.core.manager.ActionBarBridge;

/**
 * Villagers pay emeralds for crops and restock all day long, so one farm could give hundreds of them. A player may get
 * only a few a day this way; the count is saved with the player and starts again at midnight.
 */
public final class VillagerEmeraldLimit implements Listener {
    public static final int DAILY=16;
    private static final NamespacedKey KEY=new NamespacedKey("core","villager_emeralds");

    /** Emeralds already taken today. @param saved "2026-12-24 7" or null */
    static int taken(String saved,String today){
        if(saved==null||!saved.startsWith(today+" "))return 0;
        try{return Math.max(0,Integer.parseInt(saved.substring(today.length()+1)));}catch(NumberFormatException broken){return 0;}
    }

    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)
    public void trade(PlayerTradeEvent event){
        var result=event.getTrade().getResult();
        if(result.getType()!=Material.EMERALD)return;
        var player=event.getPlayer();var data=player.getPersistentDataContainer();
        String today=IncomeBudget.day(System.currentTimeMillis());
        int after=taken(data.get(KEY,PersistentDataType.STRING),today)+result.getAmount();
        if(after>DAILY){
            event.setCancelled(true);
            player.playSound(player.getLocation(),Sound.ENTITY_VILLAGER_NO,.6f,1f);
            ActionBarBridge.send(player,"&#FF727FMasz już "+DAILY+" szmaragdów od osadników. &#BBC8D7Limit odnowi się o północy.","villager-emeralds");
            return;
        }
        data.set(KEY,PersistentDataType.STRING,today+" "+after);
        ActionBarBridge.send(player,"&#E8EEF6Szmaragdy od osadników dziś: &#FFE47A"+after+"/"+DAILY,"villager-emeralds");
    }
}
