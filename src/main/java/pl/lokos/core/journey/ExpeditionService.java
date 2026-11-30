package pl.lokos.core.journey;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.abyss.AbyssManager;
import pl.lokos.core.combat.CombatManager;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.helpers.*;
import pl.lokos.core.security.GuiInteractionPolicy;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.*;

/** Physical routes in the managed Nether; no new arenas, world resets or escape teleports. */
public final class ExpeditionService implements Listener,AutoCloseable {
    private final JavaPlugin plugin;private final ExpeditionRepository repository;private final EconomyManager economy;
    private final SurvivalProgressService journey;private final AbyssManager abyss;private final CombatManager combat;private final Predicate<UUID> blocked;private final BooleanSupplier ready;
    private final Map<UUID,Expedition> active=new HashMap<>();private final Set<UUID> loaded=new HashSet<>(),loading=new HashSet<>(),busy=new HashSet<>(),paying=new HashSet<>();
    private final Map<UUID,Long> halted=new HashMap<>(),hit=new HashMap<>(),retry=new HashMap<>(),interrupted=new HashMap<>();private final Map<UUID,Channel> channels=new HashMap<>();
    private final ExpeditionEncounterQueue encounters=new ExpeditionEncounterQueue();
    private boolean closed,scanning;private long seconds,lastEncounterWarning;
    private record Channel(UUID run,int step,int elapsed,Location anchor){}
    private static final class Menu implements InventoryHolder{
        public String guideActivity(){return "visit_expedition";}final UUID owner;Inventory inventory;Menu(UUID id){owner=id;}public Inventory getInventory(){return inventory;}}
    public ExpeditionService(JavaPlugin plugin,DatabaseExecutor db,EconomyManager economy,SurvivalProgressService journey,AbyssManager abyss,CombatManager combat,Predicate<UUID> blocked,BooleanSupplier ready){this.plugin=plugin;repository=new ExpeditionRepository(db);this.economy=economy;this.journey=journey;this.abyss=abyss;this.combat=combat;this.blocked=blocked;this.ready=ready;}
    public CompletableFuture<Void> ready(){return repository.ready();}
    private boolean allowed(Player p){return !closed&&ready.getAsBoolean()&&p.isOnline()&&!blocked.test(p.getUniqueId());}
    private boolean calm(Player p){return allowed(p)&&!p.isDead()&&pl.lokos.core.security.GameplayAccess.allModes(p)&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis())&&System.currentTimeMillis()-hit.getOrDefault(p.getUniqueId(),0L)>=8000;}
    private void main(Runnable r){if(!closed&&plugin.isEnabled())try{Bukkit.getScheduler().runTask(plugin,()->{if(!closed)r.run();});}catch(org.bukkit.plugin.IllegalPluginAccessException ignored){}}
    private void remember(Player p,Expedition value){
        if(!allowed(p)||value==null||halted.containsKey(value.id())||interrupted.getOrDefault(p.getUniqueId(),0L)>value.started())return;
        Expedition old=active.get(p.getUniqueId());if(old==null||old.id().equals(value.id())&&value.revision()>=old.revision()||!old.id().equals(value.id())&&value.started()>old.started())active.put(p.getUniqueId(),value);
    }
    private void load(Player p){UUID id=p.getUniqueId();if(!allowed(p)||!loading.add(id))return;repository.active(id).whenComplete((value,error)->main(()->{
        loading.remove(id);if(error==null&&allowed(p)){loaded.add(id);remember(p,value);}
    }));}
    public void tick(){
        if(closed||!ready.getAsBoolean())return;seconds++;long now=System.currentTimeMillis();flushEncounters(now);
        if(seconds%15==0&&!scanning){scanning=true;repository.due(now).whenComplete((rows,error)->main(()->{
            scanning=false;if(error!=null){plugin.getLogger().warning("Wyprawy czekają na SQL: "+error);return;}for(var e:rows)pay(e);
        }));}
        for(Player p:Bukkit.getOnlinePlayers()){
            if(!allowed(p))continue;UUID id=p.getUniqueId();if(!loaded.contains(id)){load(p);continue;}
            Expedition e=active.get(id);if(e==null)continue;
            if(!e.running(now)){fail(p,"Upłynął czas");continue;}
            if(!abyss.inEventNether(p.getWorld())||!p.getWorld().getUID().equals(e.world())){fail(p,"Opuszczono Nether wyprawy");continue;}
            if(!calm(p)||busy.contains(id)||!p.isOnGround()){channels.remove(id);continue;}
            Location at=p.getLocation();boolean extraction=e.objectives()&&e.camp(p.getWorld().getUID(),at.getX(),at.getY(),at.getZ());
            boolean checkpoint=e.step()<3&&e.route().get(e.step()).contains(at.getX(),at.getZ());
            if(!extraction&&!checkpoint){channels.remove(id);continue;}
            Channel previous=channels.get(id);int step=extraction?3:e.step();
            if(previous==null||!previous.run.equals(e.id())||previous.step!=step||previous.anchor.distanceSquared(at)>2.25)previous=new Channel(e.id(),step,0,at.clone());
            Channel next=new Channel(e.id(),step,previous.elapsed+1,previous.anchor);channels.put(id,next);int required=extraction?10:5;
            pl.lokos.core.manager.ActionBarBridge.send(p,"&#B58AFF"+(extraction?"Ekstrakcja":"Badanie punktu")+": "+next.elapsed+"/"+required+" s • nie ruszaj się","expedition");
            if(next.elapsed<required)continue;channels.remove(id);if(!busy.add(id))continue;
            if(extraction){
                halted.put(e.id(),now);encounters.discard(e.id());repository.extract(e.id(),id,now).whenComplete((done,error)->main(()->{
                    busy.remove(id);if(error==null){active.remove(id);journey.refresh(p);if(allowed(p))Messages.success(p,"Ekstrakcja udana! 1 500 $ i esencja zostaną rozliczone automatycznie. /odbierz");}
                    else{halted.remove(e.id());loaded.remove(id);active.remove(id);if(allowed(p))Messages.error(p,"Nie zatwierdzono ekstrakcji. Wczytuję stan wyprawy.");}
                }));
            }else repository.checkpoint(e.id(),id,e.step(),now).whenComplete((updated,error)->main(()->{
                busy.remove(id);if(error==null){remember(p,updated);if(allowed(p))Messages.success(p,"Zbadano punkt "+updated.step()+"/3. Cele i trasa: /dzialka → Rozwój → Wyprawy.");}else{loaded.remove(id);active.remove(id);}
            }));
        }
        if(seconds%3600==0){halted.entrySet().removeIf(e->now-e.getValue()>3_600_000);hit.entrySet().removeIf(e->now-e.getValue()>60_000);retry.entrySet().removeIf(e->e.getValue()<now);interrupted.entrySet().removeIf(e->now-e.getValue()>3_600_000);}
    }
    private void start(Player p){
        UUID id=p.getUniqueId();Location camp=abyss.expeditionCamp();
        if(!calm(p)||camp==null||!loaded.contains(id)||loading.contains(id)||active.containsKey(id)||!busy.add(id))return;
        if(!abyss.inEventNether(p.getWorld())||p.getLocation().distanceSquared(camp)>16*16){busy.remove(id);Messages.error(p,"Rozpocznij wyprawę przy wejściu do Netheru Otchłani. W menu wybierz Podróż do obozu.");return;}
        long now=System.currentTimeMillis();var sites=new ArrayList<>(abyss.layout().zones());Collections.shuffle(sites);
        var route=sites.stream().limit(3).map(s->new Expedition.Point(s.name(),s.x(),s.z(),s.radius())).toList();
        Expedition run=new Expedition(UUID.randomUUID(),id,p.getName(),camp.getWorld().getUID(),camp.getX(),camp.getY(),camp.getZ(),route,0,0,"RUNNING",now,now+Expedition.DURATION,abyss.items().create("abyss_essence").serializeAsBytes(),0);
        economy.journeyTransaction(id,p.getName(),-Expedition.FEE,"journey:expedition:start:"+run.id(),repository.start(run)).whenComplete((result,error)->main(()->{
            busy.remove(id);if(error==null){if(interrupted.getOrDefault(id,0L)>run.started()){repository.fail(run.id(),id,"Przerwano podczas rozpoczynania");return;}remember(p,run);if(allowed(p))Messages.success(p,"Wyprawa rozpoczęta: 20 minut, trzy punkty, pięć potworów i powrót do obozu. Koszt 500 $. /dzialka → Rozwój");}
            else if(allowed(p)){
                Throwable cause=error;while(cause.getCause()!=null)cause=cause.getCause();
                Messages.error(p,cause instanceof pl.lokos.core.economy.IncomeBudget.LimitReachedException?cause.getMessage():"Nie rozpoczęto wyprawy. Sprawdź 500 $ i limit dwóch startów dziennie.");
            }
        }));
    }
    private void fail(Player p,String reason){
        UUID id=p.getUniqueId();if(!allowed(p)||!active.containsKey(id)&&loaded.contains(id)&&!loading.contains(id)&&!busy.contains(id))return;interrupted.put(id,System.currentTimeMillis());Expedition run=active.remove(id);channels.remove(id);if(run!=null){halted.put(run.id(),System.currentTimeMillis());encounters.discard(run.id());}
        (run==null?repository.failActive(id,reason):repository.fail(run.id(),id,reason)).whenComplete((done,error)->main(()->{
            if(error!=null){loaded.remove(id);if(run!=null)halted.remove(run.id());plugin.getLogger().warning("Nie zapisano przerwania wyprawy "+id+": "+error);}
            else if(run!=null&&allowed(p))Messages.info(p,"Wyprawa przerwana: "+reason+". Opłata za wejście przepada.");
        }));
    }
    private void pay(Expedition e){
        long now=System.currentTimeMillis();if(retry.getOrDefault(e.id(),0L)>now||!paying.add(e.id()))return;
        economy.journeyTransaction(e.player(),e.name(),Expedition.REWARD,"journey:expedition:reward:"+e.id(),repository.reward(e.id(),e.player(),now)).whenComplete((result,error)->main(()->{
            paying.remove(e.id());if(error!=null){retry.put(e.id(),System.currentTimeMillis()+300_000);return;}
            Player p=Bukkit.getPlayer(e.player());if(p!=null&&allowed(p)&&result.changed())Messages.success(p,"Wyprawa rozliczona: +1 500 $. Esencja Otchłani czeka w /odbierz.");
        }));
    }
    public void verified(UUID player,String source){
        Player p=Bukkit.getPlayer(player);if(p==null||!allowed(p)||!abyss.inEventNether(p.getWorld())||!pl.lokos.core.security.GameplayAccess.allModes(p))return;
        encounter(p,source,2);
    }
    private void encounter(Player p,String source,int points){
        Expedition e=active.get(p.getUniqueId());if(e==null||!e.running(System.currentTimeMillis())||halted.containsKey(e.id()))return;
        long now=System.currentTimeMillis();
        if(!encounters.offer(new ExpeditionEncounterQueue.Encounter(e.id(),p.getUniqueId(),source,points,e.expires()),now)){
            encounterWarning(now,"Kolejka punktów wyprawy jest pełna; sprawdź połączenie SQL.");return;
        }
        flushEncounters(now);
    }
    private void flushEncounters(long now){
        for(var attempt:encounters.drain(now)){
            var event=attempt.encounter();
            repository.encounter(event.run(),event.player(),event.source(),event.points(),now).whenComplete((updated,error)->main(()->{
                boolean again=ExpeditionEncounterQueue.retryable(error);long completed=System.currentTimeMillis();
                encounters.complete(attempt,again,completed);
                if(error==null){Player p=Bukkit.getPlayer(event.player());if(p!=null)remember(p,updated);}
                else if(again)encounterWarning(completed,"Punkty wypraw czekają na SQL; ponowię zaliczenie z tym samym ID zdarzenia.");
            }));
        }
    }
    private void encounterWarning(long now,String message){if(now-lastEncounterWarning>=60_000){lastEncounterWarning=now;plugin.getLogger().warning(message);}}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void kill(EntityDeathEvent event){
        if(!(event.getEntity() instanceof Monster mob)||mob.fromMobSpawner()||!mob.getEntitySpawnReason().name().equals("NATURAL"))return;
        Player p=mob.getKiller();if(p!=null&&allowed(p)&&pl.lokos.core.security.GameplayAccess.allModes(p)&&abyss.inEventNether(p.getWorld()))encounter(p,"mob:"+mob.getUniqueId(),1);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void damaged(EntityDamageEvent event){if(event.getFinalDamage()>0&&event.getEntity() instanceof Player p){hit.put(p.getUniqueId(),System.currentTimeMillis());channels.remove(p.getUniqueId());}}
    @EventHandler(priority=EventPriority.MONITOR)public void death(PlayerDeathEvent event){fail(event.getEntity(),"Śmierć");}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void teleport(PlayerTeleportEvent event){
        channels.remove(event.getPlayer().getUniqueId());
        if(event.getTo()!=null&&(!event.getFrom().getWorld().equals(event.getTo().getWorld())||Set.of(PlayerTeleportEvent.TeleportCause.COMMAND,PlayerTeleportEvent.TeleportCause.PLUGIN).contains(event.getCause())))fail(event.getPlayer(),"Teleportacja poza trasą");
    }
    @EventHandler public void quit(PlayerQuitEvent event){UUID id=event.getPlayer().getUniqueId();active.remove(id);loaded.remove(id);loading.remove(id);channels.remove(id);}
    private ActionConfirmation confirmations;
    public void setConfirmations(ActionConfirmation value){confirmations=Objects.requireNonNull(value);}
    private void confirm(Player p,String title,String cost,String result,Runnable action,Runnable back){
        if(confirmations==null){Messages.info(p,"Panel potwierdzenia jest jeszcze niedostępny.");return;}
        confirmations.open(p,title,cost,result,()->calm(p),action,back);
    }
    public void open(Player p){
        if(!allowed(p))return;if(!loaded.contains(p.getUniqueId())){load(p);Messages.info(p,"Wczytuję wyprawę. Otwórz panel ponownie za chwilę.");return;}
        Expedition e=active.get(p.getUniqueId());Menu m=new Menu(p.getUniqueId());Inventory inv=Bukkit.createInventory(m,54,Colors.guiTitle(GuiTheme.title("WYPRAWY OTCHŁANI")));m.inventory=inv;ProfileGuiStyle.fill(inv);
        inv.setItem(4,GuiTheme.button(Material.ECHO_SHARD,"&#B58AFFSzlak trzech pieczęci","&#BBC8D7Start przy wejściu do Netheru Otchłani.","&#BBC8D7Opłata 500 $ • 20 minut • maks. 2 starty dziennie.","&#BBC8D7Odwiedź 3 punkty i pokonaj 5 naturalnych potworów.","&#BBC8D7Elita zalicza 2 punkty walki. Wróć do obozu.","&#BBC8D7Badanie 5 s; ekstrakcja 10 s bez ruchu i obrażeń."));
        if(e==null)inv.setItem(22,GuiTheme.button(Material.LIME_DYE,"&#71DC93Rozpocznij • 500 $","&#BBC8D7Kliknij: przeczytaj ryzyko i potwierdź start."));
        else{
            for(int i=0;i<3;i++){var point=e.route().get(i);inv.setItem(20+i*2,GuiTheme.button(i<e.step()?Material.LIME_DYE:Material.MAP,"&#FFE47APunkt "+(i+1)+": "+point.name(),"&#BBC8D7X: "+point.x()+" • Z: "+point.z(),i<e.step()?"&#71DC93Zbadany.":i==e.step()?"&#FFE47AAktualny cel; stań spokojnie w strefie.":"&#BBC8D7Najpierw zbadaj wcześniejszy punkt."));}
            inv.setItem(31,GuiTheme.button(Material.CLOCK,"&#70D6E8Powrót do obozu","&#BBC8D7Czas: "+pl.lokos.core.abyss.AbyssManager.duration(e.expires()-System.currentTimeMillis()),"&#BBC8D7Walka: "+Math.min(5,e.kills())+"/5 • punkty "+e.step()+"/3","&#BBC8D7Obóz X: "+Math.round(e.campX())+" • Z: "+Math.round(e.campZ()),"&#BBC8D7Po spełnieniu celów: stań 10 s w promieniu 16 m."));
            inv.setItem(50,GuiTheme.action(Material.RED_DYE,"&#FF737FPrzerwij wyprawę","&#BBC8D7Opłata za wejście nie zostanie zwrócona."));
        }
        SystemPanels.explain(inv,"expedition",e==null?"Przygotuj ekwipunek i użyj Podróży do obozu. Dopiero tam potwierdź start.":e.step()<3?"Idź do aktualnego punktu trasy i stań spokojnie przez 5 sekund.":e.kills()<5?"Zdobądź brakujące punkty walki, następnie wróć do obozu.":"Wróć do obozu i stań tam przez 10 sekund bez ruchu i obrażeń.");
        inv.setItem(38,GuiTheme.button(Material.EMERALD,"&#71DC93Udana ekstrakcja: 1 500 $ + esencja","&#BBC8D7Zysk po opłacie: 1 000 $ z limitu aktywności.","&#BBC8D7Śmierć, teleport lub koniec czasu = brak nagrody.","&#BBC8D7Wylogowanie i restart nie zatrzymują zegara.","&#BBC8D7Nagroda jest rezerwowana przed pobraniem 500 $.","&#BBC8D7Brak puli: wyprawa nie startuje i nic nie płacisz."));
        inv.setItem(40,GuiTheme.action(Material.OBSIDIAN,"&#B58AFFPodróż do obozu","&#BBC8D7Użyj przed rozpoczęciem wyprawy."));
        inv.setItem(45,GuiTheme.action(Material.COMPASS,"&#70D6E8Rozwój działki"));inv.setItem(49,GuiTheme.action(Material.BARRIER,"&#FF737FZamknij"));p.openInventory(inv);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Menu m))return;event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player p)||!p.getUniqueId().equals(m.owner)||!allowed(p)||!GuiInteractionPolicy.action(event.getRawSlot(),54,event.getClick(),event.getCursor().getType().isAir()))return;
        int slot=event.getRawSlot();main(()->{if(allowed(p)&&p.getOpenInventory().getTopInventory()==m.inventory)activate(p,slot);});
    }
    private void activate(Player p,int slot){
        if(slot==49){p.closeInventory();return;}
        if(slot==45){journey.open(p);return;}
        if(slot==22&&active.get(p.getUniqueId())==null){confirm(p,"Rozpocznij wyprawę","500 $. Śmierć, teleport lub przekroczenie czasu oznacza utratę opłaty.","Po wykonaniu trasy i powrocie: 1 500 $ oraz esencja. Masz 20 minut.",()->start(p),()->open(p));return;}
        if(slot==50){confirm(p,"Przerwij wyprawę","Opłata 500 $ nie zostanie zwrócona.","Koniec bieżącej trasy bez nagrody.",()->fail(p,"Rezygnacja gracza"),()->open(p));return;}
        if(slot==40){if(active.containsKey(p.getUniqueId())){Messages.error(p,"Podczas wyprawy musisz wrócić do obozu fizycznie.");return;}confirm(p,"Podróż do obozu Otchłani","Zmieni się świat i miejsce pobytu. To nie rozpoczyna płatnej wyprawy.","Przygotuj ekwipunek i drogę powrotu. Wyprawę za 500 $ rozpoczynasz osobno.",()->{if(calm(p)){p.closeInventory();abyss.nether(p);}},()->open(p));}
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void drag(InventoryDragEvent event){if(event.getView().getTopInventory().getHolder() instanceof Menu)event.setCancelled(true);}
    public void close(){closed=true;encounters.clear();active.clear();loaded.clear();loading.clear();channels.clear();hit.clear();halted.clear();interrupted.clear();busy.clear();paying.clear();retry.clear();}
}
