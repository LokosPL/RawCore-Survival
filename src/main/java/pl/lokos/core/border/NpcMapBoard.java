package pl.lokos.core.border;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientAttack;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import io.papermc.paper.event.packet.PlayerChunkUnloadEvent;
import io.papermc.paper.event.player.PlayerClientLoadedWorldEvent;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.*;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.map.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.npc.NpcDefinition;
import pl.lokos.core.npc.NpcKind;
import pl.lokos.core.npc.NpcService;
import java.util.*;
import java.util.function.Consumer;

/** A private, north-up 3 x 3 vanilla map above the map NPC's existing hologram. */
public final class NpcMapBoard implements Listener,AutoCloseable {
    private static final int SHOW_RANGE=16,HIDE_RANGE=22,PRELOAD_RANGE=48;
    private final Map<UUID,Long> firstSeen=new HashMap<>();
    private static final double AIM_RANGE=64;
    private static final byte FOG=MapPalette.matchColor(77,82,86);
    private final NamespacedKey mapIds=new NamespacedKey("core","atlas_board_maps");
    private final NamespacedKey legacyMarker=new NamespacedKey("core","atlas_board");
    private final JavaPlugin plugin;
    private final NpcService npcs;
    private final WorldAtlasService atlas;
    private final Consumer<Player> openMenu;
    private final Map<UUID,Board> boards=new HashMap<>();
    private final Map<UUID,Long> lastSelect=new HashMap<>();
    private final Map<UUID,Long> retryAfter=new HashMap<>();
    // Immutable snapshots are the only scene data read on PacketEvents' Netty thread.
    private volatile Map<UUID,Set<Integer>> packetEntities=Map.of();
    private final Set<UUID> pendingClicks=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final PacketListenerAbstract packetListener;
    private final MapView[] maps=new MapView[9];
    private final TileRenderer[] renderers=new TileRenderer[9];
    private UUID mapWorld;
    private final BukkitTask task;
    private int ticks;
    private boolean closed;
    private long lastWarning;
    private int creations;

    private static final class Board {
        final NpcDefinition definition;final World world;
        final Map<UUID,Session> viewers=new HashMap<>();
        /** One spot per side, shared by every viewer for a while, so the board never jumps between re-shows. */
        final Map<NpcMapProjection.Facing,Location> anchors=new HashMap<>();
        final Map<NpcMapProjection.Facing,Long> anchoredAt=new HashMap<>();
        Board(NpcDefinition definition,World world){this.definition=definition;this.world=world;}
    }
    private static final class Session {
        final NpcMapProjection.Facing facing;
        final Location anchor,center;
        final NpcMapPacketScene scene;
        TextDisplay caption;
        NpcMapStyle.View view=NpcMapStyle.View.WHOLE;
        WorldAtlasService.Target target;
        long revision=Long.MIN_VALUE;
        byte[] pixels;
        Session(NpcMapProjection.Facing facing,Location anchor,NpcMapPacketScene scene){
            this.facing=facing;this.anchor=anchor.clone();this.scene=scene;
            this.center=anchor.clone().add(-facing.x()*.46875,0,-facing.z()*.46875);
        }
    }

    /** Defensive contextual renderer: any Bukkit map request still gets this account's mask only. */
    private final class TileRenderer extends MapRenderer {
        private final int tile;
        private final Map<UUID,byte[]> sent=new HashMap<>();
        TileRenderer(int tile){super(true);this.tile=tile;}
        @Override public void render(MapView view,MapCanvas canvas,Player player){
            canvas.setCursors(new MapCursorCollection());
            byte[] pixels=closed||!atlas.allowed(player)?null:atlas.pixels(player);
            byte[] old=sent.get(player.getUniqueId());
            for(int row=0;row<128;row++)for(int col=0;col<128;col++){
                int i=(tile/3*128+row)*384+tile%3*128+col;
                byte color=pixels==null?FOG:pixels[i];
                if(old==null||color!=old[row*128+col])canvas.setPixel(col,row,color);
            }
            byte[] copy=new byte[128*128];
            for(int row=0;row<128;row++)for(int col=0;col<128;col++)
                copy[row*128+col]=pixels==null?FOG:pixels[(tile/3*128+row)*384+tile%3*128+col];
            sent.put(player.getUniqueId(),copy);
        }
    }

