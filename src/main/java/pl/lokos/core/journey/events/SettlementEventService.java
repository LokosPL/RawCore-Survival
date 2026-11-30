package pl.lokos.core.journey.events;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.events.EventManager;
import pl.lokos.core.gui.GuiSoundService;
import pl.lokos.core.helpers.*;
import pl.lokos.core.journey.*;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.security.GuiInteractionPolicy;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/** Existing settlement/workshop navigation. No items/resources/rewards are granted by this GUI. */
public final class SettlementEventService implements Listener,AutoCloseable {
    private final JavaPlugin plugin;private final SettlementEventRepository repository;private final SettlementRepository settlements;
    private final EventDevelopmentSettings settings;private final PlotsManager plots;private final SettlementService deliveries;private final WorkshopService workshop;
    private final EventManager events;private final Predicate<Player> allowed;private final Set<UUID> loading=new HashSet<>();private boolean closed;
    private static final class Menu implements InventoryHolder {
        final UUID player;final String plot;final int page;final Map<Integer,Runnable> actions=new HashMap<>();Inventory inventory;
        Menu(UUID player,String plot,int page){this.player=player;this.plot=plot;this.page=page;}public Inventory getInventory(){return inventory;}
    }
    private record View(Settlement settlement,List<SettlementEventRepository.Project> projects){}
    public SettlementEventService(JavaPlugin plugin,DatabaseExecutor db,EventDevelopmentSettings settings,PlotsManager plots,SettlementService deliveries,WorkshopService workshop,EventManager events,Predicate<Player> allowed){
        this.plugin=plugin;this.repository=new SettlementEventRepository(db,settings);this.settlements=new SettlementRepository(db);this.settings=settings;
        this.plots=plots;this.deliveries=deliveries;this.workshop=workshop;this.events=events;this.allowed=allowed;
    }
    public CompletableFuture<Void> ready(){return repository.ready();}
    private boolean access(Player p){return !closed&&p.isOnline()&&Bukkit.getPlayer(p.getUniqueId())==p&&allowed.test(p);}
    private void main(Runnable r){if(!closed&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{if(!closed)r.run();});}
    private void button(Menu menu,int slot,Material material,String name,Runnable action,List<String> lore){
        menu.inventory.setItem(slot,action==null?GuiTheme.button(material,name,lore.toArray(String[]::new)):GuiTheme.action(material,name,lore.toArray(String[]::new)));
        if(action!=null)menu.actions.put(slot,action);
    }
    public void open(Player p){open(p,0);}
    private void open(Player p,int requested){
        if(!access(p))return;var plot=plots.memberPlot(p);if(plot==null){Messages.info(p,"Dołącz do działki i załóż osadę, aby wspierać projekty.");return;}
        if(!loading.add(p.getUniqueId()))return;int page=Math.clamp(requested,0,4);Inventory source=p.getOpenInventory().getTopInventory();var sessions=events.contractSessions();
        settlements.load(plot.id()).thenCombine(repository.view(plot.id(),p.getUniqueId()),View::new).whenComplete((view,error)->main(()->{
            loading.remove(p.getUniqueId());if(!access(p)||p.getOpenInventory().getTopInventory()!=source)return;
            var current=plots.memberPlot(p);if(current==null||!current.id().equals(plot.id()))return;
            if(error!=null){Messages.error(p,"Nie wczytano projektów osady. Spróbuj ponownie po połączeniu z SQL.");return;}
            Menu menu=new Menu(p.getUniqueId(),plot.id(),page);menu.inventory=Bukkit.createInventory(menu,54,Colors.guiTitle(GuiTheme.title("OSADA • ŻYJĄCY ŚWIAT")));ProfileGuiStyle.frame(menu.inventory);
            var settlement=view.settlement();
            button(menu,4,Material.CAMPFIRE,"&#89E5B0"+(settlement==null?"Załóż osadę":settlement.title()+" • wspólny wysiłek"),null,List.of("&#BBC8D7Postęp tylko z potwierdzonych działań aktualnych członków.","&#BBC8D7Bez dopisywania przedmiotów do magazynu.","&#BBC8D7Ukończenie: prestiż osady, receptura i tematyczny kurs."));
            button(menu,45,Material.COMPASS,"&#70D6E8Osada i dostawy",()->deliveries.open(p),List.of());
            button(menu,48,Material.ANVIL,"&#FFE47AIstniejący warsztat",()->workshop.open(p,false),List.of("&#BBC8D7Koszt, materiały, stanowisko i próba osobista pozostają wymagane."));
            button(menu,49,Material.BARRIER,"&#FF737FZamknij",p::closeInventory,List.of());
            button(menu,53,Material.CLOCK,"&#70D6E8Odśwież",()->open(p,page),List.of());
            if(!settings.enabled()||!settings.settlementProjectsEnabled()||!events.integratedProgress()){
                button(menu,22,Material.GRAY_DYE,"&#A8B7C9Projekty są czasowo wyłączone",null,List.of("&#BBC8D7Dotychczasowy postęp pozostaje zapisany."));p.openInventory(menu.inventory);return;
            }
            if(settlement==null){button(menu,22,Material.BELL,"&#FFE47AWybierz specjalizację osady",()->deliveries.open(p),List.of("&#BBC8D7Spichlerz, Kuźnia lub Strażnica w istniejącym panelu."));p.openInventory(menu.inventory);return;}
            if(page==0){int preview=10;
                for(var session:sessions){var definition=SettlementEventCatalog.find(settlement.focus(),session.event());if(definition==null||settings.disabledProjects().contains(definition.id()))continue;
                    boolean exists=view.projects().stream().anyMatch(v->v.seasonal()==session.seasonal()&&v.session()==session.started());if(exists)continue;
                    var lore=new ArrayList<String>();lore.add("&#BBC8D7Pierwsza poprawna aktywność rozpocznie projekt.");
                    lore.add("&#BBC8D7Cel: "+settings.projectTargets().getOrDefault(definition.id(),settings.targetUnits())+" • limit gracza: "+settings.playerContributionCap());
                    definition.weights().forEach((kind,weight)->lore.add("&#BBC8D7• "+label(kind)+": +"+weight));
                    button(menu,preview,Material.PAPER,"&#FFE47A"+definition.title(),null,lore);preview+=3;
                }
            }
            int[] slots={19,20,21,22,23,24,25,28,29,30,31,32,33,34};int offset=page*14;
            for(int i=0;i<14&&offset+i<view.projects().size();i++){
                var project=view.projects().get(offset+i);String state=project.displayState(System.currentTimeMillis());
                boolean completed=state.equals("COMPLETED");boolean canStart=completed&&project.caravanState().equals("AVAILABLE")&&settings.caravansEnabled();
                var lore=new ArrayList<String>();lore.add("&#BBC8D7"+project.event().title()+" • "+(completed?"ukończony":state.equals("EXPIRED")?"czas minął":"w trakcie"));
                lore.add("&#BBC8D7Wspólnie: "+project.progress()+"/"+project.target()+" • Twój wkład: "+project.personal()+"/"+project.playerCap());
                project.definition().weights().forEach((kind,weight)->lore.add("&#BBC8D7• "+label(kind)+": +"+weight));
                var recipe=EventWorkshopCatalog.get(project.definition().recipe());
                if(completed){lore.add("&#B58AFFPrestiż osady zapisany. Receptura: "+recipe.recipe().title());lore.add("&#BBC8D7Kurs: "+project.definition().caravan()+" • "+caravan(project.caravanState()));}
                else {lore.add("&#BBC8D7Wykonuj cele aktywnego wydarzenia jako członek osady.");if(state.equals("ACTIVE"))lore.add("&#BBC8D7Pozostało: "+LivingWorldText.duration(project.ends()-System.currentTimeMillis()));}
                if(canStart)lore.add("&#89E5B0Kliknij, aby sprawdzić normalne koszty i rozpocząć jedną próbę.");
                button(menu,slots[i],completed?Material.AMETHYST_SHARD:state.equals("ACTIVE")?Material.CLOCK:Material.GRAY_DYE,"&#FFE47A"+project.definition().title(),
                        canStart?()->deliveries.startEvent(p,project.id(),project.definition().caravan()):null,lore);
            }
            if(page>0)button(menu,46,Material.ARROW,"&#70D6E8Poprzednia strona",()->open(p,page-1),List.of());
            if(offset+14<view.projects().size())button(menu,52,Material.ARROW,"&#70D6E8Następna strona",()->open(p,page+1),List.of());
            p.openInventory(menu.inventory);GuiSoundService.play(p,GuiSoundService.Cue.OPEN);
        }));
    }
    private String caravan(String state){return switch(state){case "AVAILABLE"->"dostępny";case "STARTED"->"wykorzystany • kurs w toku";case "DONE"->"dostarczono";case "FAILED"->"próba zakończona niepowodzeniem";default->"zablokowany";};}
    private String label(pl.lokos.core.events.integration.EventActivityKind kind){return switch(kind){
        case HARVEST_CROP_COLLECTED->"prawdziwy plon";case HARVEST_FIELD_DEFENDED->"obronione pole";case SETTLEMENT_SUPPLY_ORDER_COMPLETED->"dostawa materiałowa Drwala";
        case EASTER_EGG_COLLECTED->"prawdziwe jajko";case EASTER_GIANT_EGG_SOLVED->"zagadka giganta";case FISHING_SPECIES_CAUGHT->"okaz z łowiska";
        case METEOR_CORE_DESTROYED->"rdzeń (min. 2 trafienia)";case METEOR_WORKSHOP_COMPLETED->"kompas meteorytów lub uśpiony relikt";
        case TITAN_PARTICIPATION_CONFIRMED->"udział przy Tytanie (min. 5% obrażeń)";case WINTER_ALTAR_COMPLETED->"ukończony ołtarz";
        case HALLOWEEN_PUMPKIN_RESOLVED->"rozwiązana dynia";case SUMMER_TREASURE_COMPLETED,SUMMER_GUARDS_DEFEATED->"ukończony wrak (liczony raz)";default->"potwierdzona aktywność";};}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Menu menu))return;e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!p.getUniqueId().equals(menu.player)||!access(p)||!GuiInteractionPolicy.action(e.getRawSlot(),54,e.getClick(),e.getCursor().getType().isAir()))return;
        Runnable action=menu.actions.get(e.getRawSlot());if(action!=null)main(()->{var current=plots.memberPlot(p);if(access(p)&&current!=null&&current.id().equals(menu.plot)&&p.getOpenInventory().getTopInventory()==menu.inventory)action.run();});
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
    @Override public void close(){closed=true;loading.clear();}
}
