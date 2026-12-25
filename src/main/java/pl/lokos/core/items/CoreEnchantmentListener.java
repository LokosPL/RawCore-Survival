package pl.lokos.core.items;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.EnchantmentDisplay;
import java.util.Objects;

/**
 * Format real enchantments without modifying their levels or behaviour.
 * The vanilla tooltip is hidden only after its values are rendered in lore.
 * This also covers anvil/enchant/smithing results and historical inventory.
 */
public final class CoreEnchantmentListener implements Listener {
    private final JavaPlugin plugin;
    public CoreEnchantmentListener(JavaPlugin plugin){
        this.plugin=Objects.requireNonNull(plugin);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onEnchant(EnchantItemEvent event){
        Player player=event.getEnchanter();
        schedule(player);
    }
    @EventHandler
    public void onAnvil(PrepareAnvilEvent event){
        ItemStack result=event.getResult();
        if(result!=null){
            ItemStack styled=result.clone();
            if(EnchantmentDisplay.style(styled))event.setResult(styled);
        }
    }
    @EventHandler
    public void onSmithing(PrepareSmithingEvent event){
        ItemStack result=event.getResult();
        if(result!=null){
            ItemStack styled=result.clone();
            if(EnchantmentDisplay.style(styled))event.setResult(styled);
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onInventory(InventoryClickEvent event){
        if(!(event.getWhoClicked() instanceof Player player))return;
        InventoryType type=event.getView().getTopInventory().getType();
        if(type==InventoryType.ANVIL||type==InventoryType.ENCHANTING
                ||type==InventoryType.SMITHING) schedule(player);
    }
    /** Things taken out of a real chest or picked up get the same description as everything else. */
    @EventHandler(priority=EventPriority.MONITOR)
    public void onClose(org.bukkit.event.inventory.InventoryCloseEvent event){
        if(event.getPlayer() instanceof Player player&&(event.getInventory().getType()==InventoryType.ENDER_CHEST||event.getInventory().getLocation()!=null))schedule(player);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onPickup(org.bukkit.event.entity.EntityPickupItemEvent event){
        if(event.getEntity() instanceof Player player&&!event.getItem().getItemStack().getEnchantments().isEmpty())schedule(player);
    }
    @EventHandler
    public void onJoin(PlayerJoinEvent event){
        schedule(event.getPlayer());
    }
    private void schedule(Player player){
        if(!plugin.isEnabled())return;
        Bukkit.getScheduler().runTask(plugin,()->{
            if(!player.isOnline())return;
            var inventory=player.getInventory();
            for(int i=0;i<inventory.getSize();i++){
                ItemStack item=inventory.getItem(i);
                if(item!=null&&EnchantmentDisplay.style(item))
                    inventory.setItem(i,item);
            }
            ItemStack cursor=player.getItemOnCursor();
            if(cursor!=null&&EnchantmentDisplay.style(cursor))
                player.setItemOnCursor(cursor);
            var top=player.getOpenInventory().getTopInventory();
            if(top.getType()==InventoryType.ANVIL
                    ||top.getType()==InventoryType.ENCHANTING
                    ||top.getType()==InventoryType.SMITHING){
                for(int i=0;i<top.getSize();i++){
                    ItemStack item=top.getItem(i);
                    if(item!=null&&EnchantmentDisplay.style(item))
                        top.setItem(i,item);
                }
            }
        });
    }
}
