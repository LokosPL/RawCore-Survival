package pl.lokos.core.events;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.items.SpecialItemService;
import java.util.*;

/**
 * No inventory GUI: the basket is a signed 3D collectible with a rich lore.
 * It never accepts vanilla items. The server only credits spawned event eggs.
 */
public final class EasterBasketMenu implements Listener {
    private final JavaPlugin plugin;
    private final EventManager events;
    private EventManager current(){return events.owner(EventType.WIELKANOC);}
    private final SpecialItemService items;
    private final Map<UUID,Long> lastUsed=new HashMap<>();
    public EasterBasketMenu(JavaPlugin plugin,EventManager events,SpecialItemService items){
        this.plugin=Objects.requireNonNull(plugin);
        this.events=Objects.requireNonNull(events);
        this.items=Objects.requireNonNull(items);
        // Also detect baskets delivered directly by an admin command, which
        // does not necessarily fire pickup, held-slot or inventory-click events.
        // Scan only during the live Easter hunt; SQL writes are guarded below.
        Bukkit.getScheduler().runTaskTimer(plugin,()->{
            if(!plugin.isEnabled()||current().active()!=EventType.WIELKANOC
                    ||!current().easterCollecting())return;
            for(Player online:Bukkit.getOnlinePlayers())
                current().autoActivateEasterBasket(online);
        },40L,40L);
    }
    /** One tick later ensures the selected/picked-up slot has already changed. */
    private void scheduleAutoActivation(Player player){
        if(!playerAvailable(player))return;
        Bukkit.getScheduler().runTask(plugin,()->{
            if(playerAvailable(player))current().autoActivateEasterBasket(player);
        });
    }
    private void refresh(Player player){
        EasterBasketTooltips.refresh(player,items,current().easterAccount(player.getUniqueId()),
                current().easterCollecting(),current().canSettleEaster()&&!current().easterCollecting());
    }
    @EventHandler public void join(PlayerJoinEvent event){
        Bukkit.getScheduler().runTaskLater(plugin,()->{
            if(playerAvailable(event.getPlayer())){
                refresh(event.getPlayer());
                current().autoActivateEasterBasket(event.getPlayer());
            }
        },20L);
    }
    private boolean playerAvailable(Player player){
        return player.isOnline()&&plugin.isEnabled();
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onHeld(PlayerItemHeldEvent event){
        scheduleAutoActivation(event.getPlayer());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onSwap(PlayerSwapHandItemsEvent event){
        scheduleAutoActivation(event.getPlayer());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onPickup(EntityPickupItemEvent event){
        if(event.getEntity() instanceof Player player)
            scheduleAutoActivation(player);
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void onUse(PlayerInteractEvent event){
        if(event.useItemInHand()==org.bukkit.event.Event.Result.DENY)return; // air clicks always arrive cancelled; the item's own flag decides
        if(event.getAction()!=Action.RIGHT_CLICK_AIR&&
                event.getAction()!=Action.RIGHT_CLICK_BLOCK)return;
        if(event.getHand()!=EquipmentSlot.HAND&&event.getHand()!=EquipmentSlot.OFF_HAND)
            return;
        Player player=event.getPlayer();
        if(!pl.lokos.core.security.GameplayAccess.allModes(player)||!current().relicUseAllowed(player))return;
        ItemStack held=event.getItem();
        if(held==null||!items.isSpecial(held,"koszyk_wiosny"))return;
        event.setCancelled(true);
        current().autoActivateEasterBasket(player);
        long now=System.currentTimeMillis();
        if(now-lastUsed.getOrDefault(player.getUniqueId(),0L)<550L)return;
        lastUsed.put(player.getUniqueId(),now);
        if(held.getType()==Material.BUNDLE&&
                held.getItemMeta() instanceof org.bukkit.inventory.meta.BundleMeta bundle&&
                !bundle.getItems().isEmpty()){
            player.sendMessage(Colors.color(
                    "&#FFE47ATwój dawny Koszyk Wiosny zawiera jeszcze zwykłe przedmioty. "+
                    "Wyjmij je z koszyka; po opróżnieniu Core bezpiecznie "+
                    "zamieni go w przedmiot eventowy bez funkcji magazynu."));
            return;
        }
        refresh(player);
        var state=current().easterAccount(player.getUniqueId());
        pl.lokos.core.manager.ActionBarBridge.send(player,"&#D4AF37✿ Koszyk Wiosny &#687A8C| "+
                "&#FFE47A"+state.balance()+"/"+EasterBasketState.CAPACITY+
                " pisanek &#BBC8D7• Szczegóły: najedź na przedmiot","events-EasterBasketMenu-1");
    }
    /** Reject storing items inside historic BUNDLE baskets (new baskets are BRUSH). */
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void onInventoryClick(InventoryClickEvent event){
        if(!(event.getWhoClicked() instanceof Player player))return;
        scheduleAutoActivation(player);
        ItemStack cursor=event.getCursor(),current=event.getCurrentItem();
        boolean oldCursor=cursor!=null&&cursor.getType()==Material.BUNDLE&&
                items.isSpecial(cursor,"koszyk_wiosny");
        boolean oldCurrent=current!=null&&current.getType()==Material.BUNDLE&&
                items.isSpecial(current,"koszyk_wiosny");
        // Empty cursor/target remains allowed so historical contents can
        // be taken OUT safely; adding anything is never allowed.
        boolean placingIntoBasket=(oldCurrent&&cursor!=null&&!cursor.getType().isAir())||
                (oldCursor&&current!=null&&!current.getType().isAir());
        if(placingIntoBasket&&event.isRightClick()){
            event.setCancelled(true);
            pl.lokos.core.manager.ActionBarBridge.send(player,
                    "&#FF727FKoszyk Wiosny nie jest schowkiem. Zbiera tylko pisanki.","events-EasterBasketMenu-2");
        }
    }
}