    public NpcMapBoard(JavaPlugin plugin,NpcService npcs,WorldAtlasService atlas,Consumer<Player> openMenu){
        this.plugin=Objects.requireNonNull(plugin);this.npcs=Objects.requireNonNull(npcs);
        this.atlas=Objects.requireNonNull(atlas);this.openMenu=Objects.requireNonNull(openMenu);
        packetListener=new PacketListenerAbstract(PacketListenerPriority.HIGH){
            @Override public void onPacketReceive(PacketReceiveEvent event){receiveClick(event);}
        };
        PacketEvents.getAPI().getEventManager().registerListener(packetListener);
        for(World world:Bukkit.getWorlds())for(Entity entity:world.getEntities())removeLegacy(entity);
        task=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,1L,5L);
    }
    /** Opens /mapa centred on the sector clicked on the board; the GUI tile click confirms the target. */
    @FunctionalInterface public interface Picker{void pick(Player player,int atlasX,int atlasY);}
    private Picker picker;
    public void setPicker(Picker picker){this.picker=picker;}
    public void open(Player player){
        if(closed||!atlas.allowed(player))return;
        atlas.watch(player);openMenu.accept(player);
    }
    /** Netty-safe ownership check; only this viewer's currently displayed private frame IDs qualify. */
    public boolean ownsPacketEntity(UUID viewer,int entityId){
        Set<Integer> owned=packetEntities.get(viewer);return owned!=null&&owned.contains(entityId);
    }
    private void tick(){
        if(closed)return;
        creations=0;
        World terrain=atlas.world();
        if(!npcs.ready()||terrain==null){clearBoards();return;}
        if(!terrain.getUID().equals(mapWorld)){clearBoards();releaseMaps();prepareMaps(terrain);}
        if(ticks++%4==0)reconcile();
        for(Board board:List.copyOf(boards.values())){
            if(!valid(board)){remove(board);continue;}
            try{update(board);}catch(RuntimeException failure){
                if(System.currentTimeMillis()-lastWarning>30_000){lastWarning=System.currentTimeMillis();
                    plugin.getLogger().log(java.util.logging.Level.WARNING,"Atlas NPC: nie wysłano tablicy; nastąpi ponowienie.",failure);}
            }
        }
    }
    private void prepareMaps(World world){
        int[] saved=world.getPersistentDataContainer().get(mapIds,PersistentDataType.INTEGER_ARRAY);
        boolean reusable=saved!=null&&saved.length==9&&Arrays.stream(saved).distinct().count()==9;
        for(int tile=0;tile<9;tile++){
            MapView map=reusable?Bukkit.getMap(saved[tile]):null;
            if(map==null||map.getWorld()!=world)map=Bukkit.createMap(world);
            for(MapRenderer old:List.copyOf(map.getRenderers()))map.removeRenderer(old);
            map.setTrackingPosition(false);map.setUnlimitedTracking(false);map.setLocked(true);
            map.setScale(MapView.Scale.FARTHEST);
            TileRenderer renderer=new TileRenderer(tile);map.addRenderer(renderer);
            maps[tile]=map;renderers[tile]=renderer;
        }
        world.getPersistentDataContainer().set(mapIds,PersistentDataType.INTEGER_ARRAY,
                Arrays.stream(maps).mapToInt(MapView::getId).toArray());
        mapWorld=world.getUID();
    }
    private void releaseMaps(){
        for(int tile=0;tile<9;tile++){
            if(maps[tile]!=null&&renderers[tile]!=null)maps[tile].removeRenderer(renderers[tile]);
            maps[tile]=null;renderers[tile]=null;
        }
        mapWorld=null;
    }
    private void reconcile(){
        for(Board board:List.copyOf(boards.values()))if(!valid(board))remove(board);
        for(NpcDefinition npc:npcs.list()){
            if(npc.kind()!=NpcKind.MAPA||boards.containsKey(npc.id())||!npcs.isSpawned(npc.id()))continue;
            World world=Bukkit.getWorld(npc.worldId());
            if(world!=null)boards.put(npc.id(),new Board(npc,world));
        }
    }
    private boolean valid(Board board){
        return board.definition.equals(npcs.get(board.definition.id()))&&npcs.isSpawned(board.definition.id());
    }
    private void update(Board board){
        Set<UUID> nearby=new HashSet<>();
        for(Player player:board.world.getPlayers()){
            UUID id=player.getUniqueId();Session session=board.viewers.get(id);
            int range=session==null?SHOW_RANGE:HIDE_RANGE;
            Location at=player.getLocation();
            double dx=at.getX()-board.definition.x(),dy=at.getY()-board.definition.y(),dz=at.getZ()-board.definition.z();
            double distance=dx*dx+dy*dy+dz*dz;
            if(!atlas.allowed(player))continue;
            // Start reading the private discoveries well before the board appears, so it shows a painted map at once.
            if(distance<=PRELOAD_RANGE*PRELOAD_RANGE)atlas.watch(player);
            if(distance>range*range){if(session==null)firstSeen.remove(id);continue;}
            nearby.add(id);
            var facing=NpcMapProjection.Facing.towards(dx,dz);
            // Hysteresis keeps the private board steady near a diagonal between cardinal faces.
            // Switch sides only once the viewer is clearly around the corner (about 65° past the current face).
            if(session!=null&&dx*session.facing.x()+dz*session.facing.z()>=.45*(dx*facing.x()+dz*facing.z()))facing=session.facing;
            if(session!=null&&(!facing.equals(session.facing)
                    ||!sentPlane(player,session.anchor,session.facing)
                    ||(at.getX()-session.center.getX())*session.facing.x()+(at.getZ()-session.center.getZ())*session.facing.z()<-.5)){
                hide(board,id);session=null;
                // Rebuilding the board means 9 new frames and 9 full map textures on the client: at most once per 1.5 s,
                // so standing on the edge of a face can never make the client rebuild it several times a second.
                retryAfter.put(id,System.currentTimeMillis()+1_500);
            }
            if(session==null){
                long now=System.currentTimeMillis();
                if(creations>=4||retryAfter.getOrDefault(id,0L)>now)continue;
                // Wait (max. 3 s) for the first painted atlas instead of flashing an empty grey board.
                long since=firstSeen.computeIfAbsent(id,unused->now);
                if(atlas.pixels(player)==null&&now-since<3_000)continue;
                creations++;
                var user=PacketEvents.getAPI().getPlayerManager().getUser(player);
                if(user==null)continue;
                Location anchor=sharedAnchor(board,facing,player,now);
                if(anchor==null){
                    retryAfter.put(id,now+2_000);
                    if(now-lastWarning>30_000){lastWarning=now;plugin.getLogger().warning("Atlas NPC "+board.definition.id()
                            +": tablica zasłonięta przez teren przy "+board.definition.x()+", "+board.definition.y()+", "+board.definition.z()
                            +". Odsuń NPC lub miejsce oglądania od ściany; atlas ponawia wyszukiwanie wolnej przestrzeni.");}
                    continue;
                }
                // Server-loaded chunks do not imply that the client can accept their entities.
                // Retry next tick until all three columns have actually been sent to this player.
                if(!sentPlane(player,anchor,facing))continue;
                retryAfter.remove(id);
                int[] ids=new int[9];for(int i=0;i<9;i++)ids[i]=SpigotReflectionUtil.generateEntityId(board.world);
                var scene=new NpcMapPacketScene(packet->PacketEvents.getAPI().getPlayerManager().sendPacket(player,packet),
                        ids,Arrays.stream(maps).mapToInt(MapView::getId).toArray(),user.getClientVersion(),
                        anchor.getX(),anchor.getY(),anchor.getZ(),facing);
                // Vanilla attaches the frame 15/32 block behind its hanging-block centre.
                session=new Session(facing,anchor,scene);
                board.viewers.put(id,session);
                publishPacketEntities();
            }
            long revision=atlas.revision(player);byte[] pixels=atlas.pixels(player);
            var target=atlas.target(player);
            if(session.revision!=revision||session.pixels!=pixels||!Objects.equals(session.target,target)){
                session.view=view(player,atlas.world(),pixels);
                byte[] face=NpcMapStyle.framed(pixels,FOG,session.view);
                markTarget(player,face,session.view,target);
                session.scene.pixels(face,FOG);session.revision=revision;session.pixels=pixels;session.target=target;
            }
            // Looking at the board only names the sector in the caption; it never sets or previews a target.
            caption(board,session,player,aim(board,session,player,AIM_RANGE));
        }
        for(UUID id:new HashSet<>(board.viewers.keySet()))if(!nearby.contains(id))hide(board,id);
    }

    private Location sharedAnchor(Board board,NpcMapProjection.Facing facing,Player player,long now){
        Location cached=board.anchors.get(facing);
        if(cached!=null&&now-board.anchoredAt.getOrDefault(facing,0L)<120_000)return cached.clone();
        Location fresh=anchor(board,facing,player);
        if(fresh!=null){board.anchors.put(facing,fresh.clone());board.anchoredAt.put(facing,now);}
        return fresh;
    }
    /** Floating frames need no support. Prefer empty, loaded space on the viewer's side of the NPC. */
    private Location anchor(Board board,NpcMapProjection.Facing face,Player viewer){
        Location eye=viewer.getEyeLocation();
        var npc=board.definition;int min=board.world.getMinHeight(),max=board.world.getMaxHeight();
        var result=NpcMapPlacement.find(npc.x(),npc.y(),npc.z(),eye.getX(),eye.getZ(),face,min,max,
                candidate->clearPlane(board.world,eye,candidate));
        String mode=null;
        // A tall cliff can fail the strict test everywhere. Relax step by step instead of hiding the whole board.
        if(result==null){
            result=NpcMapPlacement.find(npc.x(),npc.y(),npc.z(),eye.getX(),eye.getZ(),face,min,max,
                    candidate->freeBlocks(board.world,candidate,true)&&centreVisible(board.world,eye,candidate));
            mode="widoczny środek, rogi częściowo zasłonięte";
        }
        if(result==null){
            result=NpcMapPlacement.find(npc.x(),npc.y(),npc.z(),eye.getX(),eye.getZ(),face,min,max,
                    candidate->freeBlocks(board.world,candidate,false));
            mode="przestrzeń bez pełnych bloków, teren może zasłaniać część mapy";
        }
        if(result==null){
            result=NpcMapPlacement.fallback(npc.x(),npc.y(),npc.z(),face,min,max);
            mode="awaryjnie nad NPC — teren nachodzi na tablicę";
        }
        if(mode!=null&&degradedLogged.add(npc.id()+"|"+mode))
            plugin.getLogger().warning("[ATLAS NPC] "+npc.id()+": brak w pełni widocznego miejsca przy "+npc.x()+", "+npc.y()+", "+npc.z()
                    +" (np. ściana skalna). Mapa jest wyświetlana: "+mode+". Odsunięcie NPC o 2–3 bloki od ściany da pełny widok.");
        return new Location(board.world,result.x(),result.y(),result.z());
    }
    private final Set<String> degradedLogged=new HashSet<>();
    private static boolean freeBlocks(World world,NpcMapPlacement.Anchor anchor,boolean passable){
        var face=anchor.facing();
        for(int row=-1;row<=1;row++)for(int col=-1;col<=1;col++){
            int x=(int)Math.floor(anchor.x()+face.z()*col);
            int y=(int)Math.floor(anchor.y()+row),z=(int)Math.floor(anchor.z()-face.x()*col);
            if(!world.isChunkLoaded(x>>4,z>>4))return false;
            var block=world.getBlockAt(x,y,z);
            if(passable?!block.isPassable():block.getType().isOccluding())return false;
        }
        return true;
    }
    private static boolean centreVisible(World world,Location eye,NpcMapPlacement.Anchor anchor){
        var face=anchor.facing();
        Location target=new Location(world,anchor.x()-face.x()*.46875,anchor.y(),anchor.z()-face.z()*.46875);
        if(!loadedArea(world,Math.min(eye.getX(),target.getX())-1,Math.min(eye.getZ(),target.getZ())-1,
                Math.max(eye.getX(),target.getX())+1,Math.max(eye.getZ(),target.getZ())+1))return false;
        var direction=target.toVector().subtract(eye.toVector());double distance=direction.length();
        return distance<=.08||world.rayTraceBlocks(eye,direction.normalize(),distance-.08,FluidCollisionMode.NEVER,true)==null;
    }
    private static boolean clearPlane(World world,Location eye,NpcMapPlacement.Anchor anchor){
        var face=anchor.facing();
        for(int row=-1;row<=1;row++)for(int col=-1;col<=1;col++){
            int x=(int)Math.floor(anchor.x()+face.z()*col);
            int y=(int)Math.floor(anchor.y()+row),z=(int)Math.floor(anchor.z()-face.x()*col);
            if(!world.isChunkLoaded(x>>4,z>>4)||!world.getBlockAt(x,y,z).isPassable())return false;
        }
        // A free plane above a cliff can still be hidden by the cliff. Test its centre and all four corners.
        for(double right:new double[]{-1.49,0,1.49})for(double up:new double[]{-1.49,0,1.49}){
            if((right==0)!=(up==0))continue;
            Location target=new Location(world,anchor.x()+face.z()*right-face.x()*.46875,anchor.y()+up,
                    anchor.z()-face.x()*right-face.z()*.46875);
            if(!loadedArea(world,Math.min(eye.getX(),target.getX())-1,Math.min(eye.getZ(),target.getZ())-1,
                    Math.max(eye.getX(),target.getX())+1,Math.max(eye.getZ(),target.getZ())+1))return false;
            var direction=target.toVector().subtract(eye.toVector());double distance=direction.length();
            if(distance>.08&&world.rayTraceBlocks(eye,direction.normalize(),distance-.08,FluidCollisionMode.NEVER,true)!=null)return false;
        }
        return true;
    }
    private static boolean sentPlane(Player player,Location anchor,NpcMapProjection.Facing face){
        for(int col=-1;col<=1;col++){
            int x=(int)Math.floor(anchor.getX()+face.z()*col)>>4;
            int z=(int)Math.floor(anchor.getZ()-face.x()*col)>>4;
            if(!player.isChunkSent(Chunk.getChunkKey(x,z)))return false;
        }
        return true;
    }
    private NpcMapProjection.Hit aim(Board board,Session session,Player player,double range){
        Location eye=player.getEyeLocation();var direction=eye.getDirection();Location center=session.center;
        var hit=NpcMapProjection.hit(center.getX(),center.getY(),center.getZ(),session.facing,
                eye.getX(),eye.getY(),eye.getZ(),direction.getX(),direction.getY(),direction.getZ(),range);
        if(hit==null)return null;
        double endX=eye.getX()+direction.getX()*hit.distance(),endZ=eye.getZ()+direction.getZ()*hit.distance();
        if(!loadedArea(board.world,Math.min(eye.getX(),endX)-1,Math.min(eye.getZ(),endZ)-1,
                Math.max(eye.getX(),endX)+1,Math.max(eye.getZ(),endZ)+1))return null;
        return board.world.rayTraceBlocks(eye,direction,Math.max(0,hit.distance()-.08),FluidCollisionMode.NEVER,true)==null?hit:null;
    }
    private static boolean loadedArea(World world,double minX,double minZ,double maxX,double maxZ){
        for(int x=(int)Math.floor(minX)>>4;x<=((int)Math.floor(maxX)>>4);x++)
            for(int z=(int)Math.floor(minZ)>>4;z<=((int)Math.floor(maxZ)>>4);z++)if(!world.isChunkLoaded(x,z))return false;
        return true;
    }
    private void markTarget(Player player,byte[] board,NpcMapStyle.View view,WorldAtlasService.Target target){
        World world=atlas.world();AtlasProjection pr=atlas.projection(player);
        if(target==null||pr==null||world==null||!world.getUID().equals(target.world()))return;
        NpcMapStyle.target(board,view,pr.pixelX(Sectors.minBlock(target.x())),pr.pixelZ(Sectors.minBlock(target.z())),
                pr.pixelX(Sectors.minBlock(target.x()+1)),pr.pixelZ(Sectors.minBlock(target.z()+1)));
    }
    /** Zoom onto this viewer's discoveries (and spawn) so sectors are big enough to read. */
    private NpcMapStyle.View view(Player player,World terrain,byte[] pixels){
        AtlasProjection pr=atlas.projection(player);
        if(pr==null||pixels==null||terrain==null)return NpcMapStyle.View.WHOLE;
        double width=pr.maxX()-pr.minX(),height=pr.maxZ()-pr.minZ();
        var center=terrain.getWorldBorder().getCenter();
        int homeX=Math.clamp((int)((center.getX()-pr.minX())/width*384),0,383),homeY=Math.clamp((int)((center.getZ()-pr.minZ())/height*384),0,383);
        return NpcMapStyle.view(pixels,FOG,Math.max(width,height)/384,homeX,homeY);
    }
    private void caption(Board board,Session session,Player player,NpcMapProjection.Hit hit){
        TextDisplay label=session.caption;
        if(label==null||!label.isValid()){
            // Above the board: never between the viewer's crosshair and the map.
            Location at=session.center.clone().add(0,1.58,0);
            if(!board.world.isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4))return;
            label=board.world.spawn(at,TextDisplay.class,e->{
                e.setPersistent(false);e.setVisibleByDefault(false);e.setInvulnerable(true);e.setGravity(false);
                e.setBillboard(Display.Billboard.CENTER);e.setSeeThrough(false);e.setShadowed(true);
                e.setDefaultBackground(false);e.setBackgroundColor(org.bukkit.Color.fromARGB(0,0,0,0));e.setLineWidth(420);e.setBrightness(new Display.Brightness(15,15));
                e.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(),new org.joml.Quaternionf(),new org.joml.Vector3f(.55f),new org.joml.Quaternionf()));
            });
            session.caption=label;player.showEntity(plugin,label);
        }
        String pointed=session.target!=null
                ?"&#FFE47AZłota ramka = Twój cel "+WorldMapBounds.label(session.target.x(),session.target.z())+" &#687A8C• &#BBC8D7wskaż sektor i kliknij, aby zmienić"
                :"&#BBC8D7Wskaż sektor celownikiem i kliknij, aby wybrać go w /mapa";
        AtlasProjection pr=hit==null?null:atlas.projection(player);
        if(pr!=null){
            int ax=session.view.atlasX(hit.x()),ay=session.view.atlasY(hit.y());
            pointed="&#FFE47AWskazujesz sektor "+WorldMapBounds.label(pr.sectorX(ax),pr.sectorZ(ay))+" &#687A8C• &#89E5B0kliknij, aby go wybrać";
        }
        var text=Colors.color(atlas.subtitle(player)+"\n"+pointed);
        if(!text.equals(label.text()))label.text(text);
    }
    private void hide(Board board,UUID id){
        Session session=board.viewers.remove(id);if(session==null)return;
        publishPacketEntities();
        Player player=Bukkit.getPlayer(id);
        if(player!=null&&player.isOnline())session.scene.close();
        if(session.caption!=null)session.caption.remove();
    }
    private void remove(Board board){
        boards.remove(board.definition.id(),board);
        for(UUID id:new HashSet<>(board.viewers.keySet()))hide(board,id);
    }
    private void clearBoards(){for(Board board:List.copyOf(boards.values()))remove(board);}

    private void publishPacketEntities(){
        Map<UUID,Set<Integer>> owned=new HashMap<>();
        for(Board board:boards.values())for(var entry:board.viewers.entrySet())
            owned.computeIfAbsent(entry.getKey(),id->new HashSet<>()).addAll(entry.getValue().scene.entityIds());
        Map<UUID,Set<Integer>> snapshot=new HashMap<>();owned.forEach((id,ids)->snapshot.put(id,Set.copyOf(ids)));
        packetEntities=Map.copyOf(snapshot);
    }

    private void receiveClick(PacketReceiveEvent event){
        var type=event.getPacketType();
        if(type!=PacketType.Play.Client.INTERACT_ENTITY&&type!=PacketType.Play.Client.ATTACK)return;
        UUID playerId=event.getUser().getUUID();Set<Integer> owned=packetEntities.get(playerId);
        if(owned==null)return;
        int entity;
        if(type==PacketType.Play.Client.ATTACK)entity=new WrapperPlayClientAttack(event).getEntityId();
        else{
            var click=new WrapperPlayClientInteractEntity(event);entity=click.getEntityId();
            if(!owned.contains(entity))return;
            if(click.getHand()!=InteractionHand.MAIN_HAND){event.setCancelled(true);return;}
        }
        if(!owned.contains(entity))return;
        event.setCancelled(true);
        if(!pendingClicks.add(playerId))return;
        // Never use packet-supplied hit coordinates or access Bukkit world state from Netty.
        try{Bukkit.getScheduler().runTask(plugin,()->{
            try{
                if(closed)return;
                Player player=Bukkit.getPlayer(playerId);if(player!=null)selectAim(player,entity);
            }finally{pendingClicks.remove(playerId);}
        });}catch(org.bukkit.plugin.IllegalPluginAccessException disabled){pendingClicks.remove(playerId);}
    }

    /** Clicks high above vanilla entity reach still reach Paper as air clicks/arm swings. */
    @EventHandler(priority=EventPriority.HIGHEST)
    public void click(PlayerInteractEvent event){
        if(event.getHand()!=EquipmentSlot.HAND)return;
        Action action=event.getAction();
        // Only deliberate clicks into the air at the board; mining or using blocks never opens the picker.
        if(action!=Action.LEFT_CLICK_AIR&&action!=Action.RIGHT_CLICK_AIR)return;
        // Air interactions are cancelled by default when vanilla has no use action.
        if(selectAim(event.getPlayer(),null))event.setCancelled(true);
    }
    private boolean selectAim(Player player,Integer entity){
        if(closed||!atlas.allowed(player))return false;
        for(Board board:boards.values()){
            Session session=board.viewers.get(player.getUniqueId());
            if(session==null||player.getWorld()!=board.world||!valid(board)
                    ||entity!=null&&!session.scene.ownsEntity(entity))continue;
            var hit=aim(board,session,player,AIM_RANGE);if(hit==null)continue;
            long now=System.currentTimeMillis();
            if(now-lastSelect.getOrDefault(player.getUniqueId(),0L)>=400){
                lastSelect.put(player.getUniqueId(),now);
                int ax=session.view.atlasX(hit.x()),ay=session.view.atlasY(hit.y());
                if(picker!=null)picker.pick(player,ax,ay);else openMenu.accept(player);
            }
            return true;
        }
        return false;
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void worldUnload(WorldUnloadEvent event){
        for(Board board:List.copyOf(boards.values()))if(board.world==event.getWorld())remove(board);
        if(event.getWorld().getUID().equals(mapWorld)){clearBoards();releaseMaps();}
    }
    @EventHandler public void quit(PlayerQuitEvent event){forget(event.getPlayer().getUniqueId());}
    @EventHandler public void loaded(EntitiesLoadEvent event){for(Entity entity:event.getEntities())removeLegacy(entity);}
    private void removeLegacy(Entity entity){
        if(entity instanceof ItemFrame&&entity.getPersistentDataContainer().has(legacyMarker,PersistentDataType.STRING))entity.remove();
    }
    @EventHandler public void changedWorld(PlayerChangedWorldEvent event){forget(event.getPlayer().getUniqueId());}
    @EventHandler public void respawn(PlayerRespawnEvent event){forget(event.getPlayer().getUniqueId());}
    @EventHandler public void clientLoaded(PlayerClientLoadedWorldEvent event){forget(event.getPlayer().getUniqueId());}
    @EventHandler public void clientChunkUnloaded(PlayerChunkUnloadEvent event){
        Player player=event.getPlayer();int x=event.getChunk().getX(),z=event.getChunk().getZ();
        for(Board board:boards.values()){
            Session session=board.viewers.get(player.getUniqueId());if(session==null)continue;
            for(int col=-1;col<=1;col++)if(((int)Math.floor(session.anchor.getX()+session.facing.z()*col)>>4)==x
                    &&((int)Math.floor(session.anchor.getZ()-session.facing.x()*col)>>4)==z){hide(board,player.getUniqueId());break;}
        }
    }
    private void forget(UUID id){
        for(Board board:boards.values())hide(board,id);
        for(TileRenderer renderer:renderers)if(renderer!=null)renderer.sent.remove(id);
        lastSelect.remove(id);
        retryAfter.remove(id);firstSeen.remove(id);
    }
    @Override public void close(){
        if(closed)return;closed=true;PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
        task.cancel();clearBoards();releaseMaps();lastSelect.clear();retryAfter.clear();pendingClicks.clear();packetEntities=Map.of();
    }
}
