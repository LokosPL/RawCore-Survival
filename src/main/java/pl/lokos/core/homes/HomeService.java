package pl.lokos.core.homes;

import java.util.*;
import java.util.function.Predicate;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.manager.*;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.combat.CombatManager;
import pl.lokos.core.helpers.*;
import pl.lokos.core.security.*;
import static pl.lokos.core.homes.HomeRepository.Home;

/** Persistent personal homes, bounded warm-up and asynchronously loaded destinations. */
public final class HomeService implements Listener,AutoCloseable {
    public static final String PREMIUM="core.premium.homes3";
    private final JavaPlugin plugin;private final HomeRepository repository;private final RankManager ranks;private final RegionManager regions;private final PlotsManager plots;private final CombatManager combat;private final Predicate<Player> allowed;
    private java.util.function.Predicate<Location> locationAllowed=at->true;
    private pl.lokos.core.config.CoreConfig.Regions travelSettings=new pl.lokos.core.config.CoreConfig.Regions();
    public void configureTravel(pl.lokos.core.config.CoreConfig.Regions settings,java.util.function.Predicate<Location> locations){travelSettings=Objects.requireNonNull(settings);locationAllowed=Objects.requireNonNull(locations);}
    private final Set<UUID> saving=new HashSet<>();private final Map<UUID,Travel> pending=new HashMap<>();private boolean closed;
    private static final class Travel{final Player player;final long started=System.currentTimeMillis();Location origin;final Home home;BukkitTask task;int remaining=5;boolean arriving;Travel(Player player,Home home){this.player=player;this.home=home;origin=player.getLocation().clone();}}
    private static final class Menu implements InventoryHolder{final UUID owner;final Map<Integer,Runnable> actions=new HashMap<>();Inventory inv;Menu(UUID id){owner=id;}public Inventory getInventory(){return inv;}}
    public HomeService(JavaPlugin plugin,DatabaseExecutor db,RankManager ranks,RegionManager regions,PlotsManager plots,CombatManager combat,Predicate<Player> allowed){this.plugin=plugin;repository=new HomeRepository(db);this.ranks=ranks;this.regions=regions;this.plots=plots;this.combat=combat;this.allowed=allowed;}
    private boolean access(Player p){return !closed&&p.isOnline()&&!p.isDead()&&pl.lokos.core.security.GameplayAccess.allModes(p)&&allowed.test(p)&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis());}
    /** Homes allowed by the player's rank: Gracz 1, Premium 2, Premium Plus/Pro 3. */
    private int limit(Player p){return pl.lokos.core.premium.PremiumBenefits.tier(p,ranks).homes();}
    private boolean premium(Player p){return limit(p)>1;}
    private void main(Runnable r){if(!closed&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{if(!closed)r.run();});}
    private void error(Player p,Throwable error){if(error instanceof pl.lokos.core.premium.PremiumRequirement.Required required){required.requirement().tell(p);return;}if(p.isOnline())Messages.error(p,error instanceof IllegalArgumentException?error.getMessage():"Nie udało się odczytać lub zapisać domów. Spróbuj ponownie.");}
    /** Why a home may not be there, or null when it may. */
    private String refusal(Player p,Location at){
        if(at.getWorld()==null||at.getWorld().getEnvironment()!=World.Environment.NORMAL)return "Dom ustawisz tylko w zwykłym świecie, nie w Netherze ani w Endzie.";
        if(!at.getWorld().getWorldBorder().isInside(at))return "To miejsce jest za granicą mapy.";
        if(!locationAllowed.test(at))return "To miejsce jest na spawnie, tuż obok niego albo przy granicy mapy. Odejdź dalej.";
        var region=regions.at(at);if(region!=null&&!regions.canEnter(p,region))return "Nie masz wstępu na ten teren.";
        // Personal homes cannot be used to bypass somebody else's plot boundary.
        var plot=plots.at(at);return plot==null||plot.memberOrOwner(p.getUniqueId())?null:"To cudza działka. Dom ustawisz na swojej działce albo w dziczy.";
    }
    private boolean permitted(Player p,Location at){return refusal(p,at)==null;}
    /** Steps, jumps and sitting down are not a journey; walking away is. */
    static boolean movedAway(double dx,double dy,double dz){return dx*dx+dz*dz>.5||Math.abs(dy)>1.6;}
    private static boolean movedAway(Location from,Location to){
        return from.getWorld()!=to.getWorld()||movedAway(to.getX()-from.getX(),to.getY()-from.getY(),to.getZ()-from.getZ());
    }
    private static String place(Home h){return "X: "+(int)Math.floor(h.x())+", Y: "+(int)Math.floor(h.y())+", Z: "+(int)Math.floor(h.z());}
    static String trouble(SafeLanding.Problem problem,String place,String name){
        String next=" Miejsce: "+place+". Dojdź tam i popraw je albo ustaw dom na nowo: /ustawdom "+name+".";
        return switch(problem){
            case DANGER->"Przy domu jest lawa, ogień albo coś, co rani."+next;
            case NO_FLOOR->"Pod domem nie ma podłogi."+next;
            default->"Dom jest zabudowany, nie ma gdzie stanąć."+next;
        };
    }
    private volatile java.util.function.Consumer<Player> homeSaved=player->{};
    /** Called on the main thread after a home is saved (first-hour path). */
    public void setHomeSaved(java.util.function.Consumer<Player> hook){homeSaved=hook==null?player->{}:hook;}
    /** True when the player has at least one saved home (SQL). */
    public java.util.concurrent.CompletableFuture<Boolean> hasHome(java.util.UUID owner){
        return repository.list(owner).thenApply(rows->rows!=null&&!rows.isEmpty());
    }
    /** Home names per online player, only for tab completion; refreshed on join and after every SQL list/save/delete. */
    private final Map<UUID,List<String>> names=new java.util.concurrent.ConcurrentHashMap<>();
    public List<String> names(UUID owner){return names.getOrDefault(owner,List.of());}
    private void remember(UUID owner,List<HomeRepository.Home> homes){
        if(homes==null)return;List<String> list=new ArrayList<>();for(var h:homes)list.add(h.name());names.put(owner,List.copyOf(list));
    }
    @EventHandler public void loadNames(org.bukkit.event.player.PlayerJoinEvent e){
        UUID id=e.getPlayer().getUniqueId();
        repository.list(id).whenComplete((rows,error)->{if(error==null&&Bukkit.getPlayer(id)!=null)remember(id,rows);});
    }
    public void set(Player p,String name){
        if(!access(p)){Messages.info(p,"Dom ustawisz po zalogowaniu i poza walką.");return;}HomeRepository.key(name);
        Location here=p.getLocation().clone();String refused=refusal(p,here);if(refused!=null){Messages.error(p,refused);return;}
        // Set in a jump or on the edge of a block: the saved point is the ground the player really comes back to.
        Location at=SafeLanding.find(here,near->permitted(p,near));
        if(at==null){Messages.error(p,switch(SafeLanding.check(here)){
            case DANGER->"Tu nie ustawisz domu: obok jest lawa, ogień albo coś, co rani.";
            case NO_FLOOR->"Tu nie ustawisz domu: pod Tobą nie ma podłogi. Stań na bloku.";
            default->"Tu nie ustawisz domu: jest za ciasno. Stań tam, gdzie są 2 wolne bloki w górę.";});return;}
        if(!saving.add(p.getUniqueId())){Messages.info(p,"Poprzedni zapis domu jeszcze trwa. Spróbuj za chwilę.");return;}boolean premium=premium(p);
        boolean moved=names(p.getUniqueId()).stream().anyMatch(old->HomeRepository.key(old).equals(HomeRepository.key(name)));
        repository.save(p.getUniqueId(),name,at.getWorld().getUID(),at.getX(),at.getY(),at.getZ(),at.getYaw(),at.getPitch(),premium).whenComplete((homes,e)->main(()->{if(e==null)remember(p.getUniqueId(),homes);
            saving.remove(p.getUniqueId());if(e!=null){error(p,e.getCause()==null?e:e.getCause());return;}if(!p.isOnline())return;Messages.success(p,(moved?"Przestawiono dom „":"Zapisano dom „")+name+"”. Wrócisz tu komendą /dom"+(limit(p)>1?" "+name:"")+".");homeSaved.accept(p);
        }));
    }
    public void open(Player p,String name){
        if(name!=null)HomeRepository.key(name);
        if(!access(p)){Messages.info(p,"Domy są dostępne po zalogowaniu i poza walką.");return;}
        repository.list(p.getUniqueId()).whenComplete((homes,e)->main(()->{if(e==null)remember(p.getUniqueId(),homes);
            if(!access(p))return;if(e!=null){error(p,e);return;}
            if(name!=null){HomeRepository.key(name);Home h=homes.stream().filter(row->HomeRepository.key(row.name()).equals(HomeRepository.key(name))).findFirst().orElse(null);if(h==null){Messages.error(p,"Nie masz takiego domu. /ustawdom <nazwa>");return;}start(p,h);return;}
            if(!premium(p)&&homes.stream().anyMatch(h->h.slot()==1)){start(p,homes.stream().filter(h->h.slot()==1).findFirst().orElseThrow());return;}
            menu(p,homes);
        }));
    }
    public void manage(Player p){if(access(p))repository.list(p.getUniqueId()).whenComplete((rows,e)->main(()->{if(e==null&&access(p))menu(p,rows);else if(e!=null)error(p,e);}));}
    /** /usundom: the same question as in the menu, so a typo never deletes a home. */
    public void delete(Player p,String name){
        if(!access(p))return;
        repository.list(p.getUniqueId()).whenComplete((rows,e)->main(()->{
            if(e!=null){error(p,e);return;}
            if(!access(p))return;
            var home=rows.stream().filter(row->row.name().equalsIgnoreCase(name)).findFirst().orElse(null);
            if(home==null)Messages.error(p,"Nie masz domu „"+name+"”. Swoje domy zobaczysz w /dom lista.");
            else confirmDelete(p,home);
        }));
    }
    private void menu(Player p,List<Home> homes){
        if(!access(p))return;Menu m=new Menu(p.getUniqueId());m.inv=Bukkit.createInventory(m,27,Colors.guiTitle(GuiTheme.title("Twoje domy")));ProfileGuiStyle.frame(m.inv);int[] cells={11,13,15};int limit=limit(p);
        m.inv.setItem(4,GuiTheme.button(Material.COMPASS,"Twoje miejsca • "+Math.min(homes.size(),limit)+"/"+limit,"/ustawdom <nazwa> • zapisz lub przestaw dom.","Kliknij dom, aby się teleportować.","SHIFT + klik • potwierdzenie usunięcia."));
        for(int slot=1;slot<=3;slot++){final int index=slot;Home h=homes.stream().filter(row->row.slot()==index).findFirst().orElse(null);int cell=cells[slot-1];
            if(slot>limit){var lore=new ArrayList<>(pl.lokos.core.premium.PremiumRequirement.HOMES.lore());if(h!=null)lore.add("&7Zapis domu zachowany do powrotu rangi.");lore.add("&7 » &aKliknij, aby sprawdzić korzyści Premium!");m.inv.setItem(cell,GuiTheme.button(Material.GRAY_BED,slot==2?"Dom • od rangi Premium":"Dom • od rangi Premium Plus",lore.toArray(String[]::new)));m.actions.put(cell,()->p.performCommand("premium"));continue;}
            if(h==null)m.inv.setItem(cell,GuiTheme.button(Material.WHITE_BED,"Wolny dom","Zapisz miejsce: /ustawdom <nazwa>"));
            else{m.inv.setItem(cell,GuiTheme.button(Material.LIME_BED,h.name(),"X: "+(int)Math.floor(h.x())+" • Y: "+(int)Math.floor(h.y())+" • Z: "+(int)Math.floor(h.z()),"Kliknij • teleportacja za 5 sekund.","SHIFT + klik • usuń ten dom."));m.actions.put(cell,()->start(p,h));m.actions.put(-cell,()->confirmDelete(p,h));}
        }
        // ESC exits. Slot 22 remains a decorative frame.
        p.openInventory(m.inv);
    }
    private void confirmDelete(Player p,Home h){
        Menu m=new Menu(p.getUniqueId());m.inv=Bukkit.createInventory(m,27,Colors.guiTitle(GuiTheme.title("Usunąć dom?")));ProfileGuiStyle.frame(m.inv);
        m.inv.setItem(11,GuiTheme.action(Material.RED_BED,"Usuń „"+h.name()+"”","Po usunięciu możesz zapisać nowy dom."));m.inv.setItem(15,GuiTheme.action(Material.LIME_DYE,"Zachowaj dom"));m.actions.put(15,()->manage(p));m.actions.put(11,()->{
            if(!saving.add(p.getUniqueId()))return;repository.delete(p.getUniqueId(),h).whenComplete((rows,e)->main(()->{if(e==null)remember(p.getUniqueId(),rows);saving.remove(p.getUniqueId());if(e!=null)error(p,e.getCause()==null?e:e.getCause());else{cancel(p,false);Messages.success(p,"Usunięto dom „"+h.name()+"”.");menu(p,rows);}}));
        });p.openInventory(m.inv);
    }
    private void start(Player p,Home h){
        if(!access(p)||!h.owner().equals(p.getUniqueId()))return;if(h.slot()>limit(p)){pl.lokos.core.premium.PremiumRequirement.HOMES.tell(p);return;}
        World world=Bukkit.getWorld(h.world());Location target=world==null?null:new Location(world,h.x(),h.y(),h.z(),h.yaw(),h.pitch());
        if(target==null){Messages.error(p,"Świat, w którym był dom „"+h.name()+"”, już nie istnieje. Ustaw dom na nowo: /ustawdom "+h.name()+".");return;}
        String refused=refusal(p,target);if(refused!=null){Messages.error(p,"Nie wrócisz do domu „"+h.name()+"”. "+refused);return;}
        cancel(p,false);p.closeInventory();Travel t=new Travel(p,h);t.remaining=travelSettings.teleportSeconds();pending.put(p.getUniqueId(),t);
        TeleportTitles.begin(p,"Dom • "+h.name(),t.remaining==0);
        t.task=Bukkit.getScheduler().runTaskTimer(plugin,()->{
            if(pending.get(p.getUniqueId())!=t)return;
            if(!access(p)||h.slot()>limit(p)){stop(p,"Teleport przerwany","Teleport do domu przerwany: trwa walka albo nie możesz się teraz teleportować.");return;}
            if(movedAway(t.origin,p.getLocation())){stop(p,"Poruszyłeś się",MOVED);return;}
            if(t.remaining--<=0){t.task.cancel();chunks(world,target).whenComplete((ignored,e)->main(()->{
                if(pending.get(p.getUniqueId())!=t)return;
                if(!access(p)||h.slot()>limit(p)){stop(p,"Teleport przerwany","Teleport do domu przerwany: trwa walka albo nie możesz się teraz teleportować.");return;}
                if(movedAway(t.origin,p.getLocation())){stop(p,"Poruszyłeś się",MOVED);return;}
                if(e!=null){stop(p,"Teleport przerwany","Nie udało się wczytać okolicy domu. Spróbuj jeszcze raz.");return;}
                String changed=refusal(p,target);if(changed!=null){stop(p,"Dom niedostępny","Nie wrócisz do domu „"+h.name()+"”. "+changed);return;}
                Location landing=SafeLanding.find(target,near->permitted(p,near));
                if(landing==null){stop(p,"Dom niedostępny",trouble(SafeLanding.check(target),place(h),h.name()));return;}
                boolean aside=landing.distanceSquared(target)>.8;
                t.arriving=true;pl.lokos.core.helpers.CrossWorldTeleport.prepare(p,landing);p.teleportAsync(landing).whenComplete((done,error)->main(()->{if(pending.remove(p.getUniqueId(),t)&&p.isOnline()){if(error==null&&Boolean.TRUE.equals(done)){TeleportTitles.success(p,"Dom",h.name());Messages.success(p,"Witaj w domu „"+h.name()+"”!");if(aside)Messages.info(p,"Punkt domu jest zasłonięty, więc stoisz tuż obok. Poprawisz go komendą /ustawdom "+h.name()+".");p.playSound(p.getLocation(),Sound.ENTITY_ENDERMAN_TELEPORT,SoundCategory.MASTER,.65f,1.2f);p.getWorld().spawnParticle(Particle.PORTAL,p.getLocation().add(0,1,0),28,.35,.6,.35,.08);}else {TeleportTitles.cancelled(p,"Teleportacja nie powiodła się");Messages.error(p,"Teleportacja do domu nie powiodła się.");}}}));
            }));return;}
            TeleportTitles.countdown(p,"Dom • "+h.name(),t.remaining+1);
            p.playSound(p.getLocation(),Sound.BLOCK_NOTE_BLOCK_HAT,SoundCategory.MASTER,.4f,1.2f);
        },0,20);
    }
    private static final String MOVED="Poruszyłeś się, więc teleport został przerwany. Wpisz /dom i stój w miejscu do końca odliczania.";
    private void stop(Player p,String title,String why){
        cancel(p,false);
        if(!p.isOnline())return;
        TeleportTitles.cancelled(p,title);Messages.error(p,why);
    }
    /** The chunks a player may land in: the home itself and the two blocks around it. */
    private static java.util.concurrent.CompletableFuture<Void> chunks(World world,Location target){
        var loads=new LinkedHashMap<Long,java.util.concurrent.CompletableFuture<?>>();
        for(int dx=-3;dx<=3;dx+=3)for(int dz=-3;dz<=3;dz+=3){
            int x=target.getBlockX()+dx>>4,z=target.getBlockZ()+dz>>4;
            loads.computeIfAbsent(((long)x<<32)^(z&0xffffffffL),key->world.getChunkAtAsync(x,z));
        }
        return java.util.concurrent.CompletableFuture.allOf(loads.values().toArray(java.util.concurrent.CompletableFuture[]::new));
    }
    private void cancel(Player p,boolean notify){Travel t=pending.remove(p.getUniqueId());if(t!=null){if(t.task!=null)t.task.cancel();if(notify&&p.isOnline()){TeleportTitles.cancelled(p,"Poruszyłeś się");Messages.error(p,MOVED);}}}
    @EventHandler public void move(PlayerMoveEvent e){Travel t=pending.get(e.getPlayer().getUniqueId());if(t==null||t.arriving||e.getTo()==null)return;
        // The last steps before the player stopped to type the command do not count.
        if(System.currentTimeMillis()-t.started<700&&e.getTo().getWorld()==t.origin.getWorld()){t.origin=e.getTo().clone();return;}
        if(movedAway(t.origin,e.getTo()))cancel(e.getPlayer(),true);}
    @EventHandler public void teleport(PlayerTeleportEvent e){Travel t=pending.get(e.getPlayer().getUniqueId());if(t!=null&&!t.arriving)cancel(e.getPlayer(),false);}
    @EventHandler public void quit(PlayerQuitEvent e){cancel(e.getPlayer(),false);saving.remove(e.getPlayer().getUniqueId());names.remove(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.HIGHEST) public void click(InventoryClickEvent e){if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;e.setCancelled(true);if(!(e.getWhoClicked() instanceof Player p)||!m.owner.equals(p.getUniqueId())||e.getClickedInventory()!=m.inv||!access(p)||!GuiInteractionPolicy.actionWithShift(e.getRawSlot(),m.inv.getSize(),e.getClick(),e.getCursor()==null||e.getCursor().getType().isAir()))return;Runnable action=m.actions.get(e.isShiftClick()?-e.getRawSlot():e.getRawSlot());if(action!=null)main(()->{if(access(p)&&p.getOpenInventory().getTopInventory()==m.inv)action.run();});}
    @EventHandler public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
    @Override public void close(){closed=true;for(Travel t:List.copyOf(pending.values()))cancel(t.player,false);saving.clear();}
}
