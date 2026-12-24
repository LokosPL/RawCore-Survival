package pl.lokos.core.items;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import pl.lokos.core.gui.GuiSoundService;
import pl.lokos.core.gui.catalog.ItemCatalog;
import pl.lokos.core.helpers.*;
import pl.lokos.core.items.sets.ArmorSet;
import pl.lokos.core.security.GuiInteractionPolicy;
import java.util.*;

/** /przedmioty zestawy: one row per armour set, with the player's own parts, progress and bonuses. */
public final class ArmorSetMenu implements Listener {
    private static final class View implements InventoryHolder {
        final UUID owner;Inventory inventory;final Map<Integer,Runnable> actions=new HashMap<>();
        View(UUID owner){this.owner=owner;}
        @Override public Inventory getInventory(){return inventory;}
    }
    private static final String WHITE="&#E8EEF6",GRAY="&#BBC8D7",DIM="&#687A8C",GOLD="&#FFE47A",GREEN="&#89E5B0",HINT="&#70D6E8";
    private final org.bukkit.plugin.java.JavaPlugin plugin;private final ArmorSetService sets;private final SpecialItemService items;private final ItemCatalog catalog;
    public ArmorSetMenu(org.bukkit.plugin.java.JavaPlugin plugin,ArmorSetService sets,SpecialItemService items,ItemCatalog catalog){this.plugin=plugin;this.sets=sets;this.items=items;this.catalog=catalog;}

    public void open(Player p){
        var view=new View(p.getUniqueId());view.inventory=Bukkit.createInventory(view,54,Colors.guiTitle(GuiTheme.title("ZESTAWY ZBROI")));
        ProfileGuiStyle.fill(view.inventory);
        int done=0;for(ArmorSet set:ArmorSet.values())if(sets.hunt(p,set).complete())done++;
        view.inventory.setItem(47,GuiTheme.button(Material.BOOK,GOLD+"Jak to działa?",
                WHITE+"Części wypadają same, gdy grasz: kopiesz, walczysz, łowisz, odkrywasz mapę albo zdobywasz budowle w Netherze.",
                WHITE+"Za 2 i za 4 założone części jednego zestawu dostajesz premię.",
                WHITE+"Diamentową część ulepszysz do netherytu u kowala. Premia zostaje.",
                GRAY+"Za cały zestaw: Klucz Premium. Za wszystkie pięć: Klucz Specjalny.",
                GREEN+"Całe zestawy: "+done+" z "+ArmorSet.values().length));
        int row=1;
        for(ArmorSet set:ArmorSet.values()){row(view,p,set,row);row+=9;}
        put(view,49,GuiTheme.action(Material.ARROW,HINT+"Wróć do przedmiotów"),()->catalog.open(p));
        p.openInventory(view.inventory);GuiSoundService.play(p,GuiSoundService.Cue.OPEN);
    }
    private void row(View view,Player p,ArmorSet set,int slot){
        var hunt=sets.hunt(p,set);int worn=sets.worn(p,set);
        var lines=new ArrayList<>(List.of(WHITE+set.hunt()," ",WHITE+"Znalezione części: "+GOLD+hunt.count()+" z 4"));
        if(!hunt.complete()){
            int percent=(int)Math.min(99,hunt.since()*100L/set.limit(hunt));
            lines.add(GREEN+"▰".repeat(percent/10)+DIM+"▱".repeat(10-percent/10)+" "+WHITE+percent+"%");
            int wait=set.wait(hunt);
            lines.add(wait>0?WHITE+"Następna najwcześniej za: "+GOLD+number(wait)+" "+set.unit():GREEN+"Następna może wypaść już teraz!");
            lines.add(WHITE+"Na pewno wypadnie za: "+GOLD+number(set.left(hunt))+" "+set.unit());
            lines.add(GRAY+"Zwykle trzeba około "+number(set.average(hunt))+". Każda kolejna część jest trudniejsza.");
        }else lines.add(set.average(hunt)>0?GREEN+"Masz cały zestaw. Czasem wypadnie druga sztuka na sprzedaż.":GREEN+"Masz cały zestaw.");
        view.inventory.setItem(slot,GuiTheme.button(Material.valueOf(set.tool()),set.colour()+set.title(),lines.toArray(String[]::new)));
        for(int part=0;part<4;part++){
            String id=set.parts().get(part);ItemStack shown=items.preview(id);var meta=shown.getItemMeta();
            var lore=new ArrayList<>(meta.lore()==null?List.of():meta.lore());
            lore.add(net.kyori.adventure.text.Component.empty());
            lore.add(Colors.color(hunt.has(part)?GREEN+"✔ Znaleziona":"&#FF727F✘ Jeszcze Ci nie wypadła"));
            GuiLore.dress(meta,lore);shown.setItemMeta(meta);
            put(view,slot+2+part,shown,()->catalog.openDetail(p,id));
        }
        view.inventory.setItem(slot+6,GuiTheme.button(worn>=4?Material.LIME_DYE:worn>=2?Material.YELLOW_DYE:Material.GRAY_DYE,GOLD+"Premia zestawu",
                WHITE+"Masz założone: "+GOLD+worn+" z 4",
                (worn>=2?GREEN+"✔ ":DIM+"• ")+(worn>=2?GREEN:GRAY)+"2 części: "+set.two(),
                (worn>=4?GREEN+"✔ ":DIM+"• ")+(worn>=4?GREEN:GRAY)+"4 części: "+set.four(),
                DIM+"Nie zwiększa obrażeń na graczach i bossach."));
    }
    private static String number(int value){return pl.lokos.core.economy.EconomyManager.format(value*100L);}
    private static void put(View view,int slot,ItemStack item,Runnable action){view.inventory.setItem(slot,item);view.actions.put(slot,action);}
    @EventHandler(priority=EventPriority.HIGHEST)public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof View view))return;
        e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!p.getUniqueId().equals(view.owner)||e.getClickedInventory()!=view.inventory
                ||!GuiInteractionPolicy.action(e.getRawSlot(),54,e.getClick(),e.getCursor()==null||e.getCursor().getType().isAir()))return;
        Runnable action=view.actions.get(e.getRawSlot());
        if(action!=null)Bukkit.getScheduler().runTask(plugin,action);
    }
    @EventHandler public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof View)e.setCancelled(true);}
}
