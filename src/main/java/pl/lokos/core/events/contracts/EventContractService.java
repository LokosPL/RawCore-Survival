package pl.lokos.core.events.contracts;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.events.EventManager;
import pl.lokos.core.gui.GuiSoundService;
import pl.lokos.core.helpers.*;
import pl.lokos.core.quests.*;
import pl.lokos.core.quests.QuestCatalog.Patron;
import pl.lokos.core.security.GuiInteractionPolicy;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/** Presentation only: the repository owns accept/progress/claim. No rewards exist in inventory icons. */
public final class EventContractService implements Listener,AutoCloseable {
    private final JavaPlugin plugin;private final EventContractRepository repository;private final EventContractSettings settings;
    private final QuestService quests;private final EventManager events;private final Predicate<Player> allowed;
    private final Set<UUID> loading=new HashSet<>(),refreshing=new HashSet<>(),mutating=new HashSet<>();private final BukkitTask task;private boolean closed;
    private record Board(List<EventContractRepository.Contract> contracts,List<EventContractRepository.Session> sessions){}
    private static final class Menu implements InventoryHolder {
        final UUID owner;final Patron patron;final int page;final boolean history;final Map<Integer,Runnable> actions=new HashMap<>();Inventory inventory;
        Menu(UUID owner,Patron patron,int page,boolean history){this.owner=owner;this.patron=patron;this.page=page;this.history=history;}
        public Inventory getInventory(){return inventory;}
    }
    public EventContractService(JavaPlugin plugin,DatabaseExecutor db,EventContractSettings settings,QuestService quests,EventManager events,Predicate<Player> allowed){
        this.plugin=plugin;this.settings=settings;repository=new EventContractRepository(db,settings);this.quests=quests;this.events=events;this.allowed=allowed;
        task=Bukkit.getScheduler().runTaskTimer(plugin,this::refreshOpen,60,60);
    }
    public CompletableFuture<Void> ready(){return repository.ready();}
    private boolean access(Player p){return !closed&&p.isOnline()&&Bukkit.getPlayer(p.getUniqueId())==p&&allowed.test(p);}
    private void main(Runnable r){if(!closed&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{if(!closed)r.run();});}
    private void failure(Player p,Throwable e){plugin.getLogger().warning("Kontrakt eventowy gracza "+p.getUniqueId()+": "+e);if(access(p))Messages.error(p,"Nie zatwierdzono zmiany kontraktu. Sprawdź postęp; ten NPC może mieć już aktywne zadanie.");}
    private void button(Menu m,int slot,Material icon,String title,Runnable action,List<String> lore){
        m.inventory.setItem(slot,action==null?GuiTheme.button(icon,title,lore.toArray(String[]::new)):GuiTheme.action(icon,title,lore.toArray(String[]::new)));
        if(action!=null)m.actions.put(slot,action);
    }
    private CompletableFuture<Board> board(UUID player){
        var sessions=events.contractSessions();
        return repository.view(player,sessions).thenApply(rows->new Board(rows,sessions));
    }
    public void open(Player p){open(p,null);}
    public void open(Player p,Patron patron){
        if(!access(p)||!loading.add(p.getUniqueId()))return;Inventory before=p.getOpenInventory().getTopInventory();
        board(p.getUniqueId()).whenComplete((b,error)->main(()->{
            loading.remove(p.getUniqueId());if(!access(p)||p.getOpenInventory().getTopInventory()!=before)return;
            if(error!=null){failure(p,error);return;}
            Menu m=new Menu(p.getUniqueId(),patron,0,false);m.inventory=Bukkit.createInventory(m,54,Colors.guiTitle(GuiTheme.title(patron==null?"KONTRAKTY EVENTOWE":patron.title()+" • WYDARZENIA")));
            render(p,m,b);p.openInventory(m.inventory);GuiSoundService.play(p,GuiSoundService.Cue.OPEN);
        }));
    }
    private void render(Player p,Menu m,Board board){
        m.actions.clear();m.inventory.clear();ProfileGuiStyle.frame(m.inventory);
        button(m,4,Material.WRITABLE_BOOK,"&#FFE47AKontrakty Żyjącego Świata",null,List.of("&#BBC8D7Osobne od 50 etapów zwykłych zleceń.","&#BBC8D7Przyjęcie i odbiór wymagają wizyty u patrona.","&#BBC8D7Postęp nalicza się dopiero po świadomym przyjęciu.","&#BBC8D7Nagroda: kolekcjonerska odznaka w historii."));
        button(m,49,Material.BARRIER,"&#FF737FZamknij",p::closeInventory,List.of());
        button(m,45,Material.ARROW,m.patron!=null&&quests.near(p,m.patron)?"&#70D6E8Wróć do zleceń NPC":"&#70D6E8Wróć",()->{
            if(m.patron!=null&&quests.near(p,m.patron))quests.openPatron(p,m.patron);else if(m.patron!=null)open(p);else events.openHub(p);
        },List.of());
        button(m,41,Material.NAME_TAG,"&#B58AFFMoje odznaki",()->badges(p,0),List.of("&#BBC8D7Wyłącznie odebrane, potwierdzone odznaki."));
        if(!settings.enabled()||!events.integratedProgress()){
            button(m,22,Material.GRAY_DYE,"&#A8B7C9Kontrakty są czasowo wyłączone",null,List.of("&#BBC8D7Twoje kontrakty i odznaki pozostają zapisane."));return;
        }
        if(m.patron==null){
            int[] cells={10,12,14,28,30,32};int index=0;
            for(Patron patron:Patron.values()){
                long active=board.contracts().stream().filter(c->c.definition().patron()==patron&&c.state().equals("ACTIVE")).count();
                long ready=board.contracts().stream().filter(c->c.definition().patron()==patron&&c.state().equals("READY")).count();
                var available=board.sessions().stream().flatMap(s->EventContractCatalog.available(patron,s.event(),settings).stream()).toList();
                button(m,cells[index++],Material.valueOf(patron.icon()),patron.color()+patron.title(),()->open(p,patron),
                        List.of("&#BBC8D7Dostępne zadania: "+available.size(),"&#BBC8D7Aktywne: "+active+" • do odbioru: "+ready,
                                "&#70D6E8Kliknij, aby przejrzeć zadania tego NPC."));
            }return;
        }
        int offers=0,offerSlot=11;
        for(var session:board.sessions())for(var definition:EventContractCatalog.available(m.patron,session.event(),settings)){
            boolean already=board.contracts().stream().anyMatch(c->c.definition().patron()==m.patron&&c.seasonal()==session.seasonal()&&c.session()==session.started());
            boolean occupied=board.contracts().stream().anyMatch(c->c.definition().patron()==m.patron&&c.state().equals("ACTIVE"));
            var lore=new ArrayList<String>();lore.add("&#70D6E8"+session.event().title());
            definition.goals().forEach(g->lore.add("&#BBC8D7• "+g.label()+": "+g.target()));
            lore.add("&#B58AFFNagroda: "+definition.badge()+" (podgląd).");
            boolean near=quests.near(p,m.patron);lore.add(already?"&#A8B7C9Masz już kontrakt tego patrona w tej sesji.":occupied?"&#FFBB58Najpierw zakończ aktywny kontrakt tego NPC.":near?"&#89E5B0Kliknij, aby świadomie przyjąć kontrakt.":"&#FFBB58Przyjęcie: podejdź do tego NPC na spawnie.");
            Runnable action=!already&&!occupied&&near?()->accept(p,m.patron,session,definition):null;
            button(m,offerSlot,action==null?Material.PAPER:Material.WRITABLE_BOOK,"&#FFE47A"+definition.title(),action,lore);offerSlot+=4;offers++;
        }
        if(offers==0)button(m,13,Material.GRAY_DYE,"&#A8B7C9Brak dostępnego kontraktu",null,List.of("&#BBC8D7Bieżące wydarzenia nie oferują zadania tego NPC.","&#BBC8D7Zwykłe zlecenia patrona są nadal dostępne."));
        int[] slots={20,22,24,29,31,33};int index=0;
        for(var contract:board.contracts())if(contract.definition().patron()==m.patron){
            if(index>=slots.length)break;var lore=new ArrayList<String>();
            for(var goal:contract.definition().goals())lore.add("&#BBC8D7• "+goal.label()+": "+contract.progress().count(goal)+"/"+goal.target());
            lore.add("&#BBC8D7Stan: "+status(contract.state()));
            if(contract.state().equals("ACTIVE"))lore.add("&#BBC8D7Pozostało: "+remaining(contract.expires()));
            lore.add("&#B58AFFNagroda: "+contract.definition().badge()+" (podgląd).");
            boolean claim=contract.state().equals("READY")&&quests.near(p,m.patron);
            if(contract.state().equals("READY"))lore.add(claim?"&#89E5B0Kliknij, aby odebrać odznakę raz.":"&#FFBB58Wróć do tego NPC po odbiór.");
            button(m,slots[index++],contract.state().equals("READY")?Material.EMERALD:contract.state().equals("ACTIVE")?Material.CLOCK:Material.PAPER,
                    "&#70D6E8"+contract.definition().title(),claim?()->claim(p,contract):null,lore);
        }
    }
    private String status(String state){return switch(state){case "ACTIVE"->"w trakcie";case "READY"->"ukończony • odbierz u NPC";case "CLAIMED"->"odznaka odebrana";default->"przepadł • nieukończony w czasie wydarzenia";};}
    private String remaining(long end){return pl.lokos.core.journey.LivingWorldText.duration(end-System.currentTimeMillis());}
    private void accept(Player p,Patron patron,EventContractRepository.Session session,EventContractDefinition definition){
        if(!access(p)||!events.integratedProgress()||!events.participates(p)||!quests.near(p,patron)||!mutating.add(p.getUniqueId()))return;
        Inventory source=p.getOpenInventory().getTopInventory();
        repository.accept(p.getUniqueId(),patron,session,definition.id()).whenComplete((value,error)->main(()->{
            mutating.remove(p.getUniqueId());if(error!=null){failure(p,error);return;}
            if(access(p)){Messages.success(p,"Przyjęto kontrakt: "+definition.title()+". Liczą się działania wykonane od teraz.");GuiSoundService.play(p,GuiSoundService.Cue.SUCCESS);if(p.getOpenInventory().getTopInventory()==source)open(p,patron);}
        }));
    }
    private void claim(Player p,EventContractRepository.Contract contract){
        if(!access(p)||!quests.near(p,contract.definition().patron())||!mutating.add(p.getUniqueId()))return;
        Inventory source=p.getOpenInventory().getTopInventory();
        repository.claim(p.getUniqueId(),contract.id(),contract.definition().patron()).whenComplete((accepted,error)->main(()->{
            mutating.remove(p.getUniqueId());if(error!=null){failure(p,error);return;}
            if(access(p)){Messages.info(p,Boolean.TRUE.equals(accepted)?"Zdobyto: "+contract.definition().badge()+". Znajdziesz ją w Moich odznakach.":"Ten kontrakt nie jest gotowy lub został już odebrany.");
                if(Boolean.TRUE.equals(accepted))GuiSoundService.play(p,GuiSoundService.Cue.REWARD);if(p.getOpenInventory().getTopInventory()==source)open(p,contract.definition().patron());}
        }));
    }
    public void badges(Player p,int page){
        if(!access(p)||!loading.add(p.getUniqueId()))return;Inventory before=p.getOpenInventory().getTopInventory();
        repository.badges(p.getUniqueId(),page).whenComplete((rows,error)->main(()->{
            loading.remove(p.getUniqueId());if(!access(p)||p.getOpenInventory().getTopInventory()!=before)return;if(error!=null){failure(p,error);return;}
            Menu m=new Menu(p.getUniqueId(),null,page,true);m.inventory=Bukkit.createInventory(m,54,Colors.guiTitle(GuiTheme.title("ODZNAKI WYDARZEŃ")));ProfileGuiStyle.frame(m.inventory);
            int[] cells={10,11,12,13,14,15,16,19,20,21,22,23,24,25,28,29,30,31,32,33,34,37,38,39,40,41,42,43};
            for(int i=0;i<Math.min(28,rows.size());i++){var row=rows.get(i);button(m,cells[i],Material.NAME_TAG,"&#B58AFF"+row.title(),null,List.of("&#BBC8D7Zdobyto: "+Instant.ofEpochMilli(row.earned()).atZone(ZoneId.of("Europe/Warsaw")).format(DateTimeFormatter.ofPattern("dd.MM.uuuu HH:mm")),"&#89E5B0Odebrana odznaka • zapis SQL."));}
            if(rows.isEmpty())button(m,22,Material.PAPER,"&#A8B7C9Jeszcze bez odznak",null,List.of("&#BBC8D7Ukończ kontrakt i odbierz go u patrona."));
            if(page>0)button(m,46,Material.ARROW,"&#70D6E8Poprzednia strona",()->badges(p,page-1),List.of());
            if(rows.size()>28)button(m,52,Material.ARROW,"&#70D6E8Następna strona",()->badges(p,page+1),List.of());
            button(m,45,Material.COMPASS,"&#70D6E8Kontrakty eventowe",()->open(p),List.of());button(m,49,Material.BARRIER,"&#FF737FZamknij",p::closeInventory,List.of());p.openInventory(m.inventory);
        }));
    }
    private void refreshOpen(){
        for(Player p:Bukkit.getOnlinePlayers())if(p.getOpenInventory().getTopInventory().getHolder() instanceof Menu m&&!m.history){
            if(!access(p)){p.closeInventory();continue;}if(!refreshing.add(p.getUniqueId()))continue;
            board(p.getUniqueId()).whenComplete((b,error)->main(()->{refreshing.remove(p.getUniqueId());if(error==null&&access(p)&&p.getOpenInventory().getTopInventory()==m.inventory)render(p,m,b);}));
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!p.getUniqueId().equals(m.owner)||!access(p)||!GuiInteractionPolicy.action(e.getRawSlot(),54,e.getClick(),e.getCursor().getType().isAir()))return;
        Runnable action=m.actions.get(e.getRawSlot());if(action!=null)main(()->{if(access(p)&&p.getOpenInventory().getTopInventory()==m.inventory)action.run();});
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
    @EventHandler public void quit(PlayerQuitEvent e){loading.remove(e.getPlayer().getUniqueId());refreshing.remove(e.getPlayer().getUniqueId());mutating.remove(e.getPlayer().getUniqueId());}
    @Override public void close(){closed=true;task.cancel();loading.clear();refreshing.clear();mutating.clear();}
}
