package pl.lokos.core.production;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.items.SpecialItemService;
import pl.lokos.core.market.MarketCategory;
import pl.lokos.core.market.MarketItemCodec;
import pl.lokos.core.market.MarketService;
import pl.lokos.core.plots.PlotRight;
import pl.lokos.core.plots.PlotsManager;

public final class RawStoneService implements Listener,AutoCloseable,PlotsManager.RawStoneUpgrades {
    private static final NamespacedKey ID=new NamespacedKey("core","rawstone_id");
    private static final NamespacedKey ORIGIN=new NamespacedKey("core","rawstone_cycle");
    private static final NamespacedKey HANDOFF=new NamespacedKey("core","rawstone_handoff");
    private record Pos(UUID world,int x,int y,int z) {}
    private record Device(UUID id,UUID holder,String plot,String owner,Pos pos,int tier,RawStoneModule module) {
        Device withTier(int value){return new Device(id,holder,plot,owner,pos,value,module);}
        Device withModule(RawStoneModule value){return new Device(id,holder,plot,owner,pos,tier,value);}
    }
    private record Progress(long blocks,boolean bonus,boolean newReceipt) {}
    private final Map<Pos,Device> devices=new HashMap<>();
    private final Map<Pos,Long> deadlines=new HashMap<>();
    private final DeviceHolograms holograms;
    private DeviceModels models;
    DeviceHolograms holograms(){return holograms;}
    /** Placed machines shown as 3D models; without it they look like barrels. */
    public void models(DeviceModels value){models=value;}
    DeviceModels models(){return models;}
    private final Map<Pos,Long> hologramFrames=new HashMap<>();
    private final ArrayDeque<Pos> queue=new ArrayDeque<>();
    private final Set<Pos> busy=new HashSet<>();
    private final Set<UUID> upgrading=new HashSet<>();
    private final JavaPlugin plugin;
    private final DatabaseExecutor database;
    private final PlotsManager plots;
    private final SpecialItemService items;
    private final MarketService market;
    private final EconomyManager economy;
    private final Predicate<Player> active;
    private boolean ready,closed;
    private int retirementTick;
    private java.util.function.ObjLongConsumer<Player> mined=(player,total)->{};
    public void onMined(java.util.function.ObjLongConsumer<Player> listener){mined=listener;}

    public RawStoneService(JavaPlugin plugin,DatabaseExecutor database,PlotsManager plots,
                           SpecialItemService items,MarketService market,EconomyManager economy,Predicate<Player> active){
        this.plugin=plugin;this.database=database;this.plots=plots;this.items=items;this.market=market;this.economy=economy;this.active=active;
        holograms=new DeviceHolograms(plugin);
        plots.ready().thenRun(()->main(plots::retireRawStoneFragments));
        database.query("rawstone_load",sql->{
            var results=new java.util.LinkedHashMap<Device,Power>();
            try(var read=sql.prepareStatement("SELECT device_id,holder_uuid,plot_id,owner_uuid,world_uuid,block_x,block_y,block_z,tier,fuel,cycles,module,tray FROM core_rawstone_devices WHERE world_uuid<>''");
                var rows=read.executeQuery()){
                while(rows.next())results.put(new Device(UUID.fromString(rows.getString(1)),UUID.fromString(rows.getString(2)),
                        rows.getString(3),rows.getString(4),new Pos(UUID.fromString(rows.getString(5)),rows.getInt(6),rows.getInt(7),rows.getInt(8)),rows.getInt(9),RawStoneModule.of(rows.getString(12))),new Power(rows.getInt(10),rows.getLong(11),RawStoneTray.read(rows.getString(13))));
            }
            return results;
        }).whenComplete((rows,error)->main(()->{
            if(error!=null){plugin.getLogger().log(Level.SEVERE,"Nie wczytano generatorów RawStone.",error);return;}
            long due=System.currentTimeMillis()+60_000L;
            rows.forEach((row,supply)->{
                devices.put(row.pos(),row);
                power.put(row.pos(),supply);
                deadlines.put(row.pos(),due);
                queue.addLast(row.pos());
            });
            ready=true;
            // Saved points of an older version used other values; ranks must not be paid from them.
            var points=new HashMap<String,Integer>();devices.values().forEach(d->points.merge(d.plot(),RawStoneRules.points(d.tier()),Integer::sum));
            plots.syncProduction(points);
        }));
    }

