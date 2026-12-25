package pl.lokos.core.quests;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.combat.CombatManager;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.helpers.*;
import pl.lokos.core.manager.*;
import pl.lokos.core.npc.*;
import pl.lokos.core.notifications.*;
import pl.lokos.core.plots.*;
import pl.lokos.core.persistence.DurableFiles;
import pl.lokos.core.backup.PlayerInventorySnapshot;
import pl.lokos.core.skins.PlayerCosmetics;
import pl.lokos.core.security.GuiInteractionPolicy;
import net.kyori.adventure.text.Component;
import static pl.lokos.core.quests.QuestData.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.io.*;

/** NPC-only quest flow. No player command is registered for accepting or completing jobs. */
public final class QuestService implements Listener,AutoCloseable {
    private final JavaPlugin plugin;private final QuestRepository repository;private final EconomyManager economy;
    private final RegionManager regions;private final PlotsManager plots;private final CombatManager combat;
    private final Predicate<UUID> blocked;private final BooleanSupplier ready;
    private final QuestFocusState sidebarFocus=new QuestFocusState();
    private BossBarHub bossBars;
    private final Map<UUID,net.kyori.adventure.bossbar.BossBar> questBars=new HashMap<>();
    public void setBossBars(BossBarHub hub){bossBars=Objects.requireNonNull(hub);}
    private final Map<UUID,Component> hoverCache=new ConcurrentHashMap<>();
    private java.util.function.Function<UUID,Component> playerHover=this::hover;
    private java.util.function.Consumer<Player> sidebarRefresh=p->{};
    public void setPlayerHover(java.util.function.Function<UUID,Component> provider){playerHover=Objects.requireNonNull(provider);}
    public void setSidebarRefresh(java.util.function.Consumer<Player> refresher){sidebarRefresh=Objects.requireNonNull(refresher);}
    public void clearSidebarFocus(UUID player){sidebarFocus.clear(player);}
    public void toggleSidebar(Player player){
        Board current=board(player.getUniqueId());
        if(sidebarFocus.focused(player.getUniqueId(),current==null||current.job()==null?null:current.job().id)){
            sidebarFocus.clear(player.getUniqueId());sidebarRefresh.accept(player);Messages.info(player,"Schowano szczegóły zlecenia.");return;
        }
        if(!canAct(player)){Messages.info(player,"Szczegóły zlecenia są dostępne po zalogowaniu. Spróbuj za chwilę.");return;}
        Board b=board(player.getUniqueId());if(b==null){refresh(player,()->toggleSidebar(player));return;}
        String job=b.job()==null||!b.job().state.equals("ACTIVE")?null:b.job().id;
        var result=sidebarFocus.toggle(player.getUniqueId(),job);sidebarRefresh.accept(player);
        switch(result){
            case NO_TASK -> Messages.info(player,"Nie masz aktywnego zlecenia. Podejdź do Drwala, Farmera, Górnika, Kowala, Kartografa lub Wędkarza na spawnie.");
            case NORMAL -> Messages.info(player,"Schowano szczegóły zlecenia.");
            case FOCUSED -> Messages.success(player,"Pokazuję szczegóły zlecenia. Wpisz /zlecenie ponownie, aby wrócić.");
        }
    }
    private final Map<UUID,Board> cache=new ConcurrentHashMap<>();private final Set<UUID> busy=new HashSet<>();private final Set<UUID> uncertain=new HashSet<>();
    private final QuestReadQueue<Player> reads=new QuestReadQueue<>();
    private NpcService npcs;private NotificationService notifications;private PlayerCosmetics cosmetics;
    private java.util.function.BiPredicate<Player,QuestCatalog.Patron> localPatrons=(p,patron)->false;
    public void setLocalPatrons(java.util.function.BiPredicate<Player,QuestCatalog.Patron> nearby){localPatrons=Objects.requireNonNull(nearby);}
    private pl.lokos.core.pass.BattlePassService battlePass;
    public void setBattlePass(pl.lokos.core.pass.BattlePassService value){battlePass=value;}
    private final DurableFiles receipts;private boolean closed;private long ticks;private String lastNight="";private volatile String refreshedNightsDay="";private boolean nightRefreshInFlight;private long nightRefreshRetryAt;
    private volatile List<QuestRules.Night> nightWindows=List.of();
    /** Night windows (patron, multiplier) known now: for the event plan on the website. */
    public List<QuestRules.Night> nights(){return nightWindows;}
    private final QuestActivityBuffer activityBuffer=new QuestActivityBuffer();private boolean flushScheduled;
    private final Map<UUID,Long> overloadNotice=new HashMap<>();
    private record Dialog(UUID player,QuestCatalog.Patron patron,List<String> lines,List<QuestFeedback.Cue> cues,long starts,Runnable done,UUID nonce){}
    private record Clock(String job,long remaining){}
    private final Map<UUID,Clock> clocks=new HashMap<>();
    private final Map<UUID,Long> lastQuietSound=new HashMap<>();
    private final Map<UUID,Long> lastGreeting=new HashMap<>();
    private record PublicSpeech(Job job,Map<UUID,Integer> stages,long expires){}
    private final Deque<PublicSpeech> publicSpeech=new ArrayDeque<>();private long nextPublicSpeech;

