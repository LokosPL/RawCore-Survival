package pl.lokos.core.rtp;

import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.NamespacedKey;
import org.bukkit.scheduler.BukkitRunnable;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RegionManager;
import pl.lokos.core.plots.PlotsManager;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * Signed-pad RTP. No stale rectangle cache: the live 5x5 landings are checked
 * on the Paper thread after asynchronous chunk loading AND again at commit.
 * The SQL pad and its physical HMAC tile are revalidated immediately before
 * teleport; partially successful group teleports get best-effort rollback.
 */
public final class RtpTransferService implements Listener {
    // A random world border can contain huge oceans and steep forests.
    // More verified samples, favouring the useful survival area, is safer
    // than loosening our live floor/region/plot validation.
    private static final int MAX_ATTEMPTS=160;
    private static final int COUNTDOWN_SECONDS=5;
    private static final int MAX_GROUP=25;
    private final JavaPlugin plugin;
    private final RtpPadRepository repo;
    private final RtpTransferJournal journal;
    private final RtpLiveLandingValidator validator;
    private final Predicate<Player> authenticated;
    private final byte[] secret;
    private final NamespacedKey tokenKey=new NamespacedKey("core","rtp_pad_token");
    private final Map<UUID,Transfer> occupied=new HashMap<>();
    private Predicate<UUID> otherTransfer = id -> false;
    public void setOtherTransfer(Predicate<UUID> inProgress) { otherTransfer = inProgress; }
    public boolean busy(UUID id) { return occupied.containsKey(id) || pendingSearches.containsKey(id) || incoming.contains(id); }
    private final Map<UUID,SearchReport> pendingSearches=new HashMap<>();
    private final Map<UUID,Integer> soloDraws=new HashMap<>();
    // A destination must stay chunk-loaded until countdown and SQL finish.
    // Reference counts protect overlapping concurrent RTP sessions.
    private final Map<org.bukkit.Chunk,Integer> pinnedChunks=new HashMap<>();
    private final Set<UUID> incoming=new HashSet<>();
    private static final class Transfer {
        final UUID padId;
        final String signature;
        final Location pad;
        final World world;
        final List<UUID> players;
        final Map<UUID,Location> origins;
        final int centerX,centerZ;
        final boolean group;
        final List<org.bukkit.Chunk> tickets=new ArrayList<>();
        volatile boolean interrupted;
        volatile boolean journalStarted;
        final UUID transferId=UUID.randomUUID();
        Transfer(UUID padId,String signature,Location pad,World world,
                 List<UUID> players,Map<UUID,Location> origins,
                 int x,int z,boolean group) {
            this.padId=padId;this.signature=signature;this.pad=pad;
            this.world=world;this.players=new ArrayList<>(players);
            this.origins=Map.copyOf(origins);
            centerX=x;centerZ=z;this.group=group;
        }
    }
    public RtpTransferService(JavaPlugin plugin,RtpPadRepository repo,
                              RegionManager regions,PlotsManager plots,
                              byte[] signingSecret,Predicate<Player> authenticated,
                              RtpTransferJournal journal) {
        this.plugin=Objects.requireNonNull(plugin);
        this.repo=Objects.requireNonNull(repo);
        this.journal=Objects.requireNonNull(journal);
        this.validator=new RtpLiveLandingValidator(regions,plots);
        this.authenticated=Objects.requireNonNull(authenticated);
        if(signingSecret==null||signingSecret.length!=32)
            throw new IllegalArgumentException("Missing RTP secret");
        this.secret=signingSecret.clone();
    }
    private void main(Runnable run){
        if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,run);
    }
    private String signedTile(Block block){
        return RtpPadBlocks.read(block,tokenKey);
    }
    private boolean stillPad(Transfer t){
        Block block=t.pad.getBlock();
        return RtpPadMaterial.accepts(block.getType()) &&
                Objects.equals(t.signature,signedTile(block));
    }
    /**
     * RTP group footprint: a 7x7 horizontal square around the barrel (with the
     * width of a player standing on its edge) and a tolerant vertical band. All scanning, holograms and countdown checks
     * must use this SAME predicate (no sneaking or clicking).
     */
    static boolean inGroupArea(Location point,Location pad){
        return point!=null&&pad!=null&&point.getWorld()==pad.getWorld()
                &&Math.abs(point.getX()-(pad.getBlockX()+0.5))<=3.8
                &&Math.abs(point.getZ()-(pad.getBlockZ()+0.5))<=3.8
                &&Math.abs(point.getY()-(pad.getBlockY()+0.5))<=3.0;
    }
    private boolean membersPresent(Transfer t) {
        if(t.interrupted||!stillPad(t)||!plugin.isEnabled())return false;
        // During countdown, remove only the participant who leaves the pad.
        // After durable SQL journaling starts, membership stays immutable.
        for(Iterator<UUID> it=t.players.iterator();it.hasNext();){
            UUID id=it.next();
            Player p=Bukkit.getPlayer(id);
            boolean valid=p!=null&&p.isOnline()&&!p.isDead()
                    &&occupied.get(id)==t&&authenticated.test(p)
                    &&(t.group?inGroupArea(p.getLocation(),t.pad):
                            p.getWorld()==t.pad.getWorld()
                            &&p.getLocation().distanceSquared(
                                    t.pad.clone().add(.5,0,.5))<=16.0);
            if(valid)continue;
            if(!t.group||t.journalStarted)return false;
            it.remove();
            occupied.remove(id,t);
        }
        // Never let a partly dissolved GROUP continue as a solo RTP.
        return RtpPartyPolicy.hasMinimum(t.group,t.players.size());
    }
    private void pinDestination(Transfer t){
        int radius=t.group?3:1;
        for(int cx=(t.centerX-radius)>>4;cx<=((t.centerX+radius)>>4);cx++)
            for(int cz=(t.centerZ-radius)>>4;cz<=((t.centerZ+radius)>>4);cz++){
                org.bukkit.Chunk chunk=t.world.getChunkAt(cx,cz);
                int refs=pinnedChunks.getOrDefault(chunk,0);
                if(refs==0)chunk.addPluginChunkTicket(plugin);
                pinnedChunks.put(chunk,refs+1);
                t.tickets.add(chunk);
            }
    }
    private void unpinDestination(Transfer t){
        for(org.bukkit.Chunk chunk:t.tickets){
            int refs=pinnedChunks.getOrDefault(chunk,0);
            if(refs<=1){
                pinnedChunks.remove(chunk);
                chunk.removePluginChunkTicket(plugin);
            }else pinnedChunks.put(chunk,refs-1);
        }
        t.tickets.clear();
    }
    private void release(Transfer t){
        unpinDestination(t);
        for(UUID id:t.players)occupied.remove(id,t);
    }
    private void fail(Transfer t,String why){
        t.interrupted=true;
        release(t);
        for(UUID id:t.players){
            Player member=Bukkit.getPlayer(id);
            if(member!=null&&member.isOnline()){
                if(t.group&&!RtpPartyPolicy.hasMinimum(true,t.players.size()))
                    RtpFeedback.groupTooSmall(member);
                else RtpFeedback.cancelled(member,why);
            }
        }
    }
    private List<Player> participants(Player actor,Block block,boolean group){
        if(!group)return List.of(actor);
        List<Player> members=new ArrayList<>();
        Location center=block.getLocation().add(.5,.5,.5);
        for(Player member:block.getWorld().getNearbyPlayers(center,7.0)){
            if(!member.isOnline()||member.isDead()
                    ||!authenticated.test(member))continue;
            if(inGroupArea(member.getLocation(),block.getLocation()))
                members.add(member);
        }
        if(members.size()>MAX_GROUP || members.stream().noneMatch(
                p->p.getUniqueId().equals(actor.getUniqueId())))return List.of();
        members.sort(Comparator.comparing(Player::getUniqueId));
        return List.copyOf(members);
    }
    /**
     * Group pads activate automatically when at least two authenticated
     * participants are inside their four-block radius. No clicks or sneaking.
     */
    private volatile java.util.function.Consumer<Player> landed=player->{};
    /** Called on the main thread for every player who landed after a confirmed RTP (tutorial). */
    public void setLanded(java.util.function.Consumer<Player> hook){landed=hook==null?player->{}:hook;}

    public void autoGroup(Block pad){
        if(pad==null||!RtpPadMaterial.accepts(pad.getType()))return;
        String signature=signedTile(pad);
        var token=RtpPadPermit.verify(secret,signature);
        if(token.isEmpty()||token.get().mode()!=RtpPadRepository.Mode.GROUP)return;
        List<Player> nearby=new ArrayList<>();
        Location center=pad.getLocation().add(.5,.5,.5);
        for(Player candidate:pad.getWorld().getNearbyPlayers(center,7.0)){
            if(candidate.isOnline()&&!candidate.isDead()
                    &&authenticated.test(candidate)
                    &&inGroupArea(candidate.getLocation(),pad.getLocation()))
                nearby.add(candidate);
        }
        if(nearby.size()<2||nearby.size()>MAX_GROUP)return;
        if(nearby.stream().anyMatch(p->occupied.containsKey(p.getUniqueId())
                ||incoming.contains(p.getUniqueId())))return;
        nearby.sort(Comparator.comparing(Player::getUniqueId));
        beginPad(nearby.getFirst(),pad,signature);
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)
    public void click(PlayerInteractEvent e){
        if(e.getAction()!=Action.RIGHT_CLICK_BLOCK||e.getClickedBlock()==null
                ||e.getHand()!=EquipmentSlot.HAND)return;
        Block pad=e.getClickedBlock();
        String signed=signedTile(pad);
        if(signed==null)return;
        e.setCancelled(true);
        var token=RtpPadPermit.verify(secret,signed);
        if(token.isEmpty()){
            Messages.error(e.getPlayer(),"Nie można użyć tego teleportu. Zgłoś to administracji.");return;
        }
        if(token.get().mode()==RtpPadRepository.Mode.GROUP){
            RtpFeedback.waiting(e.getPlayer());
            return;
        }
        beginPad(e.getPlayer(),pad,signed);
    }

    private void beginPad(Player actor,Block pad,String signed){
        if(!authenticated.test(actor)){
            Messages.error(actor,"Najpierw ukończ logowanie.");return;
        }
        if(!RtpPadMaterial.accepts(pad.getType())){
            Messages.error(actor,"To miejsce nie jest aktywnym losowym teleportem.");return;
        }
        var token=RtpPadPermit.verify(secret,signed);
        if(token.isEmpty()){Messages.error(actor,"Nie można użyć tego teleportu. Zgłoś to administracji.");return;}
        UUID requester=actor.getUniqueId();
        if(busy(requester)||otherTransfer.test(requester)||!incoming.add(requester)){
            Messages.error(actor,"Losowy teleport już trwa. Poczekaj na zakończenie.");return;
        }
        // A stalled SQL read must not keep the player's local RTP slot
        // reserved forever. This is an idempotent read, not a write.
        repo.find(token.get().id()).orTimeout(8,java.util.concurrent.TimeUnit.SECONDS)
                .whenComplete((stored,error)->main(()->{
            incoming.remove(requester);
            if(!actor.isOnline()||!authenticated.test(actor))return;
            if(error!=null){
                Messages.error(actor,"Losowy teleport jest chwilowo niedostępny. Spróbuj ponownie.");return;
            }
            var observed=new RtpPadAttestation.Observed(token.get().id(),
                    token.get().issuedTo(),pad.getWorld().getUID(),
                    pad.getX(),pad.getY(),pad.getZ(),token.get().mode(),
                    Objects.equals(signed,signedTile(pad)),true,true);
            if(!RtpPadAttestation.authentic(stored,token.get(),observed)){
                Messages.error(actor,"Ten losowy teleport jest nieaktywny. Zgłoś to administracji.");return;
            }
            boolean group=token.get().mode()==RtpPadRepository.Mode.GROUP;
            List<Player> players=participants(actor,pad,group);
            if(players.isEmpty()||(group&&players.size()<2))return;
            for(Player p:players)if(busy(p.getUniqueId())||otherTransfer.test(p.getUniqueId())
                    ||!authenticated.test(p)){
                Messages.error(actor,"Jeden z graczy jest już w trakcie losowego teleportu.");return;
            }
            // Limiting RTP to a normal Overworld avoids the Nether roof,
            // End void and any custom worlds with non-standard heightmaps.
            World world=pad.getWorld();
            if(world.getEnvironment()!=World.Environment.NORMAL){
                Messages.error(actor,"Losowy teleport działa tylko w świecie głównym.");return;
            }
            boolean wholeMap=false;
            if(!group){
                int draw=RtpExplorationPolicy.nextDraw(soloDraws.getOrDefault(requester,0));
                soloDraws.put(requester,draw);wholeMap=RtpExplorationPolicy.wholeMapDraw(draw);
            }
            SearchReport report=new SearchReport(group,wholeMap);
            for(Player p:players){occupied.put(p.getUniqueId(),null);pendingSearches.put(p.getUniqueId(),report);}
            var explorer=exploration;
            if(!group&&explorer!=null){
                // Immutable geometry is captured on Paper; SQL and the <=55,696-sector plan run off-thread.
                Player solo=players.getFirst();
                var wb=world.getWorldBorder();var center=wb.getCenter();
                var map=RtpExplorationPolicy.bounds(center.getX(),center.getZ(),wb.getSize(),0);
                var safe=RtpExplorationPolicy.bounds(center.getX(),center.getZ(),wb.getSize(),24);
                if(map.empty()){clearSearch(players,report);Messages.error(solo,"W granicach świata nie ma miejsca na losowy teleport.");return;}
                explorer.exploredInBounds(solo.getUniqueId(),world.getUID(),map.minSectorX(),map.maxSectorX(),map.minSectorZ(),map.maxSectorZ())
                        .thenApplyAsync(sectors->{
                            Set<Long> visited=new HashSet<>();
                            for(var sector:sectors)visited.add(RtpExplorationPolicy.sectorKey(sector.x(),sector.z()));
                            return RtpExplorationPolicy.prepare(map,safe,visited);
                        }).orTimeout(3,java.util.concurrent.TimeUnit.SECONDS)
                        .whenComplete((plan,historyError)->main(()->{
                            if(historyError==null&&plan!=null)report.plan=plan;
                            // Timeout/failure intentionally retains the ordinary plan, never blocks RTP.
                            randomDestination(token.get().id(),signed,pad.getLocation(),players,false,world,0,report);
                        }));
            }else randomDestination(token.get().id(),signed,pad.getLocation(),players,group,world,0,report);
        }));
    }
    private static final class SearchReport {
        final long started=System.nanoTime();
        final boolean group,wholeMap;
        RtpExplorationPolicy.Plan plan=RtpExplorationPolicy.ordinary();
        SearchReport(boolean group,boolean wholeMap){this.group=group;this.wholeMap=wholeMap;}
        private final EnumMap<RtpLiveLandingValidator.Verdict,Integer> reasons=
                new EnumMap<>(RtpLiveLandingValidator.Verdict.class);
        void rejected(RtpLiveLandingValidator.Verdict verdict){
            reasons.merge(verdict,1,Integer::sum);
        }
        String mostCommonCause(){
            RtpLiveLandingValidator.Verdict main=reasons.entrySet().stream()
                    .max(Map.Entry.comparingByValue())
                    .map(Map.Entry::getKey).orElse(null);
            if(main==null)return "brak dostępnego terenu";
            return switch(main){
                case SPAWN,REGION,PLOT -> "teren jest chroniony";
                case CLIFF -> "teren jest zbyt nierówny";
                case UNSAFE_FLOOR,HAZARD,BLOCKED -> "teren ma niebezpieczne bloki";
                case CAVE -> "teren nie nadaje się do lądowania";
                case UNLOADED -> "chunk nie został załadowany";
                case WORLD_BORDER -> "poza granicą świata";
                case NOT_READY -> "regiony lub działki nie są gotowe";
                default -> "nie znaleziono odpowiedniego terenu";
            };
        }
    }
    private pl.lokos.core.border.ExplorationService exploration;
    public void setExploration(pl.lokos.core.border.ExplorationService exploration){this.exploration=exploration;}
    private boolean searching(Player player,SearchReport report){
        UUID id=player.getUniqueId();
        return occupied.containsKey(id)&&occupied.get(id)==null&&pendingSearches.get(id)==report;
    }
    private void clearSearch(List<Player> party,SearchReport report){
        for(Player p:party)if(pendingSearches.remove(p.getUniqueId(),report))
            occupied.remove(p.getUniqueId(),null);
    }
    private void randomDestination(UUID id,String token,Location pad,List<Player> party,
                                   boolean group,World world,int attempt,SearchReport report){
        // A group can shrink while async chunk search is running.
        if(!RtpPartyPolicy.hasMinimum(group,party.size())){
            clearSearch(party,report);
            for(Player p:party)if(p.isOnline())RtpFeedback.groupTooSmall(p);
            return;
        }
        // A stale SQL/chunk callback must not attach itself to a newer search on the same pad.
        for(Player p:party)if(!searching(p,report)){clearSearch(party,report);return;}
        if(attempt>=MAX_ATTEMPTS||!group&&System.nanoTime()-report.started>java.util.concurrent.TimeUnit.SECONDS.toNanos(45)){
            clearSearch(party,report);
            plugin.getLogger().warning("RTP no safe destination in "+world.getName()+
                    " group="+group+" rejects="+report.reasons);
            for(Player member:party)if(member.isOnline())
                Messages.error(member,"Nie znaleziono bezpiecznego miejsca ("+
                        report.mostCommonCause()+"). Spróbuj ponownie później.");
            return;
        }
        WorldBorder border=world.getWorldBorder();
        double half=border.getSize()/2.0-24.0;
        double centerX=border.getCenter().getX(),centerZ=border.getCenter().getZ();
        if(!Double.isFinite(half)||half<4||!Double.isFinite(centerX)||!Double.isFinite(centerZ)){
            clearSearch(party,report);
            Messages.error(party.getFirst(),"W granicach świata nie ma miejsca na losowy teleport.");
            return;
        }
        long loX=(long)Math.ceil(centerX-half),hiX=(long)Math.floor(centerX+half);
        long loZ=(long)Math.ceil(centerZ-half),hiZ=(long)Math.floor(centerZ+half);
        long spanX=hiX-loX+1,spanZ=hiZ-loZ+1;
        if(loX<Integer.MIN_VALUE+16||hiX>Integer.MAX_VALUE-16||
                loZ<Integer.MIN_VALUE+16||hiZ>Integer.MAX_VALUE-16||
                spanX<1||spanZ<1||spanX>Integer.MAX_VALUE||spanZ>Integer.MAX_VALUE){
            clearSearch(party,report);
            Messages.error(party.getFirst(),"Losowy teleport jest niedostępny przy tej granicy świata.");return;
        }
        var random=ThreadLocalRandom.current();
        var spawn=world.getSpawnLocation();
        final RtpExplorationPolicy.Bounds safe=group
                ?new RtpExplorationPolicy.Bounds((int)loX,(int)hiX,(int)loZ,(int)hiZ)
                :RtpExplorationPolicy.bounds(centerX,centerZ,border.getSize(),24);
        final int x,z;
        if(group){
            // Preserve the previous group distribution: near spawn, every fifth trial border-wide.
            double outer=Math.max(160,Math.min(4200.0,half*0.87));
            double inner=Math.min(350.0,outer*0.25);
            double radius=inner+Math.sqrt(random.nextDouble())*(outer-inner);
            double angle=random.nextDouble()*Math.PI*2.0;
            long nearX=Math.round(spawn.getX()+Math.cos(angle)*radius);
            long nearZ=Math.round(spawn.getZ()+Math.sin(angle)*radius);
            if(attempt%5!=4&&nearX>=loX&&nearX<=hiX&&nearZ>=loZ&&nearZ<=hiZ){
                x=(int)nearX;z=(int)nearZ;
            }else{
                x=(int)(loX+random.nextInt((int)spanX));
                z=(int)(loZ+random.nextInt((int)spanZ));
            }
        }else{
            var point=report.plan.choose(safe,spawn.getX(),spawn.getZ(),report.wholeMap,attempt,random);
            if(point==null){
                clearSearch(party,report);
                for(Player member:party)if(member.isOnline())Messages.error(member,
                        "Nie znaleziono dostępnego, nieodkrytego sektora w obecnej granicy. Spróbuj ponownie później.");
                return;
            }
            x=point.x();z=point.z();
        }
        if(attempt>0&&attempt%48==0){
            Player first=party.getFirst();
            if(first.isOnline())pl.lokos.core.manager.ActionBarBridge.send(
                    first,"&#FFE47ALosowy teleport &#687A8C• &#9CF2FFSzukam bezpiecznego terenu...",
                    "rtp-search");
        }
        // Load all chunks touched by 5x5 and its one-block safety halo.
        int rad=group?3:1;
        List<CompletableFuture<?>> loaded=new ArrayList<>();
        for(int cx=(x-rad)>>4;cx<=((x+rad)>>4);cx++)
            for(int cz=(z-rad)>>4;cz<=((z+rad)>>4);cz++)
                loaded.add(world.getChunkAtAsync(cx,cz));
        CompletableFuture.allOf(loaded.toArray(CompletableFuture[]::new))
                .orTimeout(12,java.util.concurrent.TimeUnit.SECONDS)
                .whenComplete((unused,error)->main(()->{
            if(error!=null){
                report.rejected(RtpLiveLandingValidator.Verdict.UNLOADED);
                randomDestination(id,token,pad,party,group,world,attempt+1,report);
                return;
            }
            List<Player> current=new ArrayList<>();
            for(Player p:party){
                if(p.isOnline()&&authenticated.test(p)
                        &&searching(p,report)
                        &&(group?inGroupArea(p.getLocation(),pad):
                                p.getWorld()==pad.getWorld()
                                &&p.getLocation().distanceSquared(
                                        pad.clone().add(.5,0,.5))<=16.0))
                    current.add(p);
                else if(group)clearSearch(List.of(p),report);
                else {
                    clearSearch(party,report);
                    return;
                }
            }
            if(group&&!RtpPartyPolicy.hasMinimum(true,current.size())){
                clearSearch(party,report);
                for(Player member:current)if(member.isOnline())RtpFeedback.groupTooSmall(member);
                return;
            }
            if(current.isEmpty())return;
            // A chunk load is expensive; probe neighbouring centres which
            // are already in the loaded +/-3 group safety window. Forests
            // often have safe tree crowns one block away from the first sample.
            int[][] probes={{0,0},{1,0},{-1,0},{0,1},{0,-1},
                    {1,1},{1,-1},{-1,1},{-1,-1}};
            int selectedX=x,selectedZ=z;
            boolean located=false;
            RtpLiveLandingValidator.Verdict landing=RtpLiveLandingValidator.Verdict.CAVE;
            for(int[] offset:probes){
                int candidateX=x+offset[0],candidateZ=z+offset[1];
                if(!group&&(!safe.contains(candidateX,candidateZ)||!report.plan.allows(candidateX,candidateZ)))continue;
                landing=validator.evaluate(world,candidateX,candidateZ,group,current.size());
                if(landing==RtpLiveLandingValidator.Verdict.NOT_READY)break;
                if(landing==RtpLiveLandingValidator.Verdict.SAFE){
                    selectedX=candidateX;selectedZ=candidateZ;
                    located=true;break;
                }
            }
            if(!located){
                report.rejected(landing);
                if(landing==RtpLiveLandingValidator.Verdict.NOT_READY){
                    clearSearch(current,report);
                    for(Player member:current)if(member.isOnline())
                        Messages.error(member,"Losowy teleport jest przygotowywany. Spróbuj za chwilę.");
                    return;
                }
                randomDestination(id,token,pad,current,group,world,attempt+1,report);return;
            }
            Map<UUID,Location> origin=new HashMap<>();
            for(Player p:current)origin.put(p.getUniqueId(),p.getLocation().clone());
            List<UUID> ids=current.stream().map(Player::getUniqueId).toList();
            Transfer transfer=new Transfer(id,token,pad.clone(),world,
                    ids,origin,selectedX,selectedZ,group);
            pinDestination(transfer);
            for(UUID participant:ids){pendingSearches.remove(participant,report);occupied.put(participant,transfer);}
            countdown(transfer);
        }));
    }
    private void countdown(Transfer t){
        new BukkitRunnable(){
            private int remaining=COUNTDOWN_SECONDS;
            @Override public void run(){
                if(t.interrupted||!membersPresent(t)){
                    cancel();
                    // Previously interruption stopped the task WITHOUT
                    // releasing occupied UUIDs: after damage/disconnect, all
                    // later clicks said "Teleportacja RTP już trwa".
                    // No SQL journal exists at this countdown stage.
                    fail(t,t.interrupted?"ktoś otrzymał obrażenia lub opuścił serwer"
                            :"wyszedłeś z obszaru teleportu lub nie możesz teraz podróżować");
                    return;
                }
                if(remaining>0){
                    for(UUID id:t.players){
                        Player p=Bukkit.getPlayer(id);
                        if(p==null)continue;
                        String title=t.group?"&#9CF2FF&lLOSOWY TELEPORT GRUPOWY":
                                "&#FFE47A&lLOSOWY TELEPORT";
                        String subtitle=t.group?"&#A8B7C9Graczy &#687A8C» &#89E5B0"+
                                t.players.size()+" &#687A8C• &#FFE47A"+remaining+" s":
                                "&#A8B7C9Teleport za &#FFE47A&l"+remaining+" &#A8B7C9s";
                        p.showTitle(net.kyori.adventure.title.Title.title(
                                pl.lokos.core.helpers.Colors.color(title),
                                pl.lokos.core.helpers.Colors.color(subtitle),
                                net.kyori.adventure.title.Title.Times.times(
                                        java.time.Duration.ZERO,
                                        java.time.Duration.ofSeconds(1),
                                        java.time.Duration.ZERO)));
                        Location center=p.getLocation().clone().add(0,0.3,0);
                        for(int n=0;n<16;n++){
                            double radians=n*(Math.PI*2/16);
                            p.getWorld().spawnParticle(Particle.PORTAL,
                                    center.clone().add(Math.cos(radians)*0.95,
                                            0.45+remaining*0.12,
                                            Math.sin(radians)*0.95),
                                    2,0.08,0.12,0.08,0.05);
                        }
                        p.getWorld().spawnParticle(Particle.END_ROD,
                                center.clone().add(0,1.15,0),
                                8,0.55,0.6,0.55,0.02);
                        p.playSound(p.getLocation(),Sound.BLOCK_NOTE_BLOCK_PLING,
                                0.65f,1.05f+(COUNTDOWN_SECONDS-remaining)*0.13f);
                    }
                    remaining--;return;
                }
                cancel();
                // The SQL active pad might have been revoked during countdown;
                // refetch before any player starts moving.
                repo.find(t.padId).whenComplete((active,error)->main(()->{
                    if(error!=null||active==null||!membersPresent(t)){
                        fail(t,"teleport wyłączono lub ktoś opuścił jego obszar");return;
                    }
                    var signed=RtpPadPermit.verify(secret,t.signature);
                    if(signed.isEmpty()||!RtpPadAttestation.authentic(active,signed.get(),
                            new RtpPadAttestation.Observed(t.padId,signed.get().issuedTo(),
                                    t.pad.getWorld().getUID(),t.pad.getBlockX(),t.pad.getBlockY(),
                                    t.pad.getBlockZ(),active.mode(),stillPad(t),true,true))){
                        fail(t,"nie można potwierdzić tego teleportu; zgłoś to administracji");return;
                    }
                    if(validator.evaluate(t.world,t.centerX,t.centerZ,t.group,t.players.size())
                            !=RtpLiveLandingValidator.Verdict.SAFE){
                        fail(t,"zmienił się teren lub granica działki");return;
                    }
                    commitTeleport(t);
                }));
            }
        }.runTaskTimer(plugin,0L,20L);
    }
    /**
     * Prepare the WHOLE party journal and exclusive SQL locks before moving
     * anyone. Coordinates and origins are immutable primitive snapshots.
     */
    private void commitTeleport(Transfer t){
        if(!membersPresent(t)){fail(t,"zmieniono skład grupy");return;}
        List<Location> landing=validator.landings(t.world,t.centerX,t.centerZ,
                t.group,t.players.size());
        if(landing.size()!=t.players.size()){
            fail(t,"brak bezpiecznych pozycji dla całej grupy");
            return;
        }
        List<RtpTransferJournal.Member> rows=new ArrayList<>();
        int slot=0;
        for(UUID id:t.players){
            Player player=Bukkit.getPlayer(id);
            Location from=t.origins.get(id);
            if(player==null||from==null||!player.isOnline()){
                fail(t,"brak uczestnika");return;
            }
            Location to=landing.get(slot++);
            rows.add(new RtpTransferJournal.Member(id,from.getWorld().getUID(),
                    from.getX(),from.getY(),from.getZ(),from.getYaw(),from.getPitch(),
                    t.world.getUID(),to.getX(),to.getY(),to.getZ()));
        }
        // Freeze membership before starting durable journaling. Otherwise a
        // group member leaving during SQL could mutate the participant set
        // after immutable journal rows had already been constructed.
        t.journalStarted=true;
        journal.begin(t.transferId,t.padId,rows).whenComplete((ignored,error)->main(()->{
            if(error!=null){
                // The SQL result may be ambiguous: never retry with a new
                // transfer ID. Any committed player lock remains durable.
                plugin.getLogger().log(Level.SEVERE,
                        "RTP journal begin unresolved: "+t.transferId,error);
                fail(t,"nie udało się przygotować podróży; zgłoś to administracji");
                return;
            }
            t.journalStarted=true;
            if(!membersPresent(t)||!landingRowsStillSafe(t,rows)){
                finishJournal(t,false,"zmienił się region, teren lub grupa");
                return;
            }
            // SQL registration was successful, and every destination is
            // checked AGAIN against current plot/parent-region coordinates.
            moveParty(t,rows);
        }));
    }

    private void finishJournal(Transfer t,boolean succeeded,String note){
        journal.finish(t.transferId,succeeded).whenComplete((done,error)->main(()->{
            if(error!=null||!Boolean.TRUE.equals(done)){
                plugin.getLogger().log(Level.SEVERE,
                        "RTP journal unresolved "+t.transferId+
                        " (manual SQL + location reconciliation required)",error);
                for(UUID id:t.players){
                    Player p=Bukkit.getPlayer(id);
                    if(p!=null&&p.isOnline())
                        Messages.error(p,"Nie udało się potwierdzić zakończenia teleportu. "
                                +"Skontaktuj się z administracją.");
                }
                // Keep both local and durable locks intact.
                return;
            }
            release(t);
            for(UUID id:t.players){
                Player p=Bukkit.getPlayer(id);
                if(p!=null&&p.isOnline()){
                    if(succeeded){
                        // Keep the successful teleport quiet in chat. The actual
                        // success is verified only after SQL finishes the journal.
                        pl.lokos.core.manager.TeleportTitles.success(p,
                                t.group?"RTP grupowe":"Losowy teleport","Nowe miejsce");
                        try{landed.accept(p);}catch(RuntimeException failure){pl.lokos.core.diagnostics.ErrorReport.report(RtpTransferService.class,"akcja po lądowaniu RTP",failure);}
                        p.getWorld().spawnParticle(Particle.PORTAL,
                                p.getLocation().clone().add(0,1,0),
                                45,0.55,0.85,0.55,0.22);
                        p.getWorld().spawnParticle(Particle.END_ROD,
                                p.getLocation().clone().add(0,1,0),
                                18,0.45,0.70,0.45,0.04);
                    }else RtpFeedback.cancelled(p,note);
                }
            }
        }));
    }

    private boolean landingRowsStillSafe(Transfer t,List<RtpTransferJournal.Member> rows){
        List<Location> checked=validator.landings(t.world,t.centerX,t.centerZ,
                t.group,rows.size());
        if(checked.size()!=rows.size())return false;
        for(int i=0;i<rows.size();i++){
            Location position=checked.get(i);
            var planned=rows.get(i);
            if(position.getX()!=planned.toX()||position.getY()!=planned.toY()
                    ||position.getZ()!=planned.toZ())return false;
        }
        return true;
    }

    private void moveParty(Transfer t,List<RtpTransferJournal.Member> rows){
        List<UUID> moved=new ArrayList<>();
        boolean ok=landingRowsStillSafe(t,rows);
        try{
            if(!ok)throw new IllegalStateException(
                    "RTP destination was modified after SQL journal start");
            for(RtpTransferJournal.Member row:rows){
                Player player=Bukkit.getPlayer(row.player());
                if(player==null||!player.isOnline()
                        ||!authenticated.test(player)
                        ||validator.evaluate(t.world,t.centerX,t.centerZ,t.group,t.players.size())
                            !=RtpLiveLandingValidator.Verdict.SAFE){
                    ok=false;break;
                }
                Location to=new Location(t.world,row.toX(),row.toY(),row.toZ(),
                        player.getLocation().getYaw(),0);
                if(!player.teleport(to)){ok=false;break;}
                moved.add(row.player());
                player.getWorld().spawnParticle(Particle.END_ROD,
                        player.getLocation().clone().add(0,1,0),
                        30,0.8,1,0.8,0.09);
                player.playSound(player.getLocation(),Sound.ENTITY_ENDERMAN_TELEPORT,
                        0.9f,1.1f);
            }
        }catch(RuntimeException unexpected){
            ok=false;
            plugin.getLogger().log(Level.SEVERE,
                    "RTP party move interrupted "+t.transferId,unexpected);
        }
        if(ok){
            finishJournal(t,true,"");
            return;
        }
        boolean rollbackVerified=true;
        for(UUID id:moved){
            Player player=Bukkit.getPlayer(id);
            Location origin=t.origins.get(id);
            if(player==null||!player.isOnline()||origin==null){
                rollbackVerified=false;continue;
            }
            try{
                if(!player.teleport(origin)
                        ||player.getWorld()!=origin.getWorld()
                        ||player.getLocation().distanceSquared(origin)>4)
                    rollbackVerified=false;
            }catch(RuntimeException failure){
                rollbackVerified=false;
                plugin.getLogger().log(Level.SEVERE,
                        "RTP rollback failed for "+id,failure);
            }
        }
        if(rollbackVerified)finishJournal(t,false,"wycofano po nieudanym transporcie");
        else{
            plugin.getLogger().severe("RTP UNRESOLVED group transfer "+
                    t.transferId+"; retain all SQL locks and review player positions.");
            for(UUID id:t.players){
                Player player=Bukkit.getPlayer(id);
                if(player!=null&&player.isOnline())
                    Messages.error(player,"Nie udało się potwierdzić powrotu. Administrator musi "
                            +"zweryfikować pozycję graczy i blokady SQL.");
            }
        }
    }

    /**
     * Group members may leave freely before the SQL journal starts.
     * Removing a member after the journal begins would mismatch its immutable
     * SQL reservation; retain fail-closed cancellation in that phase.
     */
    private void memberLeft(UUID id){
        Transfer session=occupied.get(id);
        if(session==null){
            // Searching uses a separate generation token; cancelled callbacks cannot take a later slot.
            SearchReport search=pendingSearches.get(id);
            // Group searching retains its existing grace: the loaded-chunk callback
            // removes absent members, without changing the remaining group's RTP.
            if(search!=null&&!search.group&&pendingSearches.remove(id,search))occupied.remove(id,null);
            return;
        }
        if(session.group&&!session.journalStarted){
            session.players.remove(id);
            occupied.remove(id,session);
            if(!RtpPartyPolicy.hasMinimum(true,session.players.size()))
                session.interrupted=true;
        }else session.interrupted=true;
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void cancelOnDamage(EntityDamageEvent event){
        if(event.getEntity() instanceof Player player)
            memberLeft(player.getUniqueId());
    }
    @EventHandler public void quit(PlayerQuitEvent event){
        memberLeft(event.getPlayer().getUniqueId());
        soloDraws.remove(event.getPlayer().getUniqueId());
    }
}
