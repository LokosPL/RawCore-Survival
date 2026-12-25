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
 * An impossible item cannot be picked up, used or moved; a merely unusual one (a sword a little above the vanilla
 * limit may be a prize from the staff) is only reported, once per player in ten minutes.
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
    /** Far above anything the game or the staff's prizes give. */
    public static boolean invalidEnchantment(int level,int vanillaMaximum){
        return level<1||level>Math.max(10,vanillaMaximum);
    }
    public static boolean unusualEnchantment(int level,int vanillaMaximum){
        return level>vanillaMaximum&&!invalidEnchantment(level,vanillaMaximum);
    }
    /** Blocks and tools that no survival player can have; Core never gives them out either. */
    static final Set<String> CREATIVE_ONLY=Set.of("BEDROCK","BARRIER","LIGHT","COMMAND_BLOCK","CHAIN_COMMAND_BLOCK","REPEATING_COMMAND_BLOCK",
            "COMMAND_BLOCK_MINECART","STRUCTURE_BLOCK","STRUCTURE_VOID","JIGSAW","TEST_BLOCK","TEST_INSTANCE_BLOCK","DEBUG_STICK",
            "END_PORTAL_FRAME","REINFORCED_DEEPSLATE","KNOWLEDGE_BOOK");
    /** A stack bigger than the game allows is the clearest trace of copying ordinary items. */
    static boolean oversized(int amount,int maximum){return amount>Math.max(1,maximum);}
    private final Map<UUID,Long> reported=new HashMap<>();
    private void report(Player player,ItemStack item,String reason){
        long now=System.currentTimeMillis();
        if(now-reported.getOrDefault(player.getUniqueId(),0L)<600_000L)return;
        reported.put(player.getUniqueId(),now);
        ac.flag(player,"Nielegalny przedmiot",reason+" ("+item.getType()+" x"+item.getAmount()+")");
    }
    private static boolean staff(Player player){
        return player.isOp()||player.getGameMode()==org.bukkit.GameMode.CREATIVE||player.getGameMode()==org.bukkit.GameMode.SPECTATOR;
    }
    /** Every two minutes, one look at everything a player carries. Nothing is taken away. */
    public void start(){Bukkit.getScheduler().runTaskTimer(plugin,()->{for(Player player:Bukkit.getOnlinePlayers())audit(player);},1200L,2400L);}
    private void audit(Player player){
        if(staff(player)||player.isDead())return;
        for(ItemStack item:player.getInventory().getContents()){
            if(item==null||item.isEmpty())continue;
            if(CREATIVE_ONLY.contains(item.getType().name())){report(player,item,"przedmiot tylko dla administracji");return;}
            if(oversized(item.getAmount(),item.getMaxStackSize())){report(player,item,"za duży stos, możliwe kopiowanie");return;}
            if(item.getPersistentDataContainer().has(SPECIAL))continue;
            for(var enchant:item.getEnchantments().entrySet())if(unusualEnchantment(enchant.getValue(),enchant.getKey().getMaxLevel())){
                report(player,item,"zaklęcie ponad limit gry: "+enchant.getKey().getKey().getKey()+" "+enchant.getValue());return;
            }
        }
    }
    @EventHandler public void quit(org.bukkit.event.player.PlayerQuitEvent event){reported.remove(event.getPlayer().getUniqueId());}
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
    /** Placing a command block or bedrock that came from nowhere never works, whoever gave it. */
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)
    public void place(org.bukkit.event.block.BlockPlaceEvent event){
        if(staff(event.getPlayer())||!CREATIVE_ONLY.contains(event.getBlockPlaced().getType().name()))return;
        event.setCancelled(true);report(event.getPlayer(),event.getItemInHand(),"przedmiot tylko dla administracji");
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
