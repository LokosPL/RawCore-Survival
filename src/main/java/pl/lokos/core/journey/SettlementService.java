package pl.lokos.core.journey;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.combat.CombatManager;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.helpers.*;
import pl.lokos.core.plots.*;
import pl.lokos.core.security.GuiInteractionPolicy;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.*;

public final class SettlementService implements Listener,AutoCloseable {
    private final JavaPlugin plugin;private final SettlementRepository repository;private final CaravanRepository caravans;
    private final EconomyManager economy;private final SurvivalProgressService journey;private final PlotsManager plots;private final CombatManager combat;private final Predicate<UUID> blocked;private final BooleanSupplier ready;
    private final Map<String,Settlement> cache=new HashMap<>();private final Set<String> loadingPlots=new HashSet<>(),loadedPlots=new HashSet<>();
    private final Map<UUID,Caravan> active=new HashMap<>();private final Set<UUID> loaded=new HashSet<>(),loading=new HashSet<>(),busy=new HashSet<>(),paying=new HashSet<>();
    private final Map<UUID,Long> halted=new HashMap<>(),hit=new HashMap<>(),interrupted=new HashMap<>();private final Map<UUID,Channel> channels=new HashMap<>();private boolean closed,scanning;private long seconds;
    private record Channel(UUID run,String stage,int elapsed,Location anchor){}
    private static final class Menu implements InventoryHolder{
        public String guideActivity(){return "visit_settlement";}final UUID owner;final String plot;Inventory inventory;Menu(UUID owner,String plot){this.owner=owner;this.plot=plot;}public Inventory getInventory(){return inventory;}}
    public SettlementService(JavaPlugin plugin,DatabaseExecutor db,EconomyManager economy,SurvivalProgressService journey,PlotsManager plots,CombatManager combat,Predicate<UUID> blocked,BooleanSupplier ready){this.plugin=plugin;repository=new SettlementRepository(db);caravans=new CaravanRepository(db);this.economy=economy;this.journey=journey;this.plots=plots;this.combat=combat;this.blocked=blocked;this.ready=ready;}
    public CompletableFuture<Void> ready(){return CompletableFuture.allOf(repository.ready(),caravans.ready());}
    public int energy(String plot,int base){Settlement s=cache.get(plot);return s==null?base:s.energy(base);}
    private boolean allowed(Player p){return !closed&&ready.getAsBoolean()&&p.isOnline()&&!blocked.test(p.getUniqueId());}
    private boolean calm(Player p){return allowed(p)&&!p.isDead()&&pl.lokos.core.security.GameplayAccess.allModes(p)&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis())&&System.currentTimeMillis()-hit.getOrDefault(p.getUniqueId(),0L)>=8000;}
    private void main(Runnable r){if(!closed&&plugin.isEnabled())try{Bukkit.getScheduler().runTask(plugin,()->{if(!closed)r.run();});}catch(org.bukkit.plugin.IllegalPluginAccessException ignored){}}
    private void loadPlot(String plot){if(!loadingPlots.add(plot))return;repository.load(plot).whenComplete((value,error)->main(()->{
        loadingPlots.remove(plot);if(error==null){loadedPlots.add(plot);if(value==null)cache.remove(plot);else cache.put(plot,value);}
    }));}
    private void remember(Player p,Caravan v){
        if(!allowed(p)||v==null||!v.running()||halted.containsKey(v.id())||interrupted.getOrDefault(p.getUniqueId(),0L)>v.started())return;
        Caravan old=active.get(p.getUniqueId());if(old==null||!old.id().equals(v.id())&&v.started()>old.started()||old.id().equals(v.id())&&(old.state().equals(v.state())||v.state().equals("RETURN")))active.put(p.getUniqueId(),v);
    }
    private void load(Player p){UUID id=p.getUniqueId();if(!allowed(p)||!loading.add(id))return;caravans.active(id).whenComplete((v,error)->main(()->{loading.remove(id);if(error==null&&allowed(p)){loaded.add(id);remember(p,v);}}));}
    public void tick(){
        if(closed||!ready.getAsBoolean())return;seconds++;long now=System.currentTimeMillis();
        if(seconds%15==0&&!scanning){scanning=true;caravans.due(now).whenComplete((rows,error)->main(()->{scanning=false;if(error!=null){plugin.getLogger().warning("Dostawy czekają na SQL: "+error);return;}for(var v:rows)pay(v);}));}
        Set<String> onlinePlots=new HashSet<>();
        for(Player p:Bukkit.getOnlinePlayers()){
            if(!allowed(p))continue;var plot=plots.memberPlot(p);if(plot!=null&&onlinePlots.add(plot.id())&&(!loadedPlots.contains(plot.id())||seconds%15==0))loadPlot(plot.id());
            UUID id=p.getUniqueId();if(!loaded.contains(id)){load(p);continue;}Caravan v=active.get(id);if(v==null)continue;
            var home=plots.state().plots().get(v.plot());
            if(now>=v.expires()||home==null||!home.memberOrOwner(id)||!p.getWorld().getUID().equals(v.world())){fail(p,"Czas, zmiana świata lub członkostwa");continue;}
            if(!calm(p)||busy.contains(id)||!p.isOnGround()){channels.remove(id);continue;}Location at=p.getLocation();
            if(!v.at(p.getWorld().getUID(),at.getX(),at.getY(),at.getZ())){channels.remove(id);continue;}
            Channel previous=channels.get(id);if(previous==null||!previous.run.equals(v.id())||!previous.stage.equals(v.state())||previous.anchor.distanceSquared(at)>2.25)previous=new Channel(v.id(),v.state(),0,at.clone());
            Channel next=new Channel(v.id(),v.state(),previous.elapsed+1,previous.anchor);channels.put(id,next);
            pl.lokos.core.manager.ActionBarBridge.send(p,"&#FFE47A"+(v.state().equals("OUTBOUND")?"Przekazanie zapasów":"Powrót do osady")+": "+next.elapsed+"/"+v.channel()+" s • nie ruszaj się","caravan");
            if(next.elapsed<v.channel()||!busy.add(id))continue;channels.remove(id);
            caravans.advance(v.id(),id,v.state(),now).whenComplete((updated,error)->main(()->{
                busy.remove(id);if(error!=null){active.remove(id);loaded.remove(id);return;}
                if(updated.state().equals("ARRIVED")){halted.put(v.id(),System.currentTimeMillis());active.remove(id);if(allowed(p))Messages.success(p,"Dostawa zakończona. Wynagrodzenie ze skarbca osady rozliczy się automatycznie.");}
                else{remember(p,updated);if(allowed(p))Messages.success(p,"Zapasy przekazano! Wróć fizycznie do swojej osady.");}
            }));
        }
        if(seconds%600==0){cache.keySet().removeIf(k->!onlinePlots.contains(k));loadedPlots.removeIf(k->!onlinePlots.contains(k));halted.entrySet().removeIf(e->now-e.getValue()>3_600_000);hit.entrySet().removeIf(e->now-e.getValue()>60_000);interrupted.entrySet().removeIf(e->now-e.getValue()>3_600_000);}
    }
    private void payment(Player p,String plot,String kind,String focus){
        UUID id=p.getUniqueId();var at=plots.state().plots().get(plot);
        if(!calm(p)||at==null||!at.memberOrOwner(id)||kind.equals("FOUND")&&!at.manager(id)||!busy.add(id))return;
        UUID op=UUID.randomUUID();long amount=kind.equals("FOUND")?Settlement.FOUND:Settlement.DONATION;
        economy.journeyTransaction(id,p.getName(),-amount,"journey:settlement:"+op,repository.payment(op,id,plot,kind,focus,System.currentTimeMillis())).whenComplete((result,error)->main(()->{
            busy.remove(id);loadPlot(plot);if(allowed(p)){if(error==null)Messages.success(p,"Wpłata do osady zapisana: "+EconomyManager.format(amount)+" $. Po spełnieniu celu projekt awansuje automatycznie.");else Messages.error(p,"Nie zapisano wpłaty. Sprawdź saldo i stan projektu.");}
        }));
    }
    public void startEvent(Player p,UUID project,String title){
        var plot=plots.memberPlot(p);if(plot==null||!calm(p))return;
        if(!loaded.contains(p.getUniqueId())||!loadedPlots.contains(plot.id())){load(p);loadPlot(plot.id());Messages.info(p,"Wczytuję osadę i aktualną dostawę. Wybierz kurs ponownie za chwilę.");return;}
        confirm(p,title,"Te same warunki dostawy: 50 zapasów, rezerwa ze skarbca, dzienny limit i jedna próba projektu.",
                "Przejazd do spawna świata i powrót. Wynagrodzenie pozostaje bez zmian.",()->start(p,plot.id(),project),()->open(p));
    }
    private void start(Player p,String plot){start(p,plot,null);}
    private void start(Player p,String plot,UUID eventProject){
        UUID id=p.getUniqueId();var home=plots.state().plots().get(plot);Settlement project=cache.get(plot);
        if(!calm(p)||home==null||!home.memberOrOwner(id)||project==null||!loaded.contains(id)||loading.contains(id)||active.containsKey(id)||!busy.add(id))return;
        var at=plots.at(p.getLocation());if(at==null||!at.id().equals(plot)||p.getWorld().getEnvironment()!=World.Environment.NORMAL){busy.remove(id);Messages.error(p,"Rozpocznij dostawę na własnej działce w zwykłym świecie.");return;}
        Location target=p.getWorld().getSpawnLocation();long now=System.currentTimeMillis();
        Caravan v=new Caravan(UUID.randomUUID(),id,p.getName(),plot,p.getWorld().getUID(),home.x()+.5,home.y()+1,home.z()+.5,target.getX(),target.getY(),target.getZ(),"OUTBOUND",project.bounty(),project.bounty()*(project.focus().equals("WATCH")?75:50)/100,project.channel(),now,now+Caravan.DURATION);
        caravans.start(v,eventProject).whenComplete((done,error)->main(()->{
            busy.remove(id);loadPlot(plot);if(error!=null){if(allowed(p))Messages.error(p,"Nie rozpoczęto dostawy. Wymagany poziom I, 50 zapasów, środki skarbca, wolny kurs i trasa co najmniej 128 m.");return;}
            if(interrupted.getOrDefault(id,0L)>v.started()){caravans.failRun(v.id(),id,"Przerwano podczas startu");return;}remember(p,v);if(allowed(p))Messages.success(p,"Dostawa rozpoczęta: dotrzyj do spawna świata, a następnie wróć do osady. Trasa: /dzialka → Rozwój → Osada.");
        }));
    }
    private void fail(Player p,String reason){
        UUID id=p.getUniqueId();if(!allowed(p)||!active.containsKey(id)&&loaded.contains(id)&&!loading.contains(id)&&!busy.contains(id))return;
        interrupted.put(id,System.currentTimeMillis());Caravan v=active.remove(id);channels.remove(id);if(v!=null)halted.put(v.id(),System.currentTimeMillis());
        (v==null?caravans.failActive(id,reason):caravans.failRun(v.id(),id,reason)).whenComplete((done,error)->main(()->{if(error!=null){loaded.remove(id);plugin.getLogger().warning("Nie zapisano przerwania dostawy "+id+": "+error);}else if(v!=null){loadPlot(v.plot());if(allowed(p))Messages.info(p,"Dostawa przerwana. Część rezerwy wróciła do skarbca; zapasy przepadły.");}}));
    }
    private void pay(Caravan v){
        if(!paying.add(v.id()))return;economy.journeyTransaction(v.player(),v.name(),v.bounty(),"journey:caravan:"+v.id(),caravans.reward(v.id(),v.player(),System.currentTimeMillis())).whenComplete((result,error)->main(()->{
            paying.remove(v.id());if(error!=null){plugin.getLogger().warning("Dostawa czeka na wypłatę "+v.id()+": "+error);return;}
            Player p=Bukkit.getPlayer(v.player());if(p!=null&&allowed(p)&&result.changed()){journey.refresh(p);Messages.success(p,"Wynagrodzenie za dostawę: +"+EconomyManager.format(v.bounty())+" $ ze skarbca osady.");}
        }));
    }
    private ActionConfirmation confirmations;
    public void setConfirmations(ActionConfirmation value){confirmations=Objects.requireNonNull(value);}
    private void confirm(Player p,String title,String cost,String result,Runnable action,Runnable back){
        if(confirmations==null){Messages.info(p,"Panel potwierdzenia jest jeszcze niedostępny.");return;}
        confirmations.open(p,title,cost,result,()->calm(p),action,back);
    }
    private java.util.function.Consumer<Player> eventProjects;
    public void setEventProjects(java.util.function.Consumer<Player> opener){eventProjects=Objects.requireNonNull(opener);}
    public void open(Player p){
        if(!allowed(p))return;var plot=plots.memberPlot(p);if(plot==null){Messages.info(p,"Najpierw załóż działkę lub dołącz do znajomych: /dzialka.");return;}
        if(!loadedPlots.contains(plot.id())){loadPlot(plot.id());Messages.info(p,"Wczytuję projekt osady. Otwórz panel ponownie za chwilę.");return;}
        Settlement s=cache.get(plot.id());Menu m=new Menu(p.getUniqueId(),plot.id());Inventory inv=Bukkit.createInventory(m,54,Colors.guiTitle(GuiTheme.title("OSADA I DOSTAWY")));m.inventory=inv;ProfileGuiStyle.fill(inv);
        inv.setItem(4,GuiTheme.button(Material.BELL,"&#70D6E8"+(s==null?"Osada rozwija Twoją działkę":s.title()+" • poziom "+s.level()+"/3"),"&#BBC8D7Zwykła działka już chroni bazę. Osadę zakładasz, gdy chcesz więcej.","&#BBC8D7Wspólna praca i wpłaty rozwijają projekt; skarbiec finansuje dostawy.","&#BBC8D7Specjalizacja jest stała, dlatego wybierz wspólnie z zespołem."));
        if(s==null){
            inv.setItem(19,GuiTheme.button(Material.WHEAT,"&#71DC93Spichlerz • 1 000 $","&#BBC8D7Rozwój przez zbiory. Dwie dodatkowe dostawy dziennie.","&#FFE47AWłaściciel/zarządca: kliknij, aby założyć."));
            inv.setItem(22,GuiTheme.button(Material.ANVIL,"&#FFE47AKuźnia • 1 000 $","&#BBC8D7Rozwój przez wytwarzanie i polowania.","&#BBC8D7Warsztat tej działki: -5% energii za poziom.","&#FFE47AWłaściciel/zarządca: kliknij, aby założyć."));
            inv.setItem(25,GuiTheme.button(Material.SHIELD,"&#B58AFFStrażnica • 1 000 $","&#BBC8D7Rozwój przez potwory i Otchłań.","&#BBC8D7Szybsze przekazanie dostawy, mniejsza strata po porażce.","&#FFE47AWłaściciel/zarządca: kliknij, aby założyć."));
        }else{
            inv.setItem(20,GuiTheme.button(Material.WRITABLE_BOOK,"&#FFE47AProjekt rozwoju",s.level()==3?"&#71DC93Maksymalny poziom.":"&#BBC8D7Praca: "+s.work()+" / "+s.goal(),s.level()==3?"&#BBC8D7Rozwijaj dostawy osady.":"&#BBC8D7Inwestycje: "+EconomyManager.format(s.invested())+" / "+EconomyManager.format(s.cost())+" $","&#BBC8D7Wiedza projektu jest wspólna; awans automatyczny."));
            inv.setItem(24,GuiTheme.button(Material.CHEST,"&#71DC93Skarbiec i zapasy","&#BBC8D7Skarbiec: "+EconomyManager.format(s.treasury())+" $","&#BBC8D7Zapasy: "+s.stock()+" / 1000 • kurs zużywa 50.","&#BBC8D7Kurs: "+EconomyManager.format(s.bounty())+" $ dla kuriera.","&#BBC8D7Limit: "+s.dailyRuns()+" startów dziennie, jedna dostawa naraz."));
            inv.setItem(29,GuiTheme.action(Material.EXPERIENCE_BOTTLE,"&#FFE47AZainwestuj 500 $","&#BBC8D7Bezzwrotna wpłata na rozwój projektu."));
            inv.setItem(31,GuiTheme.action(Material.EMERALD,"&#71DC93Zasil skarbiec: 500 $","&#BBC8D7Pieniądze finansują wynagrodzenia członków.","&#BBC8D7Wpłata nie jest osobistym depozytem do wycofania."));
            inv.setItem(33,GuiTheme.action(Material.MINECART,"&#70D6E8Rozpocznij dostawę","&#BBC8D7Stań na działce; 20 minut na przejazd i powrót.","&#BBC8D7Śmierć/teleport/koniec czasu = utrata zapasów.","&#BBC8D7Do skarbca wraca "+(s.focus().equals("WATCH")?75:50)+"% rezerwy; reszta przepada."));
        }
        if(s!=null&&eventProjects!=null)inv.setItem(42,GuiTheme.action(Material.AMETHYST_SHARD,"&#B58AFFProjekty wydarzeń",
                "&#BBC8D7Zweryfikowana aktywność członków rozwija wspólny cel.","&#BBC8D7Receptury kosmetyczne i tematyczne dostawy."));
        SystemPanels.explain(inv,"settlement",s==null?"Wybierz wspólnie specjalizację. Działka już chroni bazę; osada jest opcjonalna.":"Sprawdź projekt i skarbiec. Praca oraz wpłaty awansują osadę automatycznie.");
        Caravan v=active.get(p.getUniqueId());if(v!=null)inv.setItem(40,GuiTheme.button(Material.MAP,"&#FFE47ADostawa: "+(v.state().equals("OUTBOUND")?"w drodze do spawna":"powrót do osady"),"&#BBC8D7Cel X: "+Math.round(v.state().equals("OUTBOUND")?v.targetX():v.homeX())+" • Z: "+Math.round(v.state().equals("OUTBOUND")?v.targetZ():v.homeZ()),"&#BBC8D7Czas: "+pl.lokos.core.abyss.AbyssManager.duration(v.expires()-System.currentTimeMillis()),"&#BBC8D7W celu stań "+v.channel()+" s bez ruchu/obrażeń."));
        inv.setItem(45,GuiTheme.action(Material.COMPASS,"&#70D6E8Rozwój działki"));inv.setItem(49,GuiTheme.action(Material.BARRIER,"&#FF737FZamknij"));if(v!=null)inv.setItem(50,GuiTheme.action(Material.RED_DYE,"&#FF737FPrzerwij dostawę","&#BBC8D7Strata zapasów i części rezerwy skarbca."));inv.setItem(53,GuiTheme.action(Material.CLOCK,"&#70D6E8Odśwież"));p.openInventory(inv);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!p.getUniqueId().equals(m.owner)||!allowed(p)||!GuiInteractionPolicy.action(e.getRawSlot(),54,e.getClick(),e.getCursor().getType().isAir()))return;
        int slot=e.getRawSlot();main(()->{if(allowed(p)&&p.getOpenInventory().getTopInventory()==m.inventory)activate(p,m,slot);});
    }
    private void activate(Player p,Menu m,int slot){
        if(slot==49){p.closeInventory();return;}if(slot==45){journey.open(p);return;}
        if(slot==42&&eventProjects!=null){eventProjects.accept(p);return;}
        if(slot==53){loadPlot(m.plot);main(()->{if(allowed(p))open(p);});return;}if(slot==50){confirm(p,"Przerwij dostawę","Utrata zapasów i części wynagrodzenia z rezerwy skarbca.","Zakończenie bieżącej dostawy bez zapłaty.",()->fail(p,"Rezygnacja kuriera"),()->open(p));return;}
        Settlement s=cache.get(m.plot);if(s==null&&(slot==19||slot==22||slot==25)){confirm(p,"Załóż osadę: "+(slot==19?"Spichlerz":slot==22?"Kuźnia":"Strażnica"),"1 000 $. Wybrana specjalizacja jest stała.","Wspólny projekt członków działki.",()->payment(p,m.plot,"FOUND",slot==19?"FARM":slot==22?"FORGE":"WATCH"),()->open(p));return;}
        if(s!=null&&(slot==29||slot==31)){confirm(p,slot==29?"Zainwestuj w projekt":"Zasil skarbiec osady","500 $. Wpłata jest bezzwrotna.",slot==29?"Postęp wspólnego projektu.":"Środki na wynagrodzenia kurierów.",()->payment(p,m.plot,slot==29?"INVEST":"TREASURY",""),()->open(p));return;}
        if(s!=null&&slot==33)confirm(p,"Rozpocznij dostawę","50 zapasów i rezerwa wynagrodzenia ze skarbca. Porażka oznacza stratę zapasów i części rezerwy.","Wynagrodzenie po przejeździe do celu i fizycznym powrocie.",()->start(p,m.plot),()->open(p));
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void damage(EntityDamageEvent e){if(e.getFinalDamage()>0&&e.getEntity() instanceof Player p){hit.put(p.getUniqueId(),System.currentTimeMillis());channels.remove(p.getUniqueId());}}
    @EventHandler(priority=EventPriority.MONITOR)public void death(PlayerDeathEvent e){fail(e.getEntity(),"Śmierć kuriera");}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void teleport(PlayerTeleportEvent e){channels.remove(e.getPlayer().getUniqueId());if(e.getTo()!=null&&(!e.getFrom().getWorld().equals(e.getTo().getWorld())||Set.of(PlayerTeleportEvent.TeleportCause.COMMAND,PlayerTeleportEvent.TeleportCause.PLUGIN).contains(e.getCause())))fail(e.getPlayer(),"Teleportacja");}
    @EventHandler public void quit(PlayerQuitEvent e){UUID id=e.getPlayer().getUniqueId();active.remove(id);loaded.remove(id);loading.remove(id);channels.remove(id);}
    public void close(){closed=true;cache.clear();loadingPlots.clear();loadedPlots.clear();active.clear();loaded.clear();loading.clear();busy.clear();paying.clear();channels.clear();halted.clear();hit.clear();interrupted.clear();}
}
