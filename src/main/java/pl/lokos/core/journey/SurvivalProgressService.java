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
 private static final class Menu implements InventoryHolder{UUID owner;Inventory inv;public Inventory getInventory(){return inv;}}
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
 public void open(Player p){if(!allowed(p))return;if(plots.memberPlot(p)==null){plots.open(p);return;}Menu h=new Menu();h.owner=p.getUniqueId();h.inv=Bukkit.createInventory(h,54,Colors.guiTitle(GuiTheme.title("Rozwój działki")));ProfileGuiStyle.frame(h.inv);
  h.inv.setItem(4,GuiTheme.button(Material.LODESTONE,"Rozwijaj swoją bazę","Wybierz urządzenie lub projekt. Zlecenia przyjmujesz osobno u NPC na spawnie."));
  h.inv.setItem(13,GuiTheme.action(Material.RESPAWN_ANCHOR,"Reaktor działki","Urządzenie, moduły i energia."));
  int[] slots={20,22,24,29,31,33,40};int n=0;for(var entry:sections.entrySet()){if(n>=slots.length)break;var v=entry.getValue();h.inv.setItem(slots[n++],GuiTheme.action(v.icon(),v.title(),v.lore().toArray(String[]::new)));}
  h.inv.setItem(45,GuiTheme.action(Material.ARROW,"Wróć do działki"));h.inv.setItem(49,GuiTheme.action(Material.BARRIER,"Zamknij"));p.openInventory(h.inv);
 }
 @EventHandler public void click(InventoryClickEvent e){if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;e.setCancelled(true);if(!(e.getWhoClicked() instanceof Player p)||!p.getUniqueId().equals(m.owner)||!allowed(p)||!GuiInteractionPolicy.action(e.getRawSlot(),54,e.getClick(),e.getCursor()==null||e.getCursor().getType().isAir()))return;int slot=e.getRawSlot();main(()->{if(p.getOpenInventory().getTopInventory()!=m.inv)return;if(slot==49)p.closeInventory();else if(slot==45)plots.open(p);else if(slot==13)reactor.accept(p);else{int[] cells={20,22,24,29,31,33,40};int n=0;for(var entry:sections.entrySet()){if(n<cells.length&&cells[n++]==slot){entry.getValue().action().accept(p);break;}}}});}
 @EventHandler public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
 @EventHandler public void quit(PlayerQuitEvent e){cache.remove(e.getPlayer().getUniqueId());loading.remove(e.getPlayer().getUniqueId());}
 public void close(){closed=true;cache.clear();}
}
