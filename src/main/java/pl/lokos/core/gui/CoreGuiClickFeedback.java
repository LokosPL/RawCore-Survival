package pl.lokos.core.gui;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;

/**
 * One quiet click cue for every Core-owned InventoryHolder; no hand-maintained
 * registry of hundreds of GUI classes. Never touches player inventories,
 * external plugins, editable container slots or SQL reward semantics.
 */
public final class CoreGuiClickFeedback implements Listener {
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=false)
    public void click(InventoryClickEvent event){
        if(!(event.getWhoClicked() instanceof Player player))return;
        Inventory top=event.getView().getTopInventory();
        InventoryHolder holder=top.getHolder();
        if(holder==null||!holder.getClass().getName().startsWith("pl.lokos.core."))return;
        if(event.getClickedInventory()!=top||event.getRawSlot()<0
                ||event.getRawSlot()>=top.getSize())return;
        if(event.isShiftClick()||!(event.getClick().isLeftClick()
                ||event.getClick().isRightClick()))return;
        if(event.getCursor()!=null&&!event.getCursor().getType().isAir())return;
        ItemStack clicked=event.getCurrentItem();
        if(clicked==null||clicked.getType().isAir())return;
        if(clicked.getItemMeta()!=null&&clicked.getItemMeta().getPersistentDataContainer()
                .has(GuiBackFeedback.KEY,PersistentDataType.BYTE))return; // BACK owns its transition
        Material type=clicked.getType();
        if(type.name().endsWith("_STAINED_GLASS_PANE")
                ||type==Material.GRAY_DYE||type==Material.BLACK_STAINED_GLASS_PANE)return;
        GuiSoundService.Cue cue=switch(type){
            case BARRIER->GuiSoundService.Cue.DENIED;
            case CHEST,ENDER_CHEST,BARREL,TRAPPED_CHEST->GuiSoundService.Cue.OPEN;
            case SUNFLOWER,CLOCK->GuiSoundService.Cue.LUCK;
            case WRITABLE_BOOK,WRITTEN_BOOK,BOOK,MAP,FILLED_MAP,ARROW->GuiSoundService.Cue.NAVIGATE;
            case CARVED_PUMPKIN,NETHER_STAR,ENCHANTED_BOOK->GuiSoundService.Cue.PASS_PAGE;
            default->GuiSoundService.Cue.NAVIGATE;
        };
        GuiSoundService.play(player,cue);
    }
}
