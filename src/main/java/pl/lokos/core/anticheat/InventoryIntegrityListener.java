package pl.lokos.core.anticheat;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.items.SpecialItemService;

import java.util.*;

/**
 * Safely isolates forged Core PDC and suspicious item data. Never deletes
 * inventory or modifies unsigned normal vanilla items automatically.
 */
public final class InventoryIntegrityListener implements Listener {
    private static final NamespacedKey SPECIAL=new NamespacedKey("core","special_item");
    private static final NamespacedKey SIGNATURE=new NamespacedKey("core","special_signature");
    private final JavaPlugin plugin;
    private final SpecialItemService items;
    private final AntiCheatManager ac;
    public InventoryIntegrityListener(JavaPlugin plugin,SpecialItemService items,AntiCheatManager ac){
        this.plugin=plugin;this.items=items;this.ac=ac;
    }
    public static boolean invalidEnchantment(int level,int vanillaMaximum){
        return level<1||level>Math.max(25,vanillaMaximum);
    }
    private String risk(ItemStack item){
        if(item==null||item.getType().isAir()||!item.hasItemMeta())return null;
        ItemMeta meta=item.getItemMeta();
        var data=meta.getPersistentDataContainer();
        boolean hasSpecial=data.has(SPECIAL),hasSignature=data.has(SIGNATURE);
        String specialId=data.get(SPECIAL,PersistentDataType.STRING);
        if(hasSpecial||hasSignature){
            if(specialId==null)
                return "Nieprawidłowy typ tagu lub osierocony podpis specjalnego przedmiotu";
            // SQL HMAC key is mandatory. Never attempt verification before ready.
            if(!items.ready().isDone()||items.ready().isCompletedExceptionally())return null;
            if(!items.isSpecial(item,specialId))return "Podrobiony lub uszkodzony podpis przedmiotu specjalnego";
            return null;
        }
        if(meta.getPersistentDataContainer().getKeys().size()>64)
            return "Ponad 64 tagi PDC";
        if(meta.lore()!=null&&meta.lore().size()>120)
            return "Zbyt wiele linii opisu przedmiotu";
        for(var enchant:meta.getEnchants().entrySet())
            if(invalidEnchantment(enchant.getValue(),enchant.getKey().getMaxLevel()))
                return "Nienaturalny poziom zaklęcia";
        return null;
    }
    private boolean invalid(Player player,ItemStack item){
        String reason=risk(item);
        if(reason==null)return false;
        ac.flag(player,"Anti-NBT / PDC",reason+" ("+item.getType()+")");
        return true;
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void join(PlayerJoinEvent event){
        Player player=event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin,()->{
            if(!player.isOnline()||!items.ready().isDone()
                    ||items.ready().isCompletedExceptionally())return;
            int found=0;
            for(ItemStack item:player.getInventory().getContents()){
                if(invalid(player,item)&&++found>=3)break;
            }
        },20L);
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)
    public void pickup(EntityPickupItemEvent event){
        if(event.getEntity() instanceof Player player
                &&invalid(player,event.getItem().getItemStack()))event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)
    public void use(PlayerInteractEvent event){
        if(event.getHand()==EquipmentSlot.HAND
                &&invalid(event.getPlayer(),event.getItem()))event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)
    public void click(InventoryClickEvent event){
        if(event.getWhoClicked() instanceof Player player
                &&invalid(player,event.getCurrentItem()))event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)
    public void attack(EntityDamageByEntityEvent event){
        if(event.getDamager() instanceof Player player
                &&invalid(player,player.getInventory().getItemInMainHand()))event.setCancelled(true);
    }
}
