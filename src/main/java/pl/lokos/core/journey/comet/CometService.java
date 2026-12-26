package pl.lokos.core.journey.comet;

import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.event.world.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;
import pl.lokos.core.combat.DamageContributionLedger;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.events.*;
import pl.lokos.core.gui.GuiSoundService;
import pl.lokos.core.helpers.*;
import pl.lokos.core.items.*;
import pl.lokos.core.journey.LivingWorldText;
import pl.lokos.core.manager.*;
import pl.lokos.core.notifications.*;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.security.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.*;

/** One campaign encounter, independent of both rotating event channels. Bukkit is presentation only. */
public final class CometService implements Listener,AutoCloseable {
    private static final NamespacedKey MARK=new NamespacedKey("core","comet_attempt"),CORE=new NamespacedKey("core","comet_core");
    private final JavaPlugin plugin;private final CometRepository repository;private final CometSettings settings;
    private final CometArena arena;private final EventManager events;private final BossBarHub bars;private final NotificationService notifications;
    private final SpecialItemService special;private final Predicate<Player> access;private final BooleanSupplier ready;private final UUID owner=UUID.randomUUID();
    private final ArrayDeque<CometRepository.Action> pending=new ArrayDeque<>();private final Set<UUID> claiming=new HashSet<>(),viewing=new HashSet<>(),barViewers=new HashSet<>();
    private final Map<UUID,Long> lastHit=new HashMap<>(),active=new HashMap<>(),hurt=new HashMap<>(),lastInteraction=new HashMap<>();
    private Predicate<Player> menuAccess=p->true;
    public void setMenuAccess(Predicate<Player> predicate){menuAccess=Objects.requireNonNull(predicate);}
    private boolean menuAllowed(Player p){return allowed(p)&&menuAccess.test(p);}
    private final Map<UUID,LivingEntity> minions=new HashMap<>();private final Map<UUID,CoreView> cores=new HashMap<>();private final Map<UUID,Channel> channels=new HashMap<>();
    private final Set<Chunk> tickets=new HashSet<>();private final ArrayDeque<Chunk> orphanScan=new ArrayDeque<>();
    private final Set<EntityDamageEvent> seen=Collections.newSetFromMap(new WeakHashMap<>());
    private final DamageContributionLedger damageLedger=new DamageContributionLedger();
    private record CoreView(CometRepository.Core core,Interaction hitbox,ItemDisplay display){}
    private record Channel(UUID core,Location anchor,long ends,long hurtAt){}
    private static final class Menu implements InventoryHolder {final UUID player;Inventory inventory;final Map<Integer,CometRepository.Reward> rewards=new HashMap<>();Menu(UUID p){player=p;}public Inventory getInventory(){return inventory;}}
    private record View(CometRepository.Encounter encounter,List<CometRepository.Reward> rewards){}
    private CometRepository.Encounter encounter;private LivingEntity boss;private BossBar bar;private Location center,warningAt;private boolean starfall;
    private long nextPoll,nextWrite,lastAck,nextAttack,warningEnds,nextWave,nextObjects,seconds,generation;private boolean polling,saving,objectLoading,closed,scanned;
    public CometService(JavaPlugin plugin,DatabaseExecutor db,CometSettings settings,RegionManager regions,PlotsManager plots,EventManager events,BossBarHub bars,NotificationService notifications,SpecialItemService special,Predicate<Player> access,BooleanSupplier ready){
        this.plugin=plugin;repository=new CometRepository(db);this.settings=settings;arena=new CometArena(regions,plots);this.events=events;this.bars=bars;this.notifications=notifications;this.special=special;this.access=access;this.ready=ready;
    }
    public CompletableFuture<Void> ready(){return repository.ready();}
    private boolean allowed(Player p){return !closed&&ready.getAsBoolean()&&p.isOnline()&&Bukkit.getPlayer(p.getUniqueId())==p&&access.test(p);}
    private boolean fighter(Player p){return allowed(p)&&!p.isDead()&&GameplayAccess.allModes(p)&&p.getGameMode()==GameMode.SURVIVAL&&arena.wilderness(p.getLocation())&&inside(p.getLocation());}
    private boolean inside(Location l){return center!=null&&l.getWorld()==center.getWorld()&&Math.abs(l.getY()-center.getY())<8&&l.distanceSquared(center)<=Math.pow(encounter.settings().arenaRadius()+2,2);}
    public boolean occupies(Location l){return encounter!=null&&center!=null&&l.getWorld()==center.getWorld()&&l.distanceSquared(center)<Math.pow(encounter.settings().arenaRadius()+40,2);}
    private boolean tagged(Entity e){return e!=null&&e.getPersistentDataContainer().has(MARK,PersistentDataType.STRING);}
    private boolean live(Entity e){return e!=null&&(boss!=null&&e.getUniqueId().equals(boss.getUniqueId())||minions.containsKey(e.getUniqueId())||cores.values().stream().anyMatch(v->v.hitbox().getUniqueId().equals(e.getUniqueId())||v.display().getUniqueId().equals(e.getUniqueId())));}
    private void tag(Entity e){e.getPersistentDataContainer().set(MARK,PersistentDataType.STRING,encounter.attempt().toString());e.setPersistent(false);}
    private void main(Runnable action){if(!closed&&plugin.isEnabled())try{Bukkit.getScheduler().runTask(plugin,()->{if(!closed)action.run();});}catch(org.bukkit.plugin.IllegalPluginAccessException ignored){}}
    private void announce(String title,String hint,String... lines){
        if(notifications==null){plugin.getLogger().info(title+": "+hint);return;}
        notifications.broadcast(NotificationPreferences.Category.EVENTY,viewer->{
            var card=pl.lokos.core.helpers.ChatCard.titled(title).icon(viewer,"[event]");
            for(String line:lines)card.line(line);
            return card.command("/eventy").build();
        },Colors.color("&#B58AFF"+hint));
    }
    public void tick(){
        if(closed||!ready.getAsBoolean())return;seconds++;long now=System.currentTimeMillis();
        if(!scanned){scanned=true;for(World w:Bukkit.getWorlds())orphanScan.addAll(Arrays.asList(w.getLoadedChunks()));}
        for(int i=0;i<8&&!orphanScan.isEmpty();i++){Chunk c=orphanScan.removeFirst();if(c.isLoaded())for(Entity e:c.getEntities())if(tagged(e)&&!live(e))e.remove();}
        if(!settings.enabled()){if(encounter!=null)pause("Finał wyłączony w konfiguracji");return;}
        if(encounter==null){if(now>=nextPoll&&!polling)poll(now);return;}
        if(seconds%5==0&&events.owner(EventType.LOWY).active()==EventType.LOWY){pause("Odłożono finał na czas Łowów");return;}
        if(!saving&&now>=nextWrite&&(!pending.isEmpty()||now-lastAck>=5000))flush(now);
        if(now-lastAck>10000){warningAt=null;return;} // resume with a fresh warning after SQL uncertainty
        if(seconds%5==0&&!arena.valid(center,encounter.settings())){pause("Zmiana ochrony, granicy lub podłoża areny");return;}
        if(boss==null||!boss.isValid()){pause("Brak encji prezentacji; wznowienie ze stanu SQL");return;}
        active.entrySet().removeIf(e->now-e.getValue()>30000);damageLedger.expire(now);lastHit.entrySet().removeIf(e->now-e.getValue()>30000);hurt.entrySet().removeIf(e->now-e.getValue()>60000);lastInteraction.entrySet().removeIf(e->now-e.getValue()>30000);
        updateBar();stabilize(now);moveBoss();
        minions.values().removeIf(m->{if(!m.isValid())return true;if(!inside(m.getLocation())||!arena.wilderness(m.getLocation())){m.remove();return true;}return false;});
        for(var v:new ArrayList<>(cores.values()))if(now>=v.core().expires()){v.hitbox().remove();v.display().remove();cores.remove(v.core().id());}
        if(warningAt!=null){ring(warningAt,attackRadius(),Particle.END_ROD);if(now>=warningEnds){pulse(warningAt);warningAt=null;nextAttack=now+interval()*1000L;}}
        else if(now>=nextAttack){var targets=nearby().stream().filter(p->active.containsKey(p.getUniqueId())).toList();starfall=encounter.phase()>=2&&seconds%2==0&&!targets.isEmpty();warningAt=starfall?targets.get(Math.floorMod((int)seconds,targets.size())).getLocation().clone():boss.getLocation().clone();warningEnds=now+encounter.settings().warningSeconds()*1000L;
            ring(warningAt,attackRadius(),Particle.END_ROD);
            for(Player p:nearby())Messages.info(p,(starfall?"Nadchodzi Gwiezdny Odłamek! ":"Strażnik ładuje falę! ")+"Opuść świetlisty krąg w ciągu "+encounter.settings().warningSeconds()+" s.");}
        if(encounter.phase()==2){if(now>=nextObjects&&!objectLoading)objects(now);if(now>=nextWave){spawnMinions();nextWave=now+30000;}}
    }
    private void poll(long now){polling=true;nextPoll=now+10000;repository.next(now).whenComplete((candidate,error)->main(()->{
        polling=false;if(error!=null){plugin.getLogger().warning("Finał czeka na SQL: "+error.getClass().getSimpleName());return;}if(candidate==null||encounter!=null||!settings.enabled())return;
        if(candidate.state().equals("ACTIVE")&&now-candidate.heartbeat()<candidate.settings().leaseSeconds()*1000L)return;
        if(events.owner(EventType.LOWY).active()==EventType.LOWY||events.elites().activeCount()>0){repository.defer(candidate.campaign(),now+settings.retrySeconds()*1000L,"Odłożono do zakończenia Łowów/Tytanów");return;}
        Location place=CometArena.location(candidate.spot());if(place==null||!arena.valid(place,candidate.settings()))place=arena.find(candidate.settings());
        if(place==null){repository.defer(candidate.campaign(),now+settings.retrySeconds()*1000L,"Brak bezpiecznej areny w załadowanych chunkach");nextPoll=now+settings.retrySeconds()*1000L;plugin.getLogger().warning("KOMETA: finał pozostaje odblokowany; brak bezpiecznego załadowanego terenu. Następna próba za "+settings.retrySeconds()+" s.");return;}
        Location target=place;polling=true;repository.start(candidate.campaign(),owner,CometArena.spot(target),System.currentTimeMillis()).whenComplete((value,failure)->main(()->{
            polling=false;if(failure!=null){plugin.getLogger().warning("Nie zarezerwowano finału: "+failure.getClass().getSimpleName());return;}if(value==null)return;
            encounter=value;center=target;if(!arena.valid(center,value.settings())){pause("Arena zmieniła się podczas zatwierdzania");return;}
            try{spawn();}catch(RuntimeException e){plugin.getLogger().warning("Nie utworzono Strażnika: "+e);pause("Błąd tworzenia prezentacji");return;}
            announce("Przebudzenie Komety","Strażnik Komety czeka: X "+center.getBlockX()+", Z "+center.getBlockZ(),"Strażnik czeka na odważnych.",
                    "Świat: &#FFE47A"+center.getWorld().getName()+"&#E8EEF6, X &#FFE47A"+center.getBlockX()+"&#E8EEF6, Z &#FFE47A"+center.getBlockZ());
        }));
    }));}
    private void spawn(){
        int r=encounter.settings().arenaRadius()+2;World w=center.getWorld();
        for(int x=(center.getBlockX()-r)>>4;x<=(center.getBlockX()+r)>>4;x++)for(int z=(center.getBlockZ()-r)>>4;z<=(center.getBlockZ()+r)>>4;z++){
            if(!w.isChunkLoaded(x,z))throw new IllegalStateException("Arena została wyładowana.");Chunk c=w.getChunkAt(x,z);for(Entity e:c.getEntities())if(tagged(e))e.remove();c.addPluginChunkTicket(plugin);tickets.add(c);
        }
        boss=w.spawn(center,WitherSkeleton.class,e->{tag(e);e.setAI(false);e.setCanPickupItems(false);e.setRemoveWhenFarAway(false);e.customName(Colors.color("&#B58AFF&lStrażnik Komety"));e.setCustomNameVisible(true);e.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);e.setHealth(100);e.getAttribute(Attribute.SCALE).setBaseValue(1.8);pl.lokos.core.events.MobHits.set(e,encounter.settings().attackDamage()+4);e.getEquipment().setItemInMainHand(new ItemStack(Material.NETHERITE_SWORD));e.getEquipment().setHelmet(new ItemStack(Material.NETHERITE_HELMET));e.getEquipment().setChestplate(new ItemStack(Material.NETHERITE_CHESTPLATE));e.getEquipment().setItemInMainHandDropChance(0);e.getEquipment().setHelmetDropChance(0);e.getEquipment().setChestplateDropChance(0);});
        bar=BossBar.bossBar(Colors.color("Strażnik Komety"),1,BossBar.Color.PURPLE,BossBar.Overlay.PROGRESS);lastAck=System.currentTimeMillis();nextAttack=lastAck+5000;nextObjects=lastAck;nextWave=lastAck+10000;nextWrite=0;
    }
    private void flush(long now){
        saving=true;List<CometRepository.Action> batch=pending.stream().limit(128).toList();var original=encounter;
        repository.frame(original.campaign(),owner,batch,now).whenComplete((frame,error)->main(()->{
            if(encounter!=original)return;saving=false;
            if(error!=null){nextWrite=System.currentTimeMillis()+5000;plugin.getLogger().warning("Finał zatrzymuje obrażenia do potwierdzenia SQL: "+error.getClass().getSimpleName());
                repository.get(original.campaign()).whenComplete((stored,readError)->main(()->{if(encounter==original&&readError==null&&(stored==null||!owner.equals(stored.owner()))){cleanup();encounter=null;nextPoll=System.currentTimeMillis()+10000;}}));return;}
            for(int i=0;i<batch.size();i++)pending.removeFirst();lastAck=System.currentTimeMillis();encounter=frame.encounter();
            for(var hit:frame.applied()){active.put(hit.player(),lastAck);damageLedger.hit(encounter.attempt(),hit.player(),hit.damage()/100d,Math.max(1,original.health()/100d),lastAck);}
            if(!encounter.state().equals("ACTIVE")){
                if(encounter.state().equals("DEFEATED")){damageLedger.finish(encounter.attempt(),null,lastAck);ring(center,7,Particle.FIREWORK);announce("Strażnik Komety pokonany","Strażnik Komety pokonany! /eventy","Najaktywniejsi dostają odznakę i pamiątkę.","Przedmiot odbierzesz przez &#9CF2FF/odbierz&#E8EEF6.");}
                else announce("Koniec Przebudzenia Komety","Przebudzenie Komety dobiegło końca","Kampania świata toczy się dalej.");cleanup();encounter=null;nextPoll=lastAck+10000;return;
            }
            if(encounter.phase()!=original.phase()){if(encounter.phase()!=2)clearCores();warningAt=null;nextAttack=lastAck+4000;for(Player p:nearby())Messages.info(p,"Faza "+encounter.phase()+": "+CometRules.phaseName(encounter.phase())+". "+(encounter.phase()==2?"Kliknij rdzeń prawym i pozostań nieruchomo przez "+encounter.settings().coreChannelSeconds()+" s, aby go ustabilizować.":encounter.phase()==3?"Strażnik przyspiesza — unikaj zapowiedzianych fal!":""));}
        }));
    }
    private List<Player> nearby(){return center.getWorld().getPlayers().stream().filter(this::fighter).limit(64).toList();}
    private int interval(){return encounter.phase()==1?encounter.settings().phaseOneInterval():encounter.phase()==2?encounter.settings().phaseTwoInterval():encounter.settings().phaseThreeInterval();}
    private int attackRadius(){return starfall?3:4+encounter.phase();}
    private void ring(Location at,int radius,Particle particle){for(int i=0;i<24;i++){double a=2*Math.PI*i/24;at.getWorld().spawnParticle(particle,at.clone().add(Math.cos(a)*radius,.15,Math.sin(a)*radius),1,0,0,0,0);}}
    private void pulse(Location at){for(Player p:nearby())if(p.getLocation().distanceSquared(at)<=attackRadius()*attackRadius()){
        double before=p.getHealth();p.damage(Math.min(16,encounter.settings().attackDamage()+encounter.phase()-1+(starfall?2:0)),boss);
        if(p.getHealth()<before){Vector push=p.getLocation().toVector().subtract(at.toVector());if(push.lengthSquared()>.01)p.setVelocity(push.normalize().multiply(.45).setY(.25));}
    }}
    private void moveBoss(){
        var target=nearby().stream().filter(p->active.containsKey(p.getUniqueId())).min(Comparator.comparingDouble(p->p.getLocation().distanceSquared(boss.getLocation()))).orElse(null);if(target==null)return;
        Location old=boss.getLocation();Vector direction=target.getLocation().toVector().subtract(old.toVector()).setY(0);if(direction.lengthSquared()<4)return;
        Location next=old.clone().add(direction.normalize().multiply(encounter.phase()==3?.9:.35));
        if(next.distanceSquared(center)>36||!arena.wilderness(next))return;int y=next.getWorld().getHighestBlockYAt(next.getBlockX(),next.getBlockZ(),HeightMap.MOTION_BLOCKING_NO_LEAVES)+1;
        if(Math.abs(y-center.getY())>1)return;next.setY(y);next.setDirection(direction);if(next.getBlock().isPassable()&&next.clone().add(0,2,0).getBlock().isPassable())boss.teleport(next);
    }
    private void spawnMinions(){
        if(active.isEmpty())return;int maximum=Math.min(encounter.settings().maxMinions(),2+active.size()/4);var targets=nearby();if(targets.isEmpty())return;
        while(minions.size()<maximum){Location at=center.clone().add((minions.size()%3-1)*2,0,3);if(!arena.wilderness(at))return;at.setY(at.getWorld().getHighestBlockYAt(at.getBlockX(),at.getBlockZ(),HeightMap.MOTION_BLOCKING_NO_LEAVES)+1);if(!at.getBlock().isPassable())return;
            Endermite mob=at.getWorld().spawn(at,Endermite.class,e->{tag(e);e.setCanPickupItems(false);e.setRemoveWhenFarAway(false);e.customName(Colors.color("&#B58AFFOdłamek Strażnika"));e.getAttribute(Attribute.MAX_HEALTH).setBaseValue(20);e.setHealth(20);pl.lokos.core.events.MobHits.set(e,3);e.setTarget(targets.getFirst());});minions.put(mob.getUniqueId(),mob);
        }
    }
    private void objects(long now){
        objectLoading=true;nextObjects=now+5000;List<UUID> requested=new ArrayList<>();for(int i=0;i<encounter.settings().maxObjects();i++)requested.add(UUID.randomUUID());String campaign=encounter.campaign();long requestGeneration=generation;
        repository.objects(campaign,owner,requested,now).whenComplete((rows,error)->main(()->{
            if(requestGeneration!=generation)return;objectLoading=false;if(error!=null||encounter==null||encounter.phase()!=2||!encounter.campaign().equals(campaign))return;Set<UUID> ids=new HashSet<>();for(var row:rows){ids.add(row.id());if(cores.containsKey(row.id()))continue;
                double angle=Math.floorMod(row.id().hashCode(),360)*Math.PI/180;Location at=center.clone().add(Math.cos(angle)*6,0,Math.sin(angle)*6);if(!arena.wilderness(at))continue;at.setY(at.getWorld().getHighestBlockYAt(at.getBlockX(),at.getBlockZ(),HeightMap.MOTION_BLOCKING_NO_LEAVES)+1.4);if(!at.getBlock().isPassable())continue;
                ItemDisplay display=at.getWorld().spawn(at,ItemDisplay.class,e->{tag(e);e.setItemStack(new ItemStack(Material.AMETHYST_BLOCK));e.setGlowing(true);});
                Interaction box=at.getWorld().spawn(at,Interaction.class,e->{tag(e);e.getPersistentDataContainer().set(CORE,PersistentDataType.STRING,row.id().toString());e.setResponsive(true);e.setInteractionWidth(1.6f);e.setInteractionHeight(1.8f);});cores.put(row.id(),new CoreView(row,box,display));
            }
            for(var view:new ArrayList<>(cores.values()))if(!ids.contains(view.core().id())){view.hitbox().remove();view.display().remove();cores.remove(view.core().id());}
        }));
    }
    private void stabilize(long now){for(var entry:new ArrayList<>(channels.entrySet())){
        Player p=Bukkit.getPlayer(entry.getKey());Channel c=entry.getValue();CoreView view=cores.get(c.core());
        if(p==null||!fighter(p)||view==null||!view.hitbox().isValid()||p.getLocation().distanceSquared(c.anchor())>.5||p.getLocation().distanceSquared(view.hitbox().getLocation())>16||hurt.getOrDefault(p.getUniqueId(),0L)>c.hurtAt()){channels.remove(entry.getKey());continue;}
        if(now>=c.ends()){queue(p,CometRepository.Kind.CORE,0,c.core());channels.remove(entry.getKey());Messages.info(p,"Rdzeń ustabilizowany! Za chwilę się zaliczy.");}
    }}
    private void queue(Player p,CometRepository.Kind kind,long damage,UUID object){queue(p,kind,damage,object,UUID.randomUUID());}
    private void queue(Player p,CometRepository.Kind kind,long damage,UUID object,UUID id){if(encounter!=null&&System.currentTimeMillis()-lastAck<=10000&&pending.size()<512)pending.addLast(new CometRepository.Action(id,p.getUniqueId(),p.getName(),kind,Math.clamp(damage,0L,8000L),object,System.currentTimeMillis()));}
    private Player attacker(Entity e){if(e instanceof Player p)return p;if(e instanceof Projectile p&&p.getShooter() instanceof Player owner)return owner;return null;}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void damage(EntityDamageEvent e){
        if(!tagged(e.getEntity()))return;
        if(boss==null||!e.getEntity().getUniqueId().equals(boss.getUniqueId())){if(!live(e.getEntity()))e.setCancelled(true);return;}
        boolean accepted=!e.isCancelled()&&seen.add(e);double amount=e.getFinalDamage();e.setCancelled(true);
        if(!accepted||!(e instanceof EntityDamageByEntityEvent hit)||!Double.isFinite(amount)||amount<=0)return;Player p=attacker(hit.getDamager());
        if(p==null||!fighter(p)||!arena.wilderness(boss.getLocation())||p.getLocation().distanceSquared(boss.getLocation())>40*40||EventWorkshopItems.marked(p.getInventory().getItemInMainHand())!=null)return;
        long now=System.currentTimeMillis();if(now-lastHit.getOrDefault(p.getUniqueId(),0L)<250)return;lastHit.put(p.getUniqueId(),now);UUID id=hit.getDamager() instanceof Projectile projectile?CometActionIds.projectile(encounter.attempt(),projectile.getUniqueId()):UUID.randomUUID();queue(p,CometRepository.Kind.HIT,Math.max(1,Math.min(8000,Math.round(amount*100))),null,id);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void playerHurt(EntityDamageEvent e){if(e.getEntity() instanceof Player p&&e.getFinalDamage()>0)hurt.put(p.getUniqueId(),System.currentTimeMillis());}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void outgoing(EntityDamageByEntityEvent e){
        Entity source=e.getDamager();if(source instanceof Projectile p&&p.getShooter() instanceof Entity shooter)source=shooter;
        if(tagged(source)&&(!live(source)||!arena.wilderness(source.getLocation())||!(e.getEntity() instanceof Player p)||!fighter(p)||System.currentTimeMillis()-lastAck>10000))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void interact(PlayerInteractEntityEvent e){
        if(!tagged(e.getRightClicked()))return;boolean accepted=!e.isCancelled();e.setCancelled(true);Player p=e.getPlayer();if(!accepted||e.getHand()!=EquipmentSlot.HAND||!fighter(p)||!arena.wilderness(e.getRightClicked().getLocation())||!p.getInventory().getItemInMainHand().getType().isAir()||p.getLocation().distanceSquared(e.getRightClicked().getLocation())>16)return;
        long clickAt=System.currentTimeMillis();if(clickAt-lastInteraction.getOrDefault(p.getUniqueId(),0L)<250)return;lastInteraction.put(p.getUniqueId(),clickAt);
        if(boss!=null&&e.getRightClicked().getUniqueId().equals(boss.getUniqueId())&&encounter.phase()==1&&warningAt!=null&&p.isSneaking()){queue(p,CometRepository.Kind.EXPOSE,0,null);Messages.info(p,"Trafienie w tarczę zaliczone! Każdemu liczy się jedno.");return;}
        String id=e.getRightClicked().getPersistentDataContainer().get(CORE,PersistentDataType.STRING);if(id==null||encounter.phase()!=2)return;UUID core=UUID.fromString(id);if(!cores.containsKey(core)||channels.containsKey(p.getUniqueId()))return;
        long now=System.currentTimeMillis();channels.put(p.getUniqueId(),new Channel(core,p.getLocation(),now+encounter.settings().coreChannelSeconds()*1000L,hurt.getOrDefault(p.getUniqueId(),0L)));Messages.info(p,"Stabilizacja: pozostań nieruchomo przez "+encounter.settings().coreChannelSeconds()+" s. Ruch lub obrażenia przerywają próbę.");
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void interactAt(PlayerInteractAtEntityEvent e){interact(e);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void target(EntityTargetLivingEntityEvent e){if(tagged(e.getEntity())&&(!live(e.getEntity())||!(e.getTarget() instanceof Player p)||!fighter(p)))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.LOWEST)public void death(EntityDeathEvent e){if(tagged(e.getEntity())){e.getDrops().clear();e.setDroppedExp(0);minions.remove(e.getEntity().getUniqueId());}}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void terrain(EntityChangeBlockEvent e){if(tagged(e.getEntity()))e.setCancelled(true);}
    @EventHandler public void entities(EntitiesLoadEvent e){for(Entity entity:e.getEntities())if(tagged(entity)&&!live(entity))entity.remove();}
    @EventHandler public void unload(WorldUnloadEvent e){if(center!=null&&e.getWorld()==center.getWorld())pause("Wyładowanie świata");}
    @EventHandler public void quit(PlayerQuitEvent e){channels.remove(e.getPlayer().getUniqueId());lastHit.remove(e.getPlayer().getUniqueId());viewing.remove(e.getPlayer().getUniqueId());bars.encounter(e.getPlayer().getUniqueId(),null);barViewers.remove(e.getPlayer().getUniqueId());}
    private void updateBar(){
        bar.name(Colors.color("&#B58AFFStrażnik Komety &#FFE47A"+(encounter.health()+99)/100+"/"+encounter.maximum()/100+" HP &#BBC8D7• "+encounter.phase()+". "+CometRules.phaseName(encounter.phase())));bar.progress((float)Math.clamp(encounter.health()/(double)encounter.maximum(),0,1));
        Set<UUID> next=new HashSet<>();for(Player p:nearby())if(active.containsKey(p.getUniqueId())||channels.containsKey(p.getUniqueId())){next.add(p.getUniqueId());bars.encounter(p.getUniqueId(),bar);}for(UUID id:new HashSet<>(barViewers))if(!next.contains(id))bars.encounter(id,null);barViewers.clear();barViewers.addAll(next);
    }
    private void pause(String reason){if(encounter==null)return;var old=encounter;cleanup();encounter=null;nextPoll=System.currentTimeMillis()+10000;repository.pause(old.campaign(),owner,System.currentTimeMillis(),reason).exceptionally(error->{plugin.getLogger().warning("Finał wznowi się po wygaśnięciu dzierżawy SQL: "+error.getClass().getSimpleName());return null;});}
    private void cleanup(){
        generation++;if(boss!=null)boss.remove();boss=null;for(var e:minions.values())e.remove();minions.clear();clearCores();pending.clear();active.clear();damageLedger.clear();warningAt=null;objectLoading=false;saving=false;lastInteraction.clear();
        for(UUID id:barViewers)bars.encounter(id,null);barViewers.clear();bar=null;for(Chunk c:tickets)c.removePluginChunkTicket(plugin);tickets.clear();
    }
    private void clearCores(){for(var v:cores.values()){v.hitbox().remove();v.display().remove();}cores.clear();channels.clear();}
    public void open(Player p){
        if(!menuAllowed(p)){if(allowed(p))Messages.info(p,"Najpierw skończ walkę.");return;}
        if(!viewing.add(p.getUniqueId()))return;Inventory previous=p.getOpenInventory().getTopInventory();
        repository.latest().thenCombine(repository.rewards(p.getUniqueId()),View::new).whenComplete((view,error)->main(()->{
            viewing.remove(p.getUniqueId());if(!menuAllowed(p)||p.getOpenInventory().getTopInventory()!=previous)return;if(error!=null){Messages.error(p,"Nie udało się wczytać finału. Spróbuj za chwilę.");return;}
            Menu menu=new Menu(p.getUniqueId());menu.inventory=Bukkit.createInventory(menu,54,Colors.guiTitle(GuiTheme.title("PRZEBUDZENIE KOMETY")));ProfileGuiStyle.frame(menu.inventory);var value=view.encounter();
            String status=!settings.enabled()?"czasowo wyłączony":value==null?"ukończ wszystkie trzy rozdziały kampanii":switch(value.state()){case "AVAILABLE"->"odblokowany • szukamy miejsca na walkę";case "PAUSED"->"wstrzymany • postęp zapisany";case "ACTIVE"->"walka w toku";case "DEFEATED"->"Strażnik pokonany";default->"czas spotkania minął";};
            List<String> lore=new ArrayList<>(List.of("&#BBC8D7Ostatnie spotkanie: "+status,"&#BBC8D7Pokonajcie razem Strażnika Komety.","&#BBC8D7Najpierw rozbijcie tarczę, potem rdzenie, na końcu bossa.","&#BBC8D7Uciekaj przed falami. Rdzenie klikaj pustą ręką.","&#BBC8D7Nagroda: odznaka i pamiątka."));
            if(value!=null){lore.add("&#BBC8D7Kampania nr "+value.campaign().substring(0,8));var s=value.settings();lore.add("&#BBC8D7Aby dostać nagrodę: min. "+s.qualificationDamage()+" obrażeń i "+s.minimumHits()+" trafienia");lore.add("&#BBC8D7lub 2 rdzenie + "+LivingWorldText.health(s.qualificationDamage()*25L)+" obrażeń i 1 trafienie.");lore.add("&#BBC8D7Ostatnia aktywność do "+s.qualificationSeconds()+" s przed zwycięstwem; także offline.");if(value.spot()!=null){var point=value.spot();World w=Bukkit.getWorld(point.world());lore.add("&#FFE47A"+(w==null?point.world():w.getName())+" X: "+(int)point.x()+" Y: "+(int)point.y()+" Z: "+(int)point.z());}lore.add("&#BBC8D7Pozostało: "+LivingWorldText.duration(value.remaining())+".");}
            menu.inventory.setItem(4,GuiTheme.button(Material.NETHER_STAR,"&#B58AFFStrażnik Komety",lore.toArray(String[]::new)));
            int slot=10;for(var reward:view.rewards()){if(slot%9==8)slot+=2;if(slot>=44)break;menu.inventory.setItem(slot,reward.claimed()?GuiTheme.button(Material.PAPER,"&#89E5B0"+reward.title(),"&#BBC8D7Pamiątka została przekazana do /odbierz.","&#BBC8D7Kampania: "+reward.campaign().substring(0,8)):GuiTheme.action(Material.AMETHYST_SHARD,"&#B58AFF"+reward.title(),"&#BBC8D7Odznaka zdobyta • kliknij po pamiątkę do /odbierz.","&#BBC8D7Odbiór raz na kampanię."));if(!reward.claimed())menu.rewards.put(slot,reward);slot++;}
            menu.inventory.setItem(45,GuiTheme.action(Material.COMPASS,"&#70D6E8Powrót do wydarzeń"));menu.inventory.setItem(49,GuiTheme.action(Material.BARRIER,"&#FF737FZamknij"));menu.inventory.setItem(53,GuiTheme.action(Material.CLOCK,"&#70D6E8Odśwież"));p.openInventory(menu.inventory);GuiSoundService.play(p,GuiSoundService.Cue.OPEN);
        }));
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Menu menu))return;e.setCancelled(true);if(!(e.getWhoClicked() instanceof Player p)||!menu.player.equals(p.getUniqueId())||!menuAllowed(p)||!GuiInteractionPolicy.action(e.getRawSlot(),54,e.getClick(),e.getCursor().getType().isAir()))return;int slot=e.getRawSlot();
        main(()->{if(!menuAllowed(p)||p.getOpenInventory().getTopInventory()!=menu.inventory)return;if(slot==45)events.openCalendar(p);else if(slot==49)p.closeInventory();else if(slot==53)open(p);else{
            var reward=menu.rewards.get(slot);if(reward==null||!claiming.add(p.getUniqueId()))return;byte[] payload=special.cometSouvenir(reward.campaign(),p.getUniqueId()).serializeAsBytes();
            repository.claim(p.getUniqueId(),p.getName(),reward.campaign(),payload,System.currentTimeMillis()).whenComplete((changed,error)->main(()->{claiming.remove(p.getUniqueId());if(!allowed(p))return;if(error!=null)Messages.error(p,"Nagroda jest bezpieczna. Spróbuj ponownie.");else {if(Boolean.TRUE.equals(changed))GuiSoundService.play(p,GuiSoundService.Cue.REWARD);Messages.info(p,changed?"Pieczęć Strażnika Komety czeka w /odbierz.":"Pamiątka tej kampanii została już odebrana.");}if(p.getOpenInventory().getTopInventory()==menu.inventory)open(p);}));
        }});
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
    @Override public void close(){if(closed)return;pause("Wyłączenie RawCore");closed=true;cleanup();orphanScan.clear();seen.clear();lastHit.clear();hurt.clear();claiming.clear();viewing.clear();}
}
