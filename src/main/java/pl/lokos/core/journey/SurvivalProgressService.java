package pl.lokos.core.journey;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.helpers.*;
import pl.lokos.core.security.GuiInteractionPolicy;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.*;
/** Counter cache and plot development links, independent of NPC quests. */
public final class SurvivalProgressService implements Listener,AutoCloseable{
 private final JavaPlugin plugin;private final SurvivalProgressRepository repository;private final PlotsManager plots;
 private final Predicate<UUID> blocked;private final BooleanSupplier ready;private boolean closed;private long ticks;
 private final Map<UUID,SurvivalProgressRepository.Snapshot> cache=new HashMap<>();private final Set<UUID> loading=new HashSet<>();
 private record Section(String title,Material icon,List<String> lore,Consumer<Player> action){}
 private final Map<Integer,Section> sections=new LinkedHashMap<>();private Consumer<Player> reactor=p->{};
 private static final class Menu implements InventoryHolder{UUID owner;Inventory inv;final Map<Integer,Consumer<Player>> actions=new HashMap<>();public Inventory getInventory(){return inv;}}
 public SurvivalProgressService(JavaPlugin plugin,DatabaseExecutor db,PlotsManager plots,Predicate<UUID> blocked,BooleanSupplier ready){this.plugin=plugin;repository=new SurvivalProgressRepository(db);this.plots=plots;this.blocked=blocked;this.ready=ready;}
 public CompletableFuture<Void> ready(){return repository.ready();}
 private boolean allowed(Player p){return !closed&&ready.getAsBoolean()&&p.isOnline()&&!blocked.test(p.getUniqueId());}
 private void main(Runnable r){if(!closed&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,r);}
 public SurvivalProgress profile(UUID id){var s=cache.get(id);return s==null?null:s.profile();}
 public void refresh(Player p){if(!allowed(p)||!loading.add(p.getUniqueId()))return;repository.load(p.getUniqueId(),p.getName(),System.currentTimeMillis()).whenComplete((row,e)->main(()->{loading.remove(p.getUniqueId());if(e==null&&allowed(p))remember(p.getUniqueId(),row);}));}
 private void remember(UUID id,SurvivalProgressRepository.Snapshot row){var old=cache.get(id);if(Bukkit.getPlayer(id)!=null&&(old==null||row.revision()>=old.revision()))cache.put(id,row);}
 public void verified(UUID id,String activity,String source){var p=Bukkit.getPlayer(id);if(p==null||!allowed(p))return;repository.activity(id,p.getName(),activity+":"+id+":"+source,activity,1,System.currentTimeMillis()).whenComplete((row,e)->main(()->{if(e==null)remember(id,row);}));}
 public void tick(){if(!ready.getAsBoolean()||closed)return;ticks++;for(var p:Bukkit.getOnlinePlayers())if(profile(p.getUniqueId())==null||ticks%30==0)refresh(p);}
 public void section(int slot,String title,Material icon,List<String> lore,Consumer<Player> action){sections.put(slot,new Section(title,icon,lore,action));}
 public void openSection(Player p,int slot){if(allowed(p)&&plots.memberPlot(p)!=null&&sections.containsKey(slot))sections.get(slot).action().accept(p);}
 public void setReactorOpener(Consumer<Player> opener){reactor=opener;}
 private java.util.function.BiFunction<Player,pl.lokos.core.plots.PlotsState.Plot,DevelopmentPath.State> path;private BiConsumer<Player,DevelopmentPath.Step> pathOpener=(p,step)->{};
 public void setPath(java.util.function.BiFunction<Player,pl.lokos.core.plots.PlotsState.Plot,DevelopmentPath.State> reader,BiConsumer<Player,DevelopmentPath.Step> opener){path=reader;pathOpener=opener;}
 private void put(Menu m,int slot,Material icon,String title,List<String> lines,Consumer<Player> action){
  m.inv.setItem(slot,action==null?GuiTheme.button(icon,title,lines.toArray(String[]::new)):GuiTheme.action(icon,title,lines.toArray(String[]::new)));if(action!=null)m.actions.put(slot,action);
 }
 public void open(Player p){if(!allowed(p))return;var plot=plots.memberPlot(p);if(plot==null){plots.open(p);return;}Menu h=new Menu();h.owner=p.getUniqueId();h.inv=Bukkit.createInventory(h,54,Colors.guiTitle(GuiTheme.title("Technologie i rozwój")));ProfileGuiStyle.frame(h.inv);
  if(path!=null){
   var state=path.apply(p,plot);var steps=DevelopmentPath.Step.values();var next=DevelopmentPath.next(state);
   int done=(int)java.util.Arrays.stream(steps).filter(x->DevelopmentPath.status(x,state)==DevelopmentPath.Status.DONE).count();
   put(h,4,Material.COMPASS,next==null?"&#89E5B0Cała ścieżka ukończona":"&#FFE47ANastępny krok: "+next.title,next==null?List.of("&#BBC8D7Ulepszaj urządzenia i rozwijaj osadę."):java.util.stream.Stream.concat(java.util.stream.Stream.of("&#E8EEF6Ukończone kroki: &#FFE47A"+done+"/"+steps.length),DevelopmentPath.lines(next,state).stream()).toList(),next==null?null:x->pathOpener.accept(x,next));
   for(int i=0;i<steps.length;i++){var step=steps[i];var status=DevelopmentPath.status(step,state);
    put(h,19+i,status==DevelopmentPath.Status.LOCKED?Material.GRAY_DYE:step.icon,(status==DevelopmentPath.Status.DONE?"&#89E5B0":step==next?"&#FFE47A":status==DevelopmentPath.Status.READY?"&#9CF2FF":"&#FF727F")+(i+1)+". "+step.title,DevelopmentPath.lines(step,state),x->pathOpener.accept(x,step));}
  }
  put(h,37,Material.RESPAWN_ANCHOR,"&#FFB366Reaktor działki",List.of("&#BBC8D7Energia, moduły i poziom reaktora.","&#70D6E8Kliknij, aby otworzyć"),reactor);
  int slot=38;for(var v:sections.values())if(slot<=43)put(h,slot++,v.icon(),v.title(),v.lore(),v.action());
  put(h,31,Material.BOOK,"&#9CF2FFJak to działa?",List.of("&#BBC8D7Górny rząd to kolejne kroki rozwoju działki.","&#89E5B0Zielony: masz. &#FFE47AZłoty: zrób teraz.","&#FF727FCzerwony: najpierw wcześniejszy krok.","&#BBC8D7Dolny rząd otwiera gotowe panele."),null);
  h.inv.setItem(45,GuiTheme.action(Material.ARROW,"&#70D6E8Wróć do działki"));h.inv.setItem(49,GuiTheme.action(Material.BARRIER,"&#FF727FZamknij"));p.openInventory(h.inv);
 }
 @EventHandler public void click(InventoryClickEvent e){if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;e.setCancelled(true);if(!(e.getWhoClicked() instanceof Player p)||!p.getUniqueId().equals(m.owner)||!allowed(p)||!GuiInteractionPolicy.action(e.getRawSlot(),54,e.getClick(),e.getCursor()==null||e.getCursor().getType().isAir()))return;int slot=e.getRawSlot();main(()->{if(p.getOpenInventory().getTopInventory()!=m.inv)return;if(slot==49)p.closeInventory();else if(slot==45)plots.open(p);else{var action=m.actions.get(slot);if(action!=null)action.accept(p);}});}
 @EventHandler public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
 @EventHandler public void quit(PlayerQuitEvent e){cache.remove(e.getPlayer().getUniqueId());loading.remove(e.getPlayer().getUniqueId());}
 public void close(){closed=true;cache.clear();}
}
