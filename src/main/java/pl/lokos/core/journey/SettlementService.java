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
        public String guideActivity(){return "visit_settlement";}final UUID owner;final String plot;boolean guide;Inventory inventory;Menu(UUID owner,String plot){this.owner=owner;this.plot=plot;}public Inventory getInventory(){return inventory;}}
    public SettlementService(JavaPlugin plugin,DatabaseExecutor db,EconomyManager economy,SurvivalProgressService journey,PlotsManager plots,CombatManager combat,Predicate<UUID> blocked,BooleanSupplier ready){this.plugin=plugin;repository=new SettlementRepository(db);caravans=new CaravanRepository(db);this.economy=economy;this.journey=journey;this.plots=plots;this.combat=combat;this.blocked=blocked;this.ready=ready;}
    public CompletableFuture<Void> ready(){return CompletableFuture.allOf(repository.ready(),caravans.ready());}
    public int energy(String plot,int base){Settlement s=cache.get(plot);return s==null?base:s.energy(base);}
    private boolean allowed(Player p){return !closed&&ready.getAsBoolean()&&p.isOnline()&&!blocked.test(p.getUniqueId());}
    private boolean calm(Player p){return allowed(p)&&!p.isDead()&&pl.lokos.core.security.GameplayAccess.allModes(p)&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis())&&System.currentTimeMillis()-hit.getOrDefault(p.getUniqueId(),0L)>=8000;}
    private void main(Runnable r){if(!closed&&plugin.isEnabled())try{Bukkit.getScheduler().runTask(plugin,()->{if(!closed)r.run();});}catch(org.bukkit.plugin.IllegalPluginAccessException ignored){}}
    private void loadPlot(String plot){if(!loadingPlots.add(plot))return;repository.load(plot).whenComplete((value,error)->main(()->{
        loadingPlots.remove(plot);if(error==null){loadedPlots.add(plot);if(value==null)cache.remove(plot);else{plots.settlementLevel(plot,value.level());var old=cache.put(plot,value);if(old!=null&&value.level()>old.level())raised(plot,value);}}
    }));}
    /** The whole crew worked for this level, so everybody online sees it. */
    private void raised(String plot,Settlement now){
        var at=plots.state().plots().get(plot);if(at==null)return;
        var key=Settlement.key(now.level());
        for(Player p:Bukkit.getOnlinePlayers()){
            if(!at.memberOrOwner(p.getUniqueId()))continue;
            pl.lokos.core.gui.Celebration.play(p,"OSADA: POZIOM "+now.level(),key==null?"Zapłata za dostawę: "+money(now.bounty()):key.keyName()+" w skarbcu działki",true);
            var card=pl.lokos.core.helpers.ChatCard.titled("Osada").accent(pl.lokos.core.helpers.ChatCard.TIP).subject("poziom "+now.level()+" z "+Settlement.MAX_LEVEL)
                    .line("Zapłata za dostawę: "+pl.lokos.core.helpers.ChatCard.VALUE+money(now.bounty()));
            if(key!=null)card.line("Do skarbca działki, po jednym na osobę: "+key.color()+key.keyName());
            p.sendMessage(card.line(now.level()<Settlement.MAX_LEVEL?"Następny poziom: "+EconomyManager.format(now.goal()*100)+" punktów i "+money(now.cost()):"To najwyższy poziom. Gratulacje!").build());
        }
    }
    private void remember(Player p,Caravan v){
        if(!allowed(p)||v==null||!v.running()||halted.containsKey(v.id())||interrupted.getOrDefault(p.getUniqueId(),0L)>v.started())return;
        Caravan old=active.get(p.getUniqueId());if(old==null||!old.id().equals(v.id())&&v.started()>old.started()||old.id().equals(v.id())&&(old.state().equals(v.state())||v.state().equals("RETURN")))active.put(p.getUniqueId(),v);
    }
    private void load(Player p){UUID id=p.getUniqueId();if(!allowed(p)||!loading.add(id))return;caravans.active(id).whenComplete((v,error)->main(()->{loading.remove(id);if(error==null&&allowed(p)){loaded.add(id);remember(p,v);}}));}
    public void tick(){
        if(closed||!ready.getAsBoolean())return;seconds++;long now=System.currentTimeMillis();
        if(seconds%15==0&&!scanning){scanning=true;caravans.due(now).whenComplete((rows,error)->main(()->{scanning=false;if(error!=null){plugin.getLogger().warning("Dostawy czekają na SQL: "+error);return;}for(var v:rows)pay(v);}));}
        if(seconds%15==5)saveWork();
        Set<String> onlinePlots=new HashSet<>();
        for(Player p:Bukkit.getOnlinePlayers()){
            if(!allowed(p))continue;var plot=plots.memberPlot(p);if(plot!=null&&onlinePlots.add(plot.id())&&(!loadedPlots.contains(plot.id())||seconds%15==0))loadPlot(plot.id());
            UUID id=p.getUniqueId();if(seconds%5==0&&plot!=null&&cache.containsKey(plot.id()))explored(p);
            if(!loaded.contains(id)){load(p);continue;}Caravan v=active.get(id);if(v==null)continue;
            var home=plots.state().plots().get(v.plot());
            if(now>=v.expires()||home==null||!home.memberOrOwner(id)||!p.getWorld().getUID().equals(v.world())){fail(p,"Czas, zmiana świata lub członkostwa");continue;}
            if(!calm(p)||busy.contains(id)||!p.isOnGround()){channels.remove(id);continue;}Location at=p.getLocation();
            if(!v.at(p.getWorld().getUID(),at.getX(),at.getY(),at.getZ())){channels.remove(id);continue;}
            Channel previous=channels.get(id);if(previous==null||!previous.run.equals(v.id())||!previous.stage.equals(v.state())||previous.anchor.distanceSquared(at)>2.25)previous=new Channel(v.id(),v.state(),0,at.clone());
            Channel next=new Channel(v.id(),v.state(),previous.elapsed+1,previous.anchor);channels.put(id,next);
            pl.lokos.core.manager.ActionBarBridge.send(p,"&#FFE47A"+(v.state().equals("OUTBOUND")?"Oddajesz zapasy":"Kończysz dostawę")+": "+next.elapsed+"/"+v.channel()+" s • nie ruszaj się","caravan");
            if(next.elapsed<v.channel()||!busy.add(id))continue;channels.remove(id);
            caravans.advance(v.id(),id,v.state(),now).whenComplete((updated,error)->main(()->{
                busy.remove(id);if(error!=null){active.remove(id);loaded.remove(id);return;}
                if(updated.state().equals("ARRIVED")){halted.put(v.id(),System.currentTimeMillis());active.remove(id);if(allowed(p))Messages.success(p,"Dostawa zakończona! Zapłata ze skarbca osady zaraz przyjdzie.");}
                else{remember(p,updated);if(allowed(p))Messages.success(p,"Zapasy dostarczone! Wróć teraz na swoją działkę.");}
            }));
        }
        if(seconds%600==0){cache.keySet().removeIf(k->!onlinePlots.contains(k));loadedPlots.removeIf(k->!onlinePlots.contains(k));halted.entrySet().removeIf(e->now-e.getValue()>3_600_000);hit.entrySet().removeIf(e->now-e.getValue()>60_000);interrupted.entrySet().removeIf(e->now-e.getValue()>3_600_000);}
    }
    private void payment(Player p,String plot,String kind,String focus,long amount){
        UUID id=p.getUniqueId();var at=plots.state().plots().get(plot);
        if(!calm(p)||at==null||!at.memberOrOwner(id)||kind.equals("FOUND")&&!at.manager(id)||!busy.add(id))return;
        UUID op=UUID.randomUUID();
        economy.journeyTransaction(id,p.getName(),-amount,"journey:settlement:"+op,repository.payment(op,id,plot,kind,focus,System.currentTimeMillis())).whenComplete((result,error)->main(()->{
            busy.remove(id);loadPlot(plot);if(allowed(p)){if(error==null)Messages.success(p,kind.equals("FOUND")?"Osada założona! Zbierajcie punkty aktywności i wpłacajcie na rozbudowę.":kind.equals("INVEST")?"Wpłacono "+money(amount)+" na rozbudowę osady.":"Wpłacono "+money(amount)+" do skarbca osady.");else Messages.error(p,"Wpłata się nie udała. Sprawdź, czy masz "+money(amount)+".");}
        }));
    }
    public void startEvent(Player p,UUID project,String title){
        var plot=plots.memberPlot(p);if(plot==null||!calm(p))return;
        if(!loaded.contains(p.getUniqueId())||!loadedPlots.contains(plot.id())){load(p);loadPlot(plot.id());Messages.info(p,"Wczytuję osadę i aktualną dostawę. Wybierz kurs ponownie za chwilę.");return;}
        confirm(p,title,"50 zapasów osady. Jedna próba na projekt; liczy się do dziennego limitu.",
                "Droga na spawn świata i z powrotem. Zapłata jak za zwykłą dostawę.",()->start(p,plot.id(),project),()->open(p));
    }
    private void start(Player p,String plot){start(p,plot,null);}
    private void start(Player p,String plot,UUID eventProject){
        UUID id=p.getUniqueId();var home=plots.state().plots().get(plot);Settlement project=cache.get(plot);
        if(!calm(p)||home==null||!home.memberOrOwner(id)||project==null||!loaded.contains(id)||loading.contains(id)||active.containsKey(id)||!busy.add(id))return;
        var at=plots.at(p.getLocation());if(at==null||!at.id().equals(plot)||p.getWorld().getEnvironment()!=World.Environment.NORMAL){busy.remove(id);Messages.error(p,"Rozpocznij dostawę na własnej działce w zwykłym świecie.");return;}
        Location target=p.getWorld().getSpawnLocation();long now=System.currentTimeMillis();
        Caravan v=new Caravan(UUID.randomUUID(),id,p.getName(),plot,p.getWorld().getUID(),home.x()+.5,home.y()+1,home.z()+.5,target.getX(),target.getY(),target.getZ(),"OUTBOUND",project.bounty(),project.bounty()*(project.focus().equals("WATCH")?75:50)/100,project.channel(),now,now+Caravan.DURATION);
        caravans.start(v,eventProject).whenComplete((done,error)->main(()->{
            busy.remove(id);loadPlot(plot);if(error!=null){if(allowed(p))Messages.error(p,"Dostawa się nie rozpoczęła. Sprawdź dzienny limit osady i to, czy ktoś z ekipy już nie jedzie. Działka musi leżeć co najmniej 128 kratek od spawnu.");return;}
            if(interrupted.getOrDefault(id,0L)>v.started()){caravans.failRun(v.id(),id,"Przerwano podczas startu");return;}remember(p,v);if(allowed(p))Messages.success(p,"Dostawa rozpoczęta! Dotrzyj na spawn tego świata, a potem wróć na działkę. Masz 20 minut.");
        }));
    }
    private void fail(Player p,String reason){
        UUID id=p.getUniqueId();if(!allowed(p)||!active.containsKey(id)&&loaded.contains(id)&&!loading.contains(id)&&!busy.contains(id))return;
        interrupted.put(id,System.currentTimeMillis());Caravan v=active.remove(id);channels.remove(id);if(v!=null)halted.put(v.id(),System.currentTimeMillis());
        (v==null?caravans.failActive(id,reason):caravans.failRun(v.id(),id,reason)).whenComplete((done,error)->main(()->{if(error!=null){loaded.remove(id);plugin.getLogger().warning("Nie zapisano przerwania dostawy "+id+": "+error);}else if(v!=null){loadPlot(v.plot());if(allowed(p))Messages.info(p,"Dostawa przepadła: "+reason.toLowerCase(Locale.ROOT)+". Straciliście 50 zapasów, a część zapłaty wróciła do skarbca.");}}));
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
    private static void put(Inventory inv,int slot,boolean action,Material icon,String title,List<String> lines){
        inv.setItem(slot,action?GuiTheme.action(icon,title,lines.toArray(String[]::new)):GuiTheme.button(icon,title,lines.toArray(String[]::new)));
    }
    private static String money(long cents){return EconomyManager.format(cents)+" $";}
    /** The settlement of this plot as last read from the database; null when there is none or it is not loaded yet. */
    public Settlement settlement(String plot){return cache.get(plot);}
    public void open(Player p){
        if(!allowed(p))return;var plot=plots.memberPlot(p);if(plot==null){Messages.info(p,"Osada należy do działki. Najpierw załóż działkę lub dołącz do znajomych: /dzialka.");return;}
        if(!loadedPlots.contains(plot.id())){loadPlot(plot.id());Messages.info(p,"Wczytuję osadę. Otwórz panel ponownie za chwilę.");return;}
        Settlement s=cache.get(plot.id());Menu m=new Menu(p.getUniqueId(),plot.id());Inventory inv=Bukkit.createInventory(m,54,Colors.guiTitle(GuiTheme.title("OSADA I DOSTAWY")));m.inventory=inv;ProfileGuiStyle.fill(inv);
        if(s==null){
            put(inv,4,false,Material.BELL,"&#70D6E8Załóż osadę",List.of("&#BBC8D7Osada to wspólny rozwój Twojej ekipy.","&#89E5B0Daje dostawy, za które kurier dostaje pieniądze,","&#89E5B0oraz stały bonus wybranego rodzaju osady.",
                    "&#BBC8D7Bez osady działka działa i jest chroniona tak samo.","&#70D6E8Wybierz niżej jeden z trzech rodzajów"));
            put(inv,20,true,Material.WHEAT,"&#89E5B0Spichlerz",SettlementText.focusCard("FARM"));
            put(inv,22,true,Material.ANVIL,"&#FFE47AKuźnia",SettlementText.focusCard("FORGE"));
            put(inv,24,true,Material.SHIELD,"&#B58AFFStrażnica",SettlementText.focusCard("WATCH"));
        }else{
            Caravan v=active.get(p.getUniqueId());
            var head=new ArrayList<String>(List.of("&#E8EEF6Poziom: &#FFE47A"+s.level()+"/"+Settlement.MAX_LEVEL));head.addAll(SettlementText.benefits(s));
            put(inv,4,false,Material.BELL,"&#70D6E8"+s.title(),head);
            put(inv,19,false,Material.WRITABLE_BOOK,"&#FFE47ARozbudowa osady",SettlementText.progress(s));
            put(inv,21,false,Material.NETHER_STAR,"&#89E5B0Następny poziom",SettlementText.next(s));
            var work=new ArrayList<String>();work.add("&#BBC8D7Punkty zbiera cała ekipa. Rodzaj osady: "+s.title()+".");work.addAll(SettlementText.points(s.focus()));
            work.add("&#BBC8D7Za każde 10 punktów przybywa też 1 zapas.");
            put(inv,23,false,Material.IRON_PICKAXE,"&#9CF2FFJak zdobywać punkty?",work);
            put(inv,25,false,Material.CHEST,"&#FFE47ASkarbiec i zapasy",List.of("&#E8EEF6Skarbiec: &#FFE47A"+money(s.treasury()),"&#BBC8D7Z niego kurier dostaje zapłatę za dostawę.",
                    "&#E8EEF6Zapasy: &#FFE47A"+s.stock()+"/1000","&#BBC8D7Jedna dostawa zużywa 50 zapasów."));
            boolean growing=s.level()<Settlement.MAX_LEVEL;
            put(inv,30,growing,growing?Material.EXPERIENCE_BOTTLE:Material.GRAY_DYE,"&#FFE47AWpłać 500 $ na rozbudowę",growing?List.of("&#89E5B0Przybliża osadę do następnego poziomu.","&#FF727FTych pieniędzy nie da się wypłacić.","&#70D6E8Kliknij, aby wpłacić"):List.of("&#89E5B0Osada ma już najwyższy poziom."));
            put(inv,32,true,Material.EMERALD,"&#89E5B0Wpłać 500 $ do skarbca",List.of("&#89E5B0Płaci członkom ekipy za dostawy.","&#BBC8D7Nie zwiększa poziomu osady.","&#FF727FTych pieniędzy nie da się wypłacić.","&#70D6E8Kliknij, aby wpłacić"));
            if(growing)put(inv,29,true,Material.EXPERIENCE_BOTTLE,"&#FFE47AWpłać 5 000 $ na rozbudowę",List.of("&#89E5B0Dziesięć zwykłych wpłat jednym kliknięciem.","&#FF727FTych pieniędzy nie da się wypłacić.","&#70D6E8Kliknij, aby wpłacić"));
            put(inv,33,true,Material.EMERALD_BLOCK,"&#89E5B0Wpłać 5 000 $ do skarbca",List.of("&#89E5B0Zapas na wiele dostaw naraz.","&#FF727FTych pieniędzy nie da się wypłacić.","&#70D6E8Kliknij, aby wpłacić"));
            String blocker=SettlementText.blocker(s,v!=null);
            put(inv,40,blocker==null||v!=null,v!=null?Material.MAP:blocker==null?Material.MINECART:Material.GRAY_DYE,v!=null?"&#FFE47ATwoja dostawa":"&#70D6E8Rozpocznij dostawę",v!=null?List.of(
                    "&#E8EEF6Teraz: &#FFE47A"+(v.state().equals("OUTBOUND")?"dotrzyj na spawn tego świata":"wróć na swoją działkę"),
                    "&#E8EEF6Cel: &#FFE47AX "+Math.round(v.state().equals("OUTBOUND")?v.targetX():v.homeX())+", Z "+Math.round(v.state().equals("OUTBOUND")?v.targetZ():v.homeZ()),
                    "&#E8EEF6Zostało: &#FFE47A"+pl.lokos.core.abyss.AbyssManager.duration(v.expires()-System.currentTimeMillis()),
                    "&#BBC8D7Na miejscu stój "+v.channel()+" s bez ruchu.","&#FF727FKliknij, aby przerwać dostawę"):blocker!=null?List.of("&#FF727F"+blocker):List.of(
                    "&#E8EEF6Zapłata: &#89E5B0"+money(s.bounty()),"&#BBC8D7Zanieś zapasy na spawn świata i wróć w 20 minut.",
                    "&#FF727FNie używaj teleportu i nie zgiń po drodze.","&#70D6E8Stań na działce i kliknij"));
            if(eventProjects!=null)put(inv,42,true,Material.AMETHYST_SHARD,"&#B58AFFProjekty wydarzeń",List.of("&#BBC8D7Dodatkowe wspólne cele podczas wydarzeń.","&#89E5B0Odblokowują receptury ozdób w warsztacie.","&#70D6E8Kliknij, aby zobaczyć"));
        }
        put(inv,47,true,Material.BOOK,"&#9CF2FFJak to działa?",List.of("&#BBC8D7Osada, punkty, wpłaty i dostawy krok po kroku.","&#70D6E8Kliknij, aby przeczytać"));
        inv.setItem(45,GuiTheme.action(Material.COMPASS,"&#70D6E8Wróć do rozwoju działki"));inv.setItem(49,GuiTheme.action(Material.BARRIER,"&#FF727FZamknij"));inv.setItem(53,GuiTheme.action(Material.CLOCK,"&#70D6E8Odśwież"));p.openInventory(inv);
    }
    /** What it takes to reach one level, for the guide. */
    private static String step(int level){var before=SettlementText.blank("FARM",level-1);return "&#E8EEF6Poziom "+level+": &#FFE47A"+EconomyManager.format(before.goal()*100)+" punktów i "+money(before.cost());}
    private void guide(Player p,String plot){
        Menu m=new Menu(p.getUniqueId(),plot);m.guide=true;Inventory inv=Bukkit.createInventory(m,54,Colors.guiTitle(GuiTheme.title("Jak działa osada?")));m.inventory=inv;ProfileGuiStyle.fill(inv);
        put(inv,10,false,Material.BELL,"&#FFE47A1. Czym jest osada?",List.of("&#BBC8D7To wspólny rozwój działki, który ma "+Settlement.MAX_LEVEL+" poziomów.","&#BBC8D7Zakłada ją właściciel lub zarządca za 1 000 $.","&#89E5B0Każdy poziom zwiększa zapłatę za dostawy.","&#BBC8D7Osada nie wpływa na ochronę działki."));
        put(inv,12,false,Material.WHEAT,"&#89E5B02. Spichlerz",SettlementText.points("FARM"));
        put(inv,14,false,Material.ANVIL,"&#FFE47A3. Kuźnia",SettlementText.points("FORGE"));
        put(inv,16,false,Material.SHIELD,"&#B58AFF4. Strażnica",SettlementText.points("WATCH"));
        put(inv,20,false,Material.EXPERIENCE_BOTTLE,"&#FFE47A5. Rozbudowa a skarbiec",List.of("&#E8EEF6Rozbudowa: &#BBC8D7pieniądze na następny poziom.","&#E8EEF6Skarbiec: &#BBC8D7pieniądze na zapłatę dla kurierów.",
                step(1),step(4),step(7),step(Settlement.MAX_LEVEL),"&#89E5B0Od poziomu 4 do skarbca działki wpada klucz na każdą osobę.","&#BBC8D7Nadwyżka przechodzi na następny poziom."));
        put(inv,22,false,Material.MINECART,"&#70D6E86. Jak zrobić dostawę?",List.of("&#E8EEF61. &#BBC8D7Stań na działce i rozpocznij dostawę.","&#E8EEF62. &#BBC8D7Idź lub jedź na spawn tego świata.","&#E8EEF63. &#BBC8D7Stój kilka sekund bez ruchu.",
                "&#E8EEF64. &#BBC8D7Wróć na działkę i znów stój bez ruchu.","&#89E5B0Zapłata przychodzi sama ze skarbca.","&#BBC8D7Masz 20 minut. Działka musi leżeć 128 kratek od spawnu."));
        put(inv,24,false,Material.REDSTONE_TORCH,"&#FF727F7. Kiedy dostawa przepada?",List.of("&#BBC8D7Gdy zginiesz, użyjesz teleportu, zmienisz świat","&#BBC8D7albo minie 20 minut.","&#FF727FTracicie 50 zapasów i część zapłaty.",
                "&#BBC8D7Do skarbca wraca 50% (w Strażnicy 75%)."));
        inv.setItem(49,GuiTheme.action(Material.ARROW,"&#70D6E8Wróć do osady"));p.openInventory(inv);
    }

    // ---- activity points ----------------------------------------------------------------------------------------
    private final Map<String,Map<String,Integer>> work=new HashMap<>();private final Map<UUID,Set<String>> sectors=new HashMap<>();private String sectorDay="";private boolean savingWork;
    /** Confirmed work of a member; collected in memory and written once every 15 seconds for the whole server. */
    public void worked(Player p,String activity,int amount){
        if(amount<1||!allowed(p))return;var plot=plots.memberPlot(p);Settlement s=plot==null?null:cache.get(plot.id());
        if(s==null||s.weight(activity)<1)return;
        work.computeIfAbsent(plot.id(),k->new HashMap<>()).merge(activity,amount,Integer::sum);
    }
    private void saveWork(){
        if(savingWork||work.isEmpty())return;savingWork=true;
        var batch=Map.copyOf(work);work.clear();
        repository.work(batch).whenComplete((done,error)->main(()->{
            savingWork=false;
            if(error==null){batch.keySet().forEach(this::loadPlot);return;}
            plugin.getLogger().warning("Punkty osad czekają na SQL: "+error);
            if(work.size()<5000)batch.forEach((plot,rows)->rows.forEach((key,amount)->work.computeIfAbsent(plot,k->new HashMap<>()).merge(key,amount,Integer::sum)));
        }));
    }
    private void explored(Player p){
        if(p.isInsideVehicle()&&p.isGliding()||p.getWorld().getEnvironment()!=World.Environment.NORMAL||!calm(p))return;
        String day=SurvivalProgress.day(System.currentTimeMillis());if(!day.equals(sectorDay)){sectorDay=day;sectors.clear();}
        var seen=sectors.computeIfAbsent(p.getUniqueId(),k->new HashSet<>());
        if(seen.size()<60&&seen.add((p.getLocation().getBlockX()>>8)+":"+(p.getLocation().getBlockZ()>>8))&&seen.size()>1)worked(p,"explore",1);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void harvested(org.bukkit.event.block.BlockBreakEvent e){
        if(e.isDropItems()&&e.getBlock().getBlockData() instanceof org.bukkit.block.data.Ageable crop&&crop.getAge()==crop.getMaximumAge()
                &&Set.of(Material.WHEAT,Material.CARROTS,Material.POTATOES,Material.BEETROOTS,Material.NETHER_WART,Material.COCOA).contains(e.getBlock().getType())
                &&pl.lokos.core.security.GameplayAccess.allModes(e.getPlayer()))worked(e.getPlayer(),"harvest",1);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void hunted(EntityDeathEvent e){
        if(e.getEntity() instanceof org.bukkit.entity.Monster mob&&mob.getEntitySpawnReason()==CreatureSpawnEvent.SpawnReason.NATURAL&&mob.getKiller()!=null
                &&pl.lokos.core.security.GameplayAccess.allModes(mob.getKiller()))worked(mob.getKiller(),"hunt",1);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!p.getUniqueId().equals(m.owner)||!allowed(p)||!GuiInteractionPolicy.action(e.getRawSlot(),54,e.getClick(),e.getCursor().getType().isAir()))return;
        int slot=e.getRawSlot();main(()->{if(allowed(p)&&p.getOpenInventory().getTopInventory()==m.inventory)activate(p,m,slot);});
    }
    private void activate(Player p,Menu m,int slot){
        if(m.guide){if(slot==49)open(p);return;}
        if(slot==49){p.closeInventory();return;}if(slot==45){journey.open(p);return;}if(slot==47){guide(p,m.plot);return;}
        if(slot==42&&cache.get(m.plot)!=null&&eventProjects!=null){eventProjects.accept(p);return;}
        if(slot==53){loadPlot(m.plot);main(()->{if(allowed(p))open(p);});return;}if(slot==40&&active.containsKey(p.getUniqueId())){confirm(p,"Przerwij dostawę","Stracicie 50 zapasów i część zapłaty odłożonej w skarbcu.","Dostawa skończy się bez wynagrodzenia.",()->fail(p,"Rezygnacja kuriera"),()->open(p));return;}
        Settlement s=cache.get(m.plot);if(s==null&&(slot==20||slot==22||slot==24)){confirm(p,"Załóż osadę: "+(slot==20?"Spichlerz":slot==22?"Kuźnia":"Strażnica"),"1 000 $. Rodzaju osady nie da się później zmienić.","Osada całej ekipy na poziomie 0. Zbierajcie punkty, aby awansowała.",()->payment(p,m.plot,"FOUND",slot==20?"FARM":slot==22?"FORGE":"WATCH",Settlement.FOUND),()->open(p));return;}
        boolean build=slot==29||slot==30;long gift=slot==29||slot==33?Settlement.BIG_DONATION:Settlement.DONATION;
        if(s!=null&&(build&&s.level()<Settlement.MAX_LEVEL||slot==32||slot==33)){confirm(p,build?"Wpłać na rozbudowę":"Wpłać do skarbca",money(gift)+". Tych pieniędzy nie da się wypłacić.",build?"Osada będzie bliżej następnego poziomu.":"Pieniądze na zapłatę dla kurierów.",()->payment(p,m.plot,build?"INVEST":"TREASURY","",gift),()->open(p));return;}
        if(s!=null&&slot==40&&SettlementText.blocker(s,false)==null)confirm(p,"Rozpocznij dostawę","50 zapasów osady. Śmierć, teleport lub 20 minut spóźnienia oznacza stratę.","Zapłata "+money(s.bounty())+" po dotarciu na spawn i powrocie na działkę.",()->start(p,m.plot),()->open(p));
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void damage(EntityDamageEvent e){if(e.getFinalDamage()>0&&e.getEntity() instanceof Player p){hit.put(p.getUniqueId(),System.currentTimeMillis());channels.remove(p.getUniqueId());}}
    @EventHandler(priority=EventPriority.MONITOR)public void death(PlayerDeathEvent e){fail(e.getEntity(),"Śmierć kuriera");}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void teleport(PlayerTeleportEvent e){channels.remove(e.getPlayer().getUniqueId());if(e.getTo()!=null&&(!e.getFrom().getWorld().equals(e.getTo().getWorld())||Set.of(PlayerTeleportEvent.TeleportCause.COMMAND,PlayerTeleportEvent.TeleportCause.PLUGIN).contains(e.getCause())))fail(e.getPlayer(),"Teleportacja");}
    @EventHandler public void quit(PlayerQuitEvent e){UUID id=e.getPlayer().getUniqueId();active.remove(id);loaded.remove(id);loading.remove(id);channels.remove(id);}
    public void close(){if(!work.isEmpty()&&!savingWork)repository.work(Map.copyOf(work));closed=true;work.clear();sectors.clear();cache.clear();loadingPlots.clear();loadedPlots.clear();active.clear();loaded.clear();loading.clear();busy.clear();paying.clear();channels.clear();halted.clear();hit.clear();interrupted.clear();}
}
