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
    private static final class Travel{final Player player;final Location origin;final Home home;BukkitTask task;int remaining=5;boolean arriving;Travel(Player player,Home home){this.player=player;this.home=home;origin=player.getLocation().clone();}}
    private static final class Menu implements InventoryHolder{final UUID owner;final Map<Integer,Runnable> actions=new HashMap<>();Inventory inv;Menu(UUID id){owner=id;}public Inventory getInventory(){return inv;}}
    public HomeService(JavaPlugin plugin,DatabaseExecutor db,RankManager ranks,RegionManager regions,PlotsManager plots,CombatManager combat,Predicate<Player> allowed){this.plugin=plugin;repository=new HomeRepository(db);this.ranks=ranks;this.regions=regions;this.plots=plots;this.combat=combat;this.allowed=allowed;}
    private boolean access(Player p){return !closed&&p.isOnline()&&!p.isDead()&&pl.lokos.core.security.GameplayAccess.allModes(p)&&allowed.test(p)&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis());}
    /** Homes allowed by the player's rank: Gracz 1, Premium 2, Premium Plus/Pro 3. */
    private int limit(Player p){return pl.lokos.core.premium.PremiumBenefits.tier(p,ranks).homes();}
    private boolean premium(Player p){return limit(p)>1;}
    private void main(Runnable r){if(!closed&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{if(!closed)r.run();});}
    private void error(Player p,Throwable error){if(error instanceof pl.lokos.core.premium.PremiumRequirement.Required required){required.requirement().tell(p);return;}if(p.isOnline())Messages.error(p,error instanceof IllegalArgumentException?error.getMessage():"Nie udało się odczytać lub zapisać domów. Spróbuj ponownie.");}
    private boolean permitted(Player p,Location at){
        if(at.getWorld()==null||at.getWorld().getEnvironment()!=World.Environment.NORMAL||!at.getWorld().getWorldBorder().isInside(at)||!locationAllowed.test(at))return false;
        var region=regions.at(at);if(region!=null&&!regions.canEnter(p,region))return false;
        // Personal homes cannot be used to bypass somebody else's plot boundary.
        var plot=plots.at(at);return plot==null||plot.memberOrOwner(p.getUniqueId());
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
        Location at=p.getLocation().clone();if(!permitted(p,at)){Messages.error(p,"Nie możesz ustawić domu w tym miejscu.");return;}
        if(!saving.add(p.getUniqueId()))return;boolean premium=premium(p);
        repository.save(p.getUniqueId(),name,at.getWorld().getUID(),at.getX(),at.getY(),at.getZ(),at.getYaw(),at.getPitch(),premium).whenComplete((homes,e)->main(()->{if(e==null)remember(p.getUniqueId(),homes);
            saving.remove(p.getUniqueId());if(e!=null){error(p,e.getCause()==null?e:e.getCause());return;}if(!p.isOnline())return;Messages.success(p,"Zapisano dom „"+name+"”. /dom • teleportacja.");homeSaved.accept(p);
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
        if(target==null||!permitted(p,target)){Messages.error(p,"Ten dom jest teraz niedostępny.");return;}
        cancel(p,false);p.closeInventory();Travel t=new Travel(p,h);t.remaining=travelSettings.teleportSeconds();pending.put(p.getUniqueId(),t);
        TeleportTitles.begin(p,"Dom • "+h.name(),t.remaining==0);
        t.task=Bukkit.getScheduler().runTaskTimer(plugin,()->{
            if(pending.get(p.getUniqueId())!=t)return;
            if(!access(p)||p.getWorld()!=t.origin.getWorld()||p.getLocation().distanceSquared(t.origin)>.3||h.slot()>limit(p)){cancel(p,true);return;}
            if(t.remaining--<=0){t.task.cancel();world.getChunkAtAsync(target.getBlockX()>>4,target.getBlockZ()>>4).whenComplete((chunk,e)->main(()->{
                if(pending.get(p.getUniqueId())!=t)return;
                if(e!=null||!access(p)||p.getWorld()!=t.origin.getWorld()||p.getLocation().distanceSquared(t.origin)>.3||h.slot()>limit(p)||!permitted(p,target)||!safe(target)){cancel(p,false);TeleportTitles.cancelled(p,"Dom jest niedostępny lub zmieniono pozycję");Messages.error(p,"Nie można bezpiecznie teleportować do domu. Ustaw punkt ponownie.");return;}
                t.arriving=true;pl.lokos.core.helpers.CrossWorldTeleport.prepare(p,target);p.teleportAsync(target).whenComplete((done,error)->main(()->{if(pending.remove(p.getUniqueId(),t)&&p.isOnline()){if(error==null&&Boolean.TRUE.equals(done)){TeleportTitles.success(p,"Dom",h.name());Messages.success(p,"Witaj w domu „"+h.name()+"”!");p.playSound(p.getLocation(),Sound.ENTITY_ENDERMAN_TELEPORT,SoundCategory.MASTER,.65f,1.2f);p.getWorld().spawnParticle(Particle.PORTAL,p.getLocation().add(0,1,0),28,.35,.6,.35,.08);}else {TeleportTitles.cancelled(p,"Teleportacja nie powiodła się");Messages.error(p,"Teleportacja do domu nie powiodła się.");}}}));
            }));return;}
            TeleportTitles.countdown(p,"Dom • "+h.name(),t.remaining+1);
            p.playSound(p.getLocation(),Sound.BLOCK_NOTE_BLOCK_HAT,SoundCategory.MASTER,.4f,1.2f);
        },0,20);
    }
    private boolean safe(Location at){
        Set<Material> danger=Set.of(Material.LAVA,Material.FIRE,Material.SOUL_FIRE,Material.CACTUS,Material.MAGMA_BLOCK,Material.CAMPFIRE,Material.SOUL_CAMPFIRE,Material.SWEET_BERRY_BUSH,Material.POWDER_SNOW);
        if(at.getY()<=at.getWorld().getMinHeight()||at.getY()>=at.getWorld().getMaxHeight()-1)return false;
        var feet=at.getBlock();var head=at.clone().add(0,1,0).getBlock();var floor=at.clone().add(0,-1,0).getBlock();
        return feet.isPassable()&&head.isPassable()&&!feet.isLiquid()&&!head.isLiquid()&&floor.getType().isSolid()&&!danger.contains(feet.getType())&&!danger.contains(head.getType())&&!danger.contains(floor.getType());
    }
    private void cancel(Player p,boolean notify){Travel t=pending.remove(p.getUniqueId());if(t!=null){if(t.task!=null)t.task.cancel();if(notify&&p.isOnline())TeleportTitles.cancelled(p,"Poruszyłeś się lub podróż przerwana");}}
    @EventHandler public void move(PlayerMoveEvent e){Travel t=pending.get(e.getPlayer().getUniqueId());if(t!=null&&!t.arriving&&e.getTo()!=null&&(e.getTo().getWorld()!=t.origin.getWorld()||e.getTo().distanceSquared(t.origin)>.3))cancel(e.getPlayer(),true);}
    @EventHandler public void teleport(PlayerTeleportEvent e){Travel t=pending.get(e.getPlayer().getUniqueId());if(t!=null&&!t.arriving)cancel(e.getPlayer(),false);}
    @EventHandler public void quit(PlayerQuitEvent e){cancel(e.getPlayer(),false);saving.remove(e.getPlayer().getUniqueId());names.remove(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.HIGHEST) public void click(InventoryClickEvent e){if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;e.setCancelled(true);if(!(e.getWhoClicked() instanceof Player p)||!m.owner.equals(p.getUniqueId())||e.getClickedInventory()!=m.inv||!access(p)||!GuiInteractionPolicy.actionWithShift(e.getRawSlot(),m.inv.getSize(),e.getClick(),e.getCursor()==null||e.getCursor().getType().isAir()))return;Runnable action=m.actions.get(e.isShiftClick()?-e.getRawSlot():e.getRawSlot());if(action!=null)main(()->{if(access(p)&&p.getOpenInventory().getTopInventory()==m.inv)action.run();});}
    @EventHandler public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
    @Override public void close(){closed=true;for(Travel t:List.copyOf(pending.values()))cancel(t.player,false);saving.clear();}
}
