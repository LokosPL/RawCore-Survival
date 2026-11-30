package pl.lokos.core.gui;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * A short opening fade of explicitly marked decoration, shared by Core menus.
 * Action/reward/deposit slots stay live and unchanged throughout the transition.
 * No client shader, inventory reopening, click lock, or stale content snapshot.
 */
public final class CoreGuiOpenAnimation implements Listener,AutoCloseable {
    private final JavaPlugin plugin;
    private final Map<UUID,Opening> openings=new HashMap<>();
    private boolean closed;

    private static final class Opening {
        final Player player;
        final Inventory inventory;
        final GuiFrameFade<ItemStack> fade;
        BukkitTask task;
        int frame;
        Opening(Player player,Inventory inventory,Map<Integer,ItemStack> decoration){
            this.player=player;this.inventory=inventory;this.fade=new GuiFrameFade<>(decoration);
        }
        void stop(){
            if(task!=null)task.cancel();
            fade.stop(inventory::getItem,inventory::setItem);
        }
    }

    public CoreGuiOpenAnimation(JavaPlugin plugin){this.plugin=java.util.Objects.requireNonNull(plugin);}

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void open(InventoryOpenEvent event){
        if(closed||!(event.getPlayer() instanceof Player player))return;
        Inventory inventory=event.getInventory();InventoryHolder holder=inventory.getHolder();
        if(holder==null||!holder.getClass().getName().startsWith("pl.lokos.core."))return;
        stop(player.getUniqueId());
        // Those two readers choose the book/page sound immediately after openInventory.
        String owner=holder.getClass().getName();
        if(owner.startsWith("pl.lokos.core.border.BorderMapMenu$"))
            GuiSoundService.play(player,GuiSoundService.Cue.MAP_OPEN);
        else if(!owner.startsWith("pl.lokos.core.gui.guide.HelpMenu$")
                &&!owner.startsWith("pl.lokos.core.gui.guide.CommandHelpMenu$"))
            GuiSoundService.play(player,GuiSoundService.Cue.GUI_OPEN);
        // Never recolour a shared storage or another viewer's already open inventory.
        if(inventory.getViewers().stream().anyMatch(viewer->viewer!=player)
                ||inventory.getSize()<9||inventory.getSize()>54||inventory.getSize()%9!=0)return;
        Map<Integer,ItemStack> decoration=new LinkedHashMap<>();
        for(int slot=0;slot<inventory.getSize();slot++){
            ItemStack item=inventory.getItem(slot);
            if(decoration(item))decoration.put(slot,item.clone());
        }
        if(decoration.isEmpty())return;
        Opening opening=new Opening(player,inventory,decoration);
        openings.put(player.getUniqueId(),opening);
        apply(opening);
        opening.task=Bukkit.getScheduler().runTaskTimer(plugin,()->tick(opening),1L,1L);
    }

    private static boolean decoration(ItemStack item){
        if(item==null||!item.getType().name().endsWith("_STAINED_GLASS_PANE")||item.getAmount()!=1)return false;
        var meta=item.getItemMeta();
        return meta!=null&&meta.displayName()!=null&&!meta.hasLore()
                &&PlainTextComponentSerializer.plainText().serialize(meta.displayName()).isBlank()
                &&meta.getPersistentDataContainer().has(GuiDecoration.KEY,PersistentDataType.BYTE)
                &&meta.getPersistentDataContainer().getKeys().equals(java.util.Set.of(GuiDecoration.KEY));
    }

    private void apply(Opening opening){
        int tick=opening.frame++;
        opening.fade.frame(opening.inventory::getItem,opening.inventory::setItem,(slot,original)->{
            var phase=GuiOpeningWave.phase(opening.inventory.getSize(),slot,tick);
            if(phase==GuiOpeningWave.Phase.ORIGINAL)return original.clone();
            Material material=switch(phase){
                case DIM->Material.BLACK_STAINED_GLASS_PANE;
                case WARM->Material.BROWN_STAINED_GLASS_PANE;
                case GOLD->Material.YELLOW_STAINED_GLASS_PANE;
                case MINT->Material.LIME_STAINED_GLASS_PANE;
                case ORIGINAL->original.getType();
            };
            ItemStack frame=original.clone();frame.setType(material);return frame;
        });
    }

    private void tick(Opening opening){
        UUID id=opening.player.getUniqueId();
        if(closed||openings.get(id)!=opening||!plugin.isEnabled()||!opening.player.isOnline()
                ||opening.player.getOpenInventory().getTopInventory()!=opening.inventory
                ||opening.inventory.getViewers().stream().anyMatch(viewer->viewer!=opening.player)
                ||opening.frame>=GuiOpeningWave.TICKS){
            openings.remove(id,opening);opening.stop();
            return;
        }
        apply(opening);
    }

    private void stop(UUID player){Opening old=openings.remove(player);if(old!=null)old.stop();}
    @EventHandler public void close(InventoryCloseEvent event){
        Opening opening=openings.get(event.getPlayer().getUniqueId());
        if(opening!=null&&opening.inventory==event.getInventory())stop(event.getPlayer().getUniqueId());
    }
    @EventHandler public void quit(PlayerQuitEvent event){stop(event.getPlayer().getUniqueId());}
    @Override public void close(){
        closed=true;
        openings.values().forEach(Opening::stop);
        openings.clear();
    }
}
