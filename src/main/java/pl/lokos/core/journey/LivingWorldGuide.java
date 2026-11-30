package pl.lokos.core.journey;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.events.*;
import pl.lokos.core.gui.GuiSoundService;
import pl.lokos.core.helpers.*;
import pl.lokos.core.security.GuiInteractionPolicy;
import java.util.*;
import java.util.function.*;

/** Functional activity hub. Educational content belongs to the shared /pomoc. */
public final class LivingWorldGuide implements Listener,AutoCloseable {
    private final JavaPlugin plugin;private final EventManager events;private final Predicate<Player> allowed;
    private final Map<Integer,Link> links=new LinkedHashMap<>();private boolean closed;
    private Consumer<Player> help=p->Messages.info(p,"Opisy mechanik znajdziesz w /pomoc nagrody.");
    public void setHelp(Consumer<Player> opener){help=Objects.requireNonNull(opener);}
    private record Link(Material icon,String title,String description,Consumer<Player> open){}
    private static final class Menu implements InventoryHolder {final UUID player;final Map<Integer,Runnable> actions=new HashMap<>();Inventory inventory;Menu(UUID p){player=p;}public Inventory getInventory(){return inventory;}}
    public LivingWorldGuide(JavaPlugin plugin,EventManager events,Predicate<Player> allowed){this.plugin=plugin;this.events=events;this.allowed=allowed;}
    public void section(int slot,Material icon,String title,String description,Consumer<Player> open){if(slot<28||slot>34)throw new IllegalArgumentException("Pozycja przewodnika.");links.put(slot,new Link(icon,title,description,Objects.requireNonNull(open)));}
    private boolean access(Player p){return !closed&&p.isOnline()&&Bukkit.getPlayer(p.getUniqueId())==p&&allowed.test(p);}
    public void open(Player p){
        if(!access(p))return;Menu m=new Menu(p.getUniqueId());m.inventory=Bukkit.createInventory(m,54,Colors.guiTitle(GuiTheme.title("RAWCRAFT • AKTYWNOŚCI ŚWIATA")));ProfileGuiStyle.frame(m.inventory);
        m.inventory.setItem(4,GuiTheme.button(Material.COMPASS,"Dostęp do aktywności świata","Wybierz aktywny event lub jeden z systemów poniżej.","Opisy zasad i drogi rozwoju znajdziesz w /pomoc."));
        int[] slots={10,11,12,13,14,15,16,19,20};int i=0;
        for(EventType type:EventType.values()){
            boolean active=events.owner(type).active()==type;if(!active)continue;var lore=new ArrayList<String>();
            lore.add("Wydarzenie trwa. Otwórz jego aktywne wyzwania i postęp.");
            int slot=slots[i++];m.inventory.setItem(slot,active?GuiTheme.action(Material.valueOf(type.tokenMaterial()),"&#FFE47A"+type.title(),lore.toArray(String[]::new)):GuiTheme.button(Material.valueOf(type.tokenMaterial()),"&#A8B7C9"+type.title(),lore.toArray(String[]::new)));if(active)m.actions.put(slot,()->events.owner(type).open(p,type));
        }
        for(var entry:links.entrySet()){var link=entry.getValue();m.inventory.setItem(entry.getKey(),GuiTheme.action(link.icon(),"&#70D6E8"+link.title(),"&#BBC8D7"+link.description()));m.actions.put(entry.getKey(),()->link.open().accept(p));}
        m.inventory.setItem(40,GuiTheme.action(Material.BOOK,"Jak działają eventy i nagrody?","Pełny przewodnik znajdziesz we wspólnej pomocy."));m.actions.put(40,()->help.accept(p));
        m.inventory.setItem(45,GuiTheme.action(Material.COMPASS,"Wróć do wydarzeń"));m.actions.put(45,()->events.openHub(p));m.inventory.setItem(49,GuiTheme.action(Material.BARRIER,"&#FF737FZamknij"));m.actions.put(49,p::closeInventory);p.openInventory(m.inventory);GuiSoundService.play(p,GuiSoundService.Cue.OPEN);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;e.setCancelled(true);if(!(e.getWhoClicked() instanceof Player p)||!m.player.equals(p.getUniqueId())||!access(p)||!GuiInteractionPolicy.action(e.getRawSlot(),54,e.getClick(),e.getCursor().getType().isAir()))return;
        Runnable action=m.actions.get(e.getRawSlot());if(action!=null)Bukkit.getScheduler().runTask(plugin,()->{if(access(p)&&p.getOpenInventory().getTopInventory()==m.inventory)action.run();});
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
    public void close(){closed=true;links.clear();}
}
