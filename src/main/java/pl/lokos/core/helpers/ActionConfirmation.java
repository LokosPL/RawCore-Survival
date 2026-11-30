package pl.lokos.core.helpers;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.*;
import pl.lokos.core.security.GuiInteractionPolicy;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Review an existing operation before its service rechecks and commits it. */
public final class ActionConfirmation implements Listener {
    private final JavaPlugin plugin;
    private static final class Menu implements InventoryHolder {
        final UUID owner;final Runnable accept,back;final BooleanSupplier allowed;final long expires=System.nanoTime()+30_000_000_000L;
        boolean used;Inventory inventory;
        Menu(UUID id,Runnable accept,Runnable back,BooleanSupplier allowed){owner=id;this.accept=accept;this.back=back;this.allowed=allowed;}
        public Inventory getInventory(){return inventory;}
    }
    public ActionConfirmation(JavaPlugin plugin){this.plugin=plugin;}
    public void open(Player p,String title,String cost,String result,BooleanSupplier allowed,Runnable accept,Runnable back){
        if(!p.isOnline()||!allowed.getAsBoolean())return;
        Menu m=new Menu(p.getUniqueId(),accept,back,allowed);m.inventory=Bukkit.createInventory(m,27,Colors.guiTitle(GuiTheme.title("POTWIERDŹ DZIAŁANIE")));ProfileGuiStyle.frame(m.inventory);
        m.inventory.setItem(4,GuiTheme.button(Material.BOOK,title,"Sprawdź koszt i wynik przed potwierdzeniem."));
        m.inventory.setItem(10,GuiTheme.button(Material.GOLD_NUGGET,"Koszt i ryzyko",cost));
        m.inventory.setItem(16,GuiTheme.button(Material.CHEST,"Skutek działania",result));
        m.inventory.setItem(13,GuiTheme.action(Material.LIME_DYE,"Potwierdzam",title,"Kliknij raz. Serwer ponownie sprawdzi warunki."));
        m.inventory.setItem(22,GuiTheme.action(Material.GRAY_DYE,"Wróć bez wykonywania","Pieniądze i przedmioty pozostają bez zmian."));
        p.openInventory(m.inventory);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!p.getUniqueId().equals(m.owner)||m.used
                ||!GuiInteractionPolicy.action(e.getRawSlot(),27,e.getClick(),e.getCursor().getType().isAir()))return;
        int slot=e.getRawSlot();if(slot!=13&&slot!=22)return;
        Bukkit.getScheduler().runTask(plugin,()->{
            if(m.used||!p.isOnline()||p.getOpenInventory().getTopInventory()!=m.inventory)return;
            if(!m.allowed.getAsBoolean()||System.nanoTime()>=m.expires){p.closeInventory();Messages.info(p,"Potwierdzenie wygasło. Otwórz panel ponownie.");return;}
            m.used=true;p.closeInventory();if(slot==13)m.accept.run();else m.back.run();
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
}
