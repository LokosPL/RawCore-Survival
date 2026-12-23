package pl.lokos.core.border;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.region.Region;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * A sector (256 x 256 blocks = 16 x 16 chunks, {@link Sectors}) is discovered once the player has walked, swum or flown
 * over at least {@link #SHARE 30%} of its chunks inside the world border. Passing a corner never reveals it. Partial
 * progress is kept per 128-block cell (one long, bit = chunk; four cells per sector), merged into SQL every minute, on
 * quit and on shutdown, and loaded again on join, so it survives relogs and restarts.
 */
public final class ExplorationService implements Listener {
    public record Sector(UUID world,int x,int z){}
    /** Share of a sector's chunks (inside the border) that must be visited. */
    public static final double SHARE=.30;
    private static final int SURVEYS_PER_PLAYER=256,RECORDED_PER_PLAYER=2048;
    private static final double MAX_STEP=96;

    /** How far a player has explored one sector. */
    private java.util.function.Predicate<UUID> cartographer=id->false;
    public void setCartographer(java.util.function.Predicate<UUID> value){cartographer=Objects.requireNonNull(value);}
    public int targetPercent(UUID id){return cartographer.test(id)?10:30;}
    static int needed(int total,int percent){return total<=0?0:(total*percent+99)/100;}
    public record Progress(int visited,int required,int total,boolean discovered,int requiredPercent){
        public Progress(int visited,int required,int total,boolean discovered){this(visited,required,total,discovered,30);}
        public int percent(){return total<=0?0:(int)Math.min(100,Math.floor(visited*100d/total));}

        public double share(){return required<=0?0:Math.min(1,visited/(double)required);}
    }
    /** total &lt; 0: not computed yet (loaded from SQL before the player was in that world). */
    /** Cells: 0 = north-west, 1 = north-east, 2 = south-west, 3 = south-east (8 × 8 chunks each). */
    private static final class Survey{final long[] cells=new long[4];int total=-1,required;boolean dirty;
        int visited(){int n=0;for(long c:cells)n+=Long.bitCount(c);return n;}
        boolean empty(){for(long c:cells)if(c!=0)return false;return true;}}
    private static final class Explorer{
        /** Evicted but not yet saved, so the LRU limit never loses progress. */
        final Map<Sector,long[]> unsaved=new HashMap<>();
        final LinkedHashMap<Sector,Survey> surveys=new LinkedHashMap<>(16,.75f,true){
            @Override protected boolean removeEldestEntry(Map.Entry<Sector,Survey> eldest){
                if(size()<=SURVEYS_PER_PLAYER)return false;
                if(eldest.getValue().dirty)unsaved.merge(eldest.getKey(),eldest.getValue().cells.clone(),ExplorationService::or);
                return true;
            }
        };
        final LinkedHashMap<Sector,Boolean> recorded=new LinkedHashMap<>(64,.75f,true){
            @Override protected boolean removeEldestEntry(Map.Entry<Sector,Boolean> eldest){return size()>RECORDED_PER_PLAYER;}
        };
        UUID lastWorld;double lastX,lastZ;boolean hasLast;
        Sector pending;long retryAt;
        /** Discovered sectors per world (atlas index bits), loaded once per world; null while loading. */
        final Map<UUID,BitSet> known=new HashMap<>();final Set<UUID> loading=new HashSet<>();
        /** Short actionbar feedback: entering an undiscovered sector, every +10%, and the discovery itself. */
        Sector here;int shownStep=-1;long hintUntil,flashUntil;String flash;
    }

    private final JavaPlugin plugin;
    private final ExplorationRepository repository;
    private final Predicate<UUID> authenticated;
    /** Only the Survival overworld counts: travelling in the Nether, the End, the Abyss or the lobby discovers nothing. */
    private volatile java.util.function.Supplier<World> survival=()->null;
    public void setSurvivalWorld(java.util.function.Supplier<World> world){survival=Objects.requireNonNull(world);}
    private Supplier<Region> spawn=()->null;
    public void setSpawnRegion(Supplier<Region> spawn){this.spawn=Objects.requireNonNull(spawn);}
    /** True where sectors can be discovered; when the Survival world is not known yet, the main overworld. */
    public boolean counts(World world){
        if(world==null)return false;
        World home=survival.get();
        return home!=null?home.equals(world):world.getEnvironment()==World.Environment.NORMAL;
    }
    private final Map<UUID,Explorer> explorers=new HashMap<>();
    private final CompletableFuture<Void> ready;
    private java.util.function.BiConsumer<Player,Location> sampled=(player,location)->{};
    public void onActiveMove(java.util.function.BiConsumer<Player,Location> listener){sampled=Objects.requireNonNull(listener);}
    private java.util.function.BiConsumer<UUID,Sector> remembered=(id,sector)->{};
    public void onRemember(java.util.function.BiConsumer<UUID,Sector> listener){remembered=Objects.requireNonNull(listener);}
    public ExplorationService(JavaPlugin plugin,DatabaseExecutor database,Predicate<UUID> authenticated){
        this.plugin=plugin;this.repository=new ExplorationRepository(database);this.authenticated=authenticated;
        // 128 -> 256 sector recount, once; stored progress is read only after it, so nothing is counted twice.
        ready=ExplorationSectorMigration.run(database).handle((result,error)->{
            if(error!=null)plugin.getLogger().log(java.util.logging.Level.WARNING,"Mapa: przeliczenie sektorów 256 × 256 nieudane; spróbuje przy następnym starcie",error);
            else if(result.ran())plugin.getLogger().info("Mapa: sektory 256 × 256 • przeliczono odkrycia: "+result.discovered()+" sektorów u "+result.players()
                    +" graczy; zachowany postęp "+result.credited()+" dawnych sektorów 128 × 128.");
            return null;
        });
        Bukkit.getScheduler().runTaskTimer(plugin,this::capture,20,10);
        Bukkit.getScheduler().runTaskTimer(plugin,()->{for(var entry:explorers.entrySet())flush(entry.getKey(),entry.getValue());},1200,1200);
    }

    private void capture(){
        long now=System.currentTimeMillis();
        for(Player p:Bukkit.getOnlinePlayers()){
            UUID id=p.getUniqueId();if(!authenticated.test(id))continue;
            Location at=p.getLocation();World world=at.getWorld();if(world==null)continue;
            if(!counts(world)){Explorer away=explorers.get(id);if(away!=null){away.hasLast=false;away.here=null;}continue;}
            Explorer explorer=explorers.computeIfAbsent(id,unused->new Explorer());
            double x=at.getX(),z=at.getZ();
            // Fill the path between two samples, so a fast elytra flight still counts the chunks it crossed.
            if(explorer.hasLast&&world.getUID().equals(explorer.lastWorld)&&Math.hypot(x-explorer.lastX,z-explorer.lastZ)<=MAX_STEP){
                double dx=x-explorer.lastX,dz=z-explorer.lastZ;int steps=(int)Math.ceil(Math.hypot(dx,dz)/8);
                for(int i=1;i<=steps;i++)visit(explorer,world,explorer.lastX+dx*i/steps,explorer.lastZ+dz*i/steps);
            }else visit(explorer,world,x,z);
            Sector current=new Sector(world.getUID(),Sectors.ofChunk((int)Math.floor(x)>>4),Sectors.ofChunk((int)Math.floor(z)>>4));
            if(explorer.hasLast&&world.getUID().equals(explorer.lastWorld)
                    &&Math.hypot(x-explorer.lastX,z-explorer.lastZ)>=1
                    &&Math.hypot(x-explorer.lastX,z-explorer.lastZ)<=MAX_STEP
                    &&!isSpawnSector(spawn.get(),current))sampled.accept(p,p.getLocation());
            explorer.lastWorld=world.getUID();explorer.lastX=x;explorer.lastZ=z;explorer.hasLast=true;
            feedback(p,explorer,world,x,z,now);
            if(explorer.pending==null&&now>=explorer.retryAt)writeNext(p,explorer);
        }
    }
    static long[] or(long[] a,long[] b){long[] out=a.clone();for(int i=0;i<4;i++)out[i]|=b[i];return out;}
    /** Cell slot (0–3) and bit of a chunk inside its sector. */
    static int cellSlot(int chunkX,int chunkZ){
        return (Math.floorMod(chunkZ,Sectors.CHUNKS)/Sectors.CELL_CHUNKS)*2+Math.floorMod(chunkX,Sectors.CHUNKS)/Sectors.CELL_CHUNKS;
    }
    static long cellBit(int chunkX,int chunkZ){
        return 1L<<(Math.floorMod(chunkZ,Sectors.CELL_CHUNKS)*8+Math.floorMod(chunkX,Sectors.CELL_CHUNKS));
    }
    private Survey survey(Explorer explorer,Sector sector){
        Survey survey=explorer.surveys.get(sector);
        if(survey==null){
            survey=new Survey();
            long[] stored=explorer.unsaved.remove(sector);
            if(stored!=null){System.arraycopy(stored,0,survey.cells,0,4);survey.dirty=true;}
            explorer.surveys.put(sector,survey);
        }
        return survey;
    }
    private void visit(Explorer explorer,World world,double x,double z){
        int cx=Math.floorDiv((int)Math.floor(x),16),cz=Math.floorDiv((int)Math.floor(z),16);
        Sector sector=new Sector(world.getUID(),Sectors.ofChunk(cx),Sectors.ofChunk(cz));
        if(isSpawnSector(spawn.get(),sector))return;
        Survey survey=survey(explorer,sector);
        measure(survey,sector,world);
        int slot=cellSlot(cx,cz);long bit=cellBit(cx,cz);
        if((survey.cells[slot]&bit)==0){survey.cells[slot]|=bit;survey.dirty=true;}
    }
    private static void measure(Survey survey,Sector sector,World world){
        if(survey.total>=0||world==null)return;
        var wb=world.getWorldBorder();var c=wb.getCenter();
        survey.total=chunksInside(WorldMapBounds.sector(sector.x(),sector.z(),c.getX(),c.getZ(),wb.getSize()),sector.x(),sector.z());
        survey.required=required(survey.total);
    }
    /** Chunks of a sector that overlap the playable area. */
    static int chunksInside(WorldMapBounds.Sector bounds,int sectorX,int sectorZ){
        if(bounds.empty())return 0;
        int count=0;
        for(int row=0;row<Sectors.CHUNKS;row++)for(int col=0;col<Sectors.CHUNKS;col++){
            long minX=Sectors.minBlock(sectorX)+col*16,minZ=Sectors.minBlock(sectorZ)+row*16;
            if(minX<=bounds.maxX()&&minX+15>=bounds.minX()&&minZ<=bounds.maxZ()&&minZ+15>=bounds.minZ())count++;
        }
        return count;
    }
    static int required(int total){return total<=0?0:Math.max(1,(int)Math.ceil(total*SHARE));}

    private void writeNext(Player p,Explorer explorer){
        Region currentSpawn=spawn.get();
        for(var entry:explorer.surveys.entrySet()){
            Sector sector=entry.getKey();Survey survey=entry.getValue();
            if(isSpawnSector(currentSpawn,sector))continue;
            if(survey.total<0)measure(survey,sector,Bukkit.getWorld(sector.world()));
            if(survey.total<=0||explorer.recorded.containsKey(sector)||survey.visited()<needed(survey.total,targetPercent(p.getUniqueId())))continue;
            write(p,explorer,sector);return;
        }
    }
    private void write(Player p,Explorer explorer,Sector sector){
        UUID id=p.getUniqueId();explorer.pending=sector;
        repository.remember(id,sector).whenComplete((unused,error)->{
            if(!plugin.isEnabled())return;
            Bukkit.getScheduler().runTask(plugin,()->{
                if(explorers.get(id)!=explorer||explorer.pending!=sector)return;
                explorer.pending=null;
                if(error==null){
                    explorer.recorded.put(sector,Boolean.TRUE);
                    mark(explorer,sector);
                    explorer.flash="&#89E5B0Odkryto sektor "+WorldMapBounds.label(sector.x(),sector.z())+" &#687A8C• &#BBC8D7jest już na Twojej mapie";
                    explorer.flashUntil=System.currentTimeMillis()+4_000;explorer.hintUntil=0;
                    Survey done=explorer.surveys.get(sector);if(done!=null)done.dirty=false;explorer.unsaved.remove(sector);
                    if(p.isOnline()&&Bukkit.getPlayer(id)==p)remembered.accept(id,sector);
                }else{
                    explorer.retryAt=System.currentTimeMillis()+15_000;
                    plugin.getLogger().warning("Mapa: nie zapisano sektora gracza "+id+": "+error.getMessage());
                }
            });
        });
    }

    private static void mark(Explorer explorer,Sector sector){
        BitSet mask=explorer.known.get(sector.world());int index=AtlasProjection.index(sector.x(),sector.z());
        if(mask!=null&&index>=0)mask.set(index);
    }
    /** True/false once the world's discoveries are loaded; null while unknown (no hint is shown then). */
    private Boolean discovered(UUID id,Explorer explorer,Sector sector){
        if(isSpawnSector(spawn.get(),sector)||explorer.recorded.containsKey(sector))return true;
        int index=AtlasProjection.index(sector.x(),sector.z());if(index<0)return null;
        BitSet mask=explorer.known.get(sector.world());
        if(mask==null){
            if(explorer.loading.add(sector.world()))repository.all(id,sector.world()).whenComplete((rows,error)->{
                if(!plugin.isEnabled())return;
                Bukkit.getScheduler().runTask(plugin,()->{
                    explorer.loading.remove(sector.world());
                    if(error!=null||rows==null||explorers.get(id)!=explorer)return;
                    BitSet loaded=new BitSet();
                    for(Sector s:rows){int i=AtlasProjection.index(s.x(),s.z());if(i>=0)loaded.set(i);}
                    for(Sector s:explorer.recorded.keySet())if(s.world().equals(sector.world())){int i=AtlasProjection.index(s.x(),s.z());if(i>=0)loaded.set(i);}
                    explorer.known.put(sector.world(),loaded);
                });
            });
            return null;
        }
        return mask.get(index);
    }
    private void feedback(Player p,Explorer explorer,World world,double x,double z,long now){
        Sector sector=new Sector(world.getUID(),Sectors.ofBlock(x),Sectors.ofBlock(z));
        Boolean done=discovered(p.getUniqueId(),explorer,sector);
        Survey survey=explorer.surveys.get(sector);
        if(done==null||done||survey==null||survey.total<=0){if(!sector.equals(explorer.here)){explorer.here=sector;explorer.shownStep=-1;}return;}
        int percent=Math.min(100,(int)Math.floor(survey.visited()*100d/survey.total));
        int step=Math.min(percent,targetPercent(p.getUniqueId()))/10;
        if(!sector.equals(explorer.here)){explorer.here=sector;explorer.shownStep=step;explorer.hintUntil=now+6_000;}
        else if(step>explorer.shownStep){explorer.shownStep=step;explorer.hintUntil=now+3_500;}
    }
    /** Actionbar row for any sector (the target sector has its own persistent row in WorldAtlasService). */
    public String hud(Player p){
        if(p==null)return null;
        Explorer explorer=explorers.get(p.getUniqueId());if(explorer==null||!counts(p.getWorld()))return null;
        if(isSpawnSector(spawn.get(),new Sector(p.getWorld().getUID(),Sectors.ofBlock(p.getX()),Sectors.ofBlock(p.getZ()))))return null;
        long now=System.currentTimeMillis();
        if(now<explorer.flashUntil&&explorer.flash!=null)return explorer.flash;
        Sector sector=explorer.here;
        if(sector==null||now>=explorer.hintUntil)return null;
        Progress progress=progress(p.getUniqueId(),sector);
        if(progress==null||progress.discovered())return null;
        return MapWaypointPresentation.sectorHint(sector.x(),sector.z(),progress.percent(),progress.requiredPercent(),progress.share());
    }
    /** Live progress for the HUD; null when the player has not been in that sector during this session. */
    public Progress progress(UUID player,Sector sector){
        if(isSpawnSector(spawn.get(),sector))return new Progress(0,0,0,true);
        Explorer explorer=explorers.get(player);if(explorer==null)return null;
        Survey survey=explorer.surveys.get(sector);
        boolean done=explorer.recorded.containsKey(sector);
        if(survey==null)return done?new Progress(0,0,0,true):null;
        if(survey.total<0)measure(survey,sector,Bukkit.getWorld(sector.world()));
        if(survey.total<0)return null;
        return new Progress(Math.min(survey.total,survey.visited()),needed(survey.total,targetPercent(player)),survey.total,done,targetPercent(player));
    }
    public CompletableFuture<Set<Sector>> explored(UUID player,UUID world){return repository.all(player,world);}
    public CompletableFuture<Sector> latest(UUID player,UUID world){return ready.thenCompose(done->repository.latest(player,world));}
    public CompletableFuture<Set<Sector>> exploredInBounds(UUID player,UUID world,int minX,int maxX,int minZ,int maxZ){return repository.within(player,world,minX,maxX,minZ,maxZ);}
    /** Starter sectors appear on the map independently of personal exploration and rewards. */
    public CompletableFuture<Set<Sector>> visibleInBounds(UUID player,UUID world,int minX,int maxX,int minZ,int maxZ){
        Region currentSpawn=spawn.get();
        return exploredInBounds(player,world,minX,maxX,minZ,maxZ)
                .thenApply(explored->includeSpawn(explored,currentSpawn,world,minX,maxX,minZ,maxZ));
    }

    public CompletableFuture<Set<Sector>> nearby(UUID player,UUID world,int x,int z){
        Region currentSpawn=spawn.get();
        return repository.nearby(player,world,x,z)
                .thenApply(explored->includeSpawn(explored,currentSpawn,world,x-2,x+2,z-1,z+1));
    }

    static boolean isSpawnSector(Region spawn,Sector sector){
        return spawn!=null&&spawn.world().equals(sector.world())
                &&sector.x()>=Sectors.ofBlock(spawn.minX())&&sector.x()<=Sectors.ofBlock(spawn.maxX())
                &&sector.z()>=Sectors.ofBlock(spawn.minZ())&&sector.z()<=Sectors.ofBlock(spawn.maxZ());
    }

    static Set<Sector> includeSpawn(Set<Sector> explored,Region spawn,UUID world,int minX,int maxX,int minZ,int maxZ){
        if(spawn==null||!spawn.world().equals(world))return explored;
        int firstX=Math.max(minX,Sectors.ofBlock(spawn.minX())),lastX=Math.min(maxX,Sectors.ofBlock(spawn.maxX()));
        int firstZ=Math.max(minZ,Sectors.ofBlock(spawn.minZ())),lastZ=Math.min(maxZ,Sectors.ofBlock(spawn.maxZ()));
        if(firstX>lastX||firstZ>lastZ)return explored;
        Set<Sector> visible=new HashSet<>(explored);
        for(int x=firstX;x<=lastX;x++)for(int z=firstZ;z<=lastZ;z++)visible.add(new Sector(world,x,z));
        return Set.copyOf(visible);
    }
    /** Loads stored partial progress; merged with anything visited before the answer arrives. */
    @EventHandler public void join(PlayerJoinEvent event){
        UUID id=event.getPlayer().getUniqueId();
        ready.thenCompose(done->repository.progress(id)).whenComplete((rows,error)->{
            if(error!=null||rows==null||rows.isEmpty()||!plugin.isEnabled())return;
            Bukkit.getScheduler().runTask(plugin,()->{
                if(Bukkit.getPlayer(id)==null)return;
                Explorer explorer=explorers.computeIfAbsent(id,unused->new Explorer());
                // Oldest first, so the most recent sectors end up as the newest LRU entries.
                for(int i=rows.size()-1;i>=0;i--){
                    var row=rows.get(i);var cell=row.sector();
                    Sector sector=new Sector(cell.world(),Sectors.ofCell(cell.x()),Sectors.ofCell(cell.z()));
                    if(isSpawnSector(spawn.get(),sector))continue;
                    Survey survey=survey(explorer,sector);
                    survey.cells[Math.floorMod(cell.z(),2)*2+Math.floorMod(cell.x(),2)]|=row.chunks();
                }
            });
        });
    }
    @EventHandler public void quit(PlayerQuitEvent event){
        UUID id=event.getPlayer().getUniqueId();Explorer explorer=explorers.remove(id);
        if(explorer!=null)flush(id,explorer);
    }
    /** Dirty sectors of one player go to SQL in a single batch; failures keep them dirty for the next try. */
    private CompletableFuture<Void> flush(UUID id,Explorer explorer){
        List<ExplorationRepository.Partial> rows=new ArrayList<>();List<Survey> sent=new ArrayList<>();
        for(var entry:explorer.surveys.entrySet()){
            Survey survey=entry.getValue();
            if(!survey.dirty||explorer.recorded.containsKey(entry.getKey())||survey.empty())continue;
            cells(entry.getKey(),survey.cells,rows);sent.add(survey);survey.dirty=false;
        }
        Map<Sector,long[]> evicted=new HashMap<>(explorer.unsaved);explorer.unsaved.clear();
        evicted.forEach((sector,cells)->cells(sector,cells,rows));
        if(rows.isEmpty())return CompletableFuture.completedFuture(null);
        return repository.saveProgress(id,rows,System.currentTimeMillis()).whenComplete((unused,error)->{
            if(error==null||!plugin.isEnabled())return;
            Bukkit.getScheduler().runTask(plugin,()->{
                for(Survey survey:sent)survey.dirty=true;
                evicted.forEach((sector,cells)->explorer.unsaved.merge(sector,cells,ExplorationService::or));
            });
            plugin.getLogger().warning("Mapa: nie zapisano postępu odkrywania gracza "+id+": "+error.getMessage());
        });
    }
    /** A sector's progress as its non-empty 128-block cell rows. */
    private static void cells(Sector sector,long[] cells,List<ExplorationRepository.Partial> rows){
        int fx=Sectors.firstCell(sector.x()),fz=Sectors.firstCell(sector.z());
        for(int slot=0;slot<4;slot++)if(cells[slot]!=0)
            rows.add(new ExplorationRepository.Partial(new Sector(sector.world(),fx+slot%2,fz+slot/2),cells[slot]));
    }
    /** Called from onDisable before the SQL pool closes. */
    public CompletableFuture<Void> close(){
        List<CompletableFuture<Void>> pending=new ArrayList<>();
        for(var entry:explorers.entrySet())pending.add(flush(entry.getKey(),entry.getValue()).exceptionally(error->null));
        return CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new));
    }
}
