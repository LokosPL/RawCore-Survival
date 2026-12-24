package pl.lokos.core.quests;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.Skull;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.gui.CoreSounds;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RegionManager;
import pl.lokos.core.npc.NpcKind;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.region.RegionFlag;
import pl.lokos.core.database.DatabaseExecutor;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Physical player heads, not Player entities. SQL is the one authority for placement and returns. */
public final class QuestTrophyService implements Listener,AutoCloseable {
    private final JavaPlugin plugin;private final QuestTrophyRepository repository;
    private final PlotsManager plots;private final RegionManager regions;private final QuestService quests;
    private final BooleanSupplier operational;private final BukkitTask task;
    private final Map<String,QuestTrophyRepository.Placed> placed=new LinkedHashMap<>();
    private final Map<String,TextDisplay> labels=new HashMap<>();
    private final Map<String,Set<UUID>> viewers=new HashMap<>();
    private final Set<String> busy=new HashSet<>(),pendingLocations=new HashSet<>();
    private final Map<UUID,Long> clickAt=new HashMap<>();
    private boolean ready,loading,closed;private long retryAt;private int cursor,ticks;
    private long visualErrorAt;

    public QuestTrophyService(JavaPlugin plugin,DatabaseExecutor db,PlotsManager plots,RegionManager regions,
                              QuestService quests,BooleanSupplier operational){
        this.plugin=Objects.requireNonNull(plugin);repository=new QuestTrophyRepository(db);
        this.plots=Objects.requireNonNull(plots);this.regions=Objects.requireNonNull(regions);
        this.quests=Objects.requireNonNull(quests);this.operational=Objects.requireNonNull(operational);
        task=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,20,10);
    }
    private void main(Runnable action){if(closed||!plugin.isEnabled())return;
        try{Bukkit.getScheduler().runTask(plugin,()->{if(!closed)action.run();});}catch(org.bukkit.plugin.IllegalPluginAccessException stopping){/* shutdown */}}
    private static String location(Block b){return b.getWorld().getUID()+":"+b.getX()+":"+b.getY()+":"+b.getZ();}
    private QuestTrophyRepository.Placed row(Block b){return placed.get(location(b));}
    private boolean stamped(Block b,QuestTrophyRepository.Placed row){
        if(!(b.getState() instanceof Skull skull))return false;
        var p=skull.getPersistentDataContainer();return row.nonce().toString().equals(p.get(QuestTrophyItems.NONCE,PersistentDataType.STRING))
                &&row.owner().toString().equals(p.get(QuestTrophyItems.OWNER,PersistentDataType.STRING))
                &&row.patron().id().equals(p.get(QuestTrophyItems.PATRON,PersistentDataType.STRING));
    }
    private boolean managed(Block b){return row(b)!=null||pendingLocations.contains(location(b));}
    private boolean usable(Player p,QuestTrophyRepository.Placed row){
        if(!ready||!row.materialized()||busy.contains(row.identity())||!operational.getAsBoolean()||!quests.localNpcAvailable(p)||!p.getWorld().getUID().equals(row.world())
                ||!QuestTrophyPolicy.use(plots.state(),row,p.getUniqueId(),System.currentTimeMillis()))return false;
        double dx=p.getX()-(row.x()+.5),dy=p.getY()-(row.y()+.5),dz=p.getZ()-(row.z()+.5);
        if(dx*dx+dy*dy+dz*dz>36||!p.getWorld().isChunkLoaded(row.x()>>4,row.z()>>4))return false;
        return stamped(p.getWorld().getBlockAt(row.x(),row.y(),row.z()),row);
    }
    public boolean nearby(Player p,QuestCatalog.Patron patron){
        if(closed||p==null||!ready)return false;
        for(var row:placed.values())if(row.patron()==patron&&usable(p,row))return true;return false;
    }
    private void tick(){
        if(closed||!operational.getAsBoolean())return;ticks++;
        if(!ready){
            if(loading||System.currentTimeMillis()<retryAt)return;loading=true;
            repository.load().whenComplete((rows,error)->main(()->{
                loading=false;if(error!=null){retryAt=System.currentTimeMillis()+15_000;plugin.getLogger().warning("Nie odczytano trofeów NPC; ponowię odczyt.");return;}
                placed.clear();for(var row:rows)placed.put(row.location(),row);ready=true;plots.synchronizeTrophyPoints(repository);
            }));return;
        }
        List<QuestTrophyRepository.Placed> rows=new ArrayList<>(placed.values());
        for(int n=0;n<12&&!rows.isEmpty();n++){
            var row=rows.get(Math.floorMod(cursor++,rows.size()));if(busy.contains(row.identity()))continue;
            if(row.materialized()&&!QuestTrophyPolicy.validPlot(plots.state(),row,System.currentTimeMillis())){withdraw(row);continue;}
            World w=Bukkit.getWorld(row.world());if(w==null||!w.isChunkLoaded(row.x()>>4,row.z()>>4)){clearLabel(row);continue;}
            Block b=w.getBlockAt(row.x(),row.y(),row.z());
            if(!stamped(b,row)){
                if(row.materialized()){withdraw(row);continue;}
                // A reservation may outlive shutdown before the vanilla item was consumed. Do not mint a refund.
                if(busy.add(row.identity()))repository.cancel(row,System.currentTimeMillis()).whenComplete((done,error)->main(()->{
                    busy.remove(row.identity());if(error==null){placed.remove(row.location(),row);clearLabel(row);}
                }));continue;
            }
            if(!row.materialized()){activate(row);continue;}
            try{label(row,b);}catch(RuntimeException visual){
                if(System.currentTimeMillis()-visualErrorAt>30_000){visualErrorAt=System.currentTimeMillis();plugin.getLogger().warning("Hologram trofeum niedostępny; zostanie ponowiony.");}
            }
        }
        if(ticks%120==0)clickAt.keySet().removeIf(id->Bukkit.getPlayer(id)==null);
        if(ticks%60==0)plots.synchronizeTrophyPoints(repository);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void place(BlockPlaceEvent event){
        var identity=QuestTrophyItems.identity(event.getItemInHand());if(identity==null)return;
        event.setCancelled(true);Player player=event.getPlayer();
        if(!ready||!operational.getAsBoolean()){Messages.info(player,"Trofea NPC jeszcze się wczytują. Spróbuj za chwilę.");return;}
        if(!quests.canAct(player)||!identity.owner().equals(player.getUniqueId())){Messages.error(player,"To osobiste trofeum jego właściciela.");return;}
        Block b=event.getBlockPlaced();var plot=plots.at(b.getLocation());
        if(b.getType()!=Material.PLAYER_HEAD&&b.getType()!=Material.PLAYER_WALL_HEAD)return;
        if(plot==null||regions.protectedLocation(player,b.getLocation(),RegionFlag.BUILD)){Messages.error(player,"Postaw trofeum wewnątrz działki swojej ekipy.");return;}
        var desired=new QuestTrophyRepository.Placed(identity.owner(),identity.patron(),player.getName(),b.getWorld().getUID(),b.getX(),b.getY(),b.getZ(),plot.id(),UUID.randomUUID());
        if(!QuestTrophyPolicy.place(plots.state(),desired,System.currentTimeMillis())){Messages.error(player,"Potrzebujesz członkostwa i prawa budowania na tej działce.");return;}
        if(!busy.add(desired.identity()))return;
        if(!pendingLocations.add(desired.location())){busy.remove(desired.identity());return;}
        BlockData original=event.getBlockReplacedState().getBlockData().clone(),head=event.getBlockPlaced().getBlockData().clone();
        ItemStack expected=event.getItemInHand().clone();EquipmentSlot hand=event.getHand();
        repository.reserve(desired,System.currentTimeMillis()).whenComplete((reserved,error)->main(()->{
            if(error!=null){busy.remove(desired.identity());pendingLocations.remove(desired.location());if(player.isOnline())Messages.error(player,reason(error));return;}
            boolean consumed=false;
            try{
                ItemStack held=player.getInventory().getItem(hand);
                if(!player.isOnline()||Bukkit.getPlayer(player.getUniqueId())!=player||!quests.canAct(player)
                        ||!b.getWorld().isChunkLoaded(b.getX()>>4,b.getZ()>>4)||!b.getBlockData().equals(original)
                        ||held==null||held.getAmount()<1||!held.isSimilar(expected)
                        ||!QuestTrophyPolicy.place(plots.state(),reserved,System.currentTimeMillis())
                        ||regions.protectedLocation(player,b.getLocation(),RegionFlag.BUILD))throw new IllegalStateException("Miejsce lub przedmiot zmieniły się. Postaw trofeum ponownie.");
                held.setAmount(held.getAmount()-1);player.getInventory().setItem(hand,held);consumed=true;
                b.setBlockData(head,false);Skull skull=(Skull)b.getState();skull.setPlayerProfile(QuestTrophyItems.profile(reserved.patron()));
                var data=skull.getPersistentDataContainer();data.set(QuestTrophyItems.OWNER,PersistentDataType.STRING,reserved.owner().toString());
                data.set(QuestTrophyItems.PATRON,PersistentDataType.STRING,reserved.patron().id());data.set(QuestTrophyItems.NONCE,PersistentDataType.STRING,reserved.nonce().toString());
                if(!skull.update(true,false))throw new IllegalStateException("Nie ustawiono główki NPC");
                placed.put(reserved.location(),reserved);
            }catch(RuntimeException failed){
                placed.remove(reserved.location(),reserved);clearLabel(reserved);
                if(consumed){ItemStack restore=player.getInventory().getItem(hand);if(restore==null||restore.getType().isAir()){restore=expected.clone();restore.setAmount(1);}else restore.setAmount(restore.getAmount()+1);player.getInventory().setItem(hand,restore);b.setBlockData(original,false);}
                repository.cancel(reserved,System.currentTimeMillis());if(player.isOnline())Messages.error(player,reason(failed));
            }finally{busy.remove(desired.identity());pendingLocations.remove(desired.location());}
            if(placed.get(reserved.location())==reserved){
                activate(reserved);CoreSounds.play(player,CoreSounds.GUI_OPEN,.3f,1f);
                Messages.success(player,"Postawiono trofeum NPC. PPM otwiera zlecenia dla ekipy działki.");
            }
        }));
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)
    public void interact(PlayerInteractEvent event){
        if(event.getClickedBlock()==null)return;var row=row(event.getClickedBlock());if(row==null)return;
        event.setCancelled(true);if(event.getHand()!=EquipmentSlot.HAND||event.getAction()!=org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK)return;
        Player player=event.getPlayer();long now=System.currentTimeMillis();
        if(now-clickAt.getOrDefault(player.getUniqueId(),0L)<350||busy.contains(row.identity()))return;
        clickAt.put(player.getUniqueId(),now);
        if(!usable(player,row)){Messages.info(player,"Ten NPC służy członkom działki. Podejdź bliżej i zakończ bieżącą operację.");return;}
        quests.npc(player,NpcKind.parse(row.patron().id()));
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)
    public void breakHead(BlockBreakEvent event){
        var row=row(event.getBlock());if(row==null){if(pendingLocations.contains(location(event.getBlock())))event.setCancelled(true);return;}
        event.setCancelled(true);event.setDropItems(false);event.setExpToDrop(0);
        if(!operational.getAsBoolean()||!quests.canAct(event.getPlayer()))return;
        if(!QuestTrophyPolicy.take(plots.state(),row,event.getPlayer().getUniqueId())
                ||regions.protectedLocation(event.getPlayer(),event.getBlock().getLocation(),RegionFlag.BREAK)){Messages.error(event.getPlayer(),"Trofeum zabiera właściciel lub zarządca działki.");return;}
        withdraw(row);
    }
    private void withdraw(QuestTrophyRepository.Placed row){
        if(!row.materialized()){activate(row);return;}
        if(!busy.add(row.identity()))return;
        byte[] item=QuestTrophyItems.create(row.patron(),row.name(),row.owner()).serializeAsBytes();
        plots.confirmTrophyChange(repository,row,item).whenComplete((returned,error)->main(()->{
            busy.remove(row.identity());if(error!=null){plugin.getLogger().warning("Nie zwrócono trofeum NPC: "+row.identity());return;}
            World w=Bukkit.getWorld(row.world());if(w!=null&&w.isChunkLoaded(row.x()>>4,row.z()>>4)){
                Block b=w.getBlockAt(row.x(),row.y(),row.z());if(stamped(b,row))b.setType(Material.AIR,false);
            }
            placed.remove(row.location(),row);clearLabel(row);Player owner=Bukkit.getPlayer(row.owner());
            if(Boolean.TRUE.equals(returned)&&owner!=null)Messages.info(owner,"Trofeum "+row.patron().title()+" wróciło do /odbierz.");
        }));
    }
    private void activate(QuestTrophyRepository.Placed row){
        if(!busy.add(row.identity()))return;
        plots.confirmTrophyChange(repository,row,null).whenComplete((active,error)->main(()->{
            busy.remove(row.identity());
            if(error!=null)return; // Tick retries the durable reservation; never issues a new item here.
            if(Boolean.TRUE.equals(active)&&placed.get(row.location())==row)placed.put(row.location(),row.withMaterialized());
        }));
    }
    private void label(QuestTrophyRepository.Placed row,Block block){
        TextDisplay label=labels.get(row.identity());
        if(label==null||!label.isValid()){
            label=block.getWorld().spawn(block.getLocation().add(.5,1.15,.5),TextDisplay.class,d->{
                d.setPersistent(false);d.setDefaultBackground(false);d.setBackgroundColor(org.bukkit.Color.fromARGB(0,0,0,0));d.setVisibleByDefault(false);d.setGravity(false);d.setInvulnerable(true);
                d.setBillboard(Display.Billboard.CENTER);d.setSeeThrough(false);d.setShadowed(true);d.setLineWidth(260);
                d.setBrightness(new Display.Brightness(15,15));d.setViewRange(1f);
                d.text(Colors.color("&#FFE47AMISTRZ • "+row.patron().title().toUpperCase(java.util.Locale.ROOT)+
                        "\n&#BBC8D7Trofeum &8: &#89E5B0"+row.name()+"\n&#FFE47A"+pl.lokos.core.plots.PlotTrophyScores.POINTS_PER_PATRON+" pkt działki &#687A8C• &#BBC8D7unikalny patron"+
                        "\n&#89E5B0PPM &#687A8C• &#BBC8D7Zlecenia dla ekipy"));
            });labels.put(row.identity(),label);
        }
        Set<UUID> seen=viewers.computeIfAbsent(row.identity(),id->new HashSet<>()),current=new HashSet<>();
        for(Player p:block.getWorld().getPlayers())if(quests.localNpcAvailable(p)&&p.getLocation().distanceSquared(block.getLocation())<=144){
            current.add(p.getUniqueId());if(seen.add(p.getUniqueId()))p.showEntity(plugin,label);
        }
        for(UUID id:new HashSet<>(seen))if(!current.contains(id)){Player p=Bukkit.getPlayer(id);if(p!=null)p.hideEntity(plugin,label);seen.remove(id);}
    }
    private void clearLabel(QuestTrophyRepository.Placed row){TextDisplay old=labels.remove(row.identity());if(old!=null&&old.isValid())old.remove();viewers.remove(row.identity());}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void explode(EntityExplodeEvent e){e.blockList().removeIf(this::managed);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void explode(BlockExplodeEvent e){e.blockList().removeIf(this::managed);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void burn(BlockBurnEvent e){if(managed(e.getBlock()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void physics(BlockPhysicsEvent e){if(managed(e.getBlock()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void flow(BlockFromToEvent e){if(managed(e.getToBlock()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void piston(BlockPistonExtendEvent e){if(e.getBlocks().stream().anyMatch(this::managed))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void piston(BlockPistonRetractEvent e){if(e.getBlocks().stream().anyMatch(this::managed))e.setCancelled(true);}
    @EventHandler public void chunk(ChunkLoadEvent event){
        if(!ready)return;for(var state:event.getChunk().getTileEntities())if(state instanceof Skull skull){
            var nonce=skull.getPersistentDataContainer().get(QuestTrophyItems.NONCE,PersistentDataType.STRING);
            if(nonce!=null&&row(skull.getBlock())==null&&!pendingLocations.contains(location(skull.getBlock())))skull.getBlock().setType(Material.AIR,false);
        }
    }
    @EventHandler public void quit(org.bukkit.event.player.PlayerQuitEvent event){
        UUID id=event.getPlayer().getUniqueId();for(var seen:viewers.values())seen.remove(id);clickAt.remove(id);
    }
    private static String reason(Throwable error){while(error.getCause()!=null)error=error.getCause();return error.getMessage()==null?"Operacja trofeum nie powiodła się.":error.getMessage();}
    @Override public void close(){closed=true;task.cancel();for(var label:labels.values())if(label.isValid())label.remove();labels.clear();viewers.clear();quests.setLocalPatrons((p,patron)->false);}
}
