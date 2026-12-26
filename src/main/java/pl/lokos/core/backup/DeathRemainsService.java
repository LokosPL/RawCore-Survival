package pl.lokos.core.backup;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.persistence.PersistentDataType;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.title.Title;
import pl.lokos.core.lostfound.LostFoundService;
import pl.lokos.core.lostfound.LostFoundRepository;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.bukkit.event.player.*;
import org.bukkit.event.world.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.SkullMeta;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import pl.lokos.core.helpers.SafePlayerHead;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.events.StateFile;
import pl.lokos.core.helpers.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * Stage 5A: durable, non-lootable death remains with authentic read-only SQL
 * preview. Does NOT change PlayerDeathEvent drops, inventory or escrow custody.
 * A future claim implementation must acquire a transactional per-item lease.
 */
public final class DeathRemainsService implements Listener, AutoCloseable {
    public static final long LIFETIME_MILLIS=DeathRemainsWindow.TTL_MILLIS;
    static final int MAX_ACTIVE=96;
    public record Remains(UUID death,UUID owner,String nickname,UUID world,
                          double x,double y,double z,long expires,boolean escrowed,
                          boolean keepInventory,String skinTexture,String skinSignature,boolean noSafeLocation){
        public Remains(UUID death,UUID owner,String nickname,UUID world,
                       double x,double y,double z,long expires,boolean escrowed,
                       boolean keepInventory,String skinTexture,String skinSignature){
            this(death,owner,nickname,world,x,y,z,expires,escrowed,
                    keepInventory,skinTexture,skinSignature,false);
        }
        public Remains {
            Objects.requireNonNull(death);Objects.requireNonNull(owner);
            Objects.requireNonNull(world);Objects.requireNonNull(nickname);
            if(nickname.length()<1||nickname.length()>16
                    ||!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)
                    ||expires<=0||escrowed&&keepInventory||skinTexture!=null
                            &&(skinTexture.isBlank()||skinTexture.length()>8192)
                    ||skinSignature!=null
                            &&(skinTexture==null||skinSignature.length()>8192))
                throw new IllegalArgumentException("Bad death remains");
        }
        public Location point(World loaded){return new Location(loaded,x,y,z);}
    }
    public record Data(Map<String,Remains> entries){
        public Data { entries=Map.copyOf(Objects.requireNonNull(entries)); }
        public void validate(){
            if(entries.size()>MAX_ACTIVE)
                throw new IllegalArgumentException("Too many death remains");
            for(var entry:entries.entrySet()){
                if(!entry.getKey().equals(entry.getValue().death().toString()))
                    throw new IllegalArgumentException("Death receipt ID mismatch");
            }
        }
    }
    private record Render(ItemDisplay head,TextDisplay text,Interaction click) {
        void remove(){
            if(head.isValid())head.remove();
            if(text.isValid())text.remove();
            if(click.isValid())click.remove();
        }
        boolean valid(){
            return head.isValid()&&text.isValid()&&click.isValid();
        }
    }
    private static final class Preview implements InventoryHolder {
        final UUID death,viewer;
        Inventory inventory;
        Preview(UUID death,UUID viewer){this.death=death;this.viewer=viewer;}
        @Override public Inventory getInventory(){return inventory;}
    }

    private final JavaPlugin plugin;
    private final DeathRecordRepository history;
    private final StateFile<Data> state;
    private final StateFile<DeathRemainsPresentation> presentation;
    private final NamespacedKey deathKey,kindKey;
    private LostFoundService lostFound;
    private DeathEscrowReceipt escrow;
    private final Set<UUID> transfersInFlight=new HashSet<>();
    private final Set<UUID> expiredReads=new HashSet<>();
    private final Map<UUID,Long> warnedTransfers=new HashMap<>();
    private final Map<UUID,Long> transferRetryAt=new HashMap<>();
    private boolean scanningExpired;
    private long nextExpiredScan;
    private int expiredScanPage;
    private long nextRenderReconcile;
    private final Map<UUID,Render> visible=new HashMap<>();
    private final Map<UUID,UUID> interactions=new HashMap<>();
    private final Map<UUID,Long> previewsLoading=new HashMap<>();
    /** Prevent PRE_ATTACK + DAMAGE on the same mouse press opening two GUIs. */
    private final Map<UUID,Long> lastPreviewClick=new HashMap<>();
    private static final long PREVIEW_TIMEOUT_MILLIS=10_000L;
    /** Short-lived tombstones survive a successful presentation SQL deletion.
     * A delayed callback can otherwise replay the original death and briefly
     * recreate a previously consumed head. Main-thread only.
     */
    private final DeathRemainsTombstones hiddenClaims=new DeathRemainsTombstones();
    private Predicate<UUID> authenticated=id->false;
    private DeathRemainsClaimService claims;
    public void setClaims(DeathRemainsClaimService claims){
        this.claims=Objects.requireNonNull(claims);
        claims.onSettled(this::hideClaimed);
        claims.onSettledBatch(this::hideClaimedBatch);
    }
    /** The original death history and receipt remain untouched. */
    private void hideClaimed(UUID death){
        if(pickups!=null)pickups.withdraw(death,"odbiór rozpoczęty");
        hideClaimedBatch(Set.of(death));
    }
    private DeathPickupService pickups;
    /** Deaths without a head are collected privately at spawn. */
    public void setPickups(DeathPickupService value){pickups=Objects.requireNonNull(value);}
    /** A staff restore has just acquired the SAME SQL death lease. Suppress
     * the stale GUI immediately while leaving death SQL/audit unchanged.
     * Call only after beginRestore()/recoverRestore() returned true.
     */
    public void hideAdministrativelyReserved(UUID death){
        if(death==null)return;
        hideClaimed(death);
        if(pickups!=null)pickups.withdraw(death,"przywrócone z /backup");
        // The backup gives back everything, so what still lies in the head must not be taken as well.
        if(loot!=null&&loot.holds(death))loot.withdraw(death).exceptionally(error->{
            plugin.getLogger().log(Level.SEVERE,"Łup z głowy "+death+" nie został wycofany po przywróceniu z /backup. Sprawdź DeathLoot.",error);
            return List.of();
        });
    }
    /** One write for a whole restart reconciliation, rather than N writes.
     * Immediate suppression closes the SQL-commit window where a head could
     * be recreated or offered again.
     */
    private void hideClaimedBatch(Set<UUID> deaths){
        if(closing||deaths.isEmpty())return;
        Set<UUID> ids=Set.copyOf(deaths);
        long now=System.currentTimeMillis();
        for(UUID id:ids){
            Remains existing=state.get().entries().get(id.toString());
            long until=Math.max(now+LIFETIME_MILLIS,
                    existing==null?now:existing.expires());
            hiddenClaims.hide(id,until);
            forget(id);
        }
        state.updateCommitted(previous->{
            Map<String,Remains> next=new HashMap<>(previous.entries());
            ids.forEach(id->next.remove(id.toString()));
            return new Data(next);
        }).whenComplete((done,error)->{
            if(error!=null)plugin.getLogger().log(Level.WARNING,
                    "SQL: nie usunięto "+ids.size()+" zarezerwowanych hologramów",error);
            // Regardless of commit status, tombstones stay until the original
            // death TTL. A late SQL write cannot resurrect an already used head.
        });
    }
    private boolean closing,pruning;
    private long lastPruneWarning;
    private final Map<UUID,String> oldText=new HashMap<>();

    public DeathRemainsService(JavaPlugin plugin,Path folder,
                               DatabaseExecutor database,DeathRecordRepository history)
            throws IOException {
        this.plugin=Objects.requireNonNull(plugin);
        this.history=Objects.requireNonNull(history);
        this.state=new StateFile<>(folder,"DeathRemains.json",Data.class,
                ()->new Data(Map.of()),Data::validate,database);
        this.presentation=new StateFile<>(folder,"DeathRemainsPresentation.json",
                DeathRemainsPresentation.class,DeathRemainsPresentation::defaults,
                DeathRemainsPresentation::validate,database);
        this.deathKey=new NamespacedKey(plugin,"death_remains_death");
        this.kindKey=new NamespacedKey(plugin,"death_remains_role");
    }
    public CompletableFuture<Void> ready(){
        return CompletableFuture.allOf(state.ready(),presentation.ready());
    }
    public void setLostFound(LostFoundService lostFound,DeathEscrowReceipt escrow){
        this.lostFound=Objects.requireNonNull(lostFound);
        this.escrow=Objects.requireNonNull(escrow);
    }
    public void emptyDeath(Player killer,String nickname){
        if(killer==null||!killer.isOnline()||!presentation.sqlAuthoritative())return;
        var options=presentation.get();
        killer.showTitle(Title.title(
                rich(options.emptyTitle(),nickname,null),
                rich(options.emptySubtitle(),nickname,null),
                Title.Times.times(Duration.ofMillis(300),Duration.ofSeconds(3),Duration.ofMillis(400))));
    }
    private static net.kyori.adventure.text.Component rich(
            String template,String nick,String countdown){
        var result=MiniMessage.miniMessage().deserialize(template,
                Placeholder.unparsed("nick",nick==null?"":nick),
                Placeholder.unparsed("time",countdown==null?"":countdown));
        return Colors.presentation(BrandGradients.apply(result,template));
    }
    /** Nether and End of the Abyss while a dead player can come back there. */
    private Predicate<World> abyss=world->false;
    public void setAbyss(Predicate<World> canReturn){abyss=Objects.requireNonNull(canReturn);}
    /** Where each player last stood in the Abyss: a fall into the void or a lava sea has no place for a head below. */
    private final Map<UUID,Location> footing=new HashMap<>();
    private void footing(long now){
        for(Player player:Bukkit.getOnlinePlayers()){
            World world=player.getWorld();
            if(world.getEnvironment()!=World.Environment.NORMAL&&!player.isDead()&&player.isOnGround()&&headWorld(world))
                footing.put(player.getUniqueId(),player.getLocation());
        }
        if(now%60_000L<1000L)footing.keySet().removeIf(id->Bukkit.getPlayer(id)==null);
    }
    /** Called during PlayerDeathEvent on the primary thread, before async SQL, and again by a later try. */
    public DeathCaptureListener.Position place(UUID player,Location death){
        if(!Bukkit.isPrimaryThread())throw new IllegalStateException(
                "Death head placement must run on Bukkit primary thread");
        World world=death.getWorld();
        if(!headWorld(world))return new DeathCaptureListener.Position(death.clone(),DeathHeadReason.SWIAT);
        if(closing||!presentation.sqlAuthoritative()||!state.sqlAuthoritative())
            return new DeathCaptureListener.Position(death.clone(),DeathHeadReason.START);
        if(full(state.get(),System.currentTimeMillis()))
            return new DeathCaptureListener.Position(death.clone(),DeathHeadReason.LIMIT);
        var here=search(world,death);
        if(here.reason()!=DeathHeadReason.BRAK_MIEJSCA||world.getEnvironment()==World.Environment.NORMAL)return here;
        Location stood=footing.get(player);
        if(stood==null||stood.getWorld()!=world)return here;
        // Unloaded by now (a long flight): the point is returned as well, so the next try loads the right chunks.
        var back=search(world,stood);
        return back.reason()==DeathHeadReason.BRAK_MIEJSCA?here:back;
    }
    /** Tests have no block registry, so they bring their own ground. */
    java.util.function.Function<World,DeathRemainsPlacement.Probe> terrain=Terrain::new;
    private DeathCaptureListener.Position search(World world,Location death){
        var found=DeathRemainsPlacement.search(death.getX(),death.getY(),death.getZ(),
                presentation.get().searchRadius(),world.getMinHeight(),world.getMaxHeight(),terrain.apply(world));
        return found.point().map(point->new DeathCaptureListener.Position(
                        new Location(world,point.x(),point.y(),point.z()),DeathHeadReason.GLOWKA))
                .orElseGet(()->new DeathCaptureListener.Position(death.clone(),
                        found.unloaded()?DeathHeadReason.CHUNK:DeathHeadReason.BRAK_MIEJSCA));
    }
    private static boolean kept(Remains entry,long now){
        // Expired escrow remains a SQL custody obligation until an
        // atomic LostFound transfer succeeds, even after restart.
        return DeathRemainsWindow.visible(entry.expires(),now)||entry.escrowed();
    }
    private static boolean full(Data data,long now){
        return data.entries().values().stream().filter(entry->kept(entry,now)).count()>=MAX_ACTIVE;
    }
    /** Real block shapes: grass and flowers do not block a head, slabs and stairs carry it at their true height. */
    private record Terrain(World world) implements DeathRemainsPlacement.Probe {
        @Override public DeathRemainsPlacement.Cell at(int x,int y,int z){
            if(!world.isChunkLoaded(x>>4,z>>4))return DeathRemainsPlacement.Cell.UNLOADED;
            var block=world.getBlockAt(x,y,z);
            Material type=block.getType();
            if(type.isAir())return DeathRemainsPlacement.Cell.AIR;
            if(block.isLiquid()||block.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged()&&!type.isSolid()
                    ||switch(type){
                        case FIRE,SOUL_FIRE,MAGMA_BLOCK,CACTUS,CAMPFIRE,SOUL_CAMPFIRE,POWDER_SNOW,SWEET_BERRY_BUSH,WITHER_ROSE,
                             COBWEB,NETHER_PORTAL,END_PORTAL,END_GATEWAY,KELP,KELP_PLANT,SEAGRASS,TALL_SEAGRASS,BUBBLE_COLUMN->true;
                        default->false;
                    })return DeathRemainsPlacement.Cell.DANGER;
            return block.getCollisionShape().getBoundingBoxes().isEmpty()?DeathRemainsPlacement.Cell.AIR:DeathRemainsPlacement.Cell.SOLID;
        }
        /** The highest part of the block under the skull, which is half a block wide. */
        @Override public double top(int x,int y,int z,double px,double pz){
            double top=0;
            for(var box:world.getBlockAt(x,y,z).getCollisionShape().getBoundingBoxes())
                if(x+box.getMinX()<px+.25&&x+box.getMaxX()>px-.25&&z+box.getMinZ()<pz+.25&&z+box.getMaxZ()>pz-.25)
                    top=Math.max(top,box.getMaxY());
            return top;
        }
    }
    public void setAuthenticated(Predicate<UUID> guard){
        authenticated=Objects.requireNonNull(guard);
    }
    private boolean headWorld(World world){
        if(world==null)return false;
        return world.getEnvironment()==World.Environment.NORMAL?pl.lokos.core.helpers.PlayableWorlds.contains(world):abyss.test(world);
    }
    private boolean suppressed(UUID death,long now){
        return hiddenClaims.hidden(death,now);
    }
    private boolean active(Remains item,long now){
        return DeathRemainsWindow.visible(item.expires(),now)
                && !suppressed(item.death(),now)
                && state.sqlAuthoritative() && !closing;
    }
    private void main(Runnable operation){
        if(!closing&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,operation);
    }
    /** One death on its way to a head: what is needed for another try. */
    private record Job(DeathRecordRepository.Capture death,Location at,boolean escrowed,DeathCaptureListener.Skin skin,int tries){
        Job next(){return new Job(death,at,escrowed,skin,tries+1);}
    }
    /** Pauses before the 2nd, 3rd… try. Afterwards the items wait at spawn. */
    private static final long[] RETRY_TICKS={20,60,100,140};
    private static final long RETRY_MILLIS=20_000L;
    /**
     * Called AFTER the death inventory was written to SQL, or after the quick tries failed (reason SQL).
     * This method changes nothing in the death inventory or original drops.
     * The exact coordinates are captured during PlayerDeathEvent on main.
     */
    public void recorded(DeathRecordRepository.Capture receipt,Location point,
                         boolean escrowed,DeathCaptureListener.Skin skin,DeathHeadReason reason){
        if(closing||!DeathRemainsEmptyPolicy.createHead(receipt.itemSlots())||point==null)return;
        Job job=new Job(receipt,point,escrowed,skin,1);
        if(reason==DeathHeadReason.GLOWKA)install(job,point);
        else missing(job,reason);
    }
    private void install(Job job,Location point){
        var receipt=job.death();
        UUID id=receipt.id();
        if(suppressed(id,System.currentTimeMillis()))return;
        if(!state.sqlAuthoritative()){missing(job,DeathHeadReason.START);return;}
        World world=point.getWorld();
        if(!headWorld(world)||!receipt.world().equals(world.getUID())){missing(job,DeathHeadReason.SWIAT);return;}
        if(System.currentTimeMillis()-receipt.occurredAt()>=LIFETIME_MILLIS){missing(job,DeathHeadReason.SQL);return;}
        var remain=new Remains(id,receipt.player(),receipt.playerName(),
                receipt.world(),point.getX(),point.getY(),point.getZ(),
                DeathRemainsWindow.expiresAt(receipt.occurredAt()),job.escrowed(),
                receipt.keepInventory(),
                job.skin()==null?null:job.skin().texture(),job.skin()==null?null:job.skin().signature());
        state.updateCommitted(previous->{
            long now=System.currentTimeMillis();
            Map<String,Remains> next=new HashMap<>();
            previous.entries().forEach((key,entry)->{if(kept(entry,now))next.put(key,entry);});
            if(next.size()>=MAX_ACTIVE)return previous;
            next.put(id.toString(),remain);
            return new Data(next);
        }).whenComplete((done,error)->main(()->{
            if(error!=null){
                plugin.getLogger().log(Level.WARNING,
                        "Death remains SQL state commit failed for "+id,error);
                missing(job,DeathHeadReason.SQL);
                return;
            }
            if(!state.get().entries().containsKey(id.toString())){missing(job,DeathHeadReason.LIMIT);return;}
            note(job,DeathHeadReason.GLOWKA,"główka stoi do "+LocalClock.time(remain.expires()));
            if(pickups!=null)pickups.withdraw(id,null);
            if(loot!=null)loot.until(id,remain.expires());
            if(Math.abs(remain.x()-receipt.x())>8||Math.abs(remain.z()-receipt.z())>8||Math.abs(remain.y()-receipt.y())>8)moved.add(id);
            tick();
        }));
    }
    /** No head (yet). A passing cause gets a few more tries; then, or at once, the owner collects the items at spawn. */
    private void missing(Job job,DeathHeadReason reason){
        var receipt=job.death();UUID id=receipt.id();
        long now=System.currentTimeMillis();
        if(suppressed(id,now))return;
        boolean stored=job.escrowed()||loot!=null&&loot.holds(id);
        if(receipt.keepInventory()||!stored){
            note(job,reason,receipt.keepInventory()?"gracz zachował ekwipunek":"rzeczy wypadły na ziemię");return;
        }
        boolean again=reason.passing&&job.tries()<=RETRY_TICKS.length&&now-receipt.occurredAt()<LIFETIME_MILLIS/2;
        note(job,reason,again?"ponawiam":"odbiór na spawnie");
        long until=receipt.occurredAt()+DeathRemainsWindow.PICKUP_MILLIS;
        if(loot!=null)loot.until(id,until);
        if(pickups!=null){
            var known=pickups.pickup(id);
            // Written before the tries: a restart in the middle opens the pickup by itself.
            if(known==null||!again)pickups.offer(id,known==null
                    ?new DeathPickupState.Pickup(receipt.player().toString(),receipt.playerName(),receipt.occurredAt(),
                            again?now+RETRY_MILLIS:now,until,job.escrowed(),reason)
                    :known.opened(now,reason));
        }
        if(again)Bukkit.getScheduler().runTaskLater(plugin,()->retry(job.next()),RETRY_TICKS[job.tries()-1]);
        else plugin.getLogger().info("Główka "+receipt.playerName()+" ("+id+"): "+reason.label+". Przedmioty czekają na spawnie.");
    }
    private void retry(Job job){
        World world=job.at().getWorld();
        if(closing||world==null)return;
        int radius=presentation.sqlAuthoritative()?presentation.get().searchRadius():0;
        List<CompletableFuture<Chunk>> chunks=new ArrayList<>();
        // The victim has left, so nobody keeps this terrain loaded. Existing chunks only, never new terrain.
        for(int x=(job.at().getBlockX()-radius)>>4;x<=(job.at().getBlockX()+radius)>>4;x++)
            for(int z=(job.at().getBlockZ()-radius)>>4;z<=(job.at().getBlockZ()+radius)>>4;z++)
                chunks.add(world.getChunkAtAsync(x,z,false));
        CompletableFuture.allOf(chunks.toArray(CompletableFuture[]::new)).whenComplete((done,error)->main(()->{
            UUID id=job.death().id();
            if(suppressed(id,System.currentTimeMillis())||pickups!=null&&pickups.pickup(id)==null)return; // already collected
            var place=place(job.death().player(),job.at());
            if(place.renderable())install(job,place.point());
            else missing(job,place.reason());
        }));
    }
    private void note(Job job,DeathHeadReason reason,String result){
        if(pickups==null)return;
        var d=job.death();
        pickups.note(d.id(),new DeathPickupState.Case(d.player().toString(),d.playerName(),d.occurredAt(),d.worldName(),
                d.x(),d.y(),d.z(),reason,job.tries(),result));
    }
    private void tag(Entity entity,UUID id,String kind){
        entity.getPersistentDataContainer().set(deathKey,PersistentDataType.STRING,id.toString());
        entity.getPersistentDataContainer().set(kindKey,PersistentDataType.STRING,kind);
    }
    private UUID tagged(Entity entity){
        if(!(entity instanceof ItemDisplay||entity instanceof TextDisplay||entity instanceof Interaction))
            return null;
        String raw=entity.getPersistentDataContainer().get(deathKey,PersistentDataType.STRING);
        try{return raw==null?null:UUID.fromString(raw);}
        catch(IllegalArgumentException invalid){
            // Read-only diagnostics must never remove other tagged entities.
            return null;
        }
    }
    private Set<UUID> authorized(UUID death){
        Render render=visible.get(death);
        if(render==null||!render.valid())return Set.of();
        return Set.of(render.head().getUniqueId(),render.text().getUniqueId(),
                render.click().getUniqueId());
    }
    /** On each ensure, remove stale tagged copies BEFORE spawning a fresh render.
     * This also cleans copies orphaned by a previous chunk unload / plugin reload.
     */
    private void deduplicate(World world,Location base,UUID death){
        Set<UUID> allowed=authorized(death);
        for(Entity entity:world.getNearbyEntities(base,2.5,2.5,2.5)){
            if(death.equals(tagged(entity))&&!allowed.contains(entity.getUniqueId()))
                entity.remove();
        }
    }
    /** Scan already-loaded worlds infrequently: orphaned copies can be far from
     * the current head if an older version saved them at the raw death point.
     * Never load a chunk, never remove an entity without our PDC UUID.
     */
    private void reconcileLoadedRenders(){
        for(World world:Bukkit.getWorlds())for(Entity entity:world.getEntities()){
            UUID death=tagged(entity);
            if(death!=null&&!authorized(death).contains(entity.getUniqueId()))
                entity.remove();
        }
    }
    @EventHandler public void entitiesLoaded(EntitiesLoadEvent event){
        for(Entity entity:event.getEntities()){
            UUID death=tagged(entity);
            if(death==null)continue;
            if(!authorized(death).contains(entity.getUniqueId()))entity.remove();
        }
    }
    /** Staff-only, read-only loaded-entity accounting; never loads world chunks. */
    public Map<UUID,Map<String,Integer>> entityCounts(){
        if(!Bukkit.isPrimaryThread())throw new IllegalStateException("Entity diagnostic off main");
        Map<UUID,Map<String,Integer>> result=new HashMap<>();
        for(World world:Bukkit.getWorlds())for(Entity entity:world.getEntities()){
            UUID death=tagged(entity);
            if(death==null)continue;
            String role=entity.getPersistentDataContainer().get(kindKey,PersistentDataType.STRING);
            result.computeIfAbsent(death,ignored->new HashMap<>())
                    .merge(role==null?"unknown":role,1,Integer::sum);
        }
        Map<UUID,Map<String,Integer>> output=new HashMap<>();
        result.forEach((id,counts)->output.put(id,Map.copyOf(counts)));
        return Map.copyOf(output);
    }
    /** /glowkadiag — what is loaded and the last deaths without a head; /glowkadiag <nick|id> — why, step by step. */
    public void diagnostic(org.bukkit.command.CommandSender sender,String[] args){
        if(!sender.hasPermission("core.backup.admin")){
            Messages.error(sender,"Brak uprawnień backup.");return;
        }
        if(args.length>0){explain(sender,args[0]);return;}
        Map<UUID,Map<String,Integer>> counts=entityCounts();
        int duplicates=0;
        for(var entry:counts.entrySet()){
            if(DeathRemainsRenderCounts.duplicate(entry.getValue()))duplicates++;
            sender.sendMessage(Colors.color("&#FFDA87Główka &#FFFFFF"+entry.getKey()
                    +" &#BBBBBBhologramy="+entry.getValue().getOrDefault("label",0)
                    +" główki="+entry.getValue().getOrDefault("head",0)
                    +" klik="+entry.getValue().getOrDefault("hitbox",0)
                    +(DeathRemainsRenderCounts.duplicate(entry.getValue())?" &#FF5555DUPLIKAT":"")));
        }
        long now=System.currentTimeMillis();
        long used=state.get().entries().values().stream().filter(entry->kept(entry,now)).count();
        sender.sendMessage(Colors.color("&#7BE2BDRenderów: "+counts.size()
                +"; zduplikowanych ID: "+duplicates+" (tylko załadowane encje)."));
        sender.sendMessage(Colors.color("&#E8EEF6Zapisy główek: "+(used>=MAX_ACTIVE?"&#FF727F":"&#FFE47A")+used+"/"+MAX_ACTIVE
                +" &#687A8C• &#E8EEF6baza: "+(state.sqlAuthoritative()?"&#89E5B0gotowa":"&#FF727Fniegotowa")
                +" &#687A8C• &#E8EEF6odbiory na spawnie: &#FFE47A"+(pickups==null?"wyłączone":pickups.count())));
        if(pickups==null)return;
        var missing=pickups.cases().entrySet().stream().filter(e->e.getValue().reason()!=DeathHeadReason.GLOWKA)
                .sorted(Comparator.comparingLong(e->-e.getValue().at())).limit(8).toList();
        sender.sendMessage(Colors.color(missing.isEmpty()?"&#89E5B0Nie ma zapisanych śmierci bez główki.":"&#FFB366Ostatnie śmierci bez główki:"));
        for(var e:missing)line(sender,e.getKey(),e.getValue());
        sender.sendMessage(Colors.color("&#70D6E8/glowkadiag <nick|ID śmierci> &#BBC8D7pokazuje szczegóły."));
    }
    private void line(org.bukkit.command.CommandSender sender,UUID id,DeathPickupState.Case c){
        sender.sendMessage(Colors.color("&#687A8C"+LocalClock.date(c.at())+" &#FFFFFF"+c.nickname()+" &#687A8C• "
                +(c.reason()==DeathHeadReason.GLOWKA?"&#89E5B0":"&#FF9F8F")+c.reason().label+" &#687A8C• &#BBC8D7"+c.result())
                .clickEvent(ClickCommands.run("/glowkadiag "+id)).hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(
                        Colors.color("&#BBC8D7ID: "+id+"\n&#70D6E8Kliknij, aby zobaczyć szczegóły."))));
    }
    private void explain(org.bukkit.command.CommandSender sender,String who){
        if(pickups==null){Messages.error(sender,"Historia główek jest niedostępna.");return;}
        var all=pickups.cases();
        UUID id=null;
        try{id=UUID.fromString(who);}catch(IllegalArgumentException nickname){/* a nickname */}
        if(id==null){
            var mine=all.entrySet().stream().filter(e->e.getValue().nickname().equalsIgnoreCase(who))
                    .sorted(Comparator.comparingLong(e->-e.getValue().at())).limit(5).toList();
            if(mine.isEmpty()){
                Messages.info(sender,"Brak zapisanej śmierci gracza "+who+". Udane główki pamiętam tylko do restartu. Pełna historia: /backup "+who+".");return;
            }
            if(mine.size()>1){for(var e:mine)line(sender,e.getKey(),e.getValue());return;}
            id=mine.getFirst().getKey();
        }
        var c=all.get(id);
        if(c==null){Messages.info(sender,"Nie znam tej śmierci. Sprawdź ją w /backup.");return;}
        UUID death=id;long now=System.currentTimeMillis();
        sender.sendMessage(Colors.color("&#FFB366&lŚmierć "+c.nickname()+" &#687A8C"+LocalClock.date(c.at())));
        sender.sendMessage(Colors.color("&#E8EEF6Miejsce: &#FFE47A"+c.world()+" "+c.x()+" "+c.y()+" "+c.z()));
        sender.sendMessage(Colors.color("&#E8EEF6Główka: "+(c.reason()==DeathHeadReason.GLOWKA?"&#89E5B0":"&#FF727F")+c.reason().label
                +" &#687A8C• &#E8EEF6prób: &#FFE47A"+c.tries()));
        sender.sendMessage(Colors.color("&#E8EEF6Przedmioty: &#BBC8D7"+c.result()));
        World world=Bukkit.getWorld(c.world());
        Remains entry=state.get().entries().get(death.toString());
        Render render=visible.get(death);
        sender.sendMessage(Colors.color("&#E8EEF6Teraz: &#BBC8D7chunk "+(world!=null&&world.isChunkLoaded(c.x()>>4,c.z()>>4)?"wczytany":"niewczytany")
                +", zapis główki "+(entry==null?"nie istnieje":DeathRemainsWindow.visible(entry.expires(),now)?"aktywny":"po czasie")
                +", encje "+(render!=null&&render.valid()?"stoją":"nie stoją")));
        var pickup=pickups.pickup(death);
        if(pickup!=null)sender.sendMessage(Colors.color("&#E8EEF6Odbiór na spawnie: &#FFE47A"
                +(pickup.open(now)?"otwarty do "+LocalClock.time(pickup.expires()):pickup.active(now)?"otworzy się "+LocalClock.time(pickup.opensAt()):"po czasie")));
        history.restoreState(death).whenComplete((custody,error)->main(()->sender.sendMessage(Colors.color("&#E8EEF6Zapis w bazie: "
                +(error!=null?"&#FF727Fbaza nie odpowiada":custody==null?"&#FF727Fbrak (jeszcze niepotwierdzony)":"&#89E5B0"+custody)))));
    }
    /** Times shown to staff, always in Polish time. */
    private static final class LocalClock {
        private static final java.time.ZoneId ZONE=java.time.ZoneId.of("Europe/Warsaw");
        static String time(long at){return java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZONE).format(java.time.Instant.ofEpochMilli(at));}
        static String date(long at){return java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(ZONE).format(java.time.Instant.ofEpochMilli(at));}
    }

    private void forget(UUID id){
        Render render=visible.remove(id);
        if(render!=null){
            interactions.remove(render.click().getUniqueId());
            render.remove();
        }
        oldText.remove(id);
        // Stale tagged entities may survive an interrupted render.
        Remains remain=state.get().entries().get(id.toString());
        World world=remain==null?null:Bukkit.getWorld(remain.world());
        if(world!=null)deduplicate(world,remain.point(world),id);
    }

    private static String countdown(long remaining){
        long seconds=Math.max(0,(remaining+999)/1000);
        return String.format(Locale.ROOT,"%02d:%02d",seconds/60,seconds%60);
    }
    private static ItemStack skull(Remains data){
        ItemStack item=new ItemStack(Material.PLAYER_HEAD);
        if(item.getItemMeta() instanceof SkullMeta skull){
            // Signed texture was captured from the living player's already-loaded
            // Paper profile. Never fetch a bare OfflinePlayer from Mojang here.
            try {
                if(data.skinTexture()!=null){
                    PlayerProfile profile=Bukkit.createProfileExact(data.owner(),data.nickname());
                    profile.setProperty(new ProfileProperty("textures",
                            data.skinTexture(),data.skinSignature()));
                    skull.setPlayerProfile(profile);
                }else SafePlayerHead.applyOnline(skull,data.owner());
                item.setItemMeta(skull);
            }catch(RuntimeException absent){
                // Cosmetics never block death records, menus or player joins.
            }
        }
        return item;
    }
    private void ensure(Remains item,long now){
        World world=Bukkit.getWorld(item.world());
        if(!headWorld(world)
                ||!world.isChunkLoaded(((int)Math.floor(item.x()))>>4,
                        ((int)Math.floor(item.z()))>>4)){
            forget(item.death());
            return;
        }
        Location base=item.point(world);
        if(item.noSafeLocation()){forget(item.death());return;}
        // The placement already returned the real floor: a full block, or the top of a slab or a stair.
        Location floor=base.clone();
        Render render=visible.get(item.death());
        deduplicate(world,base,item.death());
        Location headAt=floor.clone().add(
                0,DeathRemainsInteractionPolicy.HEAD_CENTER_ABOVE_FLOOR,0);
        if(render==null||!render.valid()
                ||render.head().getWorld()!=world
                ||render.head().getLocation().distanceSquared(headAt)>0.02){
            forget(item.death());
            ItemDisplay head=null;
            TextDisplay label=null;
            Interaction click=null;
            try{
                // Clear orphaned tagged replicas before installing one render.
                deduplicate(world,base,item.death());
                head=world.spawn(headAt,ItemDisplay.class,entity->{
                    tag(entity,item.death(),DeathRemainsRenderCounts.HEAD);
                    entity.setPersistent(false);
                    entity.setInvulnerable(true);
                    entity.setGravity(false);
                    entity.setItemStack(skull(item));
                    entity.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.HEAD);
                });
                Location textAt=floor.clone().add(
                        0,DeathRemainsInteractionPolicy.LABEL_ABOVE_FLOOR,0);
                label=world.spawn(textAt,TextDisplay.class,entity->{
                    tag(entity,item.death(),DeathRemainsRenderCounts.LABEL);
                    entity.setPersistent(false);
                    entity.setInvulnerable(true);
                    entity.setGravity(false);
                    entity.setBillboard(Display.Billboard.CENTER);
                    entity.setDefaultBackground(false);
                    entity.setBackgroundColor(Color.fromARGB(0,0,0,0));
                    entity.setLineWidth(240);
                    entity.setShadowed(true);
                });
                // Interaction AABB begins at its entity position (bottom).
                // Do not lift it by half a block: hitbox must cover the skull.
                Location clickAt=floor.clone().add(
                        0,DeathRemainsInteractionPolicy.HITBOX_ABOVE_FLOOR,0);
                click=world.spawn(clickAt,Interaction.class,entity->{
                    tag(entity,item.death(),DeathRemainsRenderCounts.HITBOX);
                    entity.setPersistent(false);
                    entity.setInteractionWidth(DeathRemainsInteractionPolicy.HITBOX_WIDTH);
                    entity.setInteractionHeight(DeathRemainsInteractionPolicy.HITBOX_HEIGHT);
                    entity.setResponsive(true);
                });
                render=new Render(head,label,click);
                visible.put(item.death(),render);
                interactions.put(click.getUniqueId(),item.death());
            }catch(RuntimeException failure){
                if(head!=null&&head.isValid())head.remove();
                if(label!=null&&label.isValid())label.remove();
                if(click!=null&&click.isValid())click.remove();
                plugin.getLogger().warning("Unable to render death remains "
                        +item.death()+": "+failure.getClass().getSimpleName());
                return;
            }
        }
        String countdown=countdown(item.expires()-now);
        String details=presentation.get().hologram()+"|"+item.nickname()+"|"+countdown;
        if(!details.equals(oldText.put(item.death(),details))){
            render.text().text(rich(presentation.get().hologram(),
                    item.nickname(),countdown));
        }
    }
    /** Actual transfer requires an existing verified escrow file and SQL
     * ESCROWED. Ordinary dropped items are never minted again in /smieci.
     */
    private void expireOne(UUID death,UUID owner,long occurredAt,byte[] bytes){
        long now=System.currentTimeMillis();
        if(closing||lostFound==null||escrow==null
                ||pickups!=null&&(!pickups.ready()||pickups.holds(death)) // the owner may still collect it at spawn
                ||now<transferRetryAt.getOrDefault(death,0L)
                ||!transfersInFlight.add(death))return;
        // Cap SQL/codec retry traffic when /smieci is full or SQL is down.
        transferRetryAt.put(death,now+60_000L);
        try{
            if(!escrow.matches(death,owner,bytes)){
                transfersInFlight.remove(death);
                warnTransfer(death,"brak zgodnego pliku .escrow; SQL bez zmian",null);
                return;
            }
        }catch(RuntimeException mismatch){
            transfersInFlight.remove(death);warnTransfer(death,"błąd potwierdzenia escrow",mismatch);return;
        }
        lostFound.expireDeathEscrow(death,owner,bytes,occurredAt,System.currentTimeMillis())
                .whenComplete((result,error)->main(()->{
                    try{
                        if(error!=null||result==LostFoundRepository.DeathTransfer.FULL
                                ||result==LostFoundRepository.DeathTransfer.LOCKED){
                            warnTransfer(death,error!=null?"SQL/kodek nie potwierdził przeniesienia"
                                    :result==LostFoundRepository.DeathTransfer.FULL
                                        ?"pełna skrzynia /smieci":"depozyt zarezerwowany lub niespójny",
                                    error);
                            return;
                        }
                        if(result==LostFoundRepository.DeathTransfer.COMMITTED
                                ||result==LostFoundRepository.DeathTransfer.ALREADY){
                            transferRetryAt.remove(death);
                            hideClaimed(death);
                            try{escrow.movedToLostFound(death);}
                            catch(IOException mismatch){
                                warnTransfer(death,"SQL zatwierdzony, ale archiwum .escrow wymaga kontroli",
                                        mismatch);
                            }
                        }
                    }finally{transfersInFlight.remove(death);}
                }));
    }
    private void warnTransfer(UUID id,String reason,Throwable error){
        long now=System.currentTimeMillis();
        if(now-warnedTransfers.getOrDefault(id,0L)<60_000L)return;
        warnedTransfers.put(id,now);
        plugin.getLogger().log(Level.SEVERE,"DEATH -> /smieci HELD death="+id
                +" reason="+reason+"; NICZEGO nie usuwaj ani nie wydawaj ponownie.",error);
        for(Player player:Bukkit.getOnlinePlayers())
            if(player.hasPermission("core.backup.admin"))
                player.sendMessage(pl.lokos.core.helpers.ChatCard.titled("Depozyt").accent(pl.lokos.core.helpers.ChatCard.ALERT).icon(player,"[uwaga]")
                        .line("Śmierć "+id+" wymaga uwagi: "+reason+".").line("Przedmioty są bezpieczne w bazie.").build());
    }
    private void expire(Remains item){
        if(!item.escrowed()||transfersInFlight.contains(item.death())
                ||System.currentTimeMillis()<transferRetryAt.getOrDefault(item.death(),0L)
                ||lostFound==null||escrow==null
                ||!expiredReads.add(item.death()))return;
        history.inventory(item.death(),item.owner())
                .whenComplete((bytes,error)->main(()->{
                    try{
                        if(error!=null||bytes==null){
                            warnTransfer(item.death(),"nie można odczytać escrow w SQL",error);
                            return;
                        }
                        expireOne(item.death(),item.owner(),
                                item.expires()-LIFETIME_MILLIS,bytes);
                    }finally{expiredReads.remove(item.death());}
                }));
    }
    /** Recovery covers expired SQL rows even if an old StateFile pruned the head
     * before this fix. All actual changes remain a single atomic LostFound TX.
     */
    private void scanExpired(long now){
        if(scanningExpired||lostFound==null||escrow==null||now<nextExpiredScan)return;
        scanningExpired=true;
        nextExpiredScan=now+60_000L;
        history.expiredEscrows(now,8,expiredScanPage*8).whenComplete((list,error)->main(()->{
            scanningExpired=false;
            if(error!=null){
                expiredScanPage=0;
                plugin.getLogger().log(Level.WARNING,
                        "Death SQL escrow scan unavailable",error);return;
            }
            // Even if the first eight entries are permanently held for staff,
            // later expired deaths will be examined in subsequent scans.
            expiredScanPage=list.size()<8?0:Math.min(31_250,expiredScanPage+1);
            for(var pending:list)expireOne(pending.death(),pending.owner(),
                    pending.occurredAt(),pending.inventory());
        }));
    }

    private final Set<UUID> moved=new HashSet<>(),toldPlace=new HashSet<>();
    private boolean full(Remains item){return !item.keepInventory()&&(item.escrowed()||loot!=null&&loot.holds(item.death()));}
    /** The way back is closed: what still lies in the head waits for its owner at spawn, like after a death without a head. */
    private void handOver(Remains item,World world,long now){
        UUID id=item.death();
        if(pickups==null||!pickups.ready()||loot!=null&&!loot.available()){forget(id);return;} // tried again in a second
        if(full(item)){
            long occurred=item.expires()-LIFETIME_MILLIS,until=occurred+DeathRemainsWindow.PICKUP_MILLIS;
            if(loot!=null){loot.closeViews(id);loot.until(id,until);}
            pickups.note(id,new DeathPickupState.Case(item.owner().toString(),item.nickname(),occurred,world==null?"?":world.getName(),
                    (int)Math.floor(item.x()),(int)Math.floor(item.y()),(int)Math.floor(item.z()),DeathHeadReason.ZAMKNIETA,1,"odbiór na spawnie"));
            pickups.reopen(id,new DeathPickupState.Pickup(item.owner().toString(),item.nickname(),occurred,now,until,item.escrowed(),DeathHeadReason.ZAMKNIETA));
        }
        hideClaimedBatch(Set.of(id));
    }
    /** The owner hears once where the head stands, in every world. */
    private void tellPlace(Remains item,World world,long now){
        Player owner=Bukkit.getPlayer(item.owner());
        if(owner==null||owner.isDead()||!authenticated.test(item.owner())||!full(item)||!toldPlace.add(item.death()))return;
        owner.sendMessage(card(world.getEnvironment(),(int)Math.floor(item.x()),(int)Math.floor(item.y()),(int)Math.floor(item.z()),
                countdown(item.expires()-now),moved.contains(item.death()),owner.getWorld()==world).icon(owner,world.getEnvironment()==World.Environment.NORMAL?"[kompas]":"[otchlan]").build());
    }
    /** {@code moved}: not where the player died {@code inside}: he is already back in that world. */
    static ChatCard card(World.Environment where,int x,int y,int z,String left,boolean moved,boolean inside){
        String value=ChatCard.VALUE,text=ChatCard.TEXT;
        var card=ChatCard.titled("Twoja główka czeka").accent(ChatCard.EVENT).subject(switch(where){case NETHER->"Nether";case THE_END->"End";default->"zwykły świat";})
                .line(value+"X "+x+" &#687A8C• "+value+"Y "+y+" &#687A8C• "+value+"Z "+z);
        if(moved)card.line("Stoi tam, gdzie ostatnio byłeś na ziemi.");
        card.line("Zniknie za "+value+left+text+". Otworzyć ją może każdy.");
        if(!inside&&where!=World.Environment.NORMAL)card.line(where==World.Environment.THE_END?"Wrócisz przez wrota przy ołtarzu w Netherze.":"Wrócisz przez portal do Netheru.");
        return card;
    }

    /** Reuses the existing 1-second event task; no chunk loads or SQL reads. */
    public void tick(){
        if(closing||!state.sqlAuthoritative())return;
        long now=System.currentTimeMillis();
        footing(now);
        hiddenClaims.prune(now);
        if(now%60_000L<1000L){
            warnedTransfers.entrySet().removeIf(e->now-e.getValue()>3_600_000L);
            transferRetryAt.entrySet().removeIf(e->now-e.getValue()>3_600_000L);
        }
        previewsLoading.entrySet().removeIf(e->now-e.getValue()>PREVIEW_TIMEOUT_MILLIS);
        lastPreviewClick.entrySet().removeIf(e->now-e.getValue()>60_000L);
        scanExpired(now);
        if(now>=nextRenderReconcile){
            nextRenderReconcile=now+20_000L;
            reconcileLoadedRenders();
        }
        Data current=state.get();
        Set<String> valid=new HashSet<>();
        boolean expired=false;
        for(Remains item:current.entries().values()){
            if(suppressed(item.death(),now))continue;
            if(!DeathRemainsWindow.visible(item.expires(),now)){
                // Pending escrow must not cause a no-op StateFile write
                // every second while /smieci is unavailable/full.
                if(!item.escrowed())expired=true;
                else expire(item);
                continue;
            }
            World world=Bukkit.getWorld(item.world());
            if(!headWorld(world)){handOver(item,world,now);continue;}
            valid.add(item.death().toString());
            ensure(item,now);
            tellPlace(item,world,now);
        }
        if(now%60_000L<1000L){
            moved.removeIf(id->!valid.contains(id.toString()));
            toldPlace.removeIf(id->!valid.contains(id.toString()));
        }
        for(UUID id:new ArrayList<>(visible.keySet()))
            if(!valid.contains(id.toString()))forget(id);
        if(expired&&!pruning){
            pruning=true;
            state.updateCommitted(previous->{
                Map<String,Remains> next=new HashMap<>(previous.entries());
                next.values().removeIf(e->!e.escrowed()
                        &&!DeathRemainsWindow.visible(e.expires(),System.currentTimeMillis()));
                return new Data(next);
            }).whenComplete((done,error)->main(()->{
                pruning=false;
                if(error!=null&&System.currentTimeMillis()-lastPruneWarning>60_000L){
                    lastPruneWarning=System.currentTimeMillis();
                    plugin.getLogger().log(Level.WARNING,"Death remains expiry SQL update failed",error);
                }
            }));
        }
    }
    @EventHandler public void chunkUnload(ChunkUnloadEvent event){
        for(var entry:new HashMap<>(visible).entrySet()){
            Render render=entry.getValue();
            Location point=render.head().getLocation();
            if(!render.valid()||point.getWorld()==event.getWorld()
                    &&(point.getBlockX()>>4)==event.getChunk().getX()
                    &&(point.getBlockZ()>>4)==event.getChunk().getZ())
                forget(entry.getKey());
        }
    }
    @EventHandler public void chunkLoad(ChunkLoadEvent event){
        if(closing||!state.sqlAuthoritative())return;
        long now=System.currentTimeMillis();
        for(Remains item:state.get().entries().values()){
            if(suppressed(item.death(),now))continue;
            if(!DeathRemainsWindow.visible(item.expires(),now)
                    ||!item.world().equals(event.getWorld().getUID())
                    ||(((int)Math.floor(item.x()))>>4)!=event.getChunk().getX()
                    ||(((int)Math.floor(item.z()))>>4)!=event.getChunk().getZ())continue;
            ensure(item,now);
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)
    public void click(PlayerInteractEntityEvent event){
        if(!DeathRemainsInteractionPolicy.opens(
                DeathRemainsRenderCounts.HITBOX,
                event.getHand()==EquipmentSlot.HAND
                        ?DeathRemainsInteractionPolicy.Click.RIGHT_HAND
                        :DeathRemainsInteractionPolicy.Click.RIGHT_OFFHAND)
                ||lookup(event.getRightClicked())==null)return;
        event.setCancelled(true);
        openPreview(event.getPlayer(),event.getRightClicked());
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)
    public void attack(PrePlayerAttackEntityEvent event){
        if(!DeathRemainsInteractionPolicy.opens(DeathRemainsRenderCounts.HITBOX,
                DeathRemainsInteractionPolicy.Click.PRE_ATTACK)
                ||lookup(event.getAttacked())==null)return;
        event.setCancelled(true); // Interaction may already be cancelled by Paper.
        openPreview(event.getPlayer(),event.getAttacked());
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)
    public void damage(EntityDamageByEntityEvent event){
        if(!(event.getDamager() instanceof Player player)
                ||!DeathRemainsInteractionPolicy.opens(DeathRemainsRenderCounts.HITBOX,
                        DeathRemainsInteractionPolicy.Click.DAMAGE)
                ||lookup(event.getEntity())==null)return;
        event.setCancelled(true);
        openPreview(player,event.getEntity());
    }
    private UUID lookup(Entity target){
        if(!(target instanceof Interaction)||!target.isValid())return null;
        UUID id=interactions.get(target.getUniqueId());
        if(id==null)id=tagged(target);
        if(id==null)return null;
        // An orphaned tagged Interaction is not a valid click target,
        // even if the same death ID still exists in the SQL StateFile.
        Render render=visible.get(id);
        if(render==null||!render.valid()
                ||!render.click().getUniqueId().equals(target.getUniqueId()))return null;
        String role=target.getPersistentDataContainer().get(kindKey,PersistentDataType.STRING);
        return DeathRemainsRenderCounts.HITBOX.equals(role)?id:null;
    }
    private DeathLootService loot;
    /** Heads holding the dropped items open as a loot chest for every player instead of the read-only preview. */
    public void setLoot(DeathLootService value){loot=value;}
    private void openPreview(Player player,Entity target){
        UUID death=lookup(target);
        if(death==null||!state.sqlAuthoritative())return;
        if(!player.isOnline()||!authenticated.test(player.getUniqueId()))return;
        Remains item=state.get().entries().get(death.toString());
        if(item==null||!active(item,System.currentTimeMillis())
                ||!item.world().equals(player.getWorld().getUID())
                ||item.point(player.getWorld()).distanceSquared(player.getLocation())>49)return;
        DeathLootService heads=loot;
        if(heads!=null&&heads.holds(death)){
            heads.open(player,death,item.nickname());
            return;
        }
        UUID viewer=player.getUniqueId();
        long token=System.currentTimeMillis();
        if(previewsLoading.containsKey(viewer)
                ||!DeathRemainsInteractionPolicy.canOpenAgain(
                        lastPreviewClick.getOrDefault(viewer,0L),token))return;
        lastPreviewClick.put(viewer,token);
        if(previewsLoading.putIfAbsent(viewer,token)!=null)return;
        history.inventory(death,item.owner()).orTimeout(PREVIEW_TIMEOUT_MILLIS,
                TimeUnit.MILLISECONDS).whenComplete((bytes,error)->main(()->{
            try{
                if(!player.isOnline()||!authenticated.test(viewer))return;
                Remains latest=state.get().entries().get(death.toString());
                if(latest==null||!active(latest,System.currentTimeMillis())
                        ||!latest.world().equals(player.getWorld().getUID())
                        ||latest.point(player.getWorld()).distanceSquared(player.getLocation())>49)return;
                if(error!=null||bytes==null){
                    Messages.error(player,"Nie odczytano zapisu zgonu w SQL.");
                    return;
                }
                final DeathInventoryCodec.View view;
                try{view=DeathInventoryCodec.preview(bytes);}
                catch(IOException|RuntimeException invalid){
                    plugin.getLogger().log(java.util.logging.Level.WARNING,
                            "BACKUP: nie można odczytać zapisu zgonu "+death+" ("+(bytes==null?0:bytes.length)+" B): "+invalid.getMessage(),invalid);
                    Messages.error(player,"Zapis przedmiotów jest nieczytelny; pozostaje zabezpieczony w SQL. Przyczyna jest w logu serwera (BACKUP).");
                    return;
                }
                Preview holder=new Preview(death,viewer);
                Inventory inventory=Bukkit.createInventory(holder,54,
                        Colors.guiTitle(GuiTheme.title("POZOSTAŁOŚCI • "+latest.nickname())));
                holder.inventory=inventory;
                ProfileGuiStyle.fill(inventory);
                int slot=0;
                for(var group:view.sections()){
                    for(ItemStack stack:group){
                        if(slot>=45)break;
                        if(view.unreadableSlots().contains(slot))
                            inventory.setItem(slot,GuiTheme.button(Material.BARRIER,
                                    "&#FF6677Nieczytelny przedmiot w slocie "+(slot+1)));
                        else if(stack!=null)inventory.setItem(slot,stack.clone());
                        slot++;
                    }
                }
                inventory.setItem(49,GuiTheme.button(Material.BOOK,
                        "&#F0B4CC&l☠ POZOSTAŁOŚCI PO ŚMIERCI ☠",
                        "&#C7C5D2Właściciel: &#F0B4CC"+latest.nickname(),
                        "&#C7C5D2Sloty 0-35: przedmioty; 36-39: zbroja; 40-41: offhand",
                        latest.escrowed()
                            ?"&#FFD19AZachowano depozyt w istniejącym escrow backup."
                            :latest.keepInventory()
                                ?"&#FFD19AEkwipunek pozostał u zmarłego (keepInventory)."
                                :"&#FFD19AZwykłe dropy wypadły na ziemię przy zgonie.",
                        "&#FF7788PODGLĄD — nie przenoś przedmiotów z GUI."));
                if(claims!=null&&claims.canOffer(viewer,latest))
                    inventory.setItem(51,GuiTheme.button(Material.LIME_DYE,
                            "&#8FFFABODBIERZ DEPOZYT",
                            "&#B8CFDATylko Ty możesz to odebrać.",
                            "&#B8CFDAZrób miejsce w ekwipunku na wszystkie rzeczy.",
                            "&#FFCE8AOdbierzesz je tylko raz.",
                            "&#8FFFABKliknij, aby bezpiecznie odebrać całość."));
                player.openInventory(inventory);
            }finally{
                // Even a failed inventory render cannot lock a viewer forever.
                previewsLoading.remove(viewer,token);
            }
        }));
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void preventTake(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Preview preview))return;
        event.setCancelled(true); // Also blocks shift, hotbar, double-click and bottom slots.
        if(claims==null||event.getRawSlot()!=51||event.getClickedInventory()!=preview.inventory
                ||event.isShiftClick()||!event.getClick().isLeftClick()
                ||!(event.getWhoClicked() instanceof Player player)
                ||!preview.viewer.equals(player.getUniqueId())
                ||event.getCursor()!=null&&!event.getCursor().getType().isAir())return;
        main(()->{
            if(!player.isOnline()||player.getOpenInventory().getTopInventory()!=preview.inventory)return;
            Remains current=state.get().entries().get(preview.death.toString());
            if(current==null||!active(current,System.currentTimeMillis())
                    ||!claims.canOffer(player.getUniqueId(),current))return;
            player.closeInventory();
            claims.claim(player,current);
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void preventDrag(InventoryDragEvent event){
        if(event.getView().getTopInventory().getHolder() instanceof Preview)
            event.setCancelled(true);
    }
    @EventHandler public void quit(PlayerQuitEvent event){
        previewsLoading.remove(event.getPlayer().getUniqueId());
        lastPreviewClick.remove(event.getPlayer().getUniqueId());
    }
    @Override public void close(){
        closing=true;
        for(UUID id:new ArrayList<>(visible.keySet()))forget(id);
        previewsLoading.clear();
        lastPreviewClick.clear();
        transfersInFlight.clear();
        transferRetryAt.clear();
        expiredReads.clear();
        for(World world:Bukkit.getWorlds())for(Entity entity:world.getEntities())
            if(tagged(entity)!=null)entity.remove();
        state.close();
        presentation.close();
    }
}
