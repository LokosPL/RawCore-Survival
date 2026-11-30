package pl.lokos.core.gui.plots;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.abyss.*;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.journey.*;
import pl.lokos.core.helpers.*;
import pl.lokos.core.security.GuiInteractionPolicy;
import java.util.*;
import java.util.function.Predicate;

/** Plot-owned control panel; all debits still go through AbyssReactorManager's SQL escrow. */
public final class PlotReactorMenu implements Listener {
    private final JavaPlugin plugin;private final PlotsManager plots;private final AbyssReactorManager reactors;
    private final SurvivalProgressService journey;private final Predicate<Player> allowed;
    private ActionConfirmation confirmations;
    private static final class Menu implements InventoryHolder {
        final UUID owner;final String plot;Inventory inventory;
        Menu(UUID owner,String plot){this.owner=owner;this.plot=plot;}
        public Inventory getInventory(){return inventory;}
    }
    public PlotReactorMenu(JavaPlugin plugin,PlotsManager plots,AbyssReactorManager reactors,SurvivalProgressService journey,Predicate<Player> allowed){
        this.plugin=plugin;this.plots=plots;this.reactors=reactors;this.journey=journey;this.allowed=allowed;
    }
    public void setConfirmations(ActionConfirmation value){confirmations=Objects.requireNonNull(value);}
    public static String action(int slot){return switch(slot){case 10->"instaluj";case 12->"laduj";case 14->"ulepsz";case 28->"kuznia";case 30->"destylator";case 32->"obserwatorium";default->null;};}
    public static String quote(AbyssReactors.Reactor reactor,String action){return switch(action){
        case "instaluj"->"1 podpisany Reaktor Otchłani z craftingu. Zwykła kotwica nie wystarczy.";
        case "laduj"->"1 Esencja Otchłani → 200 energii. Limit reaktora: 10000.";
        case "ulepsz"->reactor==null?"Najpierw zainstaluj reaktor.":reactor.level()>=5?"Osiągnięto maksymalny poziom.":reactor.upgradeScales()+" łusek Smoka oraz "+reactor.upgradeEnergy()+" energii reaktora.";
        case "kuznia","destylator","obserwatorium"->"Zmiana aktywnego modułu jest bezpłatna. Nie daje poziomu, energii ani gotowego wyrobu.";
        default->"Sprawdź wymagania działania.";
    };}
    private boolean valid(Player p,String id){var plot=plots.memberPlot(p);return p.isOnline()&&allowed.test(p)&&plot!=null&&plot.id().equals(id);}
    private boolean editable(Player p,String id){var plot=plots.memberPlot(p);var at=plots.at(p.getLocation());return plot!=null&&valid(p,id)&&plot.manager(p.getUniqueId())&&at!=null&&at.id().equals(id);}
    public void open(Player p){
        if(!p.isOnline()||!allowed.test(p))return;var plot=plots.memberPlot(p);if(plot==null){journey.open(p);return;}
        var reactor=reactors.state().get(plot.id());Menu menu=new Menu(p.getUniqueId(),plot.id());
        menu.inventory=Bukkit.createInventory(menu,54,Colors.guiTitle(GuiTheme.title("Reaktor • "+plot.ownerName())));ProfileGuiStyle.fill(menu.inventory);var inv=menu.inventory;
        inv.setItem(4,GuiTheme.button(Material.RESPAWN_ANCHOR,"Reaktor należy do działki",reactor==null?"Jeszcze nie zainstalowano.":"Poziom "+reactor.level()+"/5 • energia "+reactor.energy()+"/10000",
                reactor==null?"Najpierw zdobądź łupy Smoka i sprawdź crafting.":"Aktywny moduł: "+WorkshopRecipes.station(reactor.module().equals("OBSERWATORIUM")?"OBSERVATORY":reactor.module()),
                "Operacje wykonuje zarządca stojący na tej działce.","Instalacja i zużycie materiałów wymagają potwierdzenia."));
        inv.setItem(10,GuiTheme.action(reactor==null?Material.LODESTONE:Material.GRAY_DYE,"1 • Zainstaluj urządzenie",quote(reactor,"instaluj"),"Recepturę znajdziesz w /crafting.","Wymagane materiały pokazuje receptura."));
        inv.setItem(12,GuiTheme.action(Material.ECHO_SHARD,"2 • Uzupełnij energię",quote(reactor,"laduj"),"Energię zużywa produkcja i działanie modułu."));
        inv.setItem(14,GuiTheme.action(Material.DRAGON_BREATH,"3 • Rozwiń poziom",quote(reactor,"ulepsz"),"Poziom i aktywny moduł muszą pasować do receptury."));
        inv.setItem(28,GuiTheme.action(Material.ANVIL,"Moduł Kuźni","Włącz FORGE dla receptur kowala i reliktów.","Ten sam moduł naprawia Włócznię Piekieł za energię.","To nie Kuźnia osady, która daje tylko premię zużycia."));
        inv.setItem(30,GuiTheme.action(Material.BREWING_STAND,"Moduł Destylatora","Włącz DISTILLER dla receptur toników.","Osobna funkcja destylacji łusek na energię działa od poziomu II."));
        inv.setItem(32,GuiTheme.action(Material.SPYGLASS,"Moduł Obserwatorium","Włącz OBSERVATORY dla receptur kompasów.","Informacje o walce ze Smokiem są dodatkową funkcją."));
        inv.setItem(38,GuiTheme.action(Material.CRAFTING_TABLE,"Warsztat działki","Po przygotowaniu urządzenia wybierz recepturę.","Materiały, opłata i energia są wymagane przy produkcji."));
        inv.setItem(42,GuiTheme.action(Material.WRITTEN_BOOK,"Receptury urządzenia i łupów","Otwórz katalog. Podgląd nie pobiera materiałów."));
        inv.setItem(49,GuiTheme.action(Material.ARROW,"Wróć do rozwoju działki"));p.openInventory(inv);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!p.getUniqueId().equals(m.owner)||!valid(p,m.plot)||!GuiInteractionPolicy.action(e.getRawSlot(),54,e.getClick(),e.getCursor().getType().isAir()))return;
        int slot=e.getRawSlot();Bukkit.getScheduler().runTask(plugin,()->{
            if(!valid(p,m.plot)||p.getOpenInventory().getTopInventory()!=m.inventory)return;
            if(slot==49){journey.open(p);return;}if(slot==38){journey.openSection(p,37);return;}
            if(slot==42){p.closeInventory();p.performCommand("crafting");return;}
            String action=action(slot);if(action==null)return;
            if(!editable(p,m.plot)){Messages.info(p,"Stań na tej działce jako właściciel lub zarządca, aby zmieniać reaktor.");return;}
            var reactor=reactors.state().get(m.plot);
            if((action.equals("instaluj")&&reactor!=null)||(!action.equals("instaluj")&&reactor==null)){
                Messages.info(p,reactor==null?"Najpierw zainstaluj urządzenie z craftingu.":"Reaktor jest już zainstalowany.");return;
            }
            if(confirmations==null){Messages.info(p,"Panel potwierdzeń jest przygotowywany.");return;}
            confirmations.open(p,"Reaktor działki • "+action,quote(reactor,action),"Serwer ponownie sprawdzi stan, prawa, energię i podpisane materiały.",
                    ()->editable(p,m.plot),()->reactors.command(p,action),()->open(p));
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
}