    private static Pos pos(Block block){return new Pos(block.getWorld().getUID(),block.getX(),block.getY(),block.getZ());}
    private static Pos below(Pos pos){return new Pos(pos.world(),pos.x(),pos.y()-1,pos.z());}
    private static String tag(Block block,NamespacedKey key){
        return block.getType()==Material.BARREL&&block.getState() instanceof TileState tile
                ?tile.getPersistentDataContainer().get(key,PersistentDataType.STRING):null;
    }
    private static boolean mark(Block block,NamespacedKey key,String value){
        if(block.getType()!=Material.BARREL||!(block.getState() instanceof TileState tile))return false;
        if(value==null)tile.getPersistentDataContainer().remove(key);
        else tile.getPersistentDataContainer().set(key,PersistentDataType.STRING,value);
        return tile.update(false,false);
    }
    private static Block loaded(Pos at){
        World world=Bukkit.getWorld(at.world());
        return world!=null&&world.isChunkLoaded(at.x()>>4,at.z()>>4)?world.getBlockAt(at.x(),at.y(),at.z()):null;
    }
    private static String money(long dollars){return EconomyManager.format(dollars*100L)+" $";}
    /** Is this barrel a generator? */
    public static boolean generator(Block block){return tag(block,ID)!=null;}
    private boolean samePlot(Device device,Block block){
        var plot=plots.at(block.getLocation());
        var output=plots.at(block.getRelative(0,1,0).getLocation());
        return plot!=null&&output!=null&&plot.id().equals(device.plot())&&output.id().equals(device.plot())
                &&plot.owner().equals(device.owner());
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void checkPlacement(BlockPlaceEvent event){
        if(!items.isSpecial(event.getItemInHand(),"rawstone"))return;
        Block block=event.getBlockPlaced();
        var at=pos(block);
        Player player=event.getPlayer();
        var plot=plots.at(block.getLocation());
        String problem=!ready?"Generatory jeszcze się wczytują. Spróbuj za chwilę."
                :plot==null||!plot.box().contains(at.x(),at.z())?"Generator postawisz tylko na działce."
                :!plots.mayUse(player,plot,"buduj")?pl.lokos.core.plots.PlotRight.BUDUJ.missing()
                :player.getGameMode()!=org.bukkit.GameMode.SURVIVAL?"Generator postawisz w trybie Survival."
                :!active.test(player)?"Nie możesz teraz postawić generatora. Skończ walkę i spróbuj ponownie."
                :at.y()+1>=block.getWorld().getMaxHeight()?"Postaw generator niżej. Nad nim musi być wolny blok."
                :devices.containsKey(at)||busy.contains(at)?"To miejsce jeszcze się zapisuje. Spróbuj za chwilę.":null;
        if(problem!=null){event.setCancelled(true);Messages.error(player,problem);return;}
        var rows=plotDevices(plot.id());
        int limit=plots.state().meta(plot.id()).rawStoneSlots();
        if(rows.size()>=limit){
            event.setCancelled(true);
            Messages.error(player,"Generatory na tej działce: "+rows.size()+"/"+limit
                    +". Kolejne miejsce kupisz w Ulepszeniach działki.");
        }
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void register(BlockPlaceEvent event){
        ItemStack item=event.getItemInHand();
        if(!items.isSpecial(item,"rawstone"))return;
        Block block=event.getBlockPlaced();
        var pos=pos(block);
        var plot=plots.at(block.getLocation());
        if(plot==null||!busy.add(pos))return;
        String token=item.getItemMeta().getPersistentDataContainer().get(HANDOFF,PersistentDataType.STRING);
        UUID id=token==null?UUID.randomUUID():UUID.fromString(token);
        DeviceModels.placed(block,event.getPlayer());
        mark(block,ID,id.toString());
        UUID holder=event.getPlayer().getUniqueId();
        Device pending=new Device(id,holder,plot.id(),plot.owner(),pos,1,RawStoneModule.BRAK);
        devices.put(pos,pending);
        database.<Stored>query("rawstone_register",sql->{
            if(token==null){
                try(var put=sql.prepareStatement("INSERT INTO core_rawstone_devices (plot_id,owner_uuid,world_uuid,block_x,block_y,block_z,device_id,holder_uuid,tier) VALUES (?,?,?,?,?,?,?,?,1)")){
                    bind(put,pending);
                    put.executeUpdate();
                    return new Stored(1,Power.NONE,RawStoneModule.BRAK);
                }
            }
            try(var put=sql.prepareStatement("UPDATE core_rawstone_devices SET plot_id=?,owner_uuid=?,world_uuid=?,block_x=?,block_y=?,block_z=?,holder_uuid=? WHERE device_id=? AND world_uuid=''")){
                // Whoever holds the generator places it; one device id can stand in one place only.
                bind(put,pending);
                put.setString(7,pending.holder().toString());put.setString(8,pending.id().toString());
                if(put.executeUpdate()!=1)return null;
            }
            try(var read=sql.prepareStatement("SELECT tier,fuel,cycles,module,tray FROM core_rawstone_devices WHERE device_id=?")){
                read.setString(1,id.toString());
                try(var rows=read.executeQuery()){return rows.next()?new Stored(rows.getInt(1),new Power(rows.getInt(2),rows.getLong(3),RawStoneTray.read(rows.getString(5))),RawStoneModule.of(rows.getString(4))):null;}
            }
        }).whenComplete((stored,error)->main(()->{
            int level=stored==null?0:stored.tier();
            busy.remove(pos);
            if(error!=null||level<1||level>5){
                devices.remove(pos);
                if(error!=null)failure("Aktywacja RawStone "+id,error);
                Messages.error(event.getPlayer(),"Nie potwierdzono uruchomienia generatora. Zgłoś urządzenie do sprawdzenia.");
                return;
            }
            devices.put(pos,new Device(id,holder,plot.id(),plot.owner(),pos,level,stored.module()));
            power.put(pos,stored.power());
            delay(pos,level);
            queue.addLast(pos);
            Player owner=event.getPlayer();
            var home=plots.state().plots().get(plot.id());
            if(owner.isOnline()&&home!=null){
                Messages.success(owner,"Generator stoi. Kliknij go prawym, aby otworzyć panel. Kucnij i kliknij pustą ręką, aby go obrócić.");
                String shortage=power.get(pos).fuel()>0?null:coalShortage(devices.get(pos),home);
                Messages.hint(owner,shortage==null?"Sam weźmie węgiel z magazynu działki. Urobek też trafi do magazynu."
                        :shortage+" Włóż węgiel przez /dzialka → Magazyn, a generator ruszy sam.");
            }
        }));
    }

    private static void bind(java.sql.PreparedStatement write,Device device) throws java.sql.SQLException{
        var at=device.pos();
        write.setString(1,device.plot()); write.setString(2,device.owner());
        write.setString(3,at.world().toString()); write.setInt(4,at.x()); write.setInt(5,at.y()); write.setInt(6,at.z());
        write.setString(7,device.id().toString()); write.setString(8,device.holder().toString());
    }
    private void delay(Pos pos,int level){deadlines.put(pos,System.currentTimeMillis()+RawStoneRules.tier(level).ticks()*50L);}
    /** @param tray goods that wait for room in the plot warehouse */
    private record Power(int fuel,long cycles,RawStoneTray tray) {static final Power NONE=new Power(0,0,RawStoneTray.EMPTY);}
    private record Stored(int tier,Power power,RawStoneModule module) {}
    private final Map<Pos,Power> power=new HashMap<>();

    public void tick(){
        if(++retirementTick%100==0)for(Player player:Bukkit.getOnlinePlayers()){
            SpecialItemService.removeRetiredRawStone(player.getInventory());
        }
        int work=Math.min(32,queue.size());
        long now=System.currentTimeMillis();
        for(int i=0;i<work;i++){
            Pos at=queue.removeFirst();
            Device device=devices.get(at);
            if(device==null)continue;
            queue.addLast(at);
            Power supply=power.getOrDefault(at,Power.NONE);
            World world=Bukkit.getWorld(at.world());
            Block block=loaded(at);
            var position=world==null?null:new Location(world,at.x(),at.y(),at.z());
            var plot=plots.at(position);
            // The registered generator and plot are authoritative while its chunk is unloaded.
            // If it is loaded, also verify that the physical barrel still exists.
            boolean registered=plot!=null&&plot.id().equals(device.plot())&&plot.owner().equals(device.owner())
                    &&(block==null||device.id().toString().equals(tag(block,ID)));
            boolean healthy=healthy();
            updateHologram(device,block,registered,supply,healthy,now,plot);
            if(registered&&healthy&&supply.fuel()<=AUTO_BELOW&&!busy.contains(at)&&fuelRetry.getOrDefault(at,0L)<=now&&coalShortage(device,plot)==null){
                fuelRetry.put(at,now+60_000L);
                burnCoal(device,null);
                continue;
            }
            if(registered&&healthy&&(supply.fuel()>0||supply.tray().minutes()>0)&&!busy.contains(at)
                    &&deadlines.getOrDefault(at,0L)<=now)produce(device,supply,plot);
        }
    }

    /** Two short lines: the level, and the one thing worth knowing now. */
    private void updateHologram(Device device,Block block,boolean registered,Power supply,boolean healthy,long now,pl.lokos.core.plots.PlotsState.Plot plot){
        Pos at=device.pos();
        if(block==null)return;
        if(!registered){holograms.hide(block);if(models!=null)models.hide(block);return;}
        long frame=now/1000L;
        if(hologramFrames.getOrDefault(at,-1L)==frame)return;
        hologramFrames.put(at,frame);
        boolean blocked=blocked(supply,plot);
        String status=supply.fuel()<=0?"&#FF727F● Brak węgla"
                :supply.tray().minutes()>0&&!blocked?"&#89E5B0● Oddaje urobek do magazynu"
                :supply.tray().full()?"&#FF727F● Stoi, magazyn działki pełny"
                :supply.tray().minutes()>0?"&#FFB366● Magazyn pełny, stanie za "+(RawStoneTray.MINUTES-supply.tray().minutes())+" min"
                :!healthy?"&#FFB366● Krótka przerwa":"&#89E5B0● Kopie"+(supply.fuel()<=30?" &#FFB366• węgiel "+supply.fuel()+" min":"");
        if(models!=null)models.show(block,DeviceModels.Look.GENERATOR,supply.fuel()>0&&!(blocked&&supply.tray().full()));
        holograms.show(block,"&#FFE47AGenerator "+levels(device.tier())+"\n"+status);
    }

    /** Five small bars, the reached levels lit. */
    static String levels(int level){return "&#89E5B0"+"▮".repeat(level)+(level<5?"&#5B6675"+"▮".repeat(5-level):"");}
    private int productionPoints(String plotId){
        return devices.values().stream().filter(d->d.plot().equals(plotId)).mapToInt(d->RawStoneRules.points(d.tier())).sum();
    }

    /** Is this only a lack of room? Every other refusal is told in the console; once one of them looked like a full warehouse for days. */
    private static boolean noRoom(Throwable error){
        while(error.getCause()!=null)error=error.getCause();
        return error instanceof pl.lokos.core.plots.PlotWarehouseCapacity.Full;
    }
    private final Map<Pos,Long> refused=new HashMap<>();
    private void refused(Device device,Throwable error){
        long now=System.currentTimeMillis();
        if(now-refused.getOrDefault(device.pos(),0L)<600_000L)return;
        refused.put(device.pos(),now);
        failure("Generator "+device.pos()+" nie oddał urobku do magazynu. Ponowię za chwilę.",error);
    }
    /** Goods wait and really nothing of them fits. False while the generator is just about to hand them over. */
    private boolean blocked(Power supply,pl.lokos.core.plots.PlotsState.Plot plot){
        return supply.tray().minutes()>0&&(plot==null||pl.lokos.core.plots.PlotWarehouseCapacity.fitting(plot,plots.state().meta(plot.id()),supply.tray().goods()).isEmpty());
    }
    private void produce(Device device,Power supply,pl.lokos.core.plots.PlotsState.Plot plot){
        String ownerName=plot.ownerName();
        Pos at=device.pos();
        if(!busy.add(at))return;
        // A jammed generator does not dig and does not burn; it only tries to empty its tray.
        boolean digs=!supply.tray().full()&&supply.fuel()>0;
        Map<String,Integer> fresh=digs?device.module().produce(device.tier(),ThreadLocalRandom.current()):Map.of();
        int fuel=supply.fuel()-(digs&&device.module().burns(supply.cycles()+1)?1:0);long cycles=supply.cycles()+(digs?1:0);
        // Whatever fits goes to the warehouse now, only the rest waits.
        var goods=supply.tray().with(fresh);var fits=pl.lokos.core.plots.PlotWarehouseCapacity.fitting(plot,plots.state().meta(plot.id()),goods);
        var next=new Power(fuel,cycles,RawStoneTray.rest(goods,fits,supply.tray().minutes()+(digs?1:0)));
        deadlines.put(at,System.currentTimeMillis()+(digs?60_000L:20_000L));
        if(fits.isEmpty()){if(digs)keep(device,supply,next,fresh,ownerName);else busy.remove(at);return;}
        plots.rawStoneWarehouse(device.plot(),device.owner(),Map.of(),fits,productionPoints(device.plot()),
                (sql,before,after)->writePower(sql,device,supply,next)).whenComplete((ok,error)->main(()->{
            if(error!=null){
                if(!digs||!noRoom(error)){busy.remove(at);if(!noRoom(error))refused(device,error);return;}
                // Somebody filled the last place in the same moment.
                keep(device,supply,new Power(fuel,cycles,supply.tray().wait(fresh)),fresh,ownerName);
                return;
            }
            busy.remove(at);
            power.put(at,next);
            if(digs)dug(device,fresh,next,ownerName);
        }));
    }
    /** No room at all: the goods stay inside the generator. */
    private void keep(Device device,Power supply,Power jammed,Map<String,Integer> fresh,String ownerName){
        Pos at=device.pos();
        database.query("rawstone_tray",sql->{writePower(sql,device,supply,jammed);return true;}).whenComplete((kept,failure)->main(()->{
            busy.remove(at);
            if(failure!=null){failure("Taca RawStone "+device.id(),failure);return;}
            power.put(at,jammed);dug(device,fresh,jammed,ownerName);
        }));
    }
    private void dug(Device device,Map<String,Integer> fresh,Power next,String ownerName){
        produced.merge(device.pos(),fresh,(old,more)->{var sum=new HashMap<>(old);more.forEach((k,v)->sum.merge(k,v,Integer::sum));return sum;});
        if(next.cycles()%30!=0)return;
        UUID owner=UUID.fromString(device.owner());
        String window="rawstone:"+owner+":"+(System.currentTimeMillis()/1_800_000L);
        economy.change(owner,ownerName,EconomyManager.Currency.MONEY,100,false,window,"RAWSTONE")
                .exceptionally(failure->{plugin.getLogger().fine("RawStone MONEY: "+failure.getMessage());return null;});
    }

    private static void writePower(java.sql.Connection sql,Device device,Power old,Power next)throws java.sql.SQLException{
        try(var update=sql.prepareStatement("UPDATE core_rawstone_devices SET fuel=?,cycles=?,tray=? WHERE device_id=? AND world_uuid<>'' AND fuel=? AND cycles=? AND tray=?")){
            update.setInt(1,next.fuel());update.setLong(2,next.cycles());update.setString(3,next.tray().stored());
            update.setString(4,device.id().toString());update.setInt(5,old.fuel());update.setLong(6,old.cycles());update.setString(7,old.tray().stored());
            if(update.executeUpdate()!=1)throw new java.sql.SQLException("Nieaktualne zasilanie RawStone.");
        }
    }

    private static final int AUTO_BELOW=5;
    private final Map<Pos,Long> fuelRetry=new HashMap<>();
    /** null when the plot warehouse can pay for the next refuelling; the minimum reserve of coal stays untouched. */
    private String coalShortage(Device device,pl.lokos.core.plots.PlotsState.Plot plot){
        int need=RawStoneRules.coal(device.tier()),have=plot.warehouse().getOrDefault("COAL",0);
        if(have<need)return "Za mało węgla w magazynie działki. Potrzeba: "+need+", masz: "+have+".";
        int kept=plots.state().meta(plot.id()).industry().reserve("COAL");
        return have-need<kept?"Węgla pilnuje minimalny zapas ("+kept+" szt.). Zmienisz go w Przemyśle, pod Paliwem.":null;
    }
    /** Takes the coal and adds the work time in one write. {@code player} is null when the generator refuels itself. */
    private void burnCoal(Device device,Player player){
        Pos at=device.pos();
        var supply=power.getOrDefault(at,Power.NONE);
        if(!busy.add(at)){if(player!=null)Messages.info(player,"Generator właśnie zapisuje pracę. Spróbuj za chwilę.");return;}
        int coal=RawStoneRules.coal(device.tier());
        var next=new Power(supply.fuel()+RawStoneRules.REFUEL_MINUTES,supply.cycles(),supply.tray());
        plots.rawStoneWarehouse(device.plot(),device.owner(),Map.of("COAL",coal),Map.of(),productionPoints(device.plot()),
                (sql,before,after)->writePower(sql,device,supply,next)).whenComplete((ok,error)->main(()->{
            busy.remove(at);
            if(error!=null){if(player!=null&&player.isOnline())Messages.error(player,"Nie udało się pobrać węgla. Sprawdź magazyn działki.");return;}
            power.put(at,next);
            fuelRetry.remove(at);
            if(supply.fuel()==0)deadlines.put(at,System.currentTimeMillis()+60_000L);
            if(player!=null&&player.isOnline()){
                Messages.success(player,"Pobrano węgiel z magazynu: "+coal+" szt. Zapas pracy: "+next.fuel()+" min.");
                if(menus!=null)menus.refresh(player);
            }
        }));
    }
    /** Every generator of the plot that has room for coal gets 30 minutes of work. */
    public void refuelAll(Player player,String plotId){
        var plot=plots.state().plots().get(plotId);
        if(plot==null||!plots.mayUse(player,plot,"magazyn"))return;
        var hungry=plotDevices(plotId).stream().filter(d->power.getOrDefault(d.pos(),Power.NONE).fuel()<=120).toList();
        if(hungry.isEmpty()){Messages.info(player,"Wszystkie generatory mają zapas paliwa.");return;}
        hungry.forEach(device->refuel(player,device));
    }
    /** The count of working generators, all generators and the reasons of the ones that stand.
     * @param jammed generators whose goods wait for room in the warehouse @param burned coal all of them need in an hour @param dug coal they dig in an hour */
    public record Summary(int working,int all,int fuelMinutes,List<String> problems,int jammed,double burned,double dug){
        public double missing(){return Math.max(0,burned-dug);}
    }
    public Summary summary(String plotId){
        int working=0,fuel=0,jammed=0;double burned=0,dug=0;var problems=new java.util.LinkedHashMap<String,Integer>();
        var rows=plotDevices(plotId);
        for(Device device:rows){
            var supply=power.getOrDefault(device.pos(),Power.NONE);
            fuel+=supply.fuel();if(supply.tray().minutes()>0)jammed++;
            burned+=RawStoneRules.burnedHourly(device.tier(),device.module());dug+=device.module().hourly(device.tier(),"COAL");
            String problem=problem(device);
            if(problem==null)working++;else problems.merge(problem,1,Integer::sum);
        }
        return new Summary(working,rows.size(),fuel,problems.entrySet().stream().map(e->e.getValue()+"× "+e.getKey()).toList(),jammed,burned,dug);
    }
    /** Why the generator stands and what to do; null while it works. */
    private String problem(Device device){
        var plot=plots.state().plots().get(device.plot());
        if(plot==null||!plot.owner().equals(device.owner()))return "Działka zmieniła właściciela. Zdejmij i postaw generator ponownie.";
        if(power.getOrDefault(device.pos(),Power.NONE).fuel()<=0){
            String shortage=coalShortage(device,plot);
            return shortage==null?"Bierze węgiel z magazynu. Ruszy za chwilę.":shortage;
        }
        if(power.getOrDefault(device.pos(),Power.NONE).tray().full()&&blocked(power.get(device.pos()),plot))return "Magazyn działki jest pełny ("+places(plot,plots.state().meta(plot.id()))+" miejsc). Zrób w nim miejsce, a generator ruszy sam.";
        Block block=loaded(device.pos());
        if(block!=null&&!device.id().toString().equals(tag(block,ID)))return "Nie widać generatora w zapisanym miejscu. Napisz /helpop.";
        if(!healthy())return "Krótka przerwa, bo serwer jest przeciążony. Paliwo nie ubywa.";
        return null;
    }
    /** Which material fills the warehouse and what to do with it. */
    static String crowded(pl.lokos.core.plots.PlotsState.Plot plot,pl.lokos.core.plots.PlotMeta meta){
        var most=pl.lokos.core.plots.PlotWarehouseCapacity.taken(plot,meta);
        return most.isEmpty()?"Zrób miejsce w magazynie.":"Najwięcej miejsca zajmuje: "+taken(most.getFirst())+". Zabierz to albo sprzedaj.";
    }
    /** "surowe żelazo, 10 miejsc (640 szt.)": places and pieces are named, a bare number told nobody anything. */
    static String taken(pl.lokos.core.plots.PlotWarehouseCapacity.Taken one){
        String places=one.places()+" "+places(one.places());
        return switch(one.what()){
            case pl.lokos.core.plots.PlotWarehouseCapacity.ITEMS->"narzędzia, księgi i inne rzeczy, "+places;
            case pl.lokos.core.plots.PlotWarehouseCapacity.EXPERIENCE->"doświadczenie, "+places;
            default->pl.lokos.core.helpers.PolishMaterials.name(one.what())+", "+places+" ("+one.amount()+" szt.)";
        };
    }
    private static String places(long count){
        long last=count%10,tens=count%100;
        return count==1?"miejsce":last>=2&&last<=4&&(tens<12||tens>14)?"miejsca":"miejsc";
    }
    private static String places(pl.lokos.core.plots.PlotsState.Plot plot,pl.lokos.core.plots.PlotMeta meta){
        return pl.lokos.core.plots.PlotWarehouseCapacity.used(plot,meta)+" z "+pl.lokos.core.plots.PlotWarehouseCapacity.limit(plot,meta);
    }
    /** The first tile of a generator that stands because of a full warehouse: why, what is in the way and what to do. */
    static List<String> jammed(pl.lokos.core.plots.PlotsState.Plot plot,pl.lokos.core.plots.PlotMeta meta,int waiting){
        var out=new ArrayList<String>();
        out.add("&#E8EEF6Stan: &#FF727Fstoi, bo magazyn działki jest pełny");
        out.add("&#E8EEF6Zajęte miejsca: &#FF727F"+places(plot,meta));
        out.add(" ");
        out.add("&#FFE47ANajwięcej miejsca zajmuje:");
        for(var one:pl.lokos.core.plots.PlotWarehouseCapacity.taken(plot,meta).stream().limit(3).toList())out.add("&#BBC8D7• &#E8EEF6"+taken(one));
        out.add(" ");
        out.add("&#FFE47ACo zrobić?");
        out.add("&#BBC8D71. Zabierz coś z magazynu albo sprzedaj.");
        out.add("&#BBC8D72. Powiększ magazyn: /dzialka → Ulepszenia.");
        out.add("&#BBC8D73. Zrób AutoSprzedawcę: /crafting. Sprzedaje sam.");
        out.add(" ");
        out.add("&#89E5B0W generatorze czeka "+waiting+" szt. Nic nie przepadnie.");
        out.add("&#89E5B0Zrób miejsce, a w pół minuty ruszy sam.");
        out.add("&#70D6E8Kliknij, aby otworzyć magazyn");
        return out;
    }
    private static boolean healthy(){return Bukkit.getTPS()[0]>=18&&Bukkit.getAverageTickTime()<45;}

    // ---- generator panel ---------------------------------------------------------------------------------------
    private final Map<Pos,Map<String,Integer>> produced=new HashMap<>();
    private ProductionMenu menus;
    private java.util.function.BiConsumer<Player,String> back=(player,plot)->player.closeInventory();
    public void menus(ProductionMenu menus,java.util.function.BiConsumer<Player,String> back){this.menus=menus;this.back=back;}

    @Override public void open(Player player,String plotId,PlotsManager.RawStoneUpgrade target){
        for(Device device:plotDevices(plotId))if(device.id().equals(target.device())){open(player,device);return;}
        plots.refreshRawStone(player,plotId);
    }
    private Device current(UUID id){
        for(Device device:devices.values())if(device.id().equals(id))return device;
        throw new ProductionMenu.Gone();
    }
    private void open(Player player,Device opened){
        if(menus==null)return;
        menus.open(player,45,"Generator",view->{
            Device device=current(opened.id());
            var plot=plots.state().plots().get(device.plot());
            if(plot==null||!plots.mayUse(player,plot,"magazyn"))throw new ProductionMenu.Gone();
            var supply=power.getOrDefault(device.pos(),Power.NONE);
            String problem=problem(device);
            long left=Math.max(0,(deadlines.getOrDefault(device.pos(),0L)-System.currentTimeMillis()+999)/1000);
            var state=new ArrayList<String>();
            state.add("&#E8EEF6Poziom: &#FFE47A"+device.tier()+"/5");
            boolean waits=blocked(supply,plot),jam=waits&&supply.fuel()>0&&supply.tray().full();
            if(jam)state.addAll(jammed(plot,plots.state().meta(plot.id()),supply.tray().amount()));
            else{
                state.add("&#E8EEF6Stan: "+(problem==null?"&#89E5B0pracuje":"&#FF727Fstoi"));
                state.add(problem==null?"&#E8EEF6Następna porcja za: &#FFE47A"+Math.min(60,left)+" s":"&#FFB366"+problem);
                if(!waits)state.add(supply.tray().minutes()>0?"&#89E5B0Zaraz odda do magazynu "+supply.tray().amount()+" szt., które w nim czekały.":"&#89E5B0Urobek trafia prosto do magazynu działki.");
                else{
                    state.add("&#FFB366Magazyn działki jest pełny: "+places(plot,plots.state().meta(plot.id()))+" miejsc.");
                    state.add("&#FFB366W generatorze czeka "+supply.tray().amount()+" szt. Stanie za "+(RawStoneTray.MINUTES-supply.tray().minutes())+" min.");
                    state.add("&#70D6E8Kliknij, aby otworzyć magazyn i zrobić miejsce");
                }
            }
            view.put(4,Material.BARREL,"&#70D6E8Generator",state,!waits?null:(p,click)->plots.show(p,plot.id(),"warehouse:0"));
            var rate=new ArrayList<String>();
            rate.add("&#E8EEF6Jeden cykl trwa minutę.");
            rate.add("&#BBC8D7Średnio na godzinę:");
            rate.add("&#E8EEF6Bruk: &#FFE47A"+Math.round(device.module().hourly(device.tier(),"COBBLESTONE")));
            for(String mineral:RawStoneRules.minerals())if(RawStoneRules.weight(device.tier(),mineral)>0)
                rate.add("&#E8EEF6"+pl.lokos.core.helpers.PolishMaterials.name(mineral)+": &#FFE47A"+often(device.module().hourly(device.tier(),mineral)));
            view.put(10,Material.CLOCK,"&#9CF2FFWydajność",rate,null);
            boolean full=supply.fuel()>120;
            int coal=RawStoneRules.coal(device.tier());String shortage=coalShortage(device,plot);
            view.put(12,Material.COAL,"&#FFE47APaliwo",List.of(
                    "&#E8EEF6Zapas: "+(supply.fuel()>0?"&#89E5B0":"&#FF727F")+supply.fuel()+" min pracy",
                    "&#E8EEF6Koszt na tym poziomie: &#FFE47A"+coal+" węgla na "+RawStoneRules.REFUEL_MINUTES+" min",
                    "&#E8EEF6Węgiel w magazynie: "+(shortage==null?"&#89E5B0":"&#FF727F")+plot.warehouse().getOrDefault("COAL",0),
                    "&#BBC8D7Generator sam bierze węgiel z magazynu działki,",
                    "&#BBC8D7gdy zostaje mu "+AUTO_BELOW+" minut pracy.",
                    "&#E8EEF6Na godzinę: &#FFB366spala "+rate(RawStoneRules.burnedHourly(device.tier(),device.module()))+"&#E8EEF6, sam wykopie &#89E5B0"+rate(device.module().hourly(device.tier(),"COAL")),
                    "&#FFB366Resztę węgla musisz dołożyć Ty.",
                    full?"&#89E5B0Zapas jest pełny.":shortage!=null?"&#FF727F"+shortage:"&#70D6E8Kliknij, aby dołożyć "+coal+" węgla od razu"),
                    full||shortage!=null?null:(p,click)->refuel(p,current(device.id())));
            var made=new ArrayList<String>();
            var output=produced.getOrDefault(device.pos(),Map.of());
            if(output.isEmpty())made.add("&#BBC8D7Od uruchomienia serwera jeszcze nic.");
            new java.util.TreeMap<>(output).forEach((k,v)->made.add("&#E8EEF6"+pl.lokos.core.helpers.PolishMaterials.name(k)+": &#FFE47A"+v));
            made.add("&#E8EEF6Minuty pracy łącznie: &#FFE47A"+supply.cycles());
            view.put(14,Material.CHEST,"&#89E5B0Wydobyte materiały",made,null);
            int next=device.tier()+1;
            boolean owner=plot.permitted(player.getUniqueId(),"urzadzenia");
            var better=new ArrayList<String>();
            better.add("&#E8EEF6Poziom: &#FFE47A"+device.tier()+(next>5?"":" → "+next));
            if(next<=5){
                better.addAll(gains(device.module(),device.tier(),next));
                better.add("&#E8EEF6Węgiel na 30 min: &#FFE47A"+RawStoneRules.coal(device.tier())+" → "+RawStoneRules.coal(next));
                better.add("&#E8EEF6Punkty działki: &#89E5B0+"+(RawStoneRules.points(next)-RawStoneRules.points(device.tier())));
                long price=RawStoneRules.tier(next).dollars()*100L,money=economy.money(player.getUniqueId());
                better.add("&#E8EEF6Koszt: "+(money>=price?"&#89E5B0":"&#FF727F")+money(RawStoneRules.tier(next).dollars())+(money>=price?"":" (brakuje "+EconomyManager.format(price-money)+" $)"));
                better.add(owner?"&#70D6E8Kliknij, aby ulepszyć":"&#FF727FUlepsza gracz z prawem „Urządzenia”.");
            }else better.add("&#89E5B0Najwyższy poziom.");
            view.put(16,Material.NETHER_STAR,"&#FFE47AUlepsz generator",better,next>5||!owner?null:(p,click)->{
                Device now=current(device.id());
                upgrade(p,now.plot(),new PlotsManager.RawStoneUpgrade(now.id(),now.pos().x(),now.pos().y(),now.pos().z(),now.tier(),0,0));
            });
            var levels=new ArrayList<String>();
            for(int tier=1;tier<=5;tier++)levels.add((tier==device.tier()?"&#89E5B0":"&#E8EEF6")+"Poziom "+tier+": &#FFE47A"
                    +Math.round(device.module().hourly(tier,"COBBLESTONE"))+" bruku/h"+(tier==1?"":" &#BBC8D7• &#89E5B0rudy +"+RawStoneRules.moreOre(tier)+"%")+" &#BBC8D7• &#FFE47A"+RawStoneRules.coal(tier)+" węgla/30 min"
                    +(tier==1?"":" &#BBC8D7• &#FFE47A"+money(RawStoneRules.tier(tier).dollars())));
            levels.add("&#BBC8D7Każdy poziom kopie dużo więcej rud i tylko trochę więcej bruku.");
            levels.add("&#89E5B0Od "+RawStoneRules.unlockedAt("EMERALD")+". poziomu trafiają się szmaragdy. Są bardzo rzadkie, tak jak diamenty.");
            levels.add("&#BBC8D7Od "+RawStoneModule.REQUIRED_TIER+". poziomu możesz włożyć jeden moduł.");
            view.put(22,Material.EXPERIENCE_BOTTLE,"&#9CF2FFWszystkie poziomy",levels,null);
            boolean fits=device.tier()>=RawStoneModule.REQUIRED_TIER,manager=plots.mayUse(player,plot,"urzadzenia");
            int slot=28;
            for(RawStoneModule module:RawStoneModule.values()){
                boolean selected=module==device.module();
                int owned=module==RawStoneModule.BRAK?0:count(player,module);
                var lines=new ArrayList<String>();
                for(String effect:module.effects())lines.add((effect.startsWith("-")?"&#FF727F":effect.startsWith("+")||effect.contains("bez zużycia")||effect.startsWith("Dwa")?"&#89E5B0":"&#BBC8D7")+effect);
                lines.add(" ");
                if(selected)lines.add("&#89E5B0Używany teraz.");
                else if(!fits)lines.add("&#FF727FModuły działają od "+RawStoneModule.REQUIRED_TIER+". poziomu generatora.");
                else if(!manager)lines.add("&#FF727FModuł zmienia gracz z prawem „Urządzenia”.");
                else if(module==RawStoneModule.BRAK)lines.add("&#70D6E8Kliknij, aby wyjąć moduł");
                else if(owned<1){lines.add("&#FF727FNie masz tego modułu przy sobie.");lines.add("&#BBC8D7Recepta: /crafting → Działkowe.");}
                else lines.add("&#70D6E8Kliknij, aby zamontować (masz "+owned+")");
                boolean can=!selected&&fits&&manager&&(module==RawStoneModule.BRAK||owned>0);
                ItemStack tile=pl.lokos.core.helpers.GuiTheme.button(switch(module){case BRAK->Material.BARRIER;case GORNIK->Material.FLINT;case RUDNIK->Material.RAW_GOLD;case OSZCZEDNY->Material.CHARCOAL;case GEOLOG->Material.AMETHYST_SHARD;},
                        (selected?"&#89E5B0":"&#FFE47A")+(module==RawStoneModule.BRAK?"Bez modułu":module.label()),lines.toArray(String[]::new));
                if(module!=RawStoneModule.BRAK)pl.lokos.core.items.CoreItemModels.apply(tile,module.item());
                view.put(slot++,tile,can?(p,click)->module(p,device.id(),module):null);
            }
            view.put(34,Material.BOOK,"&#9CF2FFJak to działa?",List.of(
                    "&#E8EEF61. &#BBC8D7Włóż węgiel do magazynu działki.",
                    "&#E8EEF62. &#BBC8D7Generator sam bierze z niego paliwo.",
                    "&#E8EEF63. &#BBC8D7Co minutę urobek trafia do tego samego magazynu.",
                    "&#E8EEF64. &#BBC8D7Wyższy poziom kopie więcej, ale spala więcej węgla.",
                    " ",
                    "&#BBC8D7Pracuje także, gdy nikogo nie ma na działce.",
                    "&#FFB366Sam wykopie tylko część potrzebnego węgla.","&#BBC8D7Resztę dołóż Ty albo włóż moduł.",
                    "&#BBC8D7Magazyn pełny? Generator kopie jeszcze "+RawStoneTray.MINUTES+" minut i staje.","&#BBC8D7Zrób miejsce, a ruszy sam. Urobek nie przepada.",
                    "&#BBC8D7Zdejmiesz go kilofem z Jedwabnym Dotykiem.",
                    "&#BBC8D7Wyjęty moduł wraca do Ciebie."),null);
            view.back(40,"Wróć do przemysłu",p->back.accept(p,device.plot()));
        });
    }
    static String rate(double hourly){return String.format(java.util.Locale.forLanguageTag("pl-PL"),"%.1f",hourly);}
    /** Rare things are counted in days: "1,5 na dobę". */
    static String often(double hourly){return hourly<1?rate(hourly*24)+" na dobę":rate(hourly);}
    private int count(Player player,RawStoneModule module){
        int sum=0;
        for(ItemStack item:player.getInventory().getStorageContents())if(items.isSpecial(item,module.item()))sum+=item.getAmount();
        return sum;
    }
    /** Swaps the module: the new item leaves the inventory before the write and the old one is given after the commit. */
    private void module(Player player,UUID id,RawStoneModule wanted){
        Device device=current(id);Pos at=device.pos();
        var plot=plots.state().plots().get(device.plot());
        if(plot==null||!plots.mayUse(player,plot,"urzadzenia")||device.tier()<RawStoneModule.REQUIRED_TIER||device.module()==wanted)return;
        if(device.module()!=RawStoneModule.BRAK&&player.getInventory().firstEmpty()<0){Messages.error(player,"Zwolnij miejsce w ekwipunku na wyjęty moduł.");return;}
        if(!busy.add(at)){Messages.info(player,"Generator właśnie zapisuje pracę. Spróbuj za chwilę.");return;}
        ItemStack taken=null;
        if(wanted!=RawStoneModule.BRAK){
            var bag=player.getInventory();
            for(int slot=0;slot<36&&taken==null;slot++){
                ItemStack item=bag.getItem(slot);
                if(!items.isSpecial(item,wanted.item()))continue;
                taken=item.asOne();
                bag.setItem(slot,item.getAmount()>1?item.asQuantity(item.getAmount()-1):null);
            }
            if(taken==null){busy.remove(at);Messages.error(player,"Nie masz tego modułu przy sobie.");return;}
        }
        ItemStack paid=taken;
        database.query("rawstone_module",sql->{
            try(var update=sql.prepareStatement("UPDATE core_rawstone_devices SET module=? WHERE device_id=? AND module=? AND world_uuid<>''")){
                update.setString(1,wanted==RawStoneModule.BRAK?"":wanted.name());update.setString(2,id.toString());
                update.setString(3,device.module()==RawStoneModule.BRAK?"":device.module().name());
                return update.executeUpdate()==1;
            }
        }).whenComplete((ok,error)->main(()->{
            busy.remove(at);
            boolean done=error==null&&Boolean.TRUE.equals(ok);
            ItemStack returned=done?device.module()==RawStoneModule.BRAK?null:items.create(device.module().item()):paid;
            if(returned!=null)for(ItemStack extra:player.getInventory().addItem(returned).values())
                player.getWorld().dropItem(player.getLocation(),extra).setOwner(player.getUniqueId());
            if(!done){failure("Moduł RawStone "+id,error);Messages.error(player,"Nie udało się zmienić modułu. Nic nie straciłeś.");return;}
            devices.computeIfPresent(at,(pos,now)->now.id().equals(id)?now.withModule(wanted):now);
            Messages.success(player,wanted==RawStoneModule.BRAK?"Wyjęto moduł z generatora.":"Zamontowano: "+wanted.label()+".");
            menus.refresh(player);
        }));
    }

    private void refuel(Player player,Device device){
        var plot=plots.state().plots().get(device.plot());
        if(plot==null)return;
        if(power.getOrDefault(device.pos(),Power.NONE).fuel()>120){Messages.info(player,"Generator ma już pełny zapas paliwa.");return;}
        String shortage=coalShortage(device,plot);
        if(shortage!=null){Messages.error(player,shortage);return;}
        burnCoal(device,player);
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void harvest(BlockBreakEvent event){
        Block output=event.getBlock();
        if(output.getType()!=Material.STONE)return;
        Block block=output.getRelative(0,-1,0);
        String generation=tag(block,ORIGIN);
        if(generation==null)return;
        event.setCancelled(true);
        var at=pos(block);
        Device device=devices.get(at);
        Player player=event.getPlayer();
        var plot=plots.at(output.getLocation());
        if(device==null||!device.id().toString().equals(tag(block,ID))||!samePlot(device,block)
                ||plot==null||!plot.permitted(player.getUniqueId(),"niszcz")||!active.test(player)
                ||!player.getInventory().getItemInMainHand().getType().name().endsWith("_PICKAXE")||!busy.add(at))return;
        UUID id=player.getUniqueId();
        String day=LocalDate.now(ZoneId.of("Europe/Warsaw")).toString();
        String extra=RawStoneRules.draw(ThreadLocalRandom.current(),device.module(),device.tier());
        harvestSql(id,day,generation).whenComplete((progress,error)->main(()->{
            busy.remove(at);
            if(error!=null){failure("Odbiór RawStone "+generation,error);return;}
            if(loaded(at)==null||!generation.equals(tag(block,ORIGIN))||!mark(block,ORIGIN,null))return;
            if(output.getType()==Material.STONE)output.setType(Material.AIR,false);
            delay(at,device.tier());
            if(!progress.newReceipt()||!player.isOnline())return;
            LocationDrop.give(player,output,new ItemStack(Material.COBBLESTONE));
            if(!extra.isEmpty())LocationDrop.give(player,output,new ItemStack(Material.valueOf(extra)));
            if(progress.bonus()){
                player.playSound(player.getLocation(),org.bukkit.Sound.BLOCK_AMETHYST_BLOCK_CHIME,.7f,1.3f);
                output.getWorld().spawnParticle(org.bukkit.Particle.END_ROD,output.getLocation().add(.5,.4,.5),6,.2,.3,.2,.01);
            }
            player.giveExp(progress.bonus()?11:1);
            mined.accept(player,progress.blocks());
            player.sendActionBar(Colors.color("&#70D6E8&lRAWSTONE &#687A8C• &#FFE47APoziom "+device.tier()
                    +" &#687A8C• &#BBC8D7Combo "+progress.blocks()%100+"/100"));
        }));
    }

    private java.util.concurrent.CompletableFuture<Progress> harvestSql(UUID player,String day,String generation){
        return database.query("rawstone_harvest",sql->{
            sql.setAutoCommit(false);
            try{
                String insert=database.dialect().sqlite()?"INSERT OR IGNORE":"INSERT IGNORE";
                try(var receipt=sql.prepareStatement(insert+" INTO core_rawstone_receipts(generation_id,player_uuid,created_at) VALUES(?,?,?)")){
                    receipt.setString(1,generation);receipt.setString(2,player.toString());receipt.setLong(3,System.currentTimeMillis());
                    if(receipt.executeUpdate()!=1){sql.rollback();return new Progress(0,false,false);}
                }
                try(var initial=sql.prepareStatement(insert+" INTO core_rawstone_progress(player_uuid,total_blocks,bonus_day,bonus_count) VALUES(?,0,?,0)")){
                    initial.setString(1,player.toString());initial.setString(2,day);initial.executeUpdate();
                }
                long blocks;
                int bonuses;
                String suffix=database.dialect().sqlite()?"":" FOR UPDATE";
                try(var read=sql.prepareStatement("SELECT total_blocks,bonus_day,bonus_count FROM core_rawstone_progress WHERE player_uuid=?"+suffix)){
                    read.setString(1,player.toString());
                    try(var rows=read.executeQuery()){
                        if(!rows.next())throw new java.sql.SQLException("Missing progress");
                        blocks=rows.getLong(1)+1;bonuses=day.equals(rows.getString(2))?rows.getInt(3):0;
                    }
                }
                int bonus=RawStoneRules.bonus(blocks,bonuses);
                try(var write=sql.prepareStatement("UPDATE core_rawstone_progress SET total_blocks=?,bonus_day=?,bonus_count=? WHERE player_uuid=?")){
                    write.setLong(1,blocks);write.setString(2,day);write.setInt(3,bonuses+bonus);write.setString(4,player.toString());
                    if(write.executeUpdate()!=1)throw new java.sql.SQLException("Progress update failed");
                }
                sql.commit();
                return new Progress(blocks,bonus!=0,true);
            }catch(java.sql.SQLException|RuntimeException failure){
                sql.rollback();throw failure;
            }finally{sql.setAutoCommit(true);}
        });
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void dismantle(BlockBreakEvent event){
        Block block=event.getBlock();
        if(tag(block,ID)==null)return;
        event.setCancelled(true);
        Pos at=pos(block);
        Device device=devices.get(at);
        Player player=event.getPlayer();
        var plot=plots.at(block.getLocation());
        if(device==null||!device.id().toString().equals(tag(block,ID))||plot==null
                ||!plot.permitted(player.getUniqueId(),"niszcz")||!active.test(player)
                ||player.getInventory().getItemInMainHand().getEnchantmentLevel(Enchantment.SILK_TOUCH)<1
                ||!busy.add(at)){
            Messages.error(player,"Generator zdejmiesz kilofem z Jedwabnym Dotykiem. Potrzebujesz też prawa niszczenia na działce.");return;
        }
        UUID newToken=UUID.randomUUID();
        ItemStack result=items.create("rawstone");
        result.editMeta(meta->meta.getPersistentDataContainer().set(HANDOFF,PersistentDataType.STRING,newToken.toString()));
        byte[] payload=MarketItemCodec.encode(result);
        database.query("rawstone_dismantle",sql->{
            sql.setAutoCommit(false);
            try(var write=sql.prepareStatement("UPDATE core_rawstone_devices SET device_id=?,holder_uuid=?,world_uuid='',plot_id='',owner_uuid='' WHERE device_id=? AND world_uuid=?")){
                write.setString(1,newToken.toString());write.setString(2,player.getUniqueId().toString());
                write.setString(3,device.id().toString());write.setString(4,at.world().toString());
                if(write.executeUpdate()!=1){sql.rollback();return false;}
                market.repository().recordServerDelivery(sql,newToken,player.getUniqueId(),"BARREL","Generator RawStone",
                        MarketCategory.SPECIAL,1,0,System.currentTimeMillis(),payload);
                sql.commit();return true;
            }catch(java.sql.SQLException|RuntimeException failure){sql.rollback();throw failure;}
            finally{sql.setAutoCommit(true);}
        }).whenComplete((ok,error)->main(()->{
            busy.remove(at);
            if(error!=null||!Boolean.TRUE.equals(ok)){failure("Demontaż RawStone "+device.id(),error);return;}
            devices.remove(at,device);
            deadlines.remove(at);
            power.remove(at);
            produced.remove(at);
            fuelRetry.remove(at);
            hologramFrames.remove(at);holograms.hide(block);if(models!=null)models.hide(block);
            plots.rawStoneWarehouse(device.plot(),device.owner(),Map.of(),Map.of(),productionPoints(device.plot()),(sql,before,after)->{});
            if(loaded(at)!=null&&device.id().toString().equals(tag(block,ID))){
                Block output=block.getRelative(0,1,0);
                if(tag(block,ORIGIN)!=null&&output.getType()==Material.STONE)output.setType(Material.AIR,false);
                block.setType(Material.AIR,false);
            }
            if(player.isOnline())Messages.success(player,"Generator z zachowanym poziomem czeka w skrzynce rynku.");
        }));
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void interact(PlayerInteractEvent event){
        Block block=event.getClickedBlock();
        if(event.getHand()!=EquipmentSlot.HAND||event.getAction()!=Action.RIGHT_CLICK_BLOCK||block==null||tag(block,ID)==null)return;
        event.setCancelled(true);
        Player player=event.getPlayer();
        Device device=devices.get(pos(block));
        if(device==null||!active.test(player)||!samePlot(device,block))return;
        var plot=plots.at(block.getLocation());
        if(plot==null||!plot.permitted(player.getUniqueId(),"magazyn"))return;
        if(!player.isSneaking())open(player,device);
        else if(event.getItem()!=null)refuel(player,device);
        else turn(player,plot,block);
    }

    /** Sneaking with an empty hand turns a machine to its next side. */
    void turn(Player player,pl.lokos.core.plots.PlotsState.Plot plot,Block block){
        if(models==null)return;
        if(!plots.mayUse(player,plot,"buduj")){Messages.error(player,pl.lokos.core.plots.PlotRight.BUDUJ.missing());return;}
        if(!models.turn(block))return;
        player.playSound(player.getLocation(),org.bukkit.Sound.UI_BUTTON_CLICK,.5f,1.3f);
        pl.lokos.core.manager.ActionBarBridge.send(player,"&#89E5B0Obrócono. &#BBC8D7Kliknij jeszcze raz, aby obrócić dalej.","device-turn");
    }
    @Override public List<PlotsManager.RawStoneUpgrade> generators(String plotId){
        return plotDevices(plotId).stream()
                .sorted(java.util.Comparator.comparingInt((Device device)->device.pos().x())
                        .thenComparingInt(device->device.pos().z()).thenComparingInt(device->device.pos().y()))
                .map(device->new PlotsManager.RawStoneUpgrade(device.id(),device.pos().x(),device.pos().y(),
                        device.pos().z(),device.tier(),device.tier()>=5?0:RawStoneRules.tier(device.tier()+1).dollars(),
                        RawStoneRules.points(device.tier())))
                .toList();
    }

    @Override public void upgrade(Player player,String plotId,PlotsManager.RawStoneUpgrade target){
        var plot=plots.state().plots().get(plotId);
        if(!active.test(player)||plot==null||!plot.permitted(player.getUniqueId(),"urzadzenia")){
            Messages.error(player,PlotRight.URZADZENIA.missing());
            return;
        }
        Device device=devices.get(new Pos(UUID.fromString(plot.world()),target.x(),target.y(),target.z()));
        if(device==null||!device.id().equals(target.device())||!device.plot().equals(plotId)
                ||device.tier()!=target.tier()||device.tier()>=5){
            Messages.info(player,"Generator się zmienił. Wybierz go ponownie.");
            plots.refreshRawStone(player,plotId);
            return;
        }
        var at=device.pos();
        Block block=loaded(at);
        if(block!=null&&(!device.id().toString().equals(tag(block,ID))||!samePlot(device,block))){
            Messages.error(player,"Nie znaleziono generatora na zapisanej pozycji.");
            return;
        }
        if(!upgrading.add(player.getUniqueId()))return;
        if(!busy.add(at)){upgrading.remove(player.getUniqueId());return;}
        var next=RawStoneRules.tier(device.tier()+1);
        UUID tx=UUID.randomUUID();
        plots.upgradeRawStone(economy,player.getUniqueId(),player.getName(),next.dollars()*100L,tx,
                device.plot(),productionPoints(device.plot())+RawStoneRules.points(device.tier()+1)-RawStoneRules.points(device.tier()),(sql,before,after)->{
            try(var update=sql.prepareStatement("UPDATE core_rawstone_devices SET tier=? WHERE device_id=? AND tier=? AND world_uuid<>''")){
                update.setInt(1,device.tier()+1);update.setString(2,device.id().toString());update.setInt(3,device.tier());
                if(update.executeUpdate()!=1)throw new java.sql.SQLException("RawStone upgrade no longer current");
            }
        }).whenComplete((result,error)->main(()->{
            busy.remove(at);upgrading.remove(player.getUniqueId());
            if(error!=null){
                Throwable cause=error;
                while(cause.getCause()!=null)cause=cause.getCause();
                if(cause instanceof EconomyManager.InsufficientFundsException){
                    if(player.isOnline())Messages.error(player,"Ulepszenie kosztuje "+money(next.dollars())+".");
                }else if(cause instanceof IllegalArgumentException){
                    if(player.isOnline())Messages.error(player,cause.getMessage());
                }else{
                    failure("Ulepszenie RawStone "+tx,error);
                    if(player.isOnline())Messages.error(player,"Nie udało się potwierdzić ulepszenia. Spróbuj ponownie.");
                }
                return;
            }
            devices.put(at,device.withTier(device.tier()+1));
            if(player.isOnline()){
                celebrate(player,at,device.tier()+1);
                plots.refreshRawStone(player,plotId);
                if(menus!=null)menus.refresh(player);
            }
        }));
    }

    /** What one level more gives in an hour: every ore with the old and the new amount. */
    private static List<String> gains(RawStoneModule module,int tier,int next){
        var out=new ArrayList<String>();
        out.add("&#89E5B0Rud i minerałów: +"+RawStoneRules.moreOre(next)+"%");
        out.add("&#BBC8D7Na godzinę:");
        out.add("&#E8EEF6Bruk: &#FFE47A"+Math.round(module.hourly(tier,"COBBLESTONE"))+" → "+Math.round(module.hourly(next,"COBBLESTONE")));
        for(String material:RawStoneRules.minerals()){
            if(material.equals("COAL")||RawStoneRules.weight(next,material)==0)continue;
            boolean fresh=RawStoneRules.weight(tier,material)==0;
            out.add((fresh?"&#89E5B0Nowość! ":"&#E8EEF6")+pl.lokos.core.helpers.PolishMaterials.name(material)+": &#FFE47A"+(fresh?"":often(module.hourly(tier,material))+" → ")+often(module.hourly(next,material)));
        }
        return out;
    }
    /** A new level is a small celebration for the owner, right at the generator when it is loaded. */
    private void celebrate(Player player,Pos at,int level){
        boolean fresh=RawStoneRules.unlockedAt("EMERALD")==level;
        Messages.success(player,"Generator ma poziom "+level+". Rud i minerałów: +"+RawStoneRules.moreOre(level)+"%"+(fresh?", a do tego szmaragdy":"")+".");
        player.showTitle(net.kyori.adventure.title.Title.title(Colors.color("&#FFE47A&lPOZIOM "+level),
                Colors.color("&#89E5B0Rudy +"+RawStoneRules.moreOre(level)+"%"+(fresh?" &#BBC8D7• &#89E5B0nowość: szmaragdy":"")),
                net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(200),java.time.Duration.ofMillis(2200),java.time.Duration.ofMillis(500))));
        player.playSound(player.getLocation(),level==5?org.bukkit.Sound.UI_TOAST_CHALLENGE_COMPLETE:org.bukkit.Sound.ENTITY_PLAYER_LEVELUP,.8f,1.2f);
        Block block=loaded(at);
        if(block!=null)block.getWorld().spawnParticle(org.bukkit.Particle.HAPPY_VILLAGER,block.getLocation().add(.5,1.1,.5),12+6*level,.45,.4,.45);
    }
    private List<Device> plotDevices(String plotId){
        return devices.values().stream().filter(d->d.plot().equals(plotId)).toList();
    }

    @EventHandler
    public void retireOnJoin(org.bukkit.event.player.PlayerJoinEvent event){
        main(()->{
            Player player=event.getPlayer();
            if(!player.isOnline())return;
            SpecialItemService.removeRetiredRawStone(player.getInventory());
            SpecialItemService.removeRetiredRawStone(player.getEnderChest());
        });
    }

    @EventHandler(priority=EventPriority.LOW,ignoreCancelled=true)
    public void retireOnOpen(org.bukkit.event.inventory.InventoryOpenEvent event){
        if(event.getInventory().getHolder() instanceof org.bukkit.block.Container
                ||event.getInventory().getType()==org.bukkit.event.inventory.InventoryType.ENDER_CHEST)
            SpecialItemService.removeRetiredRawStone(event.getInventory());
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void retireOnPickup(org.bukkit.event.entity.EntityPickupItemEvent event){
        if(!SpecialItemService.retiredRawStoneFragment(event.getItem().getItemStack()))return;
        event.setCancelled(true);
        event.getItem().remove();
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void hopper(org.bukkit.event.inventory.InventoryMoveItemEvent event){
        for(var inventory:java.util.List.of(event.getSource(),event.getDestination())){
            var location=inventory.getLocation();
            if(location!=null&&tag(location.getBlock(),ID)!=null){event.setCancelled(true);return;}
        }
    }

    private boolean protectedBlock(Block block){
        return tag(block,ID)!=null||block.getType()==Material.STONE&&tag(block.getRelative(0,-1,0),ORIGIN)!=null;
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void entityBlast(EntityExplodeEvent event){event.blockList().removeIf(this::protectedBlock);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void blockBlast(BlockExplodeEvent event){event.blockList().removeIf(this::protectedBlock);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void piston(BlockPistonExtendEvent event){if(event.getBlocks().stream().anyMatch(this::protectedBlock))event.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void piston(BlockPistonRetractEvent event){if(event.getBlocks().stream().anyMatch(this::protectedBlock))event.setCancelled(true);}

    private record LocationDrop(){
        static void give(Player player,Block block,ItemStack item){
            for(ItemStack leftover:player.getInventory().addItem(item).values()){
                var entity=block.getWorld().dropItemNaturally(block.getLocation().add(.5,.5,.5),leftover);
                entity.setOwner(player.getUniqueId());
            }
        }
    }
    private void main(Runnable action){if(!closed&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{if(!closed)action.run();});}
    private void failure(String message,Throwable error){if(error!=null)plugin.getLogger().log(Level.WARNING,message,error);}
    @Override public void close(){
        closed=true;
        queue.clear();
        holograms.close();
        hologramFrames.clear();
    }
}
