package pl.lokos.core.build;

import com.google.gson.Gson;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.block.Action;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.Messages;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * First-party building tools. Server OP, tick-budgeted XYZ operations,
 * compact schematic storage and a max-30 in-memory undo journal.
 * No tile NBT is read/duplicated; special inventories cannot be overwritten.
 */
public final class BuildTools implements BasicCommand, Listener, AutoCloseable {
    private static final int BATCH=180, PREPARE_BATCH=1024, UNDO_LIMIT=30;
    private static final int UNDO_BLOCK_BUDGET=600_000;
    private final JavaPlugin plugin;
    private final NamespacedKey axeKey;
    private final BuildChunkLeases chunkLeases;
    private final Path schematics;
    private final Gson gson=new Gson();
    private final Map<UUID,Session> sessions=new HashMap<>();
    private volatile boolean closed;
    private record Pos(UUID world,int x,int y,int z){}
    record Change(World world,int x,int y,int z,BlockData before,BlockData after){}
    /** Historical JSON format; imported once, never written again. */
    private record LegacySchematic(int version,int width,int height,int depth,List<String> blocks){}
    private static final class Session {
        Pos first,second;
        boolean hasAxe;
        List<BuildPolicy.Weighted> brush;
        int radius=2;
        final Deque<List<Change>> undo=new ArrayDeque<>();
        Job active;
        boolean preparing;
        BukkitTask preparationTask;
        ChunkWindow preparingChunks;
    }
    /** A bounded chunk window: asynchronous loading/generation, at most eight tickets. */
    private final class ChunkWindow implements AutoCloseable {
        final World world;
        final LinkedHashMap<Long,Chunk> loaded=new LinkedHashMap<>(16,.75f,true);
        java.util.concurrent.CompletableFuture<Chunk> pending;
        long pendingKey,requestedAt;
        ChunkWindow(World world){this.world=world;}
        boolean ready(int x,int z){
            int cx=x>>4,cz=z>>4;
            long key=((long)cx<<32)|(cz&0xffffffffL);
            Chunk cached=loaded.get(key);
            if(cached!=null){
                if(world.isChunkLoaded(cx,cz))return true;
                loaded.remove(key);chunkLeases.release(cached);
            }
            if(pending!=null){
                if(!pending.isDone()){
                    if(System.nanoTime()-requestedAt>60_000_000_000L)
                        throw new IllegalArgumentException("Przekroczono czas ładowania chunka.");
                    return false;
                }
                Chunk chunk=pending.join();pending=null;
                chunkLeases.retain(chunk);loaded.put(pendingKey,chunk);
                while(loaded.size()>8){
                    var oldest=loaded.entrySet().iterator();var entry=oldest.next();
                    chunkLeases.release(entry.getValue());oldest.remove();
                }
                if(loaded.containsKey(key))return true;
            }
            if(world.isChunkLoaded(cx,cz)){
                Chunk chunk=world.getChunkAt(cx,cz);chunkLeases.retain(chunk);loaded.put(key,chunk);
                while(loaded.size()>8){var oldest=loaded.entrySet().iterator();chunkLeases.release(oldest.next().getValue());oldest.remove();}
                return true;
            }
            pendingKey=key;requestedAt=System.nanoTime();
            pending=world.getChunkAtAsync(cx,cz,true);
            return false;
        }
        @Override public void close(){
            // A pending Paper request has no ticket until ready() takes ownership.
            pending=null;
            for(Chunk chunk:loaded.values())try{chunkLeases.release(chunk);}
            catch(RuntimeException failure){plugin.getLogger().warning("Nie zwolniono chunka /buduj: "+failure.getMessage());}
            loaded.clear();
        }
    }
    /** Compact undo journal: 12 bytes per changed voxel plus shared BlockData palette. */
    static final class CompactChanges extends AbstractList<Change> {
        static final int PAGE=16384;
        final World world;final BuildPolicy.Box box;
        final List<int[]> pages=new ArrayList<>();
        final Map<String,Integer> ids=new HashMap<>();
        final List<BlockData> palette=new ArrayList<>();
        int count;
        CompactChanges(World world,BuildPolicy.Box box){this.world=world;this.box=box;}
        int state(BlockData data){
            String key=data.getAsString();Integer id=ids.get(key);
            if(id==null){id=palette.size();ids.put(key,id);palette.add(data.clone());}
            return id;
        }
        @Override public boolean add(Change change){
            if(change.world()!=world)throw new IllegalArgumentException("Zmieniono świat.");
            int page=count/PAGE,offset=count%PAGE*3;
            if(page==pages.size())pages.add(new int[PAGE*3]);
            int[] values=pages.get(page);
            values[offset]=((change.y()-box.minY())*box.depth()+change.z()-box.minZ())*box.width()+change.x()-box.minX();
            values[offset+1]=state(change.before());values[offset+2]=state(change.after());
            count++;return true;
        }
        @Override public int size(){return count;}
        @Override public Change get(int index){
            Objects.checkIndex(index,count);
            int[] values=pages.get(index/PAGE);int offset=index%PAGE*3,position=values[offset];
            return new Change(world,box.minX()+position%box.width(),
                    box.minY()+position/(box.width()*box.depth()),
                    box.minZ()+(position/box.width())%box.depth(),
                    palette.get(values[offset+1]),palette.get(values[offset+2]));
        }
    }
    private static void memoryBudget(int count){
        Runtime runtime=Runtime.getRuntime();
        long available=runtime.maxMemory()-(runtime.totalMemory()-runtime.freeMemory());
        if(available<128L*1024*1024+count*24L)
            throw new IllegalArgumentException("Za mało wolnej pamięci na ten schemat. Zwiększ RAM lub podziel budowlę.");
    }
    private static final class Menu implements InventoryHolder {
        private Inventory inventory;
        private final UUID owner;
        private Menu(UUID owner){this.owner=owner;}
        @Override public Inventory getInventory(){return inventory;}
    }
    private final class Job extends BukkitRunnable {
        final Session session;
        final List<Change> changes;
        final boolean record;
        List<Change> undoneHistory;
        final ChunkWindow chunks;
        int applied;
        final long began=System.nanoTime();
        long notified=began;
        final Player actor;
        int cursor;
        Job(Session session,Player actor,List<Change> changes,boolean record){
            this.session=session;this.changes=changes;this.actor=actor;this.record=record;
            this.chunks=new ChunkWindow(changes.getFirst().world());
        }
        boolean rollingBack,rollbackClean=true;
        int rollbackCursor=-1;
        @Override public void run(){
            if(System.nanoTime()-notified>5_000_000_000L){
                notified=System.nanoTime();
                long done=rollingBack?applied-1-rollbackCursor:cursor;
                long total=rollingBack?applied:changes.size();
                if(actor.isOnline())pl.lokos.core.manager.ActionBarBridge.send(actor,"&#FFE47A"+(rollingBack?"Cofanie":"Budowanie")
                        +": "+done+"/"+total+" • ok. "+BuildProgress.time(BuildProgress.remaining(total,done,notified-began,BATCH)),"build-progress");
            }
            if(rollingBack){
                long tick=System.nanoTime();
                for(int amount=0;amount<BATCH&&rollbackCursor>=0;amount++){
                    if(amount>0&&System.nanoTime()-tick>2_000_000L)break;
                    Change changed=changes.get(rollbackCursor);
                    boolean advanced=false;
                    try{
                        if(!chunks.ready(changed.x(),changed.z()))return;
                        rollbackCursor--;advanced=true;
                        Block block=changed.world().getBlockAt(changed.x(),changed.y(),changed.z());
                        if(block.getBlockData().getAsString().equals(changed.after().getAsString())
                                &&safeToRevertTile(block)){
                            block.setBlockData(changed.before().clone(),false);
                            pl.lokos.core.quests.QuestBlockOrigin.mark(block);}
                        else rollbackClean=false;
                    }catch(RuntimeException failure){
                        // A failed chunk request must not leave a permanently busy session.
                        chunks.pending=null;
                        if(!advanced)rollbackCursor--;
                        if(rollbackClean)plugin.getLogger().severe("Nie można przywrócić bloku budowania: "+failure.getMessage());
                        rollbackClean=false;
                    }
                }
                if(rollbackCursor<0){
                    if(undoneHistory!=null&&rollbackClean){
                        session.undo.addLast(undoneHistory);
                        while(session.undo.size()>UNDO_LIMIT)session.undo.removeFirst();
                    }
                    finish(false,rollbackClean
                            ?"Operacja została anulowana; przywrócono zmienione bloki."
                            :"Niektórych bloków nie udało się przywrócić. Sprawdź log serwera.");
                }
                return;
            }
            // Never continue an operator's edit after logout, world change,
            // permission revocation, or during plugin shutdown. Rollback keeps
            // the original chunk tickets until the restoration completes.
            if(closed||!actor.isOnline()||!canUse(actor)
                    ||actor.getWorld()!=changes.getFirst().world()){
                rollingBack=true;
                rollbackCursor=applied-1;
                plugin.getLogger().warning("Przerwano operację budowania po utracie dostępu/sesji.");
                return;
            }
            try{
                long tick=System.nanoTime();
                for(int amount=0;amount<BATCH&&cursor<changes.size();amount++){
                    if(amount>0&&System.nanoTime()-tick>2_000_000L)break;
                    Change change=changes.get(cursor);
                    if(!chunks.ready(change.x(),change.z()))return;
                    cursor++;
                    Block at=change.world().getBlockAt(change.x(),change.y(),change.z());
                    // A concurrently edited block is not ours to overwrite.
                    if(!at.getBlockData().getAsString().equals(change.before().getAsString()))
                        throw new IllegalStateException("Zmieniono blok w trakcie operacji.");
                    if(at.getState() instanceof TileState
                            &&(record||!safeToRevertTile(at)))
                        throw new IllegalStateException("Obiekt z danymi gracza jest chroniony.");
                    at.setBlockData(change.after().clone(),false);
                    pl.lokos.core.quests.QuestBlockOrigin.mark(at);
                    applied++;
                }
                if(cursor>=changes.size()){
                    if(record&&applied>0){
                        session.undo.addLast(changes);
                        int retained=0;
                        for(List<Change> previous:session.undo)retained+=previous.size();
                        while(session.undo.size()>UNDO_LIMIT
                                ||(retained>UNDO_BLOCK_BUDGET&&session.undo.size()>1)){
                            List<Change> oldest=session.undo.removeFirst();
                            retained-=oldest.size();
                        }
                    }
                    finish(true,"Gotowe: "+applied+" bloków.");
                }
            }catch(RuntimeException failure){
                // Roll back incrementally instead of freezing Paper with
                // hundreds of thousands of immediate block mutations.
                rollingBack=true;
                rollbackCursor=applied-1;
                plugin.getLogger().warning("Narzędzia budowy: operacja anulowana: "
                        +failure.getClass().getSimpleName());
            }
        }
        private void rollback(){
            int failed=0;
            for(int i=applied-1;i>=0;i--){
                Change c=changes.get(i);
                try{
                    Block at=c.world().getBlockAt(c.x(),c.y(),c.z());
                    if(at.getBlockData().getAsString().equals(c.after().getAsString())
                            &&safeToRevertTile(at)){
                        at.setBlockData(c.before().clone(),false);
                        pl.lokos.core.quests.QuestBlockOrigin.mark(at);}
                    else failed++;
                }catch(RuntimeException failure){
                    failed++;
                    plugin.getLogger().warning("Rollback /buduj: "+failure.getClass().getSimpleName());
                }
            }
            if(failed>0)plugin.getLogger().severe(
                    "Nie udało się przywrócić "+failed+" bloków /buduj podczas wyłączania.");
        }
        private void releaseTickets(){chunks.close();}
        private void finish(boolean ok,String text){
            cancel();
            releaseTickets();
            if(session.active==this)session.active=null;
            if(Bukkit.getPlayer(actor.getUniqueId())==null)sessions.remove(actor.getUniqueId(),session);
            if(actor.isOnline()){
                if(ok)Messages.success(actor,text);
                else Messages.error(actor,text);
            }
        }
    }
    public BuildTools(JavaPlugin plugin){
        this.plugin=Objects.requireNonNull(plugin);
        this.chunkLeases=new BuildChunkLeases(plugin);
        this.axeKey=new NamespacedKey(plugin,"build_tool");
        try{
            this.schematics=pl.lokos.core.config.CoreFileLayout.internalDirectory(
                    plugin.getDataFolder().toPath(),"schematy");
        }catch(java.io.IOException failure){
            throw new IllegalStateException("Nie można odczytać zapisanych schematów budowania.",failure);
        }
    }
    @Override public boolean canUse(org.bukkit.command.CommandSender sender){
        // Bukkit OP is an explicit server-level grant: an OP player must not
        // lose access to /buduj merely because their SQL rank is "gracz".
        return sender instanceof Player player && player.isOp();
    }
    private Session session(Player player){
        return sessions.computeIfAbsent(player.getUniqueId(),id->new Session());
    }
    private static Pos pos(Block block){
        return new Pos(block.getWorld().getUID(),block.getX(),block.getY(),block.getZ());
    }
    private BuildPolicy.Box selected(Player actor,Session s){
        return selected(actor,s,BuildPolicy.MAX_BLOCKS);
    }
    private BuildPolicy.Box selected(Player actor,Session s,int limit){
        if(s.first==null||s.second==null)
            throw new IllegalArgumentException("Zaznacz dwa narożniki złotą siekierą.");
        if(!s.first.world().equals(s.second.world())
                ||!s.first.world().equals(actor.getWorld().getUID()))
            throw new IllegalArgumentException("Oba narożniki muszą być w tym samym świecie.");
        return BuildPolicy.box(s.first.x(),s.first.y(),s.first.z(),
                s.second.x(),s.second.y(),s.second.z(),limit);
    }
    private static void safeBlock(Block block){
        if(block.getState() instanceof TileState)
            throw new IllegalArgumentException("Obszar zawiera zabezpieczony blok z danymi.");
    }
    /** Only remove a tile placed by /buduj if nobody has filled/edited it. */
    private static boolean safeToRevertTile(Block block){
        if(!(block.getState() instanceof TileState tile))return true;
        if(!tile.getPersistentDataContainer().isEmpty())return false;
        // Includes chests, hoppers, lecterns, jukeboxes and decorated pots.
        if(tile instanceof org.bukkit.inventory.InventoryHolder holder){
            for(ItemStack stack:holder.getInventory().getContents())
                if(stack!=null&&!stack.getType().isAir())return false;
        }
        if(tile instanceof org.bukkit.block.Sign sign){
            for(org.bukkit.block.sign.Side side:org.bukkit.block.sign.Side.values())
                for(String line:sign.getSide(side).getLines())
                    if(!line.isBlank())return false;
        }
        if(tile instanceof org.bukkit.block.Banner banner
                &&!banner.getPatterns().isEmpty())return false;
        return true;
    }
    private static void safeMaterial(Material material){
        safeSchematicMaterial(material);
        String id=material.name();
        // Fast editing tools are intentionally more restrictive than .schem.
        // Native schematic imports allow containers and decorative block
        // entities, but NEVER restore their NBT or inventory contents.
        if(id.contains("CHEST")||id.contains("SHULKER_BOX")||id.contains("BARREL")
                ||id.contains("HOPPER")||id.contains("FURNACE")||id.contains("DROPPER")
                ||id.contains("DISPENSER")||id.contains("SIGN")||id.contains("LECTERN")
                ||id.contains("BANNER")||id.contains("BEACON")||id.contains("SKULL")
                ||id.contains("PLAYER_HEAD")||id.contains("DECORATED_POT"))
            throw new IllegalArgumentException("Bloki z danymi nie są obsługiwane w schematach.");
    }
    private static void safeSchematicMaterial(Material material){
        String id=material.name();
        if(id.endsWith("COMMAND_BLOCK")||id.contains("STRUCTURE_BLOCK")
                ||id.equals("JIGSAW")||id.equals("END_PORTAL")||id.equals("END_GATEWAY")
                ||id.equals("NETHER_PORTAL")||id.equals("BARRIER")
                ||id.equals("BEDROCK")||id.equals("SPAWNER")
                ||id.equals("REINFORCED_DEEPSLATE"))
            throw new IllegalArgumentException(
                    "Schemat zawiera blok wymagający ręcznej edycji: "+id);
    }
    private List<Change> areaChanges(World world,BuildPolicy.Box box,
                                      java.util.function.Function<Block,BlockData> target){
        List<Change> changes=new ArrayList<>();
        for(int x=box.minX();x<=box.maxX();x++)
            for(int y=box.minY();y<=box.maxY();y++)
                for(int z=box.minZ();z<=box.maxZ();z++){
                    if(y<world.getMinHeight()||y>=world.getMaxHeight()
                            ||!world.isChunkLoaded(x>>4,z>>4))
                        throw new IllegalArgumentException(
                                "Cały obszar musi znajdować się w załadowanych chunkach.");
                    Block at=world.getBlockAt(x,y,z);safeBlock(at);
                    BlockData before=at.getBlockData().clone(),after=target.apply(at);
                    safeMaterial(after.getMaterial());
                    if(!before.getAsString().equals(after.getAsString()))
                        changes.add(new Change(world,x,y,z,before,after));
                }
        return changes;
    }
    private void begin(Player actor,Session session,List<Change> changes,boolean record){
        begin(actor,session,changes,record,BuildPolicy.MAX_BLOCKS);
    }
    private void begin(Player actor,Session session,List<Change> changes,boolean record,int limit){
        if(session.active!=null||session.preparing)
            throw new IllegalArgumentException("Zaczekaj na zakończenie obecnej operacji.");
        if(!actor.isOnline()||!canUse(actor))
            throw new IllegalArgumentException("Nie można rozpocząć operacji bez aktywnej sesji OP.");
        if(changes.isEmpty()){notice(actor,"Nie ma bloków do zmiany.");return;}
        if(changes.size()>limit)
            throw new IllegalArgumentException("Przekroczono limit "+limit+" bloków.");
        // Every caller hands over a private list which is not modified after
        // begin(). Avoid a full half-million-element defensive copy in one tick.
        Job job=new Job(session,actor,changes,record);
        try{
            // Preflight has already checked world and chunks. Tickets are
            // acquired by Job.run() just before each affected chunk is edited.
            session.active=job;
            job.runTaskTimer(plugin,1L,1L);
            notice(actor,"Rozpoczęto zmianę "+changes.size()+" bloków. Szacowany czas: "
                    +BuildProgress.time(BuildProgress.seconds(changes.size(),BATCH))+" przy 20 TPS; ładowanie chunków może go wydłużyć.");
        }catch(RuntimeException failure){
            if(session.active==job)session.active=null;
            job.releaseTickets();
            throw failure;
        }
    }
    /** The same chat palette and feedback sounds as other Core commands. */
    private static void notice(Player player,String text){Messages.info(player,text);}
    private static void success(Player player,String text){Messages.success(player,text);}
    private static void error(Player player,String text){Messages.error(player,text);}
    private static void beginBusy(Session session){
        if(session.active!=null||session.preparing)
            throw new IllegalArgumentException("Zaczekaj na zakończenie obecnej operacji.");
        session.preparing=true;
    }
    @EventHandler public void quit(org.bukkit.event.player.PlayerQuitEvent event){
        UUID id=event.getPlayer().getUniqueId();Session s=sessions.get(id);
        if(s==null)return;
        s.brush=null;
        if(s.preparationTask!=null)s.preparationTask.cancel();
        s.preparationTask=null;s.preparing=false;
        if(s.preparingChunks!=null){s.preparingChunks.close();s.preparingChunks=null;}
        // An active mutation must first roll back; finish() then releases its history.
        if(s.active==null)sessions.remove(id);
    }
    private void onMain(Runnable callback){
        if(closed||!plugin.isEnabled())return;
        try{Bukkit.getScheduler().runTask(plugin,callback);}
        catch(org.bukkit.plugin.IllegalPluginAccessException stopping){
            plugin.getLogger().fine("Wynik /buduj pominięty podczas zatrzymywania serwera.");
        }
    }
    private ItemStack axe(){
        ItemStack axe=new ItemStack(Material.GOLDEN_AXE);
        ItemMeta meta=axe.getItemMeta();
        meta.displayName(Colors.color(GuiTheme.itemTitle("Złota siekiera budowniczego")));
        meta.lore(GuiTheme.lore("LPM: pierwszy narożnik XYZ",
                "PPM: drugi narożnik XYZ",
                "/buduj — panel narzędzi"));
        meta.getPersistentDataContainer().set(axeKey,PersistentDataType.BYTE,(byte)1);
        axe.setItemMeta(meta);
        return axe;
    }
    private void giveAxe(Player p,Session s){
        if(p.getInventory().firstEmpty()<0)
            throw new IllegalArgumentException("Zwolnij miejsce w ekwipunku.");
        p.getInventory().addItem(axe());
        s.hasAxe=true;
        success(p,"Otrzymano złotą siekierę. Zaznacz narożniki XYZ.");
    }
    private boolean isTool(ItemStack item){
        return item!=null&&item.getType()==Material.GOLDEN_AXE
                &&item.hasItemMeta()&&item.getItemMeta().getPersistentDataContainer()
                    .has(axeKey,PersistentDataType.BYTE);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)
    public void onAxe(PlayerInteractEvent event){
        if(!isTool(event.getItem())||!canUse(event.getPlayer())
                ||event.getHand()!=EquipmentSlot.HAND)return;
        Action action=event.getAction();
        if(action!=Action.LEFT_CLICK_BLOCK&&action!=Action.RIGHT_CLICK_BLOCK&&action!=Action.LEFT_CLICK_AIR)return;
        event.setCancelled(true);
        Player player=event.getPlayer();
        Session s=session(player);
        if(action==Action.LEFT_CLICK_BLOCK||action==Action.LEFT_CLICK_AIR){
            if(s.brush!=null){s.brush=null;notice(player,"Pędzel wyłączony. Zaznaczanie regionu: LPM / PPM.");}
            if(action==Action.LEFT_CLICK_AIR)return;
        }
        if(s.active!=null||s.preparing){error(player,"Zaczekaj na zakończenie obecnej operacji.");return;}
        if(event.getClickedBlock()==null)return;
        if(action==Action.RIGHT_CLICK_BLOCK&&s.brush!=null){
            paint(player,s,event.getClickedBlock());
            return;
        }
        Pos pos=pos(event.getClickedBlock());
        if(action==Action.LEFT_CLICK_BLOCK)s.first=pos;
        else s.second=pos;
        notice(player,(action==Action.LEFT_CLICK_BLOCK?"Punkt 1":"Punkt 2")
                +": "+pos.x()+", "+pos.y()+", "+pos.z()+".");
    }
    private void paint(Player player,Session s,Block target){
        World world=target.getWorld();
        int cx=target.getX(),cy=target.getY(),cz=target.getZ(),radius=s.radius;
        List<Change> work=new ArrayList<>();
        try{
            for(int x=cx-radius;x<=cx+radius;x++)
                for(int y=cy-radius;y<=cy+radius;y++)
                    for(int z=cz-radius;z<=cz+radius;z++){
                        int dx=x-cx,dy=y-cy,dz=z-cz;
                        if(dx*dx+dy*dy+dz*dz>radius*radius)continue;
                        if(y<world.getMinHeight()||y>=world.getMaxHeight()
                                ||!world.isChunkLoaded(x>>4,z>>4))
                            throw new IllegalArgumentException("Obszar pędzla nie jest załadowany.");
                        Block block=world.getBlockAt(x,y,z);
                        if(!block.getType().isSolid())continue;
                        safeBlock(block);
                        Material choice=BuildPolicy.choose(s.brush,
                                java.util.concurrent.ThreadLocalRandom.current().nextInt(100));
                        safeMaterial(choice);
                        BlockData before=block.getBlockData().clone(),after=choice.createBlockData();
                        if(!before.getAsString().equals(after.getAsString()))
                            work.add(new Change(world,x,y,z,before,after));
                    }
            begin(player,s,work,true);
        }catch(IllegalArgumentException invalid){error(player,invalid.getMessage());}
    }
    private void replace(Player player,Session s,String raw){
        s.brush=null;
        Material mat=BuildPolicy.block(raw);safeMaterial(mat);
        BuildPolicy.Box box=selected(player,s);
        List<Change> changes=areaChanges(player.getWorld(),box,
                b->mat.createBlockData());
        begin(player,s,changes,true);
    }
    private static String schematicName(String raw){
        String name=raw==null?"":raw.toLowerCase(Locale.ROOT);
        if(name.endsWith(".schem"))name=name.substring(0,name.length()-6);
        return BuildPolicy.name(name);
    }
    private Path file(String raw){
        return schematics.resolve(schematicName(raw)+".schem");
    }
    private Path legacyFile(String raw){
        return schematics.resolve(schematicName(raw)+".json");
    }
    /** Atomic .schem write; never replace an existing template, even an old JSON. */
    private void writeSchematic(Path dest,byte[] bytes) throws IOException {
        Files.createDirectories(schematics);
        if(Files.exists(dest,LinkOption.NOFOLLOW_LINKS))
            throw new IllegalArgumentException("Ten schemat już istnieje.");
        Path temporary=Files.createTempFile(schematics,".schem-", ".tmp");
        try{
            Files.write(temporary,bytes);
            Files.move(temporary,dest); // NO REPLACE_EXISTING: protect against concurrent saves
        }finally{Files.deleteIfExists(temporary);}
    }
    /** Collect world blocks incrementally on Paper, compress and persist off-thread. */
    private void save(Player actor,Session s,String name){
        BuildPolicy.Box box=selected(actor,s,BuildPolicy.MAX_SCHEMATIC_BLOCKS);
        Path destination=file(name);
        if(Files.exists(destination,LinkOption.NOFOLLOW_LINKS))
            throw new IllegalArgumentException("Schemat o tej nazwie już istnieje.");
        if(Files.exists(legacyFile(name),LinkOption.NOFOLLOW_LINKS))
            throw new IllegalArgumentException("Istnieje starszy JSON o tej nazwie. Najpierw go wczytaj, aby utworzyć .schem.");
        World world=actor.getWorld();
        memoryBudget(box.size());
        beginBusy(s);
        PaletteBlocks.Builder states=new PaletteBlocks.Builder(box.size());
        ChunkWindow chunks=new ChunkWindow(world);s.preparingChunks=chunks;
        BukkitRunnable collect=new BukkitRunnable(){
            int cursor;
            int strippedTiles;
            final long began=System.nanoTime();long notified=began;
            @Override public void run(){
                if(closed||!actor.isOnline()||actor.getWorld()!=world||!canUse(actor)){
                    cancel();s.preparationTask=null;s.preparing=false;
                    if(s.preparingChunks!=null){s.preparingChunks.close();s.preparingChunks=null;}
                    return;
                }
                try{
                    if(System.nanoTime()-notified>5_000_000_000L){
                        notified=System.nanoTime();pl.lokos.core.manager.ActionBarBridge.send(actor,"&#FFE47AZapis schematu: "+cursor+"/"+box.size()
                                +" • ok. "+BuildProgress.time(BuildProgress.remaining(box.size(),cursor,notified-began,PREPARE_BATCH)),"build-progress");
                    }
                    int width=box.width(),depth=box.depth();
                    long tick=System.nanoTime();
                    for(int step=0;step<PREPARE_BATCH&&cursor<box.size();step++,cursor++){
                        if(step>0&&System.nanoTime()-tick>2_000_000L)break;
                        int x=box.minX()+cursor%width;
                        int z=box.minZ()+(cursor/width)%depth;
                        int y=box.minY()+cursor/(width*depth);
                        if(y<world.getMinHeight()||y>=world.getMaxHeight())
                            throw new IllegalArgumentException("Schemat wykracza poza wysokość świata.");
                        if(!chunks.ready(x,z))return;
                        Block block=world.getBlockAt(x,y,z);
                        // Export only the structural BlockData. Sign text,
                        // inventories and all arbitrary NBT are deliberately
                        // NOT copied from the world into this .schem.
                        safeSchematicMaterial(block.getType());
                        if(block.getState() instanceof TileState)strippedTiles++;
                        states.add(block.getBlockData().getAsString());
                    }
                    if(cursor<box.size())return;
                    cancel();s.preparationTask=null;
                    var snapshot=new SpongeSchematicCodec.Schematic(
                            box.width(),box.height(),box.depth(),states.build());
                    chunks.close();s.preparingChunks=null;
                    int dataVersion=Bukkit.getUnsafe().getDataVersion();
                    Bukkit.getScheduler().runTaskAsynchronously(plugin,()->{
                        String failure=null;
                        try{writeSchematic(destination,SpongeSchematicCodec.write(snapshot,dataVersion));}
                        catch(IOException|RuntimeException problem){
                            plugin.getLogger().warning("Błąd zapisu schematu: "+problem.getMessage());
                            failure="Nie można zapisać schematu .schem. Sprawdź log serwera.";
                        }
                        String errorText=failure;
                        onMain(()->{
                            s.preparing=false;
                            if(actor.isOnline()){
                                if(errorText==null){
                                    success(actor,"Zapisano "+schematicName(name)+".schem ("+box.size()+" bloków).");
                                    if(strippedTiles>0)
                                        notice(actor,"Pominięto dane NBT "+strippedTiles
                                                +" bloków specjalnych (np. ekwipunek i tekst tabliczek).");
                                }else error(actor,errorText);
                            }
                        });
                    });
                }catch(RuntimeException failure){
                    cancel();s.preparationTask=null;s.preparing=false;
                    if(s.preparingChunks!=null){s.preparingChunks.close();s.preparingChunks=null;}
                    error(actor,failure instanceof IllegalArgumentException
                            ?failure.getMessage():"Nie można przygotować schematu do zapisu.");
                    if(!(failure instanceof IllegalArgumentException))
                        plugin.getLogger().warning("Błąd przygotowania schematu: "+failure);
                }
            }
        };
        try{
            s.preparationTask=collect.runTaskTimer(plugin,1L,1L);
            notice(actor,"Przygotowuję schemat "+box.width()+"×"+box.height()+"×"+box.depth()+" do zapisu. Szacowany czas odczytu: "
                    +BuildProgress.time(BuildProgress.seconds(box.size(),PREPARE_BATCH))+" + zapis pliku i ładowanie chunków.");
        }catch(RuntimeException failure){s.preparing=false;throw failure;}
    }
    /**
     * Read old JSON and encode it on the scheduler's async worker.
     * No Bukkit World or BlockData API is accessed here. The later paste
     * validation still rejects unsupported tile entities and invalid states.
     */
    private record LegacyFile(Path path,boolean migrated){}
    private LegacyFile migrateLegacyIfNeeded(String raw,int dataVersion) throws IOException {
        Path destination=file(raw);
        if(Files.isRegularFile(destination,LinkOption.NOFOLLOW_LINKS))
            return new LegacyFile(destination,false);
        if(Files.exists(destination,LinkOption.NOFOLLOW_LINKS))
            throw new IllegalArgumentException("Plik schematu nie jest zwykłym plikiem.");
        Path old=legacyFile(raw);
        if(!Files.isRegularFile(old,LinkOption.NOFOLLOW_LINKS))
            return new LegacyFile(destination,false);
        if(Files.size(old)>2_000_000)
            throw new IllegalArgumentException("Stary schemat JSON jest za duży.");
        try{
            LegacySchematic legacy=gson.fromJson(Files.readString(old,StandardCharsets.UTF_8),
                    LegacySchematic.class);
            if(legacy==null||legacy.version()!=1)
                throw new IllegalArgumentException("Nieprawidłowy starszy schemat JSON.");
            var decoded=new SpongeSchematicCodec.Schematic(
                    legacy.width(),legacy.height(),legacy.depth(),legacy.blocks());
            writeSchematic(destination,SpongeSchematicCodec.write(decoded,dataVersion));
            return new LegacyFile(destination,true);
        }catch(com.google.gson.JsonParseException | NullPointerException invalid){
            throw new IllegalArgumentException("Uszkodzony starszy schemat JSON.",invalid);
        }
    }
    /** Decode and migrate large files off-thread, validate real blocks on the main thread. */
    private void load(Player actor,Session s,String raw){
        String normalized=schematicName(raw);
        World targetWorld=actor.getWorld();
        // The crosshair is resolved NOW, not after asynchronous file decoding:
        // moving during the load cannot accidentally move the structure.
        Block aimed=actor.getTargetBlockExact(128,FluidCollisionMode.NEVER);
        if(aimed==null||aimed.getWorld()!=targetWorld)
            throw new IllegalArgumentException(
                    "Spójrz na blok w odległości do 128 bloków, aby wskazać podstawę budowli.");
        Location target=aimed.getLocation();
        int dataVersion=Bukkit.getUnsafe().getDataVersion();
        beginBusy(s);
        try{
            Bukkit.getScheduler().runTaskAsynchronously(plugin,()->{
                SpongeSchematicCodec.Schematic result=null;
                String problem=null;
                boolean migrated=false;
                try{
                    LegacyFile source=migrateLegacyIfNeeded(normalized,dataVersion);
                    Path path=source.path();
                    if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))
                        throw new IllegalArgumentException("Nie znaleziono schematu "+normalized+".schem.");
                    if(Files.size(path)>SpongeSchematicCodec.MAX_COMPRESSED_BYTES)
                        throw new IllegalArgumentException("Plik .schem jest za duży.");
                    result=SpongeSchematicCodec.read(Files.readAllBytes(path));
                    migrated=source.migrated();
                }catch(IllegalArgumentException failure){
                    problem=failure.getMessage();
                }catch(IOException failure){
                    plugin.getLogger().warning("Błąd odczytu .schem: "+failure.getMessage());
                    problem=failure.getMessage()!=null&&failure.getMessage().startsWith("Schemat ma ")
                            ?failure.getMessage()
                            :"Nie można odczytać schematu .schem. Szczegóły w logu.";
                }catch(RuntimeException failure){
                    plugin.getLogger().warning("Błąd przetwarzania .schem: "+failure);
                    problem="Nie można przetworzyć pliku schematu.";
                }
                SpongeSchematicCodec.Schematic ready=result;
                String message=problem;
                boolean imported=migrated;
                onMain(()->{
                    if(!s.preparing)return;
                    if(!actor.isOnline()||actor.getWorld()!=targetWorld||!canUse(actor)){
                        s.preparing=false;
                        if(actor.isOnline())error(actor,"Wczytywanie anulowano: zmiana świata lub brak uprawnień.");
                        return;
                    }
                    if(message!=null){
                        s.preparing=false;
                        error(actor,message);
                        return;
                    }
                    try{
                        if(imported)notice(actor,"Stary plik JSON przekształcono do .schem; oryginał zachowano.");
                        if(ready.skippedBlockEntities()>0||ready.skippedEntities()>0)
                            notice(actor,"Schemat: "+ready.skippedBlockEntities()
                                    +" bloków NBT i "+ready.skippedEntities()
                                    +" encji — zostaną wklejone same bloki, bez ekwipunku, tekstów i mobów.");
                        preparePaste(actor,s,targetWorld,target,ready);
                    }catch(RuntimeException failure){
                        s.preparing=false;
                        error(actor,failure instanceof IllegalArgumentException
                                ?failure.getMessage():"Nie udało się przygotować wklejania.");
                        if(!(failure instanceof IllegalArgumentException))
                            plugin.getLogger().warning("Błąd wklejania .schem: "+failure);
                    }
                });
            });
            notice(actor,"Blok pod podstawą schematu: "+target.getBlockX()+", "+target.getBlockY()
                    +", "+target.getBlockZ()+". Sprawdzam obszar przed wklejeniem.");
        }catch(RuntimeException failure){s.preparing=false;throw failure;}
    }
    private void preparePaste(Player actor,Session s,World world,Location target,
                              SpongeSchematicCodec.Schematic saved){
        // Capture aim once: horizontal center, bottom above the aimed surface.
        // Sponge clipboard offsets never bury or move this explicit anchor.
        SchematicPlacement.Bounds bounds=SchematicPlacement.onSurface(
                saved.width(),saved.height(),saved.length(),
                target.getBlockX(),target.getBlockY(),target.getBlockZ());
        BuildPolicy.Box box=BuildPolicy.box(
                bounds.minX(),bounds.minY(),bounds.minZ(),
                bounds.maxX(),bounds.maxY(),bounds.maxZ(),
                BuildPolicy.MAX_SCHEMATIC_BLOCKS);
        int x=box.minX(),y=box.minY(),z=box.minZ();
        if(box.minY()<world.getMinHeight()||box.maxY()>=world.getMaxHeight())
            throw new IllegalArgumentException("Schemat wykracza poza wysokość świata.");
        memoryBudget(saved.blocks().size());
        List<Change> changes=new CompactChanges(world,box);
        ChunkWindow chunks=new ChunkWindow(world);s.preparingChunks=chunks;
        Map<String,BlockData> palette=new HashMap<>();
        BukkitRunnable prepare=new BukkitRunnable(){
            int cursor;
            final long began=System.nanoTime();long notified=began;
            @Override public void run(){
                if(closed||!actor.isOnline()||actor.getWorld()!=world||!canUse(actor)){
                    cancel();s.preparationTask=null;s.preparing=false;
                    if(s.preparingChunks!=null){s.preparingChunks.close();s.preparingChunks=null;}
                    return;
                }
                try{
                    if(System.nanoTime()-notified>5_000_000_000L){
                        notified=System.nanoTime();pl.lokos.core.manager.ActionBarBridge.send(actor,"&#FFE47ASprawdzanie schematu: "+cursor+"/"+saved.blocks().size()
                                +" • ok. "+BuildProgress.time(BuildProgress.remaining(saved.blocks().size(),cursor,notified-began,PREPARE_BATCH)),"build-progress");
                    }
                    int width=saved.width(),depth=saved.length(),size=saved.blocks().size();
                    long tick=System.nanoTime();
                    for(int step=0;step<PREPARE_BATCH&&cursor<size;step++,cursor++){
                        if(step>0&&System.nanoTime()-tick>2_000_000L)break;
                        int xx=x+cursor%width;
                        int zz=z+(cursor/width)%depth;
                        int yy=y+cursor/(width*depth);
                        if(!chunks.ready(xx,zz))return;
                        String rawState=saved.blocks().get(cursor);
                        BlockData after=palette.get(rawState);
                        if(after==null){
                            after=Bukkit.createBlockData(rawState);
                            safeSchematicMaterial(after.getMaterial());
                            palette.put(rawState,after);
                        }
                        Block block=world.getBlockAt(xx,yy,zz);
                        BlockData before=block.getBlockData().clone();
                        if(!before.getAsString().equals(after.getAsString())){
                            // Never replace an existing container, sign or
                            // other TileState: it may contain real player data.
                            safeBlock(block);
                            changes.add(new Change(world,xx,yy,zz,before,after));
                        }
                    }
                    if(cursor<size)return;
                    cancel();s.preparationTask=null;s.preparing=false;
                    if(s.preparingChunks!=null){s.preparingChunks.close();s.preparingChunks=null;}
                    begin(actor,s,changes,true,BuildPolicy.MAX_SCHEMATIC_BLOCKS);
                }catch(RuntimeException failure){
                    cancel();s.preparationTask=null;s.preparing=false;
                    if(s.preparingChunks!=null){s.preparingChunks.close();s.preparingChunks=null;}
                    error(actor,failure instanceof IllegalArgumentException
                            ?failure.getMessage():"Nie można wkleić tego schematu.");
                    if(!(failure instanceof IllegalArgumentException))
                        plugin.getLogger().warning("Błąd przygotowania .schem: "+failure);
                }
            }
        };
        s.preparationTask=prepare.runTaskTimer(plugin,1L,1L);
        notice(actor,"Przygotowuję strukturę "+box.width()+"×"+box.height()+"×"+box.depth()
                +" na wskazanym bloku. Szacowany czas sprawdzenia i budowy: "
                +BuildProgress.time(BuildProgress.seconds(box.size(),PREPARE_BATCH)+BuildProgress.seconds(box.size(),BATCH))
                +" przy 20 TPS; postęp budowania pojawi się nad paskiem przedmiotów.");
    }
    private void undo(Player actor,Session s){
        if(s.active!=null||s.preparing)throw new IllegalArgumentException("Poczekaj na koniec operacji.");
        List<Change> earlier=s.undo.pollLast();
        if(earlier==null){notice(actor,"Brak zmian do cofnięcia.");return;}
        List<Change> back=new AbstractList<>(){
            @Override public int size(){return earlier.size();}
            @Override public Change get(int index){
                Change c=earlier.get(size()-1-Objects.checkIndex(index,size()));
                return new Change(c.world(),c.x(),c.y(),c.z(),c.after(),c.before());
            }
        };
        try{
            begin(actor,s,back,false,BuildPolicy.MAX_SCHEMATIC_BLOCKS);
            if(s.active!=null)s.active.undoneHistory=earlier;
        }catch(RuntimeException failure){s.undo.addLast(earlier);throw failure;}
    }
    private void menu(Player player,Session s){
        Menu holder=new Menu(player.getUniqueId());
        Inventory inv=Bukkit.createInventory(holder,27,
                Colors.guiTitle(GuiTheme.title("NARZĘDZIA BUDOWANIA")));
        holder.inventory=inv;
        GuiTheme.frame(inv);
        inv.setItem(10,GuiTheme.action(Material.GOLDEN_AXE,"Zaznaczanie terenu",
                "LPM: pierwszy narożnik, PPM: drugi narożnik.",
                "Złota siekiera zaznacza obszar XYZ."));
        inv.setItem(12,GuiTheme.action(Material.CLOCK,"Cofnij zmianę",
                "Można cofnąć ostatnie ukończone zmiany.",
                "Najstarsze operacje są usuwane po osiągnięciu limitu."));
        inv.setItem(14,GuiTheme.action(Material.GRASS_BLOCK,"Mieszanie bloków",
                "/buduj mieszaj 3 20%trawa,80%piasek",
                "Kliknij, by poznać sposób użycia."));
        inv.setItem(16,GuiTheme.action(Material.BOOK,"Schematy .schem",
                "/buduj zapisz <nazwa>",
                "/buduj zaladuj <nazwa>",
                "Podstawa pojawi się nad wskazanym blokiem.",
                "Duże schematy wczytują się etapami."));
        inv.setItem(22,GuiTheme.action(Material.BARRIER,"Zamknij",
                "Kliknij, aby zamknąć."));
        player.openInventory(inv);
    }
    @EventHandler public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Menu h))return;
        e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!p.getUniqueId().equals(h.owner)
                ||!canUse(p)||e.getClickedInventory()!=e.getView().getTopInventory())return;
        if(e.getClick()!=org.bukkit.event.inventory.ClickType.LEFT)return;
        if(e.getRawSlot()==22){p.closeInventory();return;}
        if(e.getRawSlot()!=10&&e.getRawSlot()!=12
                &&e.getRawSlot()!=14&&e.getRawSlot()!=16)return;
        p.closeInventory();
        Session s=session(p);
        try{
            switch(e.getRawSlot()){
                case 10 -> {
                    if(s.active!=null||s.preparing)
                        throw new IllegalArgumentException("Zaczekaj na zakończenie operacji.");
                    s.brush=null;
                    if(!s.hasAxe)giveAxe(p,s);
                    else notice(p,"Tryb zaznaczania XYZ jest aktywny.");
                }
                case 12 -> undo(p,s);
                case 14 -> {
                    Messages.title(p,"MIESZANIE BLOKÓW");
                    Messages.helpLine(p,"/buduj mieszaj 3 20%trawa,80%piasek");
                    Messages.hint(p,"Po ustawieniu pędzla kliknij PPM złotą siekierą.");
                }
                case 16 -> {
                    Messages.title(p,"SCHEMATY");
                    Messages.helpLine(p,"/buduj zapisz <nazwa>");
                    Messages.helpLine(p,"/buduj zaladuj <nazwa>");
                    Messages.hint(p,"Spójrz na blok pod podstawą budowli; środek X/Z będzie nad nim.");
                }
                default -> {}
            }
        }catch(IllegalArgumentException invalid){error(p,invalid.getMessage());}
    }
    @EventHandler public void drag(InventoryDragEvent e){
        if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);
    }
    @Override public void execute(CommandSourceStack stack,String[] args){
        if(!(stack.getSender() instanceof Player actor)||!canUse(actor))return;
        if(closed)return;
        Session s=session(actor);
        try{
            if(args.length==0){
                if(!s.hasAxe)giveAxe(actor,s);
                else menu(actor,s);
                return;
            }
            String command=args[0].toLowerCase(Locale.ROOT);
            switch(command){
                case "siekiera" -> giveAxe(actor,s);
                case "zaznacz" -> {s.brush=null;notice(actor,"Tryb zaznaczenia XYZ aktywny.");}
                case "zamien", "zmien", "zmień" -> {
                    if(args.length!=2){Messages.usage(actor,"/buduj zamien <blok>");return;}
                    replace(actor,s,args[1]);
                }
                case "mieszaj" -> {
                    if(args.length!=3){
                        Messages.usage(actor,"/buduj mieszaj <promień 1-5> <20%trawa,80%piasek>");
                        return;
                    }
                    int radius;
                    try{radius=Integer.parseInt(args[1]);}
                    catch(NumberFormatException bad){throw new IllegalArgumentException("Promień: 1–5.");}
                    if(radius<1||radius>BuildPolicy.MAX_BRUSH_RADIUS)
                        throw new IllegalArgumentException("Promień: 1–5.");
                    List<BuildPolicy.Weighted> mix=BuildPolicy.mix(args[2]);
                    s.brush=mix;s.radius=radius;
                    notice(actor,"Pędzel włączony. PPM złotą siekierą na blok, aby mieszać.");
                }
                case "cofnij" -> undo(actor,s);
                case "zapisz" -> {
                    if(args.length!=2){Messages.usage(actor,"/buduj zapisz <nazwa>");return;}
                    save(actor,s,args[1]);
                }
                case "zaladuj" -> {
                    if(args.length!=2){Messages.usage(actor,"/buduj zaladuj <nazwa>");return;}
                    load(actor,s,args[1]);
                }
                default -> {
                    Messages.title(actor,"NARZĘDZIA BUDOWANIA");
                    Messages.helpLine(actor,"/buduj siekiera • Odbierz narzędzie");
                    Messages.helpLine(actor,"/buduj zamien <blok> • Zamień zaznaczony obszar");
                    Messages.helpLine(actor,"/buduj mieszaj <promień> <wzór> • Włącz pędzel");
                    Messages.helpLine(actor,"/buduj cofnij • Cofnij ostatnią zmianę");
                    Messages.helpLine(actor,"/buduj zapisz <nazwa> • Zapisz .schem");
                    Messages.helpLine(actor,"/buduj zaladuj <nazwa> • Podstawa .schem nad wskazanym blokiem");
                }
            }
        }catch(IllegalArgumentException invalid){error(actor,invalid.getMessage());}
    }
    @Override public Collection<String> suggest(CommandSourceStack stack,String[] args){
        if(!canUse(stack.getSender())||args.length==0)return List.of();
        List<String> options=new ArrayList<>();
        if(args.length==1)options.addAll(List.of("siekiera","zaznacz","zamien","zmien",
                "mieszaj","cofnij","zapisz","zaladuj"));
        else if(args.length==2&&List.of("zamien","zmien","zmień").contains(args[0].toLowerCase(Locale.ROOT))){
            options.addAll(List.of("AIR","POWIETRZE","0","GRASS_BLOCK","STONE",
                    "DIRT","SAND","GRAVEL","CLAY"));
        }else if(args.length==2&&args[0].equalsIgnoreCase("mieszaj")){
            options.addAll(List.of("1","2","3","4","5"));
        }else if(args.length==3&&args[0].equalsIgnoreCase("mieszaj")){
            options.add("20%trawa,20%zwir,20%glina,40%piasek");
        }else if(args.length==2&&args[0].equalsIgnoreCase("zaladuj")
                &&stack.getSender() instanceof Player){
            try{
                if(Files.isDirectory(schematics))
                    try(var stream=Files.list(schematics)){
                        stream.filter(path->path.getFileName().toString().endsWith(".schem")
                                ||path.getFileName().toString().endsWith(".json"))
                                .limit(100).forEach(path->options.add(
                                        path.getFileName().toString().replaceFirst("\\.(schem|json)$","")));
                    }
            }catch(IOException ignored){}
        }
        String prefix=args[args.length-1].toLowerCase(Locale.ROOT);
        return options.stream().distinct()
                .filter(x->x.toLowerCase(Locale.ROOT).startsWith(prefix))
                .limit(50).toList();
    }
    @Override public void close(){
        closed=true;
        for(Session s:sessions.values()){
            if(s.preparationTask!=null)s.preparationTask.cancel();
            s.preparationTask=null;
            if(s.preparingChunks!=null){s.preparingChunks.close();s.preparingChunks=null;}
            s.preparing=false;
        }
        for(Session s:sessions.values())if(s.active!=null){
            Job job=s.active;
            try{
                job.cancel();
                job.rollback();
            }finally{
                job.releaseTickets();
                s.active=null;
            }
        }
        sessions.clear();
    }
}