    private final Map<String,Dialog> dialogs=new HashMap<>();private final Map<UUID,UUID> focused=new HashMap<>();
    private record Invite(UUID owner,UUID partner,QuestCatalog.Patron patron,String plot,int number,int night,long expires,boolean bonus){}
    private final Map<String,Long> invitationCooldown=new HashMap<>();
    private final Map<UUID,Invite> invites=new HashMap<>();
    private static final class Menu implements InventoryHolder {
        final UUID owner;final QuestCatalog.Patron patron;final boolean physical;final Map<Integer,Runnable> actions=new HashMap<>();final String view;Inventory inv;
        Menu(Player p,QuestCatalog.Patron patron,boolean physical,String view){owner=p.getUniqueId();this.patron=patron;this.physical=physical;this.view=view;}
        public Inventory getInventory(){return inv;}
    }
    public QuestService(JavaPlugin plugin,DatabaseExecutor db,EconomyManager economy,RegionManager regions,PlotsManager plots,CombatManager combat,Predicate<UUID> blocked,BooleanSupplier ready)throws IOException{
        this.plugin=plugin;repository=new QuestRepository(db);this.economy=economy;this.regions=regions;this.plots=plots;this.combat=combat;this.blocked=blocked;this.ready=ready;receipts=new DurableFiles(plugin.getDataFolder().toPath());
    }
    public void integration(NpcService npcs,NotificationService notifications,PlayerCosmetics cosmetics){this.npcs=npcs;this.notifications=notifications;this.cosmetics=cosmetics;}
    public CompletableFuture<Void> ready(){long now=System.currentTimeMillis();return repository.ready().thenCompose(v->repository.ensureNights(now)).thenCompose(v->repository.nights(now)).thenAccept(rows->{nightWindows=rows;refreshedNightsDay=QuestRules.day(now);});}
    public boolean employed(UUID id,QuestCatalog.Patron patron){
        Board state=board(id);
        return state!=null&&patron.id().equals(state.account().patron);
    }
    private static String perk(QuestCatalog.Patron patron){
        return "&#89E5B0Premia zawodu • "+switch(patron){
            case FARMER -> "25% szans na dodatkowy etap wzrostu przy Tobie";
            case DRWAL -> "Szybsze ścinanie kłód siekierą";
            case GORNIK -> "Szybsze wydobywanie rud kilofem";
            case KOWAL -> "+25% doświadczenia z pieca";
            case KARTOGRAF -> "Odkrycie sektora od 10% zamiast 30%";
            case WEDKARZ -> "Krótsze oczekiwanie na branie • /klaster";
        };
    }
    public Board board(UUID id){return cache.get(id);}
    public CompletableFuture<CartographerProgress.View> cartography(Player player){
        if(!canAct(player)||!CartographerProgress.active(board(player.getUniqueId()),player.getUniqueId()))
            return CompletableFuture.completedFuture(null);
        return repository.cartography(player.getUniqueId());
    }
    /** Checks existing region/halo/plot data only; does not load chunks or guess a biome. */
    public String cartographyTerrainHint(Location point){
        if(point.getWorld()==null||point.getWorld().getEnvironment()!=World.Environment.NORMAL)
            return "Sektory odkrywasz tylko w zwykłym świecie.";
        if(regions.at(point)!=null)return "Tu jest teren chroniony. Zwiedzaj inną część tego sektora.";
        if(regions.inHalo(point))return "Tu jest strefa ochronna. Zwiedzaj inną część tego sektora.";
        if(plots.at(point)!=null)return "Tu jest czyjaś działka. Zwiedzaj inną część tego sektora.";
        if(point.distanceSquared(point.getWorld().getSpawnLocation())<128*128)
            return "Jesteś za blisko spawnu, aby to się liczyło.";
        return "Strzałka pokazuje tylko kierunek do sektora.";
    }
    private final Set<UUID> preparedReads=new HashSet<>();
    private Board displayBoard(UUID id){return board(id);}
    private void preparedOrder(Player player,Board board){
        if(board==null||board.job()==null||!canAct(player))return;Job job=board.job();var patron=job.patron();
        if(!job.state.equals("ACTIVE")||(patron!=QuestCatalog.Patron.DRWAL&&patron!=QuestCatalog.Patron.FARMER))return;
        var member=job.member(player.getUniqueId());if(member==null||member.itemsDelivered||member.handedAt>0)return;
        var progress=QuestInventoryItems.plan(job,player).progress();
        if(progress.equals(member.progress)||!preparedReads.add(player.getUniqueId()))return;
        repository.preparedProgress(player.getUniqueId(),player.getName(),job.id,progress,System.currentTimeMillis()).whenComplete((row,error)->main(()->{
            preparedReads.remove(player.getUniqueId());
            if(Bukkit.getPlayer(player.getUniqueId())!=player)return;
            if(error==null)remember(player.getUniqueId(),row);
            else plugin.getLogger().warning("Nie odświeżono przygotowanych materiałów: "+player.getUniqueId());
        }));
    }
    public boolean canAct(Player p){return !closed&&ready.getAsBoolean()&&p.isOnline()&&!p.isDead()&&!blocked.test(p.getUniqueId())&&pl.lokos.core.security.GameplayAccess.allModes(p)&&!busy.contains(p.getUniqueId())&&!uncertain.contains(p.getUniqueId())&&(board(p.getUniqueId())==null||board(p.getUniqueId()).account().pending.isBlank());}
    private boolean calm(Player p){return canAct(p)&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis());}
    private void main(Runnable work){if(!closed&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{if(!closed)work.run();});}
    public boolean onSpawn(Player p){var spawn=regions.mainSpawn();return spawn!=null&&spawn.contains(p.getWorld().getUID(),p.getLocation().getBlockX(),p.getLocation().getBlockZ());}
    private NpcDefinition find(Player p,QuestCatalog.Patron patron){if(npcs==null)return null;return npcs.list().stream().filter(n->n.kind().id().equals(patron.id())&&n.worldId().equals(p.getWorld().getUID())).min(Comparator.comparingDouble(n->distance(p,n))).orElse(null);}
    private double distance(Player p,NpcDefinition n){return Math.pow(p.getX()-n.x(),2)+Math.pow(p.getY()-n.y(),2)+Math.pow(p.getZ()-n.z(),2);}
    public boolean near(Player p,QuestCatalog.Patron patron){if(localPatrons.test(p,patron))return true;var n=find(p,patron);return n!=null&&QuestRules.near(onSpawn(p),n.worldId().equals(p.getWorld().getUID()),distance(p,n));}
    private void remember(UUID id,Board value){
        var p=Bukkit.getPlayer(id);if(p==null)return;var old=cache.get(id);
        if(old==null||value.account().revision>old.account().revision||value.account().revision==old.account().revision&&(old.job()==null||value.job()==null||value.job().revision>=old.job().revision)){
            cache.put(id,value);if(value.account().pending.isBlank())uncertain.remove(id);hoverCache.put(id,QuestChat.hover(value));
            updateBossBar(p,System.currentTimeMillis());
            if(old!=null&&old.job()!=null&&(value.job()==null||!old.job().id.equals(value.job().id)))activityBuffer.forgetExploration(id);
            boolean wasFocused=sidebarFocus.focused(id,old==null||old.job()==null?null:old.job().id);
            boolean stillFocused=sidebarFocus.focused(id,value.job()==null?null:value.job().id);
            if(wasFocused&&!stillFocused)sidebarRefresh.accept(p);
            if(old!=null&&old.job()!=null&&value.job()!=null&&old.job().id.equals(value.job().id)&&value.job().state.equals("ACTIVE")){
                Job before=old.job(),after=value.job();
                int previous=before.percent(before.member(id)),current=after.percent(after.member(id));
                if(!before.ready()&&after.ready()){
                    title(p,"ZADANIE WYKONANE!","Wróć do "+after.patron().genitive()+" lub trofeum ekipy",QuestFeedback.Cue.READY);
                    ActionBarBridge.send(p,"&#89E5B0Zlecenie gotowe! &#FFE47AWróć do "+after.patron().genitive()+" lub trofeum na działce.","quest-ready");
                }else if(previous<100&&current==100){title(p,"TWÓJ WKŁAD GOTOWY","Poczekaj na partnera • zlecenie wspólne",QuestFeedback.Cue.READY);}
                else if(current/25>previous/25){feedback(p,QuestFeedback.Cue.PROGRESS);ActionBarBridge.send(p,"&#FFE47A"+after.patron().title()+" &#BBC8D7• Twój postęp: &#89E5B0"+current+"%","quest-progress");}
            }
        }
    }
    private void feedback(Player p,QuestFeedback.Cue cue){feedback(p,QuestFeedback.sound(cue));}
    private void feedback(Player p,QuestFeedback.SoundSpec sound){
        if(!p.isOnline()||blocked.test(p.getUniqueId()))return;long now=System.currentTimeMillis();
        if(sound.quiet()){if(now-lastQuietSound.getOrDefault(p.getUniqueId(),0L)<160)return;lastQuietSound.put(p.getUniqueId(),now);}
        p.playSound(p.getLocation(),sound.key(),SoundCategory.PLAYERS,sound.volume(),sound.pitch());
    }
    public void refresh(Player p,Runnable done){requestRead(p,done,false,true);}
    private void refresh(Player p,Runnable done,boolean background){requestRead(p,done,background,!background);}
    private void requestRead(Player p,Runnable done,boolean background,boolean fresh){
        if(closed||!p.isOnline()||background&&reads.loading(p.getUniqueId()))return;
        var read=reads.request(p.getUniqueId(),p,done,fresh);
        if(read!=null)startRead(p,read,background);
    }
    private void startRead(Player p,QuestReadQueue.Read<Player> read,boolean background){
        UUID id=p.getUniqueId();
        (background?repository.loadBackground(id,p.getName()):repository.load(id,p.getName())).whenComplete((row,error)->main(()->{
            var completion=reads.finish(id,read);
            if(completion==null||!p.isOnline()||Bukkit.getPlayer(id)!=p)return;
            if(error==null)remember(id,row);
            else {Messages.error(p,"Zlecenia są chwilowo niedostępne. Spróbuj ponownie.");if(p.getOpenInventory().getTopInventory().getHolder() instanceof Menu m&&m.view.equals("loading"))p.closeInventory();}
            if(completion.next()!=null)startRead(p,completion.next(),false);
            if(error==null)for(Runnable callback:completion.callbacks())try{callback.run();}
            catch(RuntimeException failure){plugin.getLogger().log(java.util.logging.Level.WARNING,"Quest view callback failed",failure);}
        }));
    }
    private java.util.function.BiConsumer<Player,NpcKind> supplies=(p,k)->{};
    public void setSupplyShop(java.util.function.BiConsumer<Player,NpcKind> action){supplies=Objects.requireNonNull(action);}
    public boolean npc(Player p,NpcKind kind){var patron=QuestCatalog.Patron.parse(kind.id());if(patron==null)return false;
        if(!canAct(p)){if(board(p.getUniqueId())!=null&&!board(p.getUniqueId()).account().pending.isBlank())Messages.info(p,"Oddanie materiałów musi sprawdzić administracja: /helpop. Nie oddasz ich drugi raz.");return true;}
        if(!near(p,patron)){Messages.info(p,"Zlecenia przyjmujesz i oddajesz u NPC na spawnie.");return true;}
        if(combat.tagged(p.getUniqueId(),System.currentTimeMillis())){Messages.info(p,"Najpierw zakończ walkę.");return true;}
        if(dialogs.containsKey(p.getUniqueId()+":"+patron.id()))return true;
        if(board(p.getUniqueId())!=null){openNpc(p,patron);return true;}
        Menu pending=menu(p,patron,27,patron.title()+" • Zlecenia","loading",true);
        button(pending,13,Material.CLOCK,"Wczytywanie zleceń…",null,"Za chwilę pokażę Twoje cele i postęp.");
        button(pending,22,Material.BARRIER,"Zamknij",p::closeInventory);show(p,pending);
        requestRead(p,()->{
            if(p.getOpenInventory().getTopInventory()==pending.inv)openNpc(p,patron);
        },false,false);return true;
    }
    private java.util.function.BiConsumer<Player,QuestCatalog.Patron> eventContracts;
    public void setEventContracts(java.util.function.BiConsumer<Player,QuestCatalog.Patron> opener){eventContracts=Objects.requireNonNull(opener);}
    public void openPatron(Player p,QuestCatalog.Patron patron){open(p,patron);}
    private void openNpc(Player p,QuestCatalog.Patron patron){
        if(!calm(p)||!near(p,patron))return;
        feedback(p,QuestFeedback.opening(patron));
        long now=System.currentTimeMillis();
        if(now-lastGreeting.getOrDefault(p.getUniqueId(),0L)>=30_000){
            lastGreeting.put(p.getUniqueId(),now);
            dialog(p,patron,List.of(QuestDialogue.greeting(patron,board(p.getUniqueId()))),()->open(p,patron));
        }else open(p,patron);
    }
    private Menu menu(Player p,QuestCatalog.Patron patron,int size,String title,String view,boolean physical){Menu m=new Menu(p,patron,physical,view);m.inv=Bukkit.createInventory(m,size,Colors.guiTitle(GuiTheme.title(title)));ProfileGuiStyle.frame(m.inv);return m;}
    private void button(Menu m,int slot,Material icon,String title,Runnable action,String...lore){m.inv.setItem(slot,action==null?GuiTheme.button(icon,title,lore):GuiTheme.action(icon,title,lore));if(action!=null)m.actions.put(slot,action);}
    private void show(Player p,Menu menu){
        if(menu.physical&&!near(p,menu.patron)||!canAct(p))return;
        if(menu.view.equals("npc")&&p.getOpenInventory().getTopInventory().getHolder() instanceof Menu old&&old.view.equals("npc")&&old.owner.equals(menu.owner)&&old.patron==menu.patron&&old.inv.getSize()==menu.inv.getSize()){
            for(int slot=0;slot<old.inv.getSize();slot++)if(!Objects.equals(old.inv.getItem(slot),menu.inv.getItem(slot)))old.inv.setItem(slot,menu.inv.getItem(slot));
            old.actions.clear();old.actions.putAll(menu.actions);return;
        }
        p.openInventory(menu.inv);
    }
    private static String money(long cents){return EconomyManager.format(cents)+" $";}
    private long returningQuote(Player p,QuestCatalog.Patron patron,long full){
        return returningQuote(p,patron,full,false);
    }
    private long returningQuote(Player p,QuestCatalog.Patron patron,long full,boolean bonus){
        var b=board(p.getUniqueId());
        long ranked=full*rankTier.apply(p.getUniqueId()).questPercent()/100;
        if(!bonus&&b!=null){var stats=b.account().stats(patron);ranked=QuestRules.repeatQuote(ranked,stats.completed+1,stats.highestCompleted);}
        return QuestRules.returningQuote(ranked,b==null?0:b.account().stats(patron).recoveryRemaining);
    }
    /** The player's paid rank (Premium Plus/Pro raise every contract reward); wired by CorePlugin. */
    private java.util.function.Function<UUID,pl.lokos.core.premium.PremiumTier> rankTier=id->pl.lokos.core.premium.PremiumTier.NONE;
    public void setRankTier(java.util.function.Function<UUID,pl.lokos.core.premium.PremiumTier> tier){rankTier=java.util.Objects.requireNonNull(tier);}
    private String offerQuote(Player p,QuestCatalog.Patron patron,long full){return QuestPresentation.quote(full,returningQuote(p,patron,full));}
    private void title(Player p,String heading,String detail,QuestFeedback.Cue cue){
        if(!canAct(p)||combat.tagged(p.getUniqueId(),System.currentTimeMillis())||focused.containsKey(p.getUniqueId()))return;
        feedback(p,cue);
        p.showTitle(net.kyori.adventure.title.Title.title(Colors.color("&#FFE47A"+heading),Colors.color("&#89E5B0"+detail),net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(150),java.time.Duration.ofMillis(2400),java.time.Duration.ofMillis(300))));
    }
    private void accepted(Player p,QuestCatalog.Patron patron){
        var b=board(p.getUniqueId());if(b==null||b.job()==null)return;
        if(b.job().teamTask()){
            Member member=b.job().member(p.getUniqueId());
            Messages.info(p,"Zadanie zespołowe • twoja rola&8: &e"+member.role+".");
            for(var goal:b.job().goalsFor(member))Messages.info(p,"Twój cel&8: &f"+goal.label()+" &e0/"+goal.target()+".");
        }
        if(patron==QuestCatalog.Patron.KARTOGRAF)p.sendMessage(pl.lokos.core.helpers.Colors.color(
                "&#FFE47A» &#BBC8D7Wybierz sektor do zbadania: &#9CF2FF[Otwórz mapę sektorów]")
                .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/mapa"))
                .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(pl.lokos.core.helpers.Colors.color("&#9CF2FFKliknij, aby otworzyć /mapa"))));
        title(p,b.job().bonus?"OPERACJA SPECJALNA":b.job().teamTask()?"WSPÓLNA OPERACJA":"PRZYJĄŁEŚ ZADANIE",patron.title()+" • czas: "+time(b.job().deadline-System.currentTimeMillis()),QuestFeedback.Cue.ACCEPT);
    }
    private static String time(long millis){long minutes=Math.max(0,(millis+59_999)/60_000);return minutes>=60?(minutes/60)+" h "+(minutes%60)+" min":minutes+" min";}
    private QuestRules.Night activeNight(long at){return QuestRules.active(at);}
    private int night(QuestCatalog.Patron patron,Player player){var n=activeNight(System.currentTimeMillis());return n!=null&&n.patron()==patron?n.multiplier():100;}
    private String deadline(Job j){return QuestPresentation.deadline(j,System.currentTimeMillis());}
    private void open(Player p,QuestCatalog.Patron patron){
        if(!calm(p)||!near(p,patron))return;Board b=displayBoard(p.getUniqueId());if(b==null)return;
        Menu m=menu(p,patron,54,patron.title()+" • Zlecenia","npc",true);var a=b.account();var s=a.stats(patron);
        button(m,4,Material.valueOf(patron.icon()),patron.color()+patron.title(),null,"Ukończone zlecenia: "+s.completed+"/50",perk(patron),"Przyjmij • wykonaj cel • wróć do tego NPC");
        button(m,49,Material.BARRIER,"Zamknij",p::closeInventory);
        if(eventContracts!=null)button(m,47,Material.WRITABLE_BOOK,"Kontrakty eventowe",()->eventContracts.accept(p,patron),
                "Dodatkowe zadania na czas wydarzenia.","Nie liczą się do 50 zleceń tego NPC.","Przyjmij • wykonaj cel • odbierz odznakę.");
        button(m,45,Material.CHEST,"Zapasy do pracy",()->supplies.accept(p,NpcKind.parse(patron.id())),"Nasiona, narzędzia i prowiant tego NPC.","Kupujesz za pieniądze ($), odbierasz w /odbierz.");
        // A finished master (50/50, nothing in progress) never sees "Zrezygnuj ze współpracy": there is nothing to resign
        // from. Older accounts still bound to this NPC get the same view; joining the next NPC releases them for free.
        if(s.completed>=50&&(b.job()==null||b.job().patron()!=patron)){
            // Finished master: no joining again, the NPC thanks the player and points to the next NPC.
            button(m,13,Material.valueOf(patron.icon()),patron.color()+masterName(patron),null,"Ukończone zlecenia: 50/50","Twoje tagi, ikona i cząsteczki: /profil → Mistrzostwa.");
            if(b.job()!=null)button(m,22,Material.GRAY_DYE,"Zlecenie mistrza",null,"Najpierw dokończ obecne zlecenie u: "+b.job().patron().title()+".");
            else offerCard(p,m,22,QuestCatalog.task(patron,QuestRules.masterNumber(patron,System.currentTimeMillis()),true),true,night(patron,p));
            button(m,31,Material.BOOK,"Zlecenia mistrza",null,"Masz 50/50, więc możesz brać trudne zlecenia bez końca.","Najwyżej "+QuestRules.MASTER_DAILY+" dziennie, razem u wszystkich NPC.","Codziennie inne cele. Płacą 1,5 raza więcej.",
                    "Możesz je brać także wtedy, gdy pracujesz już u kolejnego NPC.");
            show(p,m);return;
        }
        var currentPatron=QuestCatalog.Patron.parse(a.patron);
        boolean releasedMaster=currentPatron!=null&&a.stats(currentPatron).completed>=50&&b.job()==null;
        if(!a.patron.equals(patron.id())&&!(b.job()!=null&&b.job().patron()==patron)){
            if(a.patron.isBlank()||releasedMaster){
                var t=QuestCatalog.task(patron,Math.min(50,s.completed+1));
                var preview=new ArrayList<String>();preview.addAll(QuestDetails.card(patron,t.goals(),time(QuestRules.duration(false,patron==QuestCatalog.Patron.KARTOGRAF&&p.getWorld().hasStorm())),offerQuote(p,patron,QuestRules.reward(t,false,false,night(patron,p)))));

                if(s.recoveryRemaining>0)preview.add("Powrót: "+QuestRules.recoveryPercent(s.recoveryRemaining)+"% zapłaty • jeszcze "+s.recoveryRemaining+" zwykłych zleceń.");
                preview.add("Zlecenie wybierzesz po dołączeniu.");
                button(m,13,Material.valueOf(patron.icon()),s.completed>=50?"Mistrzostwo • 50/50":"Podgląd zlecenia",null,s.completed>=50?new String[]{"Wszystkie zadania tego NPC masz już za sobą.","Tagi i efekty znajdziesz w /profil."}:preview.toArray(String[]::new));
                if(b.job()!=null)button(m,31,Material.GRAY_DYE,"Dołączysz po zleceniu mistrza",null,"Dokończ albo porzuć zlecenie mistrza u: "+b.job().patron().title()+".","Potem dołączysz tu bez opłaty.");
                else button(m,31,Material.LIME_DYE,"Dołącz bez opłaty",()->change(p,()->repository.join(p.getUniqueId(),p.getName(),patron),()->{title(p,"DOŁĄCZYŁEŚ DO NPC",patron.title()+" • wybierz swoje zlecenie",QuestFeedback.Cue.JOIN);open(p,patron);}),
                        "Dołączenie nic nie kosztuje.",a.freeExit(patron)?"Odejść za darmo możesz raz, zanim wykonasz pierwszy cel.":"Później odejście kosztuje materiały. Zobaczysz jakie.","Możesz należeć tylko do jednego NPC.");
            }else button(m,22,Material.GRAY_DYE,"Należysz do innego NPC",null,"Obecny NPC: "+QuestCatalog.Patron.parse(a.patron).title(),"Najpierw zakończ tam współpracę.");
            show(p,m);return;
        }
        if(b.job()!=null&&b.job().master&&b.job().patron()==patron)button(m,38,Material.RED_DYE,"Porzuć zlecenie mistrza",()->dropMaster(p,b.job()),"Nic nie kosztuje. Nie dostaniesz zapłaty.","Twoje 50/50 zostaje, a oddane materiały wrócą do /odbierz.");
        else if(b.job()==null||b.job().patron()==patron)button(m,42,Material.RED_DYE,"Zrezygnuj ze współpracy",()->exitMenu(p,patron),"Zobaczysz koszt, zanim potwierdzisz.");
        if(b.job()!=null){
            Job j=b.job();Member member=j.member(p.getUniqueId());
            if(j.patron()!=patron){button(m,22,Material.GRAY_DYE,"Aktywne zlecenie u innego NPC",null);show(p,m);return;}
            var instructions=new ArrayList<String>();instructions.add("Operacja: "+QuestDialogue.operation(patron,j.number));instructions.add(orderTitle(QuestCatalog.task(patron,j.number,j.bonus),j.master));
            if(j.expeditionSupport>0)instructions.add("Bonus z Zaplecza wypraw &8: &#89E5B0+"+PlotExpeditionSupport.deadlinePercent(j.expeditionSupport)+"% czasu");
            if(j.teamTask())instructions.add("Twoja rola: "+member.role);instructions.add(j.teamTask()?"Zadanie zespołowe • cel dzielicie po połowie":"Zlecenie dla jednej osoby");instructions.add("");instructions.addAll(QuestDetails.card(patron,j.goalsFor(member),time(j.deadline-System.currentTimeMillis()),QuestPresentation.quote(j,member,System.currentTimeMillis())));
            button(m,13,Material.WRITABLE_BOOK,j.master?"Zlecenie mistrza":(j.bonus?"Bonusowe zlecenie • ":"Zlecenie • ")+j.number+"/50",null,instructions.toArray(String[]::new));
            int[] cells={20,24};for(int i=0;i<j.goals.size();i++){var g=j.goals.get(i);var lines=new ArrayList<String>();for(var part:j.members)lines.add(part.name+(part.player.equals(a.player)?" (Ty)":"")+": "+part.progress.getOrDefault(g.key(),0)+"/"+j.goalsFor(part).get(i).target());
                lines.add(QuestDetails.instruction(j.goalsFor(member).get(i)));lines.add(QuestInventory.materialJob(j)?"Oddaj wskazaną ilość po wykonaniu celu.":"Odkrywaj tereny wskazane w zleceniu.");button(m,cells[i],Material.valueOf(g.icon()),g.label(),null,lines.toArray(String[]::new));}
            int percent=j.percent(member);
            button(m,22,percent==100?Material.EMERALD:Material.EXPERIENCE_BOTTLE,"Postęp zlecenia: "+percent+"%",null,j.ready()?"Zlecenie zakończone • oddaj je temu NPC":percent==100?"Twój wkład gotowy • poczekaj na partnera":"Wykonuj pokazane cele.",deadline(j));
            String quote=QuestPresentation.quote(j,member,System.currentTimeMillis());
            button(m,31,Material.GOLD_INGOT,"Twoja wypłata",null,quote,member.recoveryPercent>0&&member.recoveryPercent<100?"Powrót do NPC: "+member.recoveryPercent+"% stawki.":"Dostajesz pełną zapłatę.","Ubezpieczenie: "+(member.insured?"aktywne":"brak"),"Bonus nocny: ×"+QuestRules.formatMultiplier(j.nightMultiplier),j.syncEarned?"Premia za wspólne oddanie +10% już wliczona":j.teamTask()?"Wspólne oddanie przy NPC w 10 s: +10% dla każdego":"Pieniądze ($) wpadną od razu na konto.");
            if(j.number>=40&&!member.insured&&member.progress.isEmpty()&&System.currentTimeMillis()<=j.acceptedAt+60_000)button(m,30,Material.SHIELD,"Ubezpiecz przed rozpoczęciem pracy",()->insure(p,j),"Koszt: "+money(member.insuranceCents),"Spóźnisz się? Nie stracisz 13% zapłaty. Rezygnacja o połowę tańsza.","Kupisz je najpóźniej minutę po przyjęciu, przed pracą.");
            if(patron==QuestCatalog.Patron.KARTOGRAF)button(m,42,Material.FILLED_MAP,"Mapa sektorów",()->{p.closeInventory();p.performCommand("mapa");},
                    "Wybierz sektor ze zlecenia na mapie.","Strzałka pokaże kierunek i odległość.","Zaliczone sektory są zaznaczone na zielono.");
            button(m,40,percent==100?Material.EMERALD:Material.CLOCK,percent==100?"Oddaj ukończone zlecenie":"Wykonaj swój cel zlecenia",percent==100?()->handIn(p,j):null,"Oddaj u tego NPC na spawnie albo przy jego trofeum na działce.");
        }else if(s.completed>=50){button(m,22,Material.NETHER_STAR,"&#FFE47AWszystkie zlecenia ukończone!",null,"„Dziękuję! "+thanks(patron)+"”","","Tagi i cząsteczki wybierzesz w /profil.","Możesz od razu dołączyć do kolejnego NPC.");}
        else{
            int number=s.completed+1;var task=QuestCatalog.task(patron,number);int boost=night(patron,p);
            offerCard(p,m,20,task,false,boost);if(s.bonus)offerCard(p,m,24,QuestCatalog.task(patron,number,true),true,boost);
            button(m,11,Material.LIME_DYE,"Twój status • członek",null,"Ukończone: "+s.completed+"/50","Za każde zlecenie wracasz tutaj po wypłatę.");
            button(m,15,Material.CLOCK,"Warunki zlecenia",null,"Masz 24 godziny. Po czasie zapłata jest niższa o 13%.","Specjalne: ×1,5 pieniędzy, 2 h czasu.","Powtórzone zlecenia dają 25% zapłaty.","Zlecenia 40–50 możesz ubezpieczyć.","Noc: pieniądze do ×1,5; karnet ×"+QuestRules.formatMultiplier(boost));
            var plot=plots.managed(p);
            if(plot!=null&&!plot.members().isEmpty()){
                if(a.teamDecision(plot.id())==null)button(m,31,Material.PLAYER_HEAD,"Poznaj wspólne zlecenia",()->teamQuestion(p,patron,plot.id()),"Masz działkę z członkami • możecie pracować razem.","Każdy robi połowę celu. Razem dostajecie o 25% więcej.","Kliknij, aby wybrać: tak albo nie.");
                else if("YES".equals(a.teamDecision(plot.id())))button(m,31,Material.PLAYER_HEAD,"Zlecenie z członkiem działki",()->partners(p,patron),"Obaj przyjdźcie do mnie na spawn.","Każdy ma przypisaną część celu i część nagrody.");
            }
        }
        show(p,m);
    }
    private void offerCard(Player p,Menu m,int slot,QuestCatalog.Task task,boolean bonus,int boost){
        boolean rain=m.patron==QuestCatalog.Patron.KARTOGRAF&&p.getWorld().hasStorm();
        long full=QuestRules.reward(task,bonus,false,boost);
        var lines=new ArrayList<>(QuestDetails.card(task.patron(),task.goals(),time(QuestRules.duration(bonus,rain)),QuestPresentation.quote(full,returningQuote(p,m.patron,full,bonus))));
        lines.add("Operacja: "+QuestDialogue.operation(task.patron(),task.number()));
        boolean master=master(p,m.patron);
        if(!bonus&&!master){var mine=board(p.getUniqueId());int done=mine==null?0:mine.account().stats(m.patron).completed,left=QuestRules.KEY_EVERY-done%QuestRules.KEY_EVERY;if(done<50)lines.add(left==1?"&#89E5B0Za to zlecenie dostaniesz też "+QuestRules.key(done+1).keyName()+".":"&#BBC8D7Do klucza zostało zleceń: "+left+".");}
        if(master)lines.add("Najwyżej "+QuestRules.MASTER_DAILY+" zlecenia mistrza dziennie. Jutro będą inne cele.");
        else if(bonus)lines.add("Zlecenie specjalne nie liczy się do 50/50.");
        int remaining=board(p.getUniqueId()).account().stats(m.patron).recoveryRemaining;if(remaining>0)lines.add("Powrót do NPC • pełna zapłata za "+remaining+" zwykłe zlecenia.");
        lines.add("Kliknij, aby przejrzeć i przyjąć zlecenie.");button(m,slot,bonus?Material.NETHER_STAR:Material.valueOf(task.goals().getFirst().icon()),master?"&#FFE47AZlecenie mistrza ×1,5 • "+orderTitle(task,true):bonus?"Operacja specjalna ×1,5 • "+task.title():task.title(),()->acceptMenu(p,m.patron,bonus),lines.toArray(String[]::new));
    }
    private boolean master(Player p,QuestCatalog.Patron patron){var b=board(p.getUniqueId());return b!=null&&b.account().stats(patron).completed>=50;}
    /** A master order has no stage number. */
    private static String orderTitle(QuestCatalog.Task task,boolean master){return master?task.title().replaceFirst(" • etap .*$",""):task.title();}
    private void dropMaster(Player p,Job job){
        if(!calm(p)||!busy.add(p.getUniqueId()))return;
        repository.dropMaster(p.getUniqueId(),p.getName(),job.id).whenComplete((row,error)->main(()->{
            busy.remove(p.getUniqueId());if(error!=null){failure(p,error);return;}
            remember(p.getUniqueId(),row);sidebarFocus.clear(p.getUniqueId());sidebarRefresh.accept(p);
            Messages.info(p,"Zlecenie mistrza porzucone. Możesz wziąć je jeszcze raz.");open(p,job.patron());
        }));
    }
    private void acceptMenu(Player p,QuestCatalog.Patron patron,boolean bonus){
        Board b=board(p.getUniqueId());if(b==null||b.job()!=null)return;boolean master=bonus&&master(p,patron);int number=master?QuestRules.masterNumber(patron,System.currentTimeMillis()):b.account().stats(patron).completed+1;var task=QuestCatalog.task(patron,number,bonus);
        boolean rain=patron==QuestCatalog.Patron.KARTOGRAF&&p.getWorld().hasStorm();int boost=night(patron,p);long full=QuestRules.reward(task,bonus,false,boost);long quote=returningQuote(p,patron,full,bonus);
        Menu m=menu(p,patron,27,master?"Przyjmij zlecenie mistrza":bonus?"Przyjmij operację specjalną":"Przyjmij zlecenie","accept",true);
        int support=plots.expeditionSupportLevel(p.getUniqueId());
        var lines=new ArrayList<>(QuestDetails.card(patron,task.goals(),time(PlotExpeditionSupport.duration(QuestRules.duration(bonus,rain),support)),QuestPresentation.quote(full,quote)));if(b.account().stats(patron).recoveryRemaining>0)lines.add("Po powrocie: "+QuestRules.recoveryPercent(b.account().stats(patron).recoveryRemaining)+"% zapłaty za to zlecenie.");lines.add("Z zadań, skupu i wypraw zarobisz razem do 3 000 $ dziennie.");lines.add("Limit sprawdzamy, zanim przyjmiesz zlecenie.");lines.add("Limit wyczerpany? Zlecenie poczeka do jutra.");if(rain)lines.add("Deszcz utrudnia szlaki • dostałeś +15% czasu.");
        if(support>0){lines.add("Zaplecze wypraw &8: &#89E5B0+"+PlotExpeditionSupport.deadlinePercent(support)+"% czasu.");lines.add("Karnet za zlecenie &8: &#89E5B0+"+PlotExpeditionSupport.passPercent(support)+"% (gdy Zaplecze wypraw działa przy oddaniu).");}
        button(m,4,Material.WRITABLE_BOOK,orderTitle(task,master),null,lines.toArray(String[]::new));
        button(m,10,Material.LIME_DYE,"Przyjmij bez opłaty",()->accept(p,new QuestRepository.Offer(p.getUniqueId(),p.getName(),patron,null,null,"",bonus,rain,number,boost,System.currentTimeMillis(),pl.lokos.core.helpers.NightBonus.active(p.getWorld())),false),"Cel i czas zobaczysz u góry ekranu.","/zlecenie pokazuje szczegóły.",master?"Możesz je porzucić za darmo.":"Odejście: "+costText(repository.exitCost(b)));
        if(number>=40)button(m,16,Material.SHIELD,"Przyjmij z ubezpieczeniem",()->accept(p,new QuestRepository.Offer(p.getUniqueId(),p.getName(),patron,null,null,"",bonus,rain,number,boost,System.currentTimeMillis(),pl.lokos.core.helpers.NightBonus.active(p.getWorld())),true),"Koszt: "+money(QuestRules.insurance(quote)),"Bez kary za spóźnienie. Rezygnacja o połowę tańsza.");
        button(m,22,Material.ARROW,"Wróć bez przyjmowania",()->open(p,patron));show(p,m);
    }
    private void accept(Player p,QuestRepository.Offer offer,boolean insured){
        if(!calm(p)||!near(p,offer.patron())||!busy.add(p.getUniqueId()))return;
        if(offer.partner()!=null&&!busy.add(offer.partner())){busy.remove(p.getUniqueId());return;}UUID job=UUID.randomUUID();
        CompletableFuture<?> result;
        if(insured){long fee=QuestRules.insurance(returningQuote(p,offer.patron(),QuestRules.reward(QuestCatalog.task(offer.patron(),offer.expectedNumber(),offer.bonus()),offer.bonus(),offer.partner()!=null,offer.expectedNight()),offer.bonus()));
            result=economy.questTransaction(Map.of(p.getUniqueId(),p.getName()),Map.of(p.getUniqueId(),-fee),"quest:accept:"+job,repository.acceptInsured(offer,job));
        }else result=repository.accept(offer,job);
        result.whenComplete((v,error)->main(()->{
            busy.remove(p.getUniqueId());if(offer.partner()!=null)busy.remove(offer.partner());if(error!=null){failure(p,error);return;}
            p.closeInventory();
            // A night contract gets its own night jingle (pack sound quest.night).
            if(offer.worldNight()){pl.lokos.core.gui.CoreSounds.play(p,pl.lokos.core.gui.CoreSounds.QUEST_NIGHT,1f,1f);
                if(offer.partner()!=null)pl.lokos.core.gui.CoreSounds.play(Bukkit.getPlayer(offer.partner()),pl.lokos.core.gui.CoreSounds.QUEST_NIGHT,1f,1f);}
            refresh(p,()->{accepted(p,offer.patron());Messages.success(p,"Przyjęto zlecenie. Pełny opis i postęp: /zlecenie. Po wykonaniu wróć do "+offer.patron().genitive()+" na spawn.");
                if(offer.partner()!=null){var partner=Bukkit.getPlayer(offer.partner());if(partner!=null)refresh(partner,()->{partner.closeInventory();accepted(partner,offer.patron());Messages.success(partner,"Przyjęto wspólne zlecenie. Każdy robi swoją połowę.");});}
            });
        }));
    }
    private void insure(Player p,Job j){var member=j.member(p.getUniqueId());if(member==null||!busy.add(p.getUniqueId()))return;
        economy.questTransaction(Map.of(p.getUniqueId(),p.getName()),Map.of(p.getUniqueId(),-member.insuranceCents),"quest:insure:"+j.id,repository.insure(p.getUniqueId(),j.id,System.currentTimeMillis())).whenComplete((v,e)->main(()->{busy.remove(p.getUniqueId());if(e!=null)failure(p,e);else refresh(p,()->open(p,j.patron()));}));
    }
    private void handIn(Player p,Job shown){
        if(QuestInventory.materialJob(shown)&&!shown.member(p.getUniqueId()).itemsDelivered){deliver(p,shown);return;}
        if(!calm(p)||!near(p,shown.patron())||!busy.add(p.getUniqueId()))return;
        boolean togetherAtClick=shown.teamTask()&&shown.members.stream().allMatch(m->{var member=Bukkit.getPlayer(UUID.fromString(m.player));return member!=null&&canActForSettlement(member)&&near(member,shown.patron());});
        repository.handIn(p.getUniqueId(),shown.id,System.currentTimeMillis(),togetherAtClick).whenComplete((j,error)->main(()->{
            if(error!=null){busy.remove(p.getUniqueId());failure(p,error);return;}
            sidebarFocus.clear(p.getUniqueId());sidebarRefresh.accept(p);
            if(!j.handed()){busy.remove(p.getUniqueId());refresh(p,()->{Messages.info(p,"Oddałeś swój wkład. Partner musi też porozmawiać z tym NPC.");open(p,j.patron());});return;}
            boolean together=j.syncEarned;
            Map<UUID,Long> payouts=repository.payouts(j,together);Map<UUID,String> names=new HashMap<>();Map<UUID,byte[]> trophies=new HashMap<>();
            try{for(var member:j.members){UUID id=UUID.fromString(member.player);names.put(id,member.name);trophies.put(id,trophy(j.patron(),member.name,id).serializeAsBytes());}}
            catch(RuntimeException problem){busy.remove(p.getUniqueId());failure(p,problem);return;}
            Map<UUID,QuestRepository.PassContext> passContext=new HashMap<>();
            Map<UUID,pl.lokos.core.pass.BattlePassRepository.Award> passAwards=new java.util.concurrent.ConcurrentHashMap<>();
            for(var member:j.members){UUID id=UUID.fromString(member.player);Player target=Bukkit.getPlayer(id);
                passContext.put(id,new QuestRepository.PassContext(battlePass==null?100:battlePass.activeEventMultiplier(),
                        (j.nightMultiplier<=5?j.nightMultiplier*100:j.nightMultiplier)));}
            economy.questTransaction(names,payouts,"quest:pay:"+j.id,repository.settle(j.id,payouts,together,trophies,System.currentTimeMillis(),Map.copyOf(passContext),passAwards))
                    .whenComplete((changed,problem)->main(()->{
                        busy.remove(p.getUniqueId());
                        if(problem!=null){failure(p,problem);refresh(p,()->{});return;}
                        if(Boolean.TRUE.equals(changed)){announceCompletion(j);if(battlePass!=null)passAwards.forEach(battlePass::committedQuestAward);}
                        for(var member:j.members){UUID id=UUID.fromString(member.player);Player target=Bukkit.getPlayer(id);if(target==null)continue;
                            boolean hadBonus=Optional.ofNullable(board(id)).map(b->b.account().stats(j.patron()).bonus).orElse(false);
                            int hadRecord=Optional.ofNullable(board(id)).map(b->b.account().stats(j.patron()).highestCompleted).orElse(50);
                            boolean hadMastery=Optional.ofNullable(board(id)).map(b->b.appearance().unlocked().contains(j.patron)).orElse(false);
                            refresh(target,()->{
                                if(!Boolean.TRUE.equals(changed))return;Board updated=board(id);int count=updated.account().stats(j.patron()).completed;
                                target.sendMessage(QuestChat.settled(target,j.patron(),money(payouts.get(id)),count,j.master));
                                var lines=new ArrayList<String>();var cues=new ArrayList<QuestFeedback.Cue>();cues.add(QuestFeedback.Cue.COMPLETE);lines.add("UKOŃCZYŁEŚ ZADANIE!|+"+money(payouts.get(id))+(j.master?" • zlecenie mistrza":" • "+count+"/50 u "+j.patron().genitive()));
                                if(j.members.stream().mapToLong(part->part.finishedAt).max().orElseThrow()>j.deadline&&!member.insured){lines.add("Ehh… liczyłem na Ciebie.|Trzymaj chociaż "+money(payouts.get(id))+" za tę pracę.");cues.add(QuestFeedback.Cue.LATE);}
                                else if(!hadBonus&&updated.account().stats(j.patron()).bonus){lines.add("Mam dla Ciebie operację specjalną!|Inne cele, pieniądze ×1,5 i 2 godziny. Zajrzyj do oferty.");cues.add(QuestFeedback.Cue.BONUS);}
                                boolean master=count==50&&!j.bonus&&!hadMastery;
                                if(!j.bonus&&!master&&count>hadRecord&&count%QuestRules.KEY_EVERY==0){lines.add("Nagroda za "+count+" zleceń!|"+QuestRules.key(count).keyName()+" czeka w /odbierz.");cues.add(QuestFeedback.Cue.BONUS);}
                                if(master){lines.add("Zostałeś mistrzem!|Trofeum i klucz: /odbierz • ikona, prefiks i cząsteczki: /profil");cues.add(QuestFeedback.Cue.MASTER);
                                    lines.add("Wszystkie zlecenia ukończone!|Dziękuję! "+thanks(j.patron()));cues.add(QuestFeedback.Cue.TALK);
                                    lines.add("Jesteś wolny!|Nie jesteś już przypisany do mnie. Odwiedź kolejnego mistrza na spawnie.");cues.add(QuestFeedback.Cue.JOIN);
                                    celebrate(target,j.patron());}
                                else{lines.add(j.master?"Świetna robota, mistrzu!|Następne zlecenie znajdziesz u mnie. Najwyżej "+QuestRules.MASTER_DAILY+" dziennie.":"Dziękuję za pomoc!|"+QuestDialogue.completion(j.patron()));cues.add(QuestFeedback.Cue.TALK);}
                                dialog(target,j.patron(),lines,cues,()->{if(near(target,j.patron()))open(target,j.patron());});

                            });
                        }
                    }));
        }));
    }
    private void deliver(Player p,Job shown){
        if(!calm(p)||!near(p,shown.patron())||!busy.add(p.getUniqueId()))return;
        UUID op=UUID.randomUUID();final byte[] before;final QuestInventoryItems.Delivery delivery;
        try{before=PlayerInventorySnapshot.capture(p);delivery=QuestInventoryItems.delivery(shown,p);}catch(Exception failure){busy.remove(p.getUniqueId());failure(p,failure);return;}
        p.closeInventory();repository.prepareDelivery(p.getUniqueId(),p.getName(),shown.id,op,delivery.plan().cost(),before,delivery.refunds(),System.currentTimeMillis()).whenComplete((reservation,error)->main(()->{
            if(error!=null){busy.remove(p.getUniqueId());failure(p,error);return;}
            boolean touched=false;String file="quest-delivery-"+op+".json";
            try{
                if(!canActForSettlement(p)||!near(p,shown.patron())||!Arrays.equals(before,PlayerInventorySnapshot.capture(p))){
                    repository.finishDelivery(p.getUniqueId(),p.getName(),op,false,System.currentTimeMillis()).whenComplete((row,e)->main(()->{busy.remove(p.getUniqueId());if(e==null){remember(p.getUniqueId(),row);Messages.info(p,"Ekwipunek zmienił się. Porozmawiaj z NPC ponownie.");}else uncertainExit(p,op,e);}));return;
                }
                receipts.save(file,new com.google.gson.Gson().toJson(Map.of("operation",op.toString(),"player",p.getUniqueId().toString(),"state","BEGIN","before",Base64.getEncoder().encodeToString(before))));
                touched=true;QuestInventoryItems.apply(p,delivery);p.updateInventory();p.saveData();
                receipts.save(file,new com.google.gson.Gson().toJson(Map.of("operation",op.toString(),"player",p.getUniqueId().toString(),"state","APPLIED","after",Base64.getEncoder().encodeToString(PlayerInventorySnapshot.capture(p)))));
                repository.finishDelivery(p.getUniqueId(),p.getName(),op,true,System.currentTimeMillis()).whenComplete((row,e)->main(()->{
                    busy.remove(p.getUniqueId());if(e!=null){uncertainExit(p,op,e);return;}remember(p.getUniqueId(),row);
                    for(var member:row.job().members){UUID other=UUID.fromString(member.player);if(!other.equals(p.getUniqueId())){Player partner=Bukkit.getPlayer(other);if(partner!=null)refresh(partner,()->{});}}
                    Messages.success(p,"Materiały oddane. Reszta została u Ciebie.");
                    if(calm(p)&&near(p,row.job().patron()))handIn(p,row.job());
                }));
            }catch(Exception failure){busy.remove(p.getUniqueId());if(touched)uncertainExit(p,op,failure);else repository.finishDelivery(p.getUniqueId(),p.getName(),op,false,System.currentTimeMillis()).whenComplete((row,e)->main(()->{if(e==null)remember(p.getUniqueId(),row);else uncertainExit(p,op,e);failure(p,failure);}));}
        }));
    }
    private void announceCompletion(Job job){
        if(notifications==null)return;
        var snapshots=new LinkedHashMap<UUID,CompletableFuture<Board>>();
        for(var member:job.members)snapshots.put(UUID.fromString(member.player),repository.load(UUID.fromString(member.player),member.name));
        CompletableFuture.allOf(snapshots.values().toArray(CompletableFuture[]::new)).whenComplete((unused,error)->main(()->{
            if(error!=null){plugin.getLogger().log(java.util.logging.Level.WARNING,"Nie odczytano danych do ogłoszenia zlecenia "+job.id,error);return;}
            // An incognito/offline member suppresses the shared announcement, including the other nickname.
            if(!QuestChat.announcementVisible(job,this::publicIdentity))return;
            Map<UUID,Integer> stages=new LinkedHashMap<>();
            snapshots.forEach((id,future)->{Board fresh=future.join();remember(id,fresh);stages.put(id,fresh.account().stats(job.patron()).completed);});
            notifications.broadcast(NotificationPreferences.Category.QUESTY,viewer->QuestChat.announcement(job,stages,playerHover,viewer));
            // Someone else's finished quest no longer covers other players' screens with a title.
        }));
    }
    private boolean canActForSettlement(Player p){return !closed&&p.isOnline()&&!p.isDead()&&!blocked.test(p.getUniqueId())&&pl.lokos.core.security.GameplayAccess.allModes(p)&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis());}
    /** Proximity remains valid while the existing quest operation holds its per-player busy lock. */
    public boolean localNpcAvailable(Player p){return ready.getAsBoolean()&&canActForSettlement(p);}
    private ItemStack trophy(QuestCatalog.Patron patron,String name,UUID id){
        return QuestTrophyItems.create(patron,name,id);
    }
    private String costText(Map<String,Integer> cost){if(cost.isEmpty())return "za darmo (jeszcze nic nie wykonałeś)";return cost.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(e->e.getValue()+" × "+itemName(e.getKey())).collect(java.util.stream.Collectors.joining(", "));}
    private static String itemName(String id){return pl.lokos.core.helpers.PolishMaterials.name(id);}
    private void exitMenu(Player p,QuestCatalog.Patron patron){
        Board b=board(p.getUniqueId());if(b==null||!b.account().patron.equals(patron.id()))return;var cost=repository.exitCost(b);
        Menu m=menu(p,patron,27,"Zakończ współpracę","exit",true);
        button(m,4,Material.RED_DYE,"Odejście od NPC",null,"Koszt: "+costText(cost),"Weźmiemy tylko zwykłe materiały, bez nazw i zaklęć.","Stracisz obecne zlecenie i jego postęp.","Zostanie Ci zleceń: "+Math.max(0,b.account().stats(patron).completed-QuestRules.EXIT_ROLLBACK)+"/50.",b.account().stats(patron).highestCompleted>0?"Gdy wrócisz, 3 pierwsze zlecenia dadzą 70%, 80% i 90% zapłaty.":"Możesz wrócić i dostawać pełną zapłatę.","Za powtórzone zlecenia nie ma drugi raz kluczy.",b.job()!=null&&b.job().teamTask()?"Wspólne zadanie zostanie zakończone także dla partnera.":"Zdobyte mistrzostwa zostają. Oddane materiały wrócą do /odbierz.");
        button(m,10,Material.RED_DYE,"Potwierdzam i oddaję materiały",()->exit(p,patron,cost),"Koszt: "+costText(cost),"To kończy współpracę z tym NPC.");
        button(m,16,Material.LIME_DYE,"Zostaję u NPC",()->open(p,patron));show(p,m);
    }
    private static ItemStack[] afterCost(ItemStack[] contents,Map<String,Integer> cost){
        var slots=Arrays.stream(contents).map(i->i==null?new QuestItemCosts.Slot("AIR",0,false):new QuestItemCosts.Slot(i.getType().name(),i.getAmount(),i.hasItemMeta())).toList();
        int[] planned;
        try{planned=QuestItemCosts.plan(slots,cost);}catch(IllegalArgumentException missing){String message=missing.getMessage();for(String item:cost.keySet())message=message.replace(item,itemName(item));throw new IllegalArgumentException(message);}
        ItemStack[] result=new ItemStack[contents.length];
        for(int i=0;i<contents.length;i++)if(contents[i]!=null&&planned[i]>0){result[i]=contents[i].clone();result[i].setAmount(planned[i]);}
        return result;
    }
    private void exit(Player p,QuestCatalog.Patron patron,Map<String,Integer> cost){
        if(!calm(p)||!near(p,patron)||!busy.add(p.getUniqueId()))return;UUID operation=UUID.randomUUID();
        final byte[] before;final ItemStack[] after;
        try{before=PlayerInventorySnapshot.capture(p);after=afterCost(p.getInventory().getStorageContents(),cost);}catch(Exception error){busy.remove(p.getUniqueId());failure(p,error);return;}
        p.closeInventory();repository.prepareExit(p.getUniqueId(),p.getName(),patron,operation,cost,before,System.currentTimeMillis()).whenComplete((exit,error)->main(()->{
            if(error!=null){busy.remove(p.getUniqueId());failure(p,error);return;}
            boolean touched=false;
            try{
                if(!p.isOnline()||p.isDead()||!near(p,patron)||!Arrays.equals(before,PlayerInventorySnapshot.capture(p))){
                    repository.finishExit(p.getUniqueId(),p.getName(),operation,false).whenComplete((row,e)->main(()->{busy.remove(p.getUniqueId());if(e==null)remember(p.getUniqueId(),row);else failure(p,e);}));return;
                }
                receipts.save("quest-exit-"+operation+".json",new com.google.gson.Gson().toJson(Map.of("operation",operation.toString(),"player",p.getUniqueId().toString(),"state","BEGIN","before",Base64.getEncoder().encodeToString(before))));
                touched=true;p.getInventory().setStorageContents(after);p.updateInventory();p.saveData();
                receipts.save("quest-exit-"+operation+".json",new com.google.gson.Gson().toJson(Map.of("operation",operation.toString(),"player",p.getUniqueId().toString(),"state","APPLIED","after",Base64.getEncoder().encodeToString(PlayerInventorySnapshot.capture(p)))));
                repository.finishExit(p.getUniqueId(),p.getName(),operation,true).whenComplete((row,problem)->main(()->{
                    busy.remove(p.getUniqueId());if(problem!=null){uncertainExit(p,operation,problem);return;}remember(p.getUniqueId(),row);try{receipts.save("quest-exit-"+operation+".json",new com.google.gson.Gson().toJson(Map.of("operation",operation.toString(),"player",p.getUniqueId().toString(),"state","DONE")));}catch(IOException cleanup){plugin.getLogger().warning("Quest exit committed; receipt compaction failed: "+operation);}
                    title(p,"ZAKOŃCZYŁEŚ WSPÓŁPRACĘ","Postęp: "+row.account().stats(patron).completed+"/50",QuestFeedback.Cue.EXIT);Messages.success(p,"Zakończono współpracę. Koszt: "+costText(cost)+".");
                    for(var online:Bukkit.getOnlinePlayers())if(board(online.getUniqueId())!=null&&board(online.getUniqueId()).job()!=null&&board(online.getUniqueId()).job().id.equals(exit.job()))refresh(online,()->{});
                }));
            }catch(Exception problem){busy.remove(p.getUniqueId());if(touched)uncertainExit(p,operation,problem);else repository.finishExit(p.getUniqueId(),p.getName(),operation,false).whenComplete((row,e)->main(()->{if(e==null)remember(p.getUniqueId(),row);failure(p,problem);}));}
        }));
    }
    private void uncertainExit(Player p,UUID operation,Throwable problem){uncertain.add(p.getUniqueId());plugin.getLogger().log(java.util.logging.Level.SEVERE,"Quest exit requires inventory reconciliation: "+operation,problem);Messages.error(p,"Nie można potwierdzić operacji przedmiotów. Zgłoś obsłudze ID "+operation+". Materiały nie zostaną pobrane ponownie.");refresh(p,()->{});}
    private void teamQuestion(Player p,QuestCatalog.Patron patron,String plot){
        Menu m=menu(p,patron,27,"Wspólne zlecenia?","teamQuestion",true);
        button(m,4,Material.PLAYER_HEAD,"Wspólna praca na działce",null,"Każdy robi połowę celu.","Razem dostajecie o 25% więcej.","Uwaga: tego wyboru nie zmienisz do końca edycji.");
        button(m,10,Material.LIME_DYE,"Tak, chcę zapraszać członka",()->change(p,()->repository.teamChoice(p.getUniqueId(),p.getName(),plot,true),()->open(p,patron)));
        button(m,16,Material.RED_DYE,"Nie, zostaję przy własnych zadaniach",()->change(p,()->repository.teamChoice(p.getUniqueId(),p.getName(),plot,false),()->open(p,patron)));show(p,m);
    }
    private void partners(Player p,QuestCatalog.Patron patron){
        var plot=plots.managed(p);Board b=board(p.getUniqueId());if(plot==null||b==null||b.job()!=null||!"YES".equals(b.account().teamDecision(plot.id())))return;
        Menu m=menu(p,patron,54,"Wybierz partnera z działki","partners",true);
        button(m,4,Material.PLAYER_HEAD,"Zaproś jedną osobę",null,"Obaj musicie być online przy tym NPC na spawnie.","Druga osoba musi się zgodzić.");int slot=19;
        for(Player other:Bukkit.getOnlinePlayers()){
            if(other.equals(p)||!plot.memberOrOwner(other.getUniqueId()))continue;Board otherBoard=board(other.getUniqueId());boolean eligible=otherBoard!=null&&otherBoard.job()==null&&canAct(other)&&near(other,patron)&&(otherBoard.account().patron.isBlank()||otherBoard.account().patron.equals(patron.id()))&&otherBoard.account().stats(patron).completed<50;
            int number=otherBoard==null?0:Math.max(b.account().stats(patron).completed,otherBoard.account().stats(patron).completed)+1;
            if(slot>43)break;button(m,slot++,eligible?Material.PLAYER_HEAD:Material.GRAY_DYE,other.getName(),eligible?()->invite(p,other,patron,plot.id(),number):null,eligible?"Kliknij • zaproponuj wspólne zlecenie "+number+"/50":"Nie możecie mieć innych zleceń.","Potem każdy zobaczy swoją część.");
        }
        button(m,45,Material.ARROW,"Wróć",()->open(p,patron));show(p,m);
    }
    private void invite(Player owner,Player partner,QuestCatalog.Patron patron,String plot,int number){
        if(!calm(owner)||!calm(partner)||!near(owner,patron)||!near(partner,patron)||invites.containsKey(partner.getUniqueId())||invites.values().stream().anyMatch(i->i.owner().equals(owner.getUniqueId())))return;
        String invitation=owner.getUniqueId()+":"+partner.getUniqueId()+":"+patron.id();
        if(invitationCooldown.getOrDefault(invitation,0L)>System.currentTimeMillis()){Messages.info(owner,"Odczekaj dwie minuty przed kolejnym zaproszeniem tej osoby.");return;}
        invitationCooldown.put(invitation,System.currentTimeMillis()+120_000);
        var task=QuestCatalog.task(patron,number);int boost=night(patron,owner);long quote=QuestRules.reward(task,false,true,boost);
        Job allocation=new Job();allocation.goals=task.goals();
        for(Player participant:List.of(owner,partner)){Member m=new Member();m.player=participant.getUniqueId().toString();allocation.members.add(m);}
        QuestAssignment.assign(allocation,owner.getUniqueId());
        Invite invite=new Invite(owner.getUniqueId(),partner.getUniqueId(),patron,plot,number,boost,System.currentTimeMillis()+30_000,false);invites.put(partner.getUniqueId(),invite);
        String detail=board(partner.getUniqueId()).account().patron.equals(patron.id())?"Obaj już należymy do tego samego NPC.":"Przyjęcie dołączy Cię bez opłaty do tego NPC.";
        dialog(partner,patron,List.of("Pracujmy razem!|"+owner.getName()+" proponuje wspólne zadanie.","Każdy robi połowę, nagroda jest wspólna.|"+detail),()->{
            if(invites.get(partner.getUniqueId())!=invite||System.currentTimeMillis()>invite.expires())return;
            Menu m=menu(partner,patron,27,"Zaproszenie do zlecenia","invite",true);
            var lines=new ArrayList<String>();allocation.goalsFor(allocation.member(partner.getUniqueId())).forEach(g->lines.add("Twoja rola II: "+g.label()+" "+g.target()));allocation.goalsFor(allocation.member(owner.getUniqueId())).forEach(g->lines.add("Rola I • "+owner.getName()+": "+g.label()+" "+g.target()));lines.add("Twoja nagroda: "+offerQuote(partner,patron,QuestAssignment.quote(allocation,allocation.member(partner.getUniqueId()),quote)));lines.add("Nagroda właściciela: "+offerQuote(owner,patron,QuestAssignment.quote(allocation,allocation.member(owner.getUniqueId()),quote)));lines.add("Rezygnacja jednej osoby kończy wspólne zadanie.");lines.add("Razem u NPC w 10 s: dodatkowe +10%.");
            button(m,4,Material.PLAYER_HEAD,"Współpraca z "+owner.getName(),null,lines.toArray(String[]::new));
            button(m,10,Material.LIME_DYE,"Tak • przyjmuję wspólne zadanie",()->{
                if(invites.remove(partner.getUniqueId())!=invite||System.currentTimeMillis()>invite.expires()||!calm(owner)||!near(owner,patron)||!near(partner,patron)){Messages.info(partner,"Zaproszenie wygasło. Podejdźcie razem do NPC.");return;}
                // Partner's explicit click authorizes joining this patron and this exact shared stage.
                accept(owner,new QuestRepository.Offer(owner.getUniqueId(),owner.getName(),patron,partner.getUniqueId(),partner.getName(),plot,false,patron==QuestCatalog.Patron.KARTOGRAF&&owner.getWorld().hasStorm(),number,boost,System.currentTimeMillis(),pl.lokos.core.helpers.NightBonus.active(owner.getWorld())),false);
            });
            button(m,16,Material.RED_DYE,"Nie • bez zmiany członkostwa",()->{invites.remove(partner.getUniqueId(),invite);partner.closeInventory();Messages.info(owner,"Partner odrzucił propozycję. Możesz robić zadania samodzielnie.");});show(partner,m);
        });Messages.info(owner,"Partner otrzymał propozycję. Zostań przy tym NPC.");
    }
    private void dialog(Player p,QuestCatalog.Patron patron,List<String> lines,Runnable done){dialog(p,patron,lines,Collections.nCopies(lines.size(),QuestFeedback.Cue.TALK),done);}
    private void dialog(Player p,QuestCatalog.Patron patron,List<String> lines,List<QuestFeedback.Cue> cues,Runnable done){
        if(lines.isEmpty()||lines.size()!=cues.size())throw new IllegalArgumentException("Dialog cues");
        UUID nonce=UUID.randomUUID();Dialog d=new Dialog(p.getUniqueId(),patron,List.copyOf(lines),List.copyOf(cues),System.currentTimeMillis(),done,nonce);
        dialogs.put(p.getUniqueId()+":"+patron.id(),d);dialogStages.put(p.getUniqueId()+":"+patron.id(),0);focused.put(p.getUniqueId(),nonce);p.closeInventory();sendDialog(p,patron,lines.getFirst(),cues.getFirst());
    }
    private void sendDialog(Player p,QuestCatalog.Patron patron,String line,QuestFeedback.Cue cue){
        if(!canActForSettlement(p)||!near(p,patron))return;
        feedback(p,cue);p.showTitle(QuestDialogue.local(patron,line));
    }
    private boolean publicIdentity(UUID id){
        Player target=Bukkit.getPlayer(id);
        if(target==null||blocked.test(id)||cosmetics!=null&&cosmetics.incognito(id))return false;
        // A vanished member must not be exposed by shared chat or a delayed title.
        return Bukkit.getOnlinePlayers().stream().allMatch(viewer->blocked.test(viewer.getUniqueId())||viewer.canSee(target));
    }
    private void nightTitle(QuestRules.Night night,long now){
        if(notifications==null||now<nextPublicSpeech)return;
        var title=net.kyori.adventure.title.Title.title(Colors.color("&#FFE47A"+night.patron().title()+" • NOCNE ZLECENIA"),Colors.color("&#8FD174Kasa ×1,5 • karnet ×"+QuestRules.formatMultiplier(night.multiplier())+" &7• nowe zlecenia tego NPC"),
                net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(250),java.time.Duration.ofMillis(3000),java.time.Duration.ofMillis(450)));
        for(Player viewer:Bukkit.getOnlinePlayers())if(notifications.allows(viewer.getUniqueId(),NotificationPreferences.Category.EVENTY)&&canAct(viewer)&&!focused.containsKey(viewer.getUniqueId())&&!combat.tagged(viewer.getUniqueId(),now))viewer.showTitle(title);
        nextPublicSpeech=now+12_000;
    }
    private void publicTitles(long now){
        while(!publicSpeech.isEmpty()&&publicSpeech.peekFirst().expires()<now)publicSpeech.removeFirst();
        if(notifications==null||publicSpeech.isEmpty()||now<nextPublicSpeech)return;
        PublicSpeech speech=publicSpeech.removeFirst();
        if(!QuestChat.announcementVisible(speech.job(),this::publicIdentity))return;
        var title=QuestDialogue.publicCompletion(speech.job(),speech.stages());
        for(Player viewer:Bukkit.getOnlinePlayers()){
            UUID id=viewer.getUniqueId();
            if(notifications.allows(id,NotificationPreferences.Category.QUESTY)&&canAct(viewer)&&!focused.containsKey(id)&&!combat.tagged(id,now)
                    &&speech.job().members.stream().noneMatch(m->m.player.equals(id.toString())))viewer.showTitle(title);
        }
        nextPublicSpeech=now+12_000;
    }

    private final Map<String,Integer> dialogStages=new HashMap<>();
    private void change(Player p,Supplier<CompletableFuture<Board>> operation,Runnable done){
        if(!busy.add(p.getUniqueId()))return;operation.get().whenComplete((row,error)->main(()->{busy.remove(p.getUniqueId());if(error!=null){failure(p,error);return;}remember(p.getUniqueId(),row);if(canAct(p))done.run();}));
    }
    private void failure(Player p,Throwable error){Throwable cause=error;while(cause.getCause()!=null)cause=cause.getCause();String message=cause instanceof IllegalArgumentException?cause.getMessage():"Nie udało się zapisać zmiany. Spróbuj ponownie; stan pozostaje w bazie.";if(p.isOnline())Messages.error(p,message);if(!(cause instanceof IllegalArgumentException))plugin.getLogger().log(java.util.logging.Level.WARNING,"Quest operation failed",error);}
    public void record(Player p,Set<String> keys,int amount,String source){
        if(!canAct(p)||amount<1)return;Board board=board(p.getUniqueId());if(board==null||board.job()==null||!board.job().state.equals("ACTIVE"))return;
        Job job=board.job();Member member=job.member(p.getUniqueId());if(member==null||member.finishedAt>0)return;
        for(var goal:job.goalsFor(member))if(keys.contains(goal.key())&&member.progress.getOrDefault(goal.key(),0)<goal.target()){
            long now=System.currentTimeMillis();var event=new QuestActivityBuffer.Event(p.getUniqueId(),p.getName(),job.id,source,goal.key(),Math.min(amount,4096),now);
            if(!activityBuffer.offer(event)&&overloadNotice.getOrDefault(p.getUniqueId(),0L)<now){overloadNotice.put(p.getUniqueId(),now+10_000);Messages.error(p,"Serwer jest przeciążony. Ostatnia czynność się nie zaliczyła.");}
        }
        scheduleActivityFlush();
    }
    private void scheduleActivityFlush(){
        if(closed||flushScheduled||!activityBuffer.pending())return;flushScheduled=true;
        Bukkit.getScheduler().runTask(plugin,()->{flushScheduled=false;if(!closed)flushActivities();});
    }
    private void flushActivities(){
        for(var batch:activityBuffer.ready(System.currentTimeMillis())){
            var first=batch.events().getFirst();
            repository.activities(first.player(),first.name(),first.job(),batch.events().stream().map(QuestActivityBuffer.Event::activity).toList()).whenComplete((row,error)->main(()->{
                activityBuffer.completed(batch,error==null,System.currentTimeMillis());
                if(error==null){
                    remember(first.player(),row);
                    if(row.job()!=null&&row.job().teamTask())for(var member:row.job().members){UUID other=UUID.fromString(member.player);Board cached=board(other);
                        if(!other.equals(first.player())&&cached!=null&&cached.job()!=null&&cached.job().id.equals(row.job().id))remember(other,new Board(cached.account(),row.job(),cached.appearance()));
                    }
                }
                if(Bukkit.getPlayer(first.player())==null)activityBuffer.forgetExploration(first.player());
                if(error==null)scheduleActivityFlush();
            }));
        }
    }
    public SidebarPanel.Task sidebarTask(UUID player){
        Board b=displayBoard(player);if(b==null||b.job()==null){sidebarFocus.clear(player);return null;}
        if(!sidebarFocus.focused(player,b.job().id))return null;
        SidebarPanel.Task task=normalSidebarTask(player);
        return task.withFocus(QuestDetails.focused(b.job(),player,System.currentTimeMillis()));
    }
    private void updateBossBar(Player player,long now){
        if(bossBars==null)return;
        UUID id=player.getUniqueId();Board snapshot=displayBoard(id);
        var view=blocked.test(id)||!pl.lokos.core.security.GameplayAccess.allModes(player)||player.isDead()?null:
                QuestBossBar.view(snapshot==null?null:snapshot.job(),id,now);
        if(view==null){questBars.remove(id);bossBars.quest(id,null);return;}
        var bar=questBars.computeIfAbsent(id,ignored->net.kyori.adventure.bossbar.BossBar.bossBar(Colors.color(view.title()),view.progress(),view.color(),net.kyori.adventure.bossbar.BossBar.Overlay.PROGRESS));
        bar.name(Colors.color(view.title()));bar.progress(view.progress());bar.color(view.color());bossBars.quest(id,bar);
    }
    private SidebarPanel.Task normalSidebarTask(UUID player){
        Board b=displayBoard(player);Job j=b.job();if(!j.state.equals("ACTIVE"))return new SidebarPanel.Task(List.of("&#FFE47AZLECENIE • wstrzymane","&#BBC8D7Kończymy współpracę, chwileczkę"));
        var lines=new ArrayList<String>();
        if(j.ready()&&j.member(player).handedAt>0&&!j.handed())return new SidebarPanel.Task(List.of("&#89E5B0ZLECENIE ODDANE","&#FFE47APoczekaj na oddanie partnera"),List.of("&#89E5B0ODDANO &7• czekaj na partnera"));
        if(j.ready())return new SidebarPanel.Task(List.of("&#89E5B0ZADANIE WYKONANE","&#FFE47AWróć na spawn • "+j.patron().title()),List.of("&#89E5B0GOTOWE &#FFE47A• wróć do "+j.patron().genitive()));
        lines.add("&#FFE47AZLECENIE"+(j.teamTask()?" Zadanie zespołowe: "+j.patron().title():" • "+j.patron().title()));
        for(var m:j.members)for(var g:j.goalsFor(m)){String label=j.teamTask()?m.name+(m.player.equals(player.toString())?" (Ty)":"")+": ":"";String goal=g.label();if(goal.length()>20)goal=goal.substring(0,19)+"…";lines.add("&#BBC8D7"+label+goal+" &#FFE47A"+m.progress.getOrDefault(g.key(),0)+"/"+g.target());}
        int percent=j.members.stream().mapToInt(m->j.percent(m)).sum()/j.members.size();
        lines.add("&#BBC8D7ETAP ZLECENIA &#89E5B0"+percent+"%");lines.add("&#BBC8D7CZAS &#FFE47A"+(System.currentTimeMillis()>j.deadline?"po terminie":time(j.deadline-System.currentTimeMillis())));String summary="&#FFE47AZLECENIE • "+j.patron().title()+" &7• "+percent+"% &8• &e"+(System.currentTimeMillis()>j.deadline?"po terminie":time(j.deadline-System.currentTimeMillis()));
        if(j.teamTask())summary="&#FFE47AZLECENIE • "+j.patron().title()+" &7• Ty "+j.percent(j.member(player))+"% / partner "+j.percent(j.members.stream().filter(m->!m.player.equals(player.toString())).findFirst().orElseThrow())+"% &8• &e"+(System.currentTimeMillis()>j.deadline?"po terminie":time(j.deadline-System.currentTimeMillis()));
        return new SidebarPanel.Task(lines,List.of(summary));
    }
    public void tick(){
        if(closed||!ready.getAsBoolean())return;ticks++;long now=System.currentTimeMillis();
        if(activityBuffer.pending())scheduleActivityFlush();
        for(var entry:List.copyOf(dialogs.entrySet())){
            Dialog d=entry.getValue();Player p=Bukkit.getPlayer(d.player());int stage=(int)((now-d.starts())/2500);
            if(p==null||!canActForSettlement(p)||!near(p,d.patron())||!Objects.equals(focused.get(d.player()),d.nonce())){dialogs.remove(entry.getKey());dialogStages.remove(entry.getKey());focused.remove(d.player(),d.nonce());continue;}
            if(stage>=d.lines().size()){dialogs.remove(entry.getKey());dialogStages.remove(entry.getKey());focused.remove(d.player(),d.nonce());if(calm(p)&&near(p,d.patron())&&p.getOpenInventory().getTopInventory().getType()==InventoryType.CRAFTING)d.done().run();}
            else if(stage>dialogStages.getOrDefault(entry.getKey(),0)){dialogStages.put(entry.getKey(),stage);sendDialog(p,d.patron(),d.lines().get(stage),d.cues().get(stage));}
        }
        publicTitles(now);
        if(ticks%60==0){lastGreeting.keySet().removeIf(id->Bukkit.getPlayer(id)==null);}
        if(ticks%60==0)invitationCooldown.values().removeIf(until->until<now);
        invites.entrySet().removeIf(e->e.getValue().expires()<now||Bukkit.getPlayer(e.getValue().owner())==null||Bukkit.getPlayer(e.getKey())==null);
        for(var p:Bukkit.getOnlinePlayers()){
            updateBossBar(p,now);
            if(blocked.test(p.getUniqueId()))continue;
            Board snapshot=displayBoard(p.getUniqueId());
            preparedOrder(p,snapshot);
            if(snapshot!=null&&snapshot.job()!=null&&snapshot.job().state.equals("ACTIVE")&&!snapshot.job().ready()){
                Job job=snapshot.job();long remaining=job.deadline-now;Clock previous=clocks.put(p.getUniqueId(),new Clock(job.id,remaining));
                if(previous!=null&&previous.job().equals(job.id)){
                    long threshold=QuestFeedback.deadlineCrossing(previous.remaining(),remaining);if(threshold>=0){
                        title(p,threshold==0?"MINĄŁ TERMIN ZADANIA":"CZAS UCIEKA",threshold==0?"Możesz dokończyć • sprawdź wypłatę u NPC":"Pozostało: "+time(remaining)+" • "+job.patron().title(),QuestFeedback.Cue.DEADLINE);
                    }
                }
            }else clocks.remove(p.getUniqueId());
            if(snapshot==null||ticks%10==0)refresh(p,()->{},snapshot!=null);
            if(ticks%2==0&&p.getOpenInventory().getTopInventory().getHolder() instanceof Menu m&&m.view.equals("npc")&&canAct(p)&&near(p,m.patron)&&!dialogs.containsKey(p.getUniqueId()+":"+m.patron.id()))open(p,m.patron);
        }
        // The schedule is deterministic for a Warsaw calendar day. Refresh at local midnight,
        // not on every hourly poll (previously ~136 redundant INSERT IGNOREs per hour).
        if(!QuestRules.day(now).equals(refreshedNightsDay) && !nightRefreshInFlight && now>=nightRefreshRetryAt){
            nightRefreshInFlight=true;nightRefreshRetryAt=now+60_000L;
            repository.ensureNights(now).thenCompose(v->repository.nights(now)).whenComplete((rows,error)->main(()->{
                nightRefreshInFlight=false;
                if(error!=null){plugin.getLogger().warning("Quest night schedule: "+error.getMessage());return;}
                if(!closed){nightWindows=rows;refreshedNightsDay=QuestRules.day(now);}
            }));
        }
        var night=activeNight(now);String window=night==null?"day":night.id();
        if(!lastNight.equals(window)){
            lastNight=window;
            if(night!=null&&notifications!=null){
                nightTitle(night,now);
                var until=java.time.format.DateTimeFormatter.ofPattern("HH:mm").withZone(QuestRules.ZONE)
                        .format(java.time.Instant.ofEpochMilli(night.ends()));
                String bonuses="Pieniądze ×1,5 • karnet ×"+QuestRules.formatMultiplier(night.multiplier())+".";
                var card=new pl.lokos.core.chat.AutoAnnouncementCatalog.Notice("NOCNE ZLECENIA",
                        List.of(night.patron().title()+" przyjmuje zlecenia z bonusem do "+until+".",bonuses),
                        "/wydarzenia",false,"[noc]");
                notifications.broadcast(NotificationPreferences.Category.EVENTY,
                        viewer->pl.lokos.core.chat.AutoAnnouncementCatalog.render(card,viewer),
                        Colors.color("&#B58AFFNocne zlecenia &#687A8C• &#E8EEF6"+night.patron().title()+" do "+until));
            }
        }
    }
    public List<String> nightSchedule(java.time.LocalDate date){
        var lines=new ArrayList<String>();var format=java.time.format.DateTimeFormatter.ofPattern("HH:mm");
        for(var n:QuestRules.night(date))
            lines.add(java.time.Instant.ofEpochMilli(n.starts()).atZone(QuestRules.ZONE).format(format)+"–"+java.time.Instant.ofEpochMilli(n.ends()).atZone(QuestRules.ZONE).format(format)+" • "+n.patron().title()+" • kasa ×1,5 • karnet ×"+QuestRules.formatMultiplier(n.multiplier()));
        lines.add("Zlecenie przyjęte nocą zachowuje bonus do końca.");return List.copyOf(lines);
    }
    public Appearance appearance(UUID player){Board b=board(player);return b==null?Appearance.EMPTY:b.appearance();}
    public boolean mastery(UUID player,QuestCatalog.Patron patron){return appearance(player).unlocked().contains(patron.id());}
    /** Immutable Components published on the main thread; safe for AsyncChatEvent. */
    public Component hover(UUID player){return hoverCache.getOrDefault(player,Component.empty());}
    /** Pure immutable data, safe for the asynchronous chat renderer. */
    public Component prefix(UUID player){var a=appearance(player);var patron=QuestCatalog.Patron.parse(a.prefix());
        return patron==null||!a.unlocked().contains(patron.id())?Component.empty():Colors.color(patron.color()+"["+masterName(patron)+"] ");}
    /** The one mastery chosen as the chat prefix (empty when none), shown as an icon before the nick in chat. */
    public List<String> chatMastery(UUID player){var a=appearance(player);var patron=QuestCatalog.Patron.parse(a.prefix());return patron==null||!a.unlocked().contains(patron.id())?List.of():List.of(patron.id());}
    /** What the NPC can develop thanks to the master. */
    static String thanks(QuestCatalog.Patron patron){
        return switch(patron){
            case FARMER->"Dzięki Tobie mogę rozwijać farmę, a pola nigdy nie były tak złote.";
            case DRWAL->"Dzięki Tobie tartak pracuje pełną parą, a drewna starczy na całe miasto.";
            case GORNIK->"Dzięki Tobie kopalnia sięga głębiej niż kiedykolwiek.";
            case KOWAL->"Dzięki Tobie kuźnia płonie dniem i nocą, a moje ostrza znają całe królestwo.";
            case KARTOGRAF->"Dzięki Tobie mój atlas obejmuje cały znany świat.";
            case WEDKARZ->"Dzięki Tobie przystań tętni życiem, a sieci są pełne.";
        };
    }
    /** The "wow" moment of a finished NPC: big title, fireworks and fanfare for the player, a server-wide announcement. */
    private void celebrate(Player p,QuestCatalog.Patron patron){
        p.showTitle(net.kyori.adventure.title.Title.title(Colors.color("&#FFE47A&lMISTRZ"),
                Component.textOfChildren(pl.lokos.core.chat.ChatEmotes.badge(p,"["+patron.id()+"]",patron.color()+"★"),Colors.color(" "+patron.color()+masterName(patron)+" &#BBC8D7• 50/50")),
                net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(300),java.time.Duration.ofSeconds(4),java.time.Duration.ofSeconds(1))));
        pl.lokos.core.gui.CoreSounds.play(p,pl.lokos.core.gui.CoreSounds.PATH_DONE,1f,1f);
        p.playSound(p.getLocation(),org.bukkit.Sound.UI_TOAST_CHALLENGE_COMPLETE,org.bukkit.SoundCategory.MASTER,.7f,1f);
        int rgb;try{rgb=Integer.parseInt(patron.color().replace("&#",""),16);}catch(NumberFormatException invalid){rgb=0xFFE47A;}
        org.bukkit.Color color=org.bukkit.Color.fromRGB(rgb);
        for(int i=0;i<3;i++){int delay=i*8;Bukkit.getScheduler().runTaskLater(plugin,()->{
            if(!p.isOnline())return;
            var at=p.getLocation().add(0,2.2,0);
            p.getWorld().spawnParticle(org.bukkit.Particle.FIREWORK,at,40,0.6,0.6,0.6,0.08);
            p.getWorld().spawnParticle(org.bukkit.Particle.DUST,at,30,0.8,0.5,0.8,0,new org.bukkit.Particle.DustOptions(color,1.4f));
            p.getWorld().spawnParticle(org.bukkit.Particle.TOTEM_OF_UNDYING,at,25,0.5,0.8,0.5,0.25);
        },delay);}
        String icon="["+patron.id()+"]";
        for(Player viewer:Bukkit.getOnlinePlayers()){
            if(blocked.test(viewer.getUniqueId()))continue;
            viewer.sendMessage(pl.lokos.core.helpers.ChatCard.titled("Nowy mistrz").icon(viewer,icon).subject(p.getName())
                    .line("Ukończone wszystkie 50 zleceń u "+patron.genitive()+".")
                    .line("Zdobyty tytuł: "+patron.color()+masterName(patron)).build());
            if(!viewer.equals(p))viewer.playSound(viewer.getLocation(),org.bukkit.Sound.UI_TOAST_CHALLENGE_COMPLETE,org.bukkit.SoundCategory.MASTER,.25f,1.2f);
        }
    }
    /** "Mistrz Plonów" without the old ★ decorations; the icon comes from the pack (masterIcon). */
    static String masterName(QuestCatalog.Patron patron){return patron.master().replace("★","").strip();}
    /** Puts the profession icon of the pack in front of an item name (only for viewers with the pack). */
    private static void masterIcon(Player viewer,org.bukkit.inventory.ItemStack item,QuestCatalog.Patron patron,boolean owned){
        if(item==null||!pl.lokos.core.gui.CoreSounds.packLoaded(viewer))return;
        var meta=item.getItemMeta();if(meta==null)return;
        Component icon=pl.lokos.core.chat.ChatEmotes.icon("["+patron.id()+"]");
        if(!owned)icon=icon.color(net.kyori.adventure.text.format.TextColor.color(0x777777));
        meta.displayName(Component.empty().decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC,false)
                .append(Colors.color(ProfileGuiStyle.ARROW+"» ")).append(icon).append(Component.text(" "))
                .append(Colors.color((owned?patron.color():"&#8D99A8")+masterName(patron)+" "+ProfileGuiStyle.ARROW+"«")));
        item.setItemMeta(meta);
    }
    /** Masteries the player shows (patron ids in catalog order), for the icons next to the nick. */
    public List<String> shownMasteries(UUID player){var a=appearance(player);return Arrays.stream(QuestCatalog.Patron.values()).filter(p->a.unlocked().contains(p.id())&&a.shown().contains(p.id())).map(QuestCatalog.Patron::id).toList();}
    public String tag(UUID player){var a=appearance(player);return Arrays.stream(QuestCatalog.Patron.values()).filter(p->a.shown().contains(p.id())).map(p->p.color()+p.master()).collect(java.util.stream.Collectors.joining("\n"));}
    public boolean hidden(Player viewer,Player target){return blocked.test(viewer.getUniqueId())||blocked.test(target.getUniqueId())||!viewer.canSee(target)||cosmetics!=null&&cosmetics.incognito(target.getUniqueId());}
    public void openCosmetics(Player p){
        if(!canAct(p))return;if(board(p.getUniqueId())==null){refresh(p,()->openCosmetics(p));return;}Appearance a=appearance(p.getUniqueId());Menu m=menu(p,null,54,"Mistrzostwa • tagi i efekty","cosmetics",false);
        button(m,4,Material.NETHER_STAR,"Twój wygląd mistrza",null,"Zdobywaj 50/50 u NPC, aby odblokować jego tag i efekt.","Tag nad głową, prefiks na czacie i cząsteczki włączasz osobno.");
        int[] slots={19,20,21,23,24,25};int index=0;
        for(var patron:QuestCatalog.Patron.values()){
            boolean owned=a.unlocked().contains(patron.id()),shown=a.shown().contains(patron.id());
            int tagSlot=slots[index++];
            button(m,tagSlot,owned?Material.valueOf(patron.icon()):Material.GRAY_DYE,patron.color()+masterName(patron),owned?()->{
                Set<String> selected=new HashSet<>(a.shown());if(!selected.add(patron.id()))selected.remove(patron.id());cosmetic(p,selected,a.particle());
            }:null,owned?"Odblokowanie&8: &#89E5B050/50":"Odblokowanie&8: &#BBC8D7ukończ &#FFE47A50 &#BBC8D7zleceń tego NPC",
                    shown?"Widoczność&8: &#89E5B0tag nad głową":"Widoczność&8: &#BBC8D7ukryty",
                    !owned?"Najpierw zdobądź mistrzostwo tego NPC.":shown?"Kliknij, aby ukryć ten tag.":"Kliknij, aby pokazać ten tag.");
            masterIcon(p,m.inv.getItem(tagSlot),patron,owned);
        }
        int[] prefixSlots={10,11,12,14,15,16};index=0;
        for(var patron:QuestCatalog.Patron.values())button(m,prefixSlots[index++],Material.NAME_TAG,"Prefiks czatu • "+patron.title(),
                a.unlocked().contains(patron.id())?()->cosmetic(p,a.shown(),a.particle(),a.prefix().equals(patron.id())?"":patron.id()):null,
                a.prefix().equals(patron.id())?"Stan&8: &#89E5B0aktywny":a.unlocked().contains(patron.id())?"Stan&8: &#BBC8D7dostępny":"Odblokowanie&8: &#FFE47A50/50 &#BBC8D7zleceń",
                patron.color()+masterName(patron),"Możesz mieć jeden prefiks. W trybie incognito go nie widać.",
                !a.unlocked().contains(patron.id())?"Najpierw zdobądź mistrzostwo tego NPC.":a.prefix().equals(patron.id())?"Kliknij, aby wyłączyć ten prefiks.":"Kliknij, aby ustawić ten prefiks.");
        int[] effects={28,29,30,32,33,34};index=0;
        for(var patron:QuestCatalog.Patron.values()){
            boolean owned=a.unlocked().contains(patron.id()),selected=a.particle().equals(patron.id());
            int slot=effects[index++];
            button(m,slot,owned?Material.FIREWORK_STAR:Material.GRAY_DYE,(owned?patron.color():"&#687A8C")+"Efekt • "+patron.title(),owned?()->cosmetic(p,a.shown(),QuestCosmeticSelection.particle(a,patron.id())):null,
                    selected?"Stan&8: &#89E5B0aktywny":owned?"Stan&8: &#BBC8D7dostępny":"Odblokowanie&8: &#FFE47A50/50 &#BBC8D7zleceń",
                    "Cząsteczki&8: &#FFE47A"+QuestVisuals.effectName(patron.id()),
                    !owned?"Najpierw zdobądź mistrzostwo tego NPC.":selected?"Kliknij ponownie, aby wyłączyć ten efekt.":"Kliknij, aby włączyć ten efekt.");
            if(owned)m.inv.setItem(slot,QuestVisuals.tint(m.inv.getItem(slot),patron.color(),selected));
        }
        button(m,37,Material.NAME_TAG,"Wyłącz prefiks czatu",()->cosmetic(p,a.shown(),a.particle(),""));
        button(m,38,Material.ENDER_EYE,"Pokaż wszystkie tagi",()->cosmetic(p,a.unlocked(),a.particle()));
        button(m,40,Material.GRAY_DYE,"Wyłącz cząsteczki",()->cosmetic(p,a.shown(),"none"),
                "Stan&8: "+(a.particle().equals("none")?"&#BBC8D7wszystkie efekty wyłączone":"&#89E5B0efekt włączony"),
                "Tagi i prefiks czatu pozostaną bez zmian.","Kliknij, aby wyłączyć wszystkie cząsteczki.");
        button(m,42,Material.NAME_TAG,"Ukryj wszystkie tagi",()->cosmetic(p,Set.of(),a.particle()));
        button(m,45,Material.ARROW,"Wróć do profilu",()->{p.closeInventory();p.performCommand("profil");});button(m,49,Material.BARRIER,"Zamknij",p::closeInventory);show(p,m);
    }
    private void cosmetic(Player p,Set<String> shown,String particle){cosmetic(p,shown,particle,appearance(p.getUniqueId()).prefix());}
    private void cosmetic(Player p,Set<String> shown,String particle,String prefix){
        if(!canAct(p)||!busy.add(p.getUniqueId()))return;
        Inventory origin=p.getOpenInventory().getTopInventory();
        repository.cosmetic(p.getUniqueId(),shown,particle,prefix).whenComplete((a,e)->main(()->{
            busy.remove(p.getUniqueId());
            if(e!=null){failure(p,e);return;}
            // Persist/cache the choice even if ESC was pressed, but never reopen a dismissed menu.
            refresh(p,()->{if(canAct(p)&&p.getOpenInventory().getTopInventory()==origin)openCosmetics(p);});
        }));
    }
    public void admin(org.bukkit.command.CommandSender sender,String[] args){
        if(!(sender instanceof org.bukkit.command.ConsoleCommandSender)){Messages.info(sender,"Diagnostyka i odzyskiwanie zleceń są dostępne w konsoli serwera.");return;}
        if(args.length==0||args[0].equalsIgnoreCase("status")){repository.pendingExits().whenComplete((count,error)->main(()->{if(error!=null){Messages.error(sender,"Nie odczytano statusu zleceń.");return;}Messages.info(sender,"Zlecenia NPC: 5 × 50. W cache: "+cache.size()+". Nierozliczone operacje EQ: "+count+".");Messages.info(sender,"Odzyskanie po awarii: core zlecenia rozlicz <ID-pokwitowania>. Gracz musi być online; ekwipunek porównywany z podpisanym pokwitowaniem.");}));return;}
        if(args.length!=2||!args[0].equalsIgnoreCase("rozlicz")){Messages.info(sender,"core zlecenia status | rozlicz <UUID>");return;}
        UUID operation;try{operation=UUID.fromString(args[1]);}catch(IllegalArgumentException invalid){Messages.error(sender,"Nieprawidłowe ID pokwitowania.");return;}
        repository.exitRecord(operation).whenComplete((record,error)->main(()->{
            if(error!=null){Messages.error(sender,"Nie znaleziono operacji.");return;}
            if(record.state().equals("DONE")||record.state().equals("CANCELLED")){Messages.info(sender,"Ta operacja jest już rozliczona: "+record.state());return;}
            Player target=Bukkit.getPlayer(record.player());if(target==null||!canActForSettlement(target)){Messages.info(sender,"Gracz musi być online, zalogowany i poza walką.");return;}
            try{
                byte[] current=PlayerInventorySnapshot.capture(target);boolean consumed;
                String file=(record.kind().equals("DELIVERY")?"quest-delivery-":"quest-exit-")+operation+".json";
                if(receipts.exists(file)){
                    var receipt=com.google.gson.JsonParser.parseString(receipts.read(file)).getAsJsonObject();
                    if(!receipt.get("operation").getAsString().equals(operation.toString())||!receipt.get("player").getAsString().equals(record.player().toString()))throw new IOException("Receipt identity mismatch");
                    String state=receipt.get("state").getAsString();
                    if(state.equals("APPLIED")&&Arrays.equals(current,Base64.getDecoder().decode(receipt.get("after").getAsString())))consumed=true;
                    else if(state.equals("BEGIN")&&Arrays.equals(current,record.before()))consumed=false;
                    else throw new IOException("Inventory differs from the saved receipt");
                }else if(Arrays.equals(current,record.before()))consumed=false;else throw new IOException("No signed receipt for changed inventory");
                if(!busy.add(record.player()))return;
                (record.kind().equals("DELIVERY")?repository.finishDelivery(record.player(),target.getName(),operation,consumed,System.currentTimeMillis()):repository.finishExit(record.player(),target.getName(),operation,consumed)).whenComplete((row,failure)->main(()->{busy.remove(record.player());if(failure!=null){Messages.error(sender,"Nie rozliczono operacji. Sprawdź log.");plugin.getLogger().log(java.util.logging.Level.SEVERE,"Quest exit recovery failed "+operation,failure);return;}remember(record.player(),row);Messages.success(sender,"Rozliczono "+operation+": "+(consumed?"materiały już pobrane; zapis zatwierdzony":"ekwipunek niezmieniony; operacja cofnięta"));plugin.getLogger().info("Console reconciled quest exit "+operation+" consumed="+consumed);}));
            }catch(Exception mismatch){Messages.error(sender,"Odmowa automatycznego rozliczenia: ekwipunek lub podpis pokwitowania nie zgadza się. Sprawdź przed/po w pełnym backupie; nie pobieraj materiałów drugi raz.");plugin.getLogger().log(java.util.logging.Level.WARNING,"Quest exit requires manual inspection "+operation,mismatch);}
        }));
    }
    private boolean frozen(UUID id){Board b=board(id);return busy.contains(id)||uncertain.contains(id)||b!=null&&!b.account().pending.isBlank();}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void pickup(org.bukkit.event.entity.EntityPickupItemEvent e){if(e.getEntity() instanceof Player p&&frozen(p.getUniqueId()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false) public void click(InventoryClickEvent e){
        if(frozen(e.getWhoClicked().getUniqueId()))e.setCancelled(true);
        if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!m.owner.equals(p.getUniqueId())||!canAct(p)||e.getClickedInventory()!=m.inv||!GuiInteractionPolicy.action(e.getRawSlot(),m.inv.getSize(),e.getClick(),e.getCursor()==null||e.getCursor().getType().isAir()))return;
        Runnable action=m.actions.get(e.getRawSlot());if(action==null)return;main(()->{if(p.isOnline()&&p.getOpenInventory().getTopInventory()==m.inv&&canAct(p)&&(!m.physical||calm(p)&&near(p,m.patron))){feedback(p,QuestFeedback.Cue.NAVIGATE);action.run();}});
    }
    @EventHandler public void drag(InventoryDragEvent e){if(frozen(e.getWhoClicked().getUniqueId())||e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
    @EventHandler public void drop(PlayerDropItemEvent e){if(frozen(e.getPlayer().getUniqueId()))e.setCancelled(true);}
    @EventHandler public void swap(PlayerSwapHandItemsEvent e){if(frozen(e.getPlayer().getUniqueId()))e.setCancelled(true);}
    @EventHandler public void interact(PlayerInteractEvent e){if(frozen(e.getPlayer().getUniqueId()))e.setCancelled(true);}
    @EventHandler public void quit(PlayerQuitEvent e){UUID id=e.getPlayer().getUniqueId();cache.remove(id);activityBuffer.forgetExploration(id);overloadNotice.remove(id);hoverCache.remove(id);sidebarFocus.clear(id);clocks.remove(id);reads.forget(id);focused.remove(id);invites.remove(id);lastQuietSound.remove(id);questBars.remove(id);if(bossBars!=null)bossBars.quest(id,null);}
    @Override public void close(){closed=true;preparedReads.clear();if(bossBars!=null)for(UUID id:List.copyOf(questBars.keySet()))bossBars.quest(id,null);questBars.clear();sidebarFocus.clear();hoverCache.clear();clocks.clear();lastQuietSound.clear();lastGreeting.clear();publicSpeech.clear();cache.clear();invites.clear();dialogs.clear();dialogStages.clear();focused.clear();invitationCooldown.clear();activityBuffer.clear();overloadNotice.clear();reads.clear();busy.clear();uncertain.clear();}
}
