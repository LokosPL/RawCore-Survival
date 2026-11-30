package pl.lokos.core.border;

import net.kyori.adventure.title.Title;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.*;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.map.MapPalette;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.gui.CoreSounds;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.Messages;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Predicate;

/**
 * Private exploration masks over one shared terrain cache. All Bukkit reads stay on the tick thread;
 * SQL, mask conversion and pixel rendering are asynchronous. No chunk is generated for a map.
 */
public final class WorldAtlasService implements Listener,AutoCloseable {
    private static final int QUEUE_LIMIT=512,MAX_LOADS=4;
    private final JavaPlugin plugin;
    private final BorderManager border;
    private final ExplorationService exploration;
    private final TerrainAtlasRepository repository;
    private final Predicate<UUID> authenticated;
    private final Map<UUID,Viewer> viewers=new LinkedHashMap<>();
    private final Map<UUID,Destination> destinations=new HashMap<>();
    private final Map<UUID,TextDisplay> markers=new HashMap<>();
    private final Map<UUID,BossBar> waypointBars=new HashMap<>();
    private final Map<UUID,Long> markerRetry=new HashMap<>();
    /** Players whose client currently holds the locator-bar point of their target. */
    private final Set<UUID> located=new HashSet<>();
    private final ConcurrentMap<Long,byte[]> terrain=new ConcurrentHashMap<>();
    private final Map<Long,TerrainAtlasRepository.Tile> dirty=new LinkedHashMap<>();
    private final ArrayDeque<Sample> samples=new ArrayDeque<>();
    private final Set<Long> sampleKeys=new HashSet<>();
    private final LinkedHashMap<Long,Long> retrySamples=new LinkedHashMap<>();
    private final Map<Material,Byte> palette=new EnumMap<>(Material.class);
    private final Map<Long,Long> capturedAt=new HashMap<>();
    private final ThreadPoolExecutor painter=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32),r->{Thread t=new Thread(r,"Core-atlas-render");t.setDaemon(true);return t;},
            new ThreadPoolExecutor.AbortPolicy());
    private final byte fog=MapPalette.matchColor(77,82,86),missing=MapPalette.matchColor(112,118,120);
    private final BukkitTask task;
    private UUID cachedWorld;
    private long generation,terrainRevision,ticks,loadRetry;
    private int chunkLoads,captureCursor,viewerCursor;
    private boolean loadingTerrain,flushing,closed;
    private Predicate<Player> packReady=p->false;
    private pl.lokos.core.manager.BossBarHub bossBars;
    private long visualErrorAt;
    public void setPackReady(Predicate<Player> ready){packReady=Objects.requireNonNull(ready);}
    public void setBossBars(pl.lokos.core.manager.BossBarHub hub){
        if(bossBars!=null)for(UUID id:new HashSet<>(waypointBars.keySet()))bossBars.waypoint(id,null);
        waypointBars.clear();bossBars=Objects.requireNonNull(hub);
    }

    private static final class Viewer {
        final Player session;BitSet visited=new BitSet(AtlasProjection.SIDE*AtlasProjection.SIDE);
        byte[] pixels;long seen,revision,maskRevision,paintedTerrain=-1,paintedMask=-1,readAt,request;
        AtlasProjection paintedProjection;boolean reading,painting,failed;int queueCursor;
        AtlasProjection countedProjection;long countedMask=-1,knownCount;
        /** Last discovered sector: where the private map is centred when no target is set. */
        ExplorationService.Sector latest;boolean latestRead;
        Viewer(Player p){session=p;}
    }
    /** TRAVEL: guidance is shown. EXPLORE: the sector was reached, guidance is gone, 30% of it is being explored. */
    enum Stage { TRAVEL, EXPLORE }
    private static final class Destination {
        final UUID world;final int x,z;final long expires;boolean approached;long initialDistance;
        Stage stage=Stage.TRAVEL;Boolean known;long exploreSince,lastMarkerText=-1;
        /** Fixed marker spot over the sector's centre, chosen once when its chunk is loaded. */
        Location anchor;
        Destination(UUID world,int x,int z,long expires){this.world=world;this.x=x;this.z=z;this.expires=expires;}
        ExplorationService.Sector sector(){return new ExplorationService.Sector(world,x,z);}
    }
    public record Target(UUID world,int x,int z){}
    public Target target(Player player){
        if(!allowed(player))return null;
        Destination destination=destinations.get(player.getUniqueId());
        return destination==null||destination.stage!=Stage.TRAVEL||destination.expires<System.currentTimeMillis()?null:new Target(destination.world,destination.x,destination.z);
    }
    /** One chunk colour of a 128-block terrain cell (x, z are cell coordinates). */
    private record Sample(int x,int z,int pixel){
        long id(){return (((long)(x-TerrainAtlasRepository.MIN_SECTOR)*512)+(z-TerrainAtlasRepository.MIN_SECTOR))*64+pixel;}
    }
    public WorldAtlasService(JavaPlugin plugin,BorderManager border,ExplorationService exploration,
                             DatabaseExecutor database,Predicate<UUID> authenticated){
        this.plugin=Objects.requireNonNull(plugin);this.border=Objects.requireNonNull(border);
        this.exploration=Objects.requireNonNull(exploration);this.repository=new TerrainAtlasRepository(database);
        this.authenticated=Objects.requireNonNull(authenticated);
        task=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,10,5);
    }
    public boolean allowed(Player p){return !closed&&p!=null&&p.isOnline()&&!p.isDead()&&authenticated.test(p.getUniqueId());}
    /**
     * The Survival world shown on the atlas. The Core border is authoritative; while it is not ready
     * (SQL still loading, border module switched off) the saved border world or the main NORMAL world
     * is used, so /mapa and the NPC board never silently stop working.
     */
    public World world(){
        BorderState state=border.state();
        World saved=null;
        if(state!=null&&state.world()!=null)try{saved=Bukkit.getWorld(UUID.fromString(state.world()));}catch(IllegalArgumentException bad){saved=null;}
        if(saved!=null)return source(saved,border.ready()?"granica Core":"zapisana granica Core (moduł granicy jeszcze niegotowy)");
        List<World> worlds=Bukkit.getWorlds();
        if(worlds!=null)for(World candidate:worlds)
            if(candidate!=null&&candidate.getEnvironment()==World.Environment.NORMAL)
                return source(candidate,"główny świat NORMAL (granica Core niegotowa lub wyłączona)");
        return source(null,"brak świata Survival");
    }
    private World sourceWorld;private String sourceFrom;
    private World source(World world,String from){
        if(world==sourceWorld&&from.equals(sourceFrom))return world;
        sourceWorld=world;sourceFrom=from;
        if(plugin.getLogger()!=null)plugin.getLogger().info("[ATLAS] Świat mapy: "+(world==null?"-":world.getName())+" • "+from+".");
        return world;
    }
    /** The whole Survival world inside its border (validity of targets, counts). */
    public AtlasProjection projection(){
        World w=world();if(w==null)return null;
        var wb=w.getWorldBorder();var c=wb.getCenter();
        try{return AtlasProjection.of(c.getX(),c.getZ(),wb.getSize());}catch(IllegalArgumentException bad){return null;}
    }
    /**
     * Side of the private map in blocks: 12 sectors of 256 = 3 072 blocks, 8 blocks per pixel on the 384-pixel board,
     * so sectors (32 px) and terrain (2 px per chunk) are readable even in a 24 500-block world.
     */
    public static final int WINDOW=12*Sectors.SIZE;
    /** The part of the world this player's map shows (the pixels returned by {@link #pixels(Player)}). */
    public AtlasProjection projection(Player p){
        Viewer v=p==null?null:viewers.get(p.getUniqueId());
        if(v!=null&&v.session==p&&v.paintedProjection!=null)return v.paintedProjection;
        return v==null?projection():window(v);
    }
    /** Centred on the target, else on the last discovery, else on the world centre; always inside the border. */
    private AtlasProjection window(Viewer v){
        AtlasProjection world=projection();if(world==null)return null;
        Destination d=destinations.get(v.session.getUniqueId());
        double cx=(world.minX()+world.maxX())/2,cz=(world.minZ()+world.maxZ())/2;
        if(d!=null&&d.world.equals(cachedWorld)){cx=Sectors.centre(d.x);cz=Sectors.centre(d.z);}
        else if(v.latest!=null&&v.latest.world().equals(cachedWorld)){cx=Sectors.centre(v.latest.x());cz=Sectors.centre(v.latest.z());}
        double half=Math.min(WINDOW,Math.min(world.maxX()-world.minX(),world.maxZ()-world.minZ()))/2;
        // Snap to the sector grid so the map does not shift by a few pixels at every small change.
        cx=Math.clamp(Math.round(cx/Sectors.SIZE)*(double)Sectors.SIZE,world.minX()+half,world.maxX()-half);
        cz=Math.clamp(Math.round(cz/Sectors.SIZE)*(double)Sectors.SIZE,world.minZ()+half,world.maxZ()-half);
        try{return new AtlasProjection(cx-half,cz-half,cx+half,cz+half);}catch(IllegalArgumentException outside){return world;}
    }
    public void watch(Player p){
        if(!allowed(p)||world()==null)return;
        ensureWorld();
        Viewer v=viewers.computeIfAbsent(p.getUniqueId(),id->new Viewer(p));
        if(v.session!=p){viewers.remove(p.getUniqueId());watch(p);return;}
        v.seen=System.currentTimeMillis();
        if(!v.reading&&v.seen>=v.readAt)readMask(v);
        if(!v.latestRead&&cachedWorld!=null){
            v.latestRead=true;UUID world=cachedWorld;long token=generation;
            exploration.latest(p.getUniqueId(),world).whenComplete((sector,error)->main(()->{
                if(token!=generation||viewers.get(p.getUniqueId())!=v)return;
                if(error!=null){v.latestRead=false;return;}
                if(sector!=null&&v.latest==null)v.latest=sector;
            }));
        }
    }
    public byte[] pixels(Player p){Viewer v=viewers.get(p.getUniqueId());return v==null||v.session!=p?null:v.pixels;}
    public long revision(Player p){Viewer v=viewers.get(p.getUniqueId());return v==null||v.session!=p?-1:v.revision;}
    public String subtitle(Player p){
        Viewer v=viewers.get(p.getUniqueId());AtlasProjection pr=projection();AtlasProjection shown=projection(p);
        if(v==null||pr==null||shown==null)return "&#A8B7C9Atlas przygotowuje się…";
        if(v.countedMask!=v.maskRevision||!pr.equals(v.countedProjection)){
            long count=0;for(int i=v.visited.nextSetBit(0);i>=0;i=v.visited.nextSetBit(i+1))
                if(pr.contains(AtlasProjection.sectorXFromIndex(i),AtlasProjection.sectorZFromIndex(i)))count++;
            v.knownCount=count;v.countedMask=v.maskRevision;v.countedProjection=pr;
        }
        String state=v.reading&&v.pixels==null?"Wczytywanie odkryć…":v.failed?"Ostatni zapis • odczyt ponawiany":
                "Odkryte sektory &8: &#89E5B0"+v.knownCount+" &#687A8C/ &#FFE47A"+pr.sectors();
        long cx=Math.round((shown.minX()+shown.maxX())/2),cz=Math.round((shown.minZ()+shown.maxZ())/2);
        return "&#FFE47AATLAS RAWCRAFT &#687A8C• &#FAFAF7"+Math.round(shown.maxX()-shown.minX())+" × "+Math.round(shown.maxZ()-shown.minZ())
                +" &#A8B7C9wokół X "+cx+", Z "+cz+" &#687A8C• &#A8B7C9sektor "+Sectors.SIZE+" × "+Sectors.SIZE+
                "\n&#BBC8D7"+state+" &#687A8C• &#A8B7C9szare = nieodkryte";
    }
    private void ensureWorld(){
        World w=world();if(w==null)return;
        if(!w.getUID().equals(cachedWorld)){
            clearWaypointVisuals();
            destinations.clear();
            cachedWorld=w.getUID();generation++;terrain.clear();dirty.clear();samples.clear();sampleKeys.clear();
            retrySamples.clear();capturedAt.clear();viewers.clear();terrainRevision++;loadingTerrain=false;loadRetry=0;chunkLoads=0;
        }
        if(loadingTerrain||loadRetry>System.currentTimeMillis())return;
        loadingTerrain=true;long token=generation;UUID id=cachedWorld;
        repository.load(id).whenComplete((rows,error)->main(()->{
            if(token!=generation)return;loadingTerrain=false;
            loadRetry=error==null?Long.MAX_VALUE:System.currentTimeMillis()+30_000;
            if(error!=null){plugin.getLogger().warning("Atlas: nie odczytano cache terenu; ponowię za 30 s.");return;}
            rows.forEach((key,pixels)->terrain.merge(key,pixels,(live,saved)->TerrainSamples.restore(saved,live)));terrainRevision++;
        }));
    }
    private void readMask(Viewer v){
        if(cachedWorld==null)return;v.reading=true;long token=generation,request=++v.request;UUID world=cachedWorld;
        exploration.exploredInBounds(v.session.getUniqueId(),world,AtlasProjection.MIN_SECTOR,AtlasProjection.MIN_SECTOR+AtlasProjection.SIDE-1,
                AtlasProjection.MIN_SECTOR,AtlasProjection.MIN_SECTOR+AtlasProjection.SIDE-1).thenApplyAsync(rows->{
            BitSet mask=new BitSet(AtlasProjection.SIDE*AtlasProjection.SIDE);
            for(var sector:rows){int i=AtlasProjection.index(sector.x(),sector.z());if(i>=0&&sector.world().equals(world))mask.set(i);}
            return mask;
        }).orTimeout(3,TimeUnit.SECONDS).whenComplete((mask,error)->main(()->{
            if(token!=generation||request!=v.request||viewers.get(v.session.getUniqueId())!=v||!allowed(v.session))return;
            v.reading=false;v.failed=error!=null;v.readAt=System.currentTimeMillis()+(error==null?30_000:10_000);
            if(error==null){mask.or(v.visited);if(!mask.equals(v.visited)){v.visited=mask;v.maskRevision++;v.queueCursor=0;}}
        }));
    }
    private void tick(){
        if(closed)return;ticks++;
        World w=world();if(w==null){clearWaypointVisuals();return;}ensureWorld();long now=System.currentTimeMillis();
        if(ticks%4==0){
            var online=new ArrayList<>(w.getPlayers());
            for(int n=0;n<2&&!online.isEmpty();n++){
                Player p=online.get(Math.floorMod(captureCursor++,online.size()));if(!allowed(p))continue;
                int x=Sectors.cellOfBlock(p.getLocation().getBlockX()),z=Sectors.cellOfBlock(p.getLocation().getBlockZ());
                if(x>=TerrainAtlasRepository.MIN_SECTOR&&x<=TerrainAtlasRepository.MAX_SECTOR&&z>=TerrainAtlasRepository.MIN_SECTOR&&z<=TerrainAtlasRepository.MAX_SECTOR)captureLoaded(w,x,z);
            }
        }
        List<Viewer> active=new ArrayList<>(viewers.values());
        for(Viewer v:active)if(!allowed(v.session)||now-v.seen>5_000)viewers.remove(v.session.getUniqueId());
        active=new ArrayList<>(viewers.values());
        for(int n=0;n<2&&!active.isEmpty();n++){
            Viewer v=active.get(Math.floorMod(viewerCursor++,active.size()));queueTerrain(v);paint(v);
        }
        for(int n=0;n<2&&chunkLoads<MAX_LOADS&&!samples.isEmpty();n++)loadSample(w,samples.removeFirst());
        updateWaypoints(now);
        if(ticks%40==0)flush();
    }
    private void captureLoaded(World w,int sx,int sz){
        long key=TerrainAtlasRepository.key(sx,sz);byte[] previous=terrain.get(key);
        // Refresh places that players revisit, without repeatedly scanning a complete tile every second.
        boolean refresh=previous!=null&&complete(previous);
        if(refresh&&System.currentTimeMillis()-capturedAt.getOrDefault(key,0L)<300_000)return;
        byte[] tile=previous==null?new byte[64]:previous.clone();boolean changed=false;
        for(int i=0;i<64;i++)if(refresh||tile[i]==0){
            int x=sx*128+(i%8)*16+8,z=sz*128+(i/8)*16+8;
            if(w.isChunkLoaded(Math.floorDiv(x,16),Math.floorDiv(z,16))){
                byte color=sample(w,x,z);if(color!=0&&color!=tile[i]){tile[i]=color;changed=true;}
            }
        }
        capturedAt.put(key,System.currentTimeMillis());
        if(changed)record(sx,sz,tile);
    }
    /** Called on the main thread only after /mapa's sector write has committed. */
    public void remembered(UUID player,ExplorationService.Sector sector){
        if(closed||!sector.world().equals(cachedWorld))return;
        Viewer v=viewers.get(player);int index=AtlasProjection.index(sector.x(),sector.z());
        if(v!=null&&index>=0&&!v.visited.get(index)){v.visited.set(index);v.maskRevision++;}
        if(v!=null)v.latest=sector;
        Destination d=destinations.get(player);Player p=Bukkit.getPlayer(player);
        if(d!=null&&d.stage==Stage.EXPLORE&&d.sector().equals(sector)&&p!=null)discovered(p,d);
        // Any other sector: a soft chime with the actionbar line (the target sector has its own title and sound).
        else if(p!=null&&pl.lokos.core.notifications.NotificationService.soundAllowed(player))CoreSounds.play(p,CoreSounds.MAP_NEAR,0.35f,1.25f);
    }
    private byte sample(World w,int x,int z){
        if(!w.isChunkLoaded(Math.floorDiv(x,16),Math.floorDiv(z,16)))return 0;
        var block=w.getHighestBlockAt(x,z,HeightMap.WORLD_SURFACE);
        // The map palette is the actual surface material, without entities or claim overlays.
        return palette.computeIfAbsent(block.getType(),type->{
            var c=block.getBlockData().getMapColor();byte color=MapPalette.matchColor(c.getRed(),c.getGreen(),c.getBlue());
            return color==0?missing:color;
        });
    }
    private static boolean complete(byte[] bytes){for(byte b:bytes)if(b==0)return false;return true;}
    private void record(int x,int z,byte[] colors){
        long key=TerrainAtlasRepository.key(x,z);terrain.put(key,colors);
        dirty.put(key,new TerrainAtlasRepository.Tile(x,z,colors));terrainRevision++;
        if(dirty.size()>=64)flush();
    }
    private void queueTerrain(Viewer v){
        if(samples.size()>=QUEUE_LIMIT||v.visited.isEmpty())return;
        AtlasProjection pr=projection();if(pr==null)return;
        for(int n=0;n<8;n++){
            int index=v.visited.nextSetBit(v.queueCursor);
            if(index<0){v.queueCursor=0;return;}v.queueCursor=index+1;
            int sx=AtlasProjection.sectorXFromIndex(index),sz=AtlasProjection.sectorZFromIndex(index);
            if(!pr.contains(sx,sz))continue;
            boolean queued=false;
            for(int cell=0;cell<4;cell++){
                int x=Sectors.firstCell(sx)+cell%2,z=Sectors.firstCell(sz)+cell/2;
                if(x<TerrainAtlasRepository.MIN_SECTOR||x>TerrainAtlasRepository.MAX_SECTOR||z<TerrainAtlasRepository.MIN_SECTOR||z>TerrainAtlasRepository.MAX_SECTOR)continue;
                byte[] tile=terrain.get(TerrainAtlasRepository.key(x,z));if(tile!=null&&complete(tile))continue;
                for(int i=0;i<64&&samples.size()<QUEUE_LIMIT;i++)if(tile==null||tile[i]==0){
                    Sample s=new Sample(x,z,i);if(retrySamples.getOrDefault(s.id(),0L)>System.currentTimeMillis())continue;
                    if(sampleKeys.add(s.id())){samples.addLast(s);queued=true;}
                }
            }
            if(queued)return;
        }
    }
    private void loadSample(World w,Sample s){
        byte[] old=terrain.get(TerrainAtlasRepository.key(s.x,s.z));
        if(old!=null&&old[s.pixel]!=0){sampleKeys.remove(s.id());return;}
        int cx=s.x*8+s.pixel%8,cz=s.z*8+s.pixel/8;long token=generation;chunkLoads++;
        CompletableFuture<Chunk> pending;
        try{pending=w.getChunkAtAsync(cx,cz,false);}catch(RuntimeException rejected){chunkLoads--;sampleKeys.remove(s.id());return;}
        // Keep the slot until the ORIGINAL load finishes. Timing out a copy must never open extra I/O slots.
        pending.whenComplete((chunk,error)->main(()->{
            if(token!=generation)return;chunkLoads--;sampleKeys.remove(s.id());
            if(error!=null||chunk==null||!w.isChunkLoaded(cx,cz)){
                retrySamples.put(s.id(),System.currentTimeMillis()+60_000);
                while(retrySamples.size()>2048)retrySamples.remove(retrySamples.keySet().iterator().next());return;
            }
            byte color=sample(w,cx*16+8,cz*16+8);if(color==0)return;
            byte[] current=terrain.get(TerrainAtlasRepository.key(s.x,s.z));byte[] tile=current==null?new byte[64]:current.clone();
            if(tile[s.pixel]!=color){tile[s.pixel]=color;record(s.x,s.z,tile);}
        }));
    }
    private void paint(Viewer v){
        AtlasProjection pr=window(v);if(pr==null||v.painting)return;
        if(pr.equals(v.paintedProjection)&&v.paintedTerrain==terrainRevision&&v.paintedMask==v.maskRevision)return;
        BitSet mask=(BitSet)v.visited.clone();long token=generation,atlasVersion=terrainRevision,maskVersion=v.maskRevision;
        ConcurrentMap<Long,byte[]> source=terrain;v.painting=true;
        try{CompletableFuture.supplyAsync(()->AtlasRaster.draw(pr,mask,source,fog,missing),painter).whenComplete((pixels,error)->main(()->{
            v.painting=false;
            if(error!=null||token!=generation||viewers.get(v.session.getUniqueId())!=v||!allowed(v.session))return;
            v.pixels=pixels;v.paintedTerrain=atlasVersion;v.paintedMask=maskVersion;v.paintedProjection=pr;v.revision++;
        }));}catch(RejectedExecutionException full){v.painting=false;}
    }
    private void flush(){
        if(closed||flushing||dirty.isEmpty()||cachedWorld==null)return;
        List<TerrainAtlasRepository.Tile> batch=dirty.values().stream().limit(64).toList();UUID world=cachedWorld;long token=generation;
        flushing=true;repository.save(world,batch).whenComplete((none,error)->main(()->{
            flushing=false;if(token!=generation)return;
            if(error==null)for(var tile:batch)dirty.remove(TerrainAtlasRepository.key(tile.x(),tile.z()),tile);
            else plugin.getLogger().warning("Atlas: zapis terenu chwilowo niedostępny; dane zostaną ponowione.");
        }));
    }
    public void select(Player p,int pixelX,int pixelY){
        AtlasProjection pr=projection(p);if(pr==null||pixelX<0||pixelX>=384||pixelY<0||pixelY>=384)return;
        setDestination(p,pr.sectorX(pixelX),pr.sectorZ(pixelY));
    }
    /** True only after the Survival target was accepted; GUI callers must not claim success otherwise. */
    public boolean setDestination(Player p,int sectorX,int sectorZ){
        if(!allowed(p))return false;AtlasProjection pr=projection();World w=world();
        if(pr==null||w==null){
            Messages.warning(p,"Mapa Survivalu jeszcze się wczytuje. Spróbuj ponownie za chwilę.");return false;
        }
        if(!MapWaypointPolicy.validSector(sectorX,sectorZ,pr)){
            Messages.warning(p,"Ten sektor leży poza obecną granicą mapy.");return false;
        }
        ensureWorld();
        UUID id=p.getUniqueId();
        hideGuidance(p,id);
        Destination destination=new Destination(w.getUID(),sectorX,sectorZ,System.currentTimeMillis()+7_200_000);
        var wb=w.getWorldBorder();var center=wb.getCenter();
        if(p.getWorld()==w)destination.initialDistance=CartographerNavigation.guide(p.getX(),p.getZ(),
                WorldMapBounds.sector(sectorX,sectorZ,center.getX(),center.getZ(),wb.getSize())).distance();
        destinations.put(id,destination);
        markerRetry.remove(id);
        // Is it already on this player's map? Decides between "found" and "explore 30%" on arrival.
        try{exploration.exploredInBounds(id,w.getUID(),sectorX,sectorX,sectorZ,sectorZ).orTimeout(5,TimeUnit.SECONDS)
                .whenComplete((rows,error)->main(()->{if(error==null&&destinations.get(id)==destination)destination.known=!rows.isEmpty();}));}
        catch(RuntimeException unavailable){destination.known=null;}
        CoreSounds.play(p,CoreSounds.MAP_TARGET,0.45f,1f);
        Messages.info(p,"Cel wyprawy &8: &#FFE47Asektor "+WorldMapBounds.label(sectorX,sectorZ)+"&#BBC8D7. Kierunek pokazują pasek u góry i złoty punkt na pasku lokalizatora.");
        Messages.info(p,"Przy celu zobaczysz stały znacznik widoczny tylko dla Ciebie. Wyłączenie &8: &#89E5B0/mapa stop&#BBC8D7.");
        if(p.getWorld()!=w)Messages.info(p,"Cel został zapisany w Survivalu. Wejdź przez &#89E5B0/rtp&#BBC8D7; prowadzenie włączy się automatycznie.");
        updateWaypoints(System.currentTimeMillis());
        return true;
    }
    public void clearDestination(Player p){
        boolean had=destinations.remove(p.getUniqueId())!=null;hideGuidance(p,p.getUniqueId());markerRetry.remove(p.getUniqueId());
        Messages.info(p,had?"Prowadzenie do sektora zostało wyłączone.":"Nie masz ustawionego celu na mapie.");
    }
    /** Status-bar row while a reached sector is being explored; null otherwise. */
    public String exploreHud(Player p){
        if(p==null)return null;Destination d=destinations.get(p.getUniqueId());
        if(!allowed(p))return null;
        if(d==null||d.stage!=Stage.EXPLORE)return exploration.hud(p);
        var progress=exploration.progress(p.getUniqueId(),d.sector());
        int percent=progress==null?0:progress.percent(),required=(int)Math.round(ExplorationService.SHARE*100);
        double share=progress==null?0:progress.share();
        return MapWaypointPresentation.explore(d.x,d.z,percent,required,share,inside(p,d));
    }
    private static boolean inside(Player p,Destination d){
        return p.getWorld().getUID().equals(d.world)&&Sectors.ofBlock(p.getLocation().getBlockX())==d.x&&Sectors.ofBlock(p.getLocation().getBlockZ())==d.z;
    }
    /** Horizontal distance at which the fixed marker appears and (with hysteresis) disappears. */
    private static final double MARKER_SHOW=112,MARKER_HIDE=136;
    /** Leaving the found sector this far cancels its exploration (the target never comes back by itself). */
    private static final double EXPLORE_ABANDON=320;
    private void updateWaypoints(long now){
        Set<UUID> ids=new HashSet<>(destinations.keySet());ids.addAll(markers.keySet());ids.addAll(waypointBars.keySet());ids.addAll(located);
        for(UUID id:ids){
            Player p=Bukkit.getPlayer(id);Destination d=destinations.get(id);
            if(d!=null&&d.expires<now){destinations.remove(id);d=null;}
            if(!allowed(p)||d==null){hideGuidance(p,id);continue;}
            AtlasProjection pr=projection();
            if(pr==null||!pr.contains(d.x,d.z)){destinations.remove(id);hideGuidance(p,id);continue;}
            if(d.stage==Stage.EXPLORE){exploring(p,d,now);continue;}
            if(!MapWaypointProjection.visibleWorld(p.getWorld().getUID(),d.world,true)){
                removeMarker(id);untrackLocator(p,id);waitingWaypointBar(p,d);continue;
            }
            var wb=p.getWorld().getWorldBorder();var center=wb.getCenter();
            var bounds=WorldMapBounds.sector(d.x,d.z,center.getX(),center.getZ(),wb.getSize());
            if(bounds.empty()){destinations.remove(id);hideGuidance(p,id);continue;}
            var guide=CartographerNavigation.guide(p.getX(),p.getZ(),bounds);
            if(guide.inside()){arrived(p,d,now);continue;}
            updateWaypointBar(p,d,guide);
            if(MapWaypointPolicy.notice(guide.distance(),false,d.approached,false)==MapWaypointPolicy.Notice.APPROACH){
                d.approached=true;showTitle(p,"&#FFE47ACel jest blisko","&#BBC8D7Sektor &#89E5B0"+WorldMapBounds.label(d.x,d.z)+" &#687A8C• &#FFE47A"+guide.distance()+" bloków");
                CoreSounds.play(p,CoreSounds.MAP_NEAR,0.45f,1f);
            }
            double cx=(bounds.minX()+bounds.maxX()+1)/2d,cz=(bounds.minZ()+bounds.maxZ()+1)/2d;
            int locatorY=(int)Math.floor(d.anchor!=null&&d.anchor.getWorld()==p.getWorld()?d.anchor.getY():p.getY());
            if(!located.contains(id)&&MapLocatorWaypoint.track(p,(int)Math.floor(cx),locatorY,(int)Math.floor(cz)))located.add(id);
            if(markerRetry.getOrDefault(id,0L)>now)continue;
            try{marker(p,d,cx,cz);}catch(RuntimeException unavailable){
                removeMarker(id);markerRetry.put(id,now+3_000);
                if(now-visualErrorAt>30_000){visualErrorAt=now;plugin.getLogger().warning("Mapa: ponawiam prywatny znacznik celu; pasek kierunku pozostaje aktywny.");}
            }
        }
    }
    /** Entering the sector ends all guidance at once; it is never re-created automatically. */
    private void arrived(Player p,Destination d,long now){
        hideGuidance(p,p.getUniqueId());
        CoreSounds.play(p,CoreSounds.MAP_DISCOVER,0.45f,1f);
        var progress=exploration.progress(p.getUniqueId(),d.sector());
        if(Boolean.TRUE.equals(d.known)||progress!=null&&progress.discovered()){
            destinations.remove(p.getUniqueId());
            showTitle(p,"&#89E5B0Gratulacje!","&#BBC8D7Dotarłeś do sektora &#FFE47A"+WorldMapBounds.label(d.x,d.z));
            Messages.info(p,"Dotarłeś do celu &8: &#FFE47Asektor "+WorldMapBounds.label(d.x,d.z)+"&#BBC8D7. Ten sektor masz już na mapie; prowadzenie zakończone.");
            return;
        }
        d.stage=Stage.EXPLORE;d.exploreSince=now;
        int required=(int)Math.round(ExplorationService.SHARE*100);
        showTitle(p,"&#89E5B0Gratulacje!","&#BBC8D7Odnalazłeś sektor &#FFE47A"+WorldMapBounds.label(d.x,d.z));
        Messages.info(p,"Odnalazłeś sektor &#FFE47A"+WorldMapBounds.label(d.x,d.z)+"&#BBC8D7. Zbadaj &#89E5B0"+required+"%&#BBC8D7 jego terenu, aby dopisać go do odkrytych na mapie. Postęp widzisz nad paskiem przedmiotów.");
    }
    private void exploring(Player p,Destination d,long now){
        UUID id=p.getUniqueId();
        hideGuidance(p,id);
        var progress=exploration.progress(id,d.sector());
        // Already on the map (answer arrived after entering), or 30% reached and saved: finish.
        if(Boolean.TRUE.equals(d.known)||progress!=null&&progress.discovered()){discovered(p,d);return;}
        if(inside(p,d))return;
        boolean sameWorld=p.getWorld().getUID().equals(d.world);
        double sx=Sectors.centre(d.x),sz=Sectors.centre(d.z);
        double away=sameWorld?Math.max(0,Math.max(Math.abs(p.getX()-sx),Math.abs(p.getZ()-sz))-Sectors.SIZE/2.0):Double.MAX_VALUE;
        if(away>EXPLORE_ABANDON||!sameWorld&&now-d.exploreSince>600_000){
            destinations.remove(id);
            Messages.info(p,"Przerwano badanie sektora &#FFE47A"+WorldMapBounds.label(d.x,d.z)+"&#BBC8D7. Jeśli chcesz wrócić, wybierz go ponownie w &#89E5B0/mapa&#BBC8D7.");
        }
    }
    /** The sector reached 30% and was saved: final reward screen, then nothing more is shown. */
    private void discovered(Player p,Destination d){
        if(destinations.get(p.getUniqueId())!=d)return;
        destinations.remove(p.getUniqueId());hideGuidance(p,p.getUniqueId());
        showTitle(p,"&#89E5B0Sektor odkryty!","&#BBC8D7Sektor &#FFE47A"+WorldMapBounds.label(d.x,d.z)+" &#BBC8D7trafił na Twoją mapę");
        CoreSounds.play(p,CoreSounds.MAP_DISCOVER,0.55f,1.2f);
        Messages.success(p,"Gratulacje! Sektor &#FFE47A"+WorldMapBounds.label(d.x,d.z)+" &#89E5B0jest już odkryty i widoczny na mapie u Kartografa. Wybierz kolejny cel w &#89E5B0/mapa&#BBC8D7.");
    }
    private void waitingWaypointBar(Player p,Destination d){
        if(bossBars==null)return;
        var text=MapWaypointPresentation.waiting(d.x,d.z);
        BossBar bar=waypointBars.get(p.getUniqueId());
        if(bar==null){bar=BossBar.bossBar(text,.03f,BossBar.Color.BLUE,BossBar.Overlay.PROGRESS);
            waypointBars.put(p.getUniqueId(),bar);bossBars.waypoint(p.getUniqueId(),bar);}
        bar.name(text).progress(.03f).color(BossBar.Color.BLUE);
    }
    private void updateWaypointBar(Player p,Destination d,CartographerNavigation.Guide guide){
        if(bossBars==null)return;
        UUID id=p.getUniqueId();
        if(d.initialDistance<=0)d.initialDistance=Math.max(1,guide.distance());
        MapWaypointProjection.Bearing bearing=MapWaypointProjection.bearing(guide.x()-p.getX(),guide.z()-p.getZ(),p.getYaw());
        var text=MapWaypointPresentation.heading(d.x,d.z,guide.distance(),bearing,false);
        BossBar bar=waypointBars.get(id);
        if(bar==null){bar=BossBar.bossBar(text,MapWaypointProjection.progress(d.initialDistance,guide.distance()),BossBar.Color.BLUE,BossBar.Overlay.PROGRESS);waypointBars.put(id,bar);bossBars.waypoint(id,bar);}
        bar.name(text).progress(MapWaypointProjection.progress(d.initialDistance,guide.distance()))
                .color(guide.distance()<=MapWaypointPolicy.APPROACH_BLOCKS?BossBar.Color.GREEN:BossBar.Color.BLUE);
    }
    /**
     * One private label standing over the centre of the target sector. It is spawned once at a fixed spot and is
     * never teleported; only the distance text changes. Shown within ~112 blocks (display tracking range is 128).
     */
    private void marker(Player p,Destination d,double cx,double cz){
        World world=p.getWorld();UUID id=p.getUniqueId();
        double distance=Math.hypot(cx-p.getX(),cz-p.getZ());
        TextDisplay marker=markers.get(id);
        if(marker!=null&&(!marker.isValid()||marker.getWorld()!=world)){removeMarker(id);marker=null;}
        if(marker==null&&distance>MARKER_SHOW)return;
        if(marker!=null&&distance>MARKER_HIDE){removeMarker(id);return;}
        if(marker==null){
            if(d.anchor==null||d.anchor.getWorld()!=world){
                int bx=(int)Math.floor(cx),bz=(int)Math.floor(cz);
                if(!world.isChunkLoaded(bx>>4,bz>>4))return;
                int ground=world.getHighestBlockYAt(bx,bz,HeightMap.MOTION_BLOCKING_NO_LEAVES)+1;
                d.anchor=new Location(world,bx+.5,Math.max(world.getMinHeight()+2,ground)+3.5,bz+.5);
            }
            marker=world.spawn(d.anchor,TextDisplay.class,e->{
                e.setPersistent(false);e.setVisibleByDefault(false);e.setGravity(false);e.setInvulnerable(true);
                e.setBillboard(Display.Billboard.VERTICAL);e.setSeeThrough(true);e.setShadowed(true);e.setAlignment(TextDisplay.TextAlignment.CENTER);
                e.setDefaultBackground(false);e.setBackgroundColor(Color.fromARGB(150,12,16,22));e.setTextOpacity((byte)-1);
                e.setLineWidth(200);e.setViewRange(4f);e.setBrightness(new Display.Brightness(15,15));
                e.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(),new org.joml.Quaternionf(),new org.joml.Vector3f(4f),new org.joml.Quaternionf()));
            });
            markers.put(id,marker);p.showEntity(plugin,marker);d.lastMarkerText=-1;
        }
        long shown=Math.round(Math.hypot(d.anchor.getX()-p.getX(),d.anchor.getZ()-p.getZ())/5)*5;
        if(shown!=d.lastMarkerText){d.lastMarkerText=shown;marker.text(MapWaypointPresentation.anchor(packReady.test(p),d.x,d.z,shown));}
    }
    private void showTitle(Player p,String title,String subtitle){p.showTitle(Title.title(Colors.color(title),Colors.color(subtitle),
            Title.Times.times(Duration.ofMillis(350),Duration.ofMillis(2600),Duration.ofMillis(700))));}
    private void removeMarker(UUID id){
        TextDisplay old=markers.remove(id);if(old!=null&&old.isValid())old.remove();
    }
    private void untrackLocator(Player p,UUID id){if(located.remove(id)&&p!=null)MapLocatorWaypoint.untrack(p);}
    /** Removes every piece of guidance (marker, locator point, bossbar) for one player. */
    private void hideGuidance(Player p,UUID id){removeMarker(id);clearWaypointBar(id);untrackLocator(p,id);}
    private void clearWaypointBar(UUID id){if(waypointBars.remove(id)!=null&&bossBars!=null)bossBars.waypoint(id,null);}
    private void clearWaypointVisuals(){
        Set<UUID> ids=new HashSet<>(markers.keySet());ids.addAll(waypointBars.keySet());ids.addAll(located);
        for(UUID id:ids)hideGuidance(Bukkit.getPlayer(id),id);markerRetry.clear();
    }
    private void main(Runnable action){if(closed||!plugin.isEnabled())return;try{Bukkit.getScheduler().runTask(plugin,()->{if(!closed)action.run();});}catch(org.bukkit.plugin.IllegalPluginAccessException stopping){/* shutdown */}}
    @EventHandler public void quit(PlayerQuitEvent event){UUID id=event.getPlayer().getUniqueId();viewers.remove(id);destinations.remove(id);removeMarker(id);clearWaypointBar(id);located.remove(id);markerRetry.remove(id);}
    /** The client drops its waypoints with the old level; send the point again in the new one. */
    @EventHandler public void respawn(org.bukkit.event.player.PlayerRespawnEvent event){located.remove(event.getPlayer().getUniqueId());removeMarker(event.getPlayer().getUniqueId());}
    @EventHandler public void changedWorld(org.bukkit.event.player.PlayerChangedWorldEvent event){
        UUID id=event.getPlayer().getUniqueId();removeMarker(id);clearWaypointBar(id);untrackLocator(event.getPlayer(),id);
        // Keep the pinned Survival destination and switch from the spawn hint immediately.
        if(world()!=null)updateWaypoints(System.currentTimeMillis());
    }
    @Override public void close(){
        if(closed)return;closed=true;task.cancel();generation++;painter.shutdownNow();
        clearWaypointVisuals();
        if(cachedWorld!=null&&!dirty.isEmpty()){
            var pending=new ArrayList<>(dirty.values());for(int i=0;i<pending.size();i+=64)
                repository.save(cachedWorld,pending.subList(i,Math.min(i+64,pending.size())));
        }
        viewers.clear();destinations.clear();samples.clear();sampleKeys.clear();dirty.clear();terrain.clear();
    }
}
