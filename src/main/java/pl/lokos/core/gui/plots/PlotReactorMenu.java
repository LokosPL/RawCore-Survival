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
        case "instaluj"->"&#E8EEF6Koszt: &#FFE47A1 Serce Reaktora";
        case "laduj"->"&#E8EEF6Koszt: &#FFE47A1 Esencja Otchłani&#E8EEF6, zysk: &#89E5B0+200 energii";
        case "ulepsz"->reactor==null?"&#FF727FNajpierw zainstaluj reaktor.":reactor.level()>=5?"&#89E5B0Masz już najwyższy poziom.":"&#E8EEF6Koszt: &#FFE47A"+reactor.upgradeScales()+" łusek Smoka i "+reactor.upgradeEnergy()+" energii";
        case "kuznia","destylator","obserwatorium"->"&#89E5B0Zmiana modułu nic nie kosztuje.";
        default->"Sprawdź wymagania działania.";
    };}
    private boolean valid(Player p,String id){var plot=plots.memberPlot(p);return p.isOnline()&&allowed.test(p)&&plot!=null&&plot.id().equals(id);}
    private boolean editable(Player p,String id){var plot=plots.memberPlot(p);var at=plots.at(p.getLocation());return plot!=null&&valid(p,id)&&plot.manager(p.getUniqueId())&&at!=null&&at.id().equals(id);}
    public void open(Player p){
        if(!p.isOnline()||!allowed.test(p))return;var plot=plots.memberPlot(p);if(plot==null){journey.open(p);return;}
        var reactor=reactors.state().get(plot.id());Menu menu=new Menu(p.getUniqueId(),plot.id());
        menu.inventory=Bukkit.createInventory(menu,54,Colors.guiTitle(GuiTheme.title("Reaktor • "+plot.ownerName())));ProfileGuiStyle.fill(menu.inventory);var inv=menu.inventory;
        inv.setItem(4,GuiTheme.button(Material.RESPAWN_ANCHOR,"&#FFB366Reaktor działki",reactor==null?"&#FF727FNie ma jeszcze reaktora.":"&#E8EEF6Poziom: &#FFE47A"+reactor.level()+"/5",
                reactor==null?"&#BBC8D7Zrób Serce Reaktora z 8 łusek Smoka i Esencji.":"&#E8EEF6Energia: &#FFE47A"+reactor.energy()+"/10000 &#BBC8D7• moduł: "+WorkshopRecipes.station(reactor.module().equals("OBSERWATORIUM")?"OBSERVATORY":reactor.module()),
                "&#BBC8D7Daje energię do warsztatu działki.","&#BBC8D7Zmienia go właściciel lub zarządca, stojąc na działce."));
        inv.setItem(10,GuiTheme.action(reactor==null?Material.LODESTONE:Material.GRAY_DYE,reactor==null?"&#89E5B01. Zainstaluj reaktor":"&#89E5B01. Reaktor zainstalowany",quote(reactor,"instaluj"),reactor==null?"&#BBC8D7Zrobisz je według receptury niżej.":"&#89E5B0Gotowe.",reactor==null?"&#70D6E8Miej je przy sobie i kliknij":"&#BBC8D7Teraz ładuj energię."));
        inv.setItem(12,GuiTheme.action(Material.ECHO_SHARD,"&#9CF2FF2. Dodaj energię",quote(reactor,"laduj"),"&#BBC8D7Energię zużywa warsztat. Najwięcej zmieści się 10 000.","&#70D6E8Kliknij, aby naładować"));
        inv.setItem(14,GuiTheme.action(Material.DRAGON_BREATH,"&#FFE47A3. Ulepsz reaktor"+(reactor==null||reactor.level()>=5?"":": poziom "+reactor.level()+" → "+(reactor.level()+1)),quote(reactor,"ulepsz"),"&#89E5B0Wyższy poziom odblokowuje lepsze receptury warsztatu.","&#70D6E8Kliknij, aby ulepszyć"));
        inv.setItem(28,GuiTheme.action(Material.ANVIL,(reactor!=null&&reactor.module().equals("FORGE")?"&#89E5B0":"&#E8EEF6")+"Moduł Kuźnia","&#BBC8D7Narzędzia specjalne i relikty Komety.","&#BBC8D7Naprawia też Włócznię Piekieł.",reactor!=null&&reactor.module().equals("FORGE")?"&#89E5B0Włączony":"&#70D6E8Kliknij, aby włączyć"));
        inv.setItem(30,GuiTheme.action(Material.BREWING_STAND,(reactor!=null&&reactor.module().equals("DISTILLER")?"&#89E5B0":"&#E8EEF6")+"Moduł Destylator","&#BBC8D7Toniki ognia i lekkiego kroku.","&#BBC8D7Od 2. poziomu zamienia łuski na energię.",reactor!=null&&reactor.module().equals("DISTILLER")?"&#89E5B0Włączony":"&#70D6E8Kliknij, aby włączyć"));
        inv.setItem(32,GuiTheme.action(Material.SPYGLASS,(reactor!=null&&Set.of("OBSERVATORY","OBSERWATORIUM").contains(reactor.module())?"&#89E5B0":"&#E8EEF6")+"Moduł Obserwatorium","&#BBC8D7Kompasy meteorytów i Tytanów.","&#BBC8D7Pokazuje też informacje o walce ze Smokiem.",reactor!=null&&Set.of("OBSERVATORY","OBSERWATORIUM").contains(reactor.module())?"&#89E5B0Włączony":"&#70D6E8Kliknij, aby włączyć"));
        inv.setItem(38,GuiTheme.action(Material.CRAFTING_TABLE,"&#FFE47AWarsztat działki","&#BBC8D7Tu wykorzystasz energię reaktora.","&#70D6E8Kliknij, aby wybrać wyrób"));
        inv.setItem(42,GuiTheme.action(Material.WRITTEN_BOOK,"&#9CF2FFReceptury","&#BBC8D7Serce Reaktora i inne przedmioty Otchłani.","&#70D6E8Kliknij, aby otworzyć"));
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
                Messages.info(p,reactor==null?"Najpierw zainstaluj reaktor (krok 1).":"Reaktor jest już zainstalowany.");return;
            }
            if(confirmations==null){Messages.info(p,"Panel potwierdzeń jest przygotowywany.");return;}
            confirmations.open(p,switch(action){case "instaluj"->"Zainstaluj reaktor";case "laduj"->"Dodaj energię";case "ulepsz"->"Ulepsz reaktor";default->"Zmień moduł reaktora";},quote(reactor,action),"Materiały muszą być w Twoim ekwipunku.",
                    ()->editable(p,m.plot),()->reactors.command(p,action),()->open(p));
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
}
