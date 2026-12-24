package pl.lokos.core.production;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.security.GuiInteractionPolicy;

/** The one inventory frame of the industry panels: painted from live state and repainted every second while open. */
public final class ProductionMenu implements Listener,AutoCloseable {
    /** What a painter fills. Every slot is painted anew, so an action never outlives the state it was drawn for. */
    public static final class View implements InventoryHolder {
        private Inventory inventory;
        private final Consumer<View> painter;
        private final Map<Integer,Click> actions=new HashMap<>();
        private final Map<Integer,ItemStack> items=new HashMap<>();
        private long nextClick;
        private View(Consumer<View> painter){this.painter=painter;}
        @Override public Inventory getInventory(){return inventory;}
        public void put(int slot,ItemStack icon,Click action){items.put(slot,icon);if(action!=null)actions.put(slot,action);}
        public void put(int slot,Material icon,String title,List<String> lines,Click action){
            put(slot,pl.lokos.core.items.CoreItemModels.device(GuiTheme.button(icon,title,lines.toArray(String[]::new)),title),action);
        }
        public void back(int slot,String title,Consumer<Player> to){put(slot,GuiTheme.action(Material.ARROW,"&#70D6E8"+title),(player,click)->to.accept(player));}
        private void paint(){
            actions.clear();items.clear();
            painter.accept(this);
            for(int slot=0;slot<inventory.getSize();slot++){
                ItemStack next=items.get(slot),now=inventory.getItem(slot);
                if(next==null)next=FILLER.get();
                if(!next.equals(now))inventory.setItem(slot,next);
            }
        }
    }
    @FunctionalInterface public interface Click { void run(Player player,org.bukkit.event.inventory.ClickType click); }
    private static final class FILLER {
        private static ItemStack pane;
        static ItemStack get(){return pane==null?pane=GuiTheme.border(Material.GRAY_STAINED_GLASS_PANE):pane;}
    }
    private final JavaPlugin plugin;
    private final Predicate<Player> active;
    private final BukkitTask ticker;

    public ProductionMenu(JavaPlugin plugin,Predicate<Player> active){
        this.plugin=plugin;this.active=active;
        Bukkit.getPluginManager().registerEvents(this,plugin);
        ticker=Bukkit.getScheduler().runTaskTimer(plugin,()->{
            for(Player player:Bukkit.getOnlinePlayers())
                if(player.getOpenInventory().getTopInventory().getHolder() instanceof View view)paint(player,view);
        },20L,20L);
    }
    public void open(Player player,int size,String title,Consumer<View> painter){
        if(!active.test(player))return;
        View view=new View(painter);
        view.inventory=Bukkit.createInventory(view,size,Colors.guiTitle(GuiTheme.title(title)));
        try{view.paint();}catch(Gone gone){player.closeInventory();return;}
        player.openInventory(view.inventory);
    }
    /** Repaints at once, for example after a committed change. */
    public void refresh(Player player){
        if(player.isOnline()&&player.getOpenInventory().getTopInventory().getHolder() instanceof View view)paint(player,view);
    }
    /** A painter throws this when the plot or device no longer exists. */
    public static final class Gone extends RuntimeException { public Gone(){super(null,null,false,false);} }
    private static void paint(Player player,View view){
        try{view.paint();}catch(Gone gone){player.closeInventory();}
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof View view))return;
        event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player player)||!GuiInteractionPolicy.actionWithShift(event.getRawSlot(),view.inventory.getSize(),
                event.getClick(),event.getCursor()==null||event.getCursor().getType().isAir()))return;
        var action=view.actions.get(event.getRawSlot());
        long now=System.currentTimeMillis();
        if(action==null||now<view.nextClick)return;
        view.nextClick=now+150;
        var click=event.getClick();
        Bukkit.getScheduler().runTask(plugin,()->{
            if(!player.isOnline()||!active.test(player)||player.getOpenInventory().getTopInventory()!=view.inventory)return;
            // Only an action that is still on the screen may run.
            if(view.actions.containsKey(event.getRawSlot())){action.run(player,click);refresh(player);}
        });
    }
    @EventHandler public void drag(InventoryDragEvent event){
        if(event.getView().getTopInventory().getHolder() instanceof View)event.setCancelled(true);
    }
    @Override public void close(){ticker.cancel();}
}
