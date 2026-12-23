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
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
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
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.helpers.TextWave;

public final class RawStoneService implements Listener,AutoCloseable,PlotsManager.RawStoneUpgrades {
    private static final NamespacedKey ID=new NamespacedKey("core","rawstone_id");
    private static final NamespacedKey ORIGIN=new NamespacedKey("core","rawstone_cycle");
    private static final NamespacedKey HANDOFF=new NamespacedKey("core","rawstone_handoff");
    private record Pos(UUID world,int x,int y,int z) {}
    private record Device(UUID id,UUID holder,String plot,String owner,Pos pos,int tier) {}
    private record Progress(long blocks,boolean bonus,boolean newReceipt) {}
    private final Map<Pos,Device> devices=new HashMap<>();
    private final Map<Pos,Long> deadlines=new HashMap<>();
    private final Map<Pos,TextDisplay> holograms=new HashMap<>();
    private final Map<Pos,Long> hologramFrames=new HashMap<>();
    private final Set<Pos> blockedStorage=new HashSet<>();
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
        plots.ready().thenRun(()->main(plots::retireRawStoneFragments));
        database.query("rawstone_load",sql->{
            var results=new java.util.LinkedHashMap<Device,Power>();
            try(var read=sql.prepareStatement("SELECT device_id,holder_uuid,plot_id,owner_uuid,world_uuid,block_x,block_y,block_z,tier,fuel,cycles FROM core_rawstone_devices WHERE world_uuid<>''");
                var rows=read.executeQuery()){
                while(rows.next())results.put(new Device(UUID.fromString(rows.getString(1)),UUID.fromString(rows.getString(2)),
                        rows.getString(3),rows.getString(4),new Pos(UUID.fromString(rows.getString(5)),rows.getInt(6),rows.getInt(7),rows.getInt(8)),rows.getInt(9)),new Power(rows.getInt(10),rows.getLong(11)));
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
        if(!ready||!active.test(player)||player.getGameMode()!=org.bukkit.GameMode.SURVIVAL||plot==null
                ||!plot.permitted(player.getUniqueId(),"buduj")||!plot.box().contains(at.x(),at.z())
                ||at.y()+1>=block.getWorld().getMaxHeight()||devices.containsKey(at)||busy.contains(at)){
            event.setCancelled(true);
            Messages.error(player,"Postaw RawStone na działce, na której masz uprawnienie do budowania.");
            return;
        }
        var rows=plotDevices(plot.id());
        int limit=plots.state().meta(plot.id()).rawStoneSlots();
        if(rows.size()>=limit){
            event.setCancelled(true);
            Messages.error(player,"RawStone na tej działce: "+rows.size()+"/"+limit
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
        mark(block,ID,id.toString());
        UUID holder=event.getPlayer().getUniqueId();
        Device pending=new Device(id,holder,plot.id(),plot.owner(),pos,1);
        devices.put(pos,pending);
        database.query("rawstone_register",sql->{
            if(token==null){
                try(var put=sql.prepareStatement("INSERT INTO core_rawstone_devices (plot_id,owner_uuid,world_uuid,block_x,block_y,block_z,device_id,holder_uuid,tier) VALUES (?,?,?,?,?,?,?,?,1)")){
                    bind(put,pending);
                    put.executeUpdate();
                    return new long[]{1,0,0};
                }
            }
            try(var put=sql.prepareStatement("UPDATE core_rawstone_devices SET plot_id=?,owner_uuid=?,world_uuid=?,block_x=?,block_y=?,block_z=? WHERE device_id=? AND holder_uuid=? AND world_uuid=''")){
                bind(put,pending);
                if(put.executeUpdate()!=1)return new long[3];
            }
            try(var read=sql.prepareStatement("SELECT tier,fuel,cycles FROM core_rawstone_devices WHERE device_id=?")){
                read.setString(1,id.toString());
                try(var rows=read.executeQuery()){return rows.next()?new long[]{rows.getInt(1),rows.getInt(2),rows.getLong(3)}:new long[3];}
            }
        }).whenComplete((stored,error)->main(()->{
            int level=stored==null?0:(int)stored[0];
            busy.remove(pos);
            if(error!=null||level<1||level>5){
                devices.remove(pos);
                if(error!=null)failure("Aktywacja RawStone "+id,error);
                Messages.error(event.getPlayer(),"Nie potwierdzono aktywacji RawStone. Zgłoś urządzenie do sprawdzenia.");
                return;
            }
            devices.put(pos,new Device(id,holder,plot.id(),plot.owner(),pos,level));
            power.put(pos,new Power((int)stored[1],stored[2]));
            delay(pos,level);
            queue.addLast(pos);
        }));
    }

    private static void bind(java.sql.PreparedStatement write,Device device) throws java.sql.SQLException{
        var at=device.pos();
        write.setString(1,device.plot()); write.setString(2,device.owner());
        write.setString(3,at.world().toString()); write.setInt(4,at.x()); write.setInt(5,at.y()); write.setInt(6,at.z());
        write.setString(7,device.id().toString()); write.setString(8,device.holder().toString());
    }
    private void delay(Pos pos,int level){deadlines.put(pos,System.currentTimeMillis()+RawStoneRules.tier(level).ticks()*50L);}
    private record Power(int fuel,long cycles) {}
    private final Map<Pos,Power> power=new HashMap<>();
    private static final int CYCLES_PER_COAL=30;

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
            Power supply=power.getOrDefault(at,new Power(0,0));
            World world=Bukkit.getWorld(at.world());
            Block block=loaded(at);
            var position=world==null?null:new Location(world,at.x(),at.y(),at.z());
            var plot=plots.at(position);
            // The registered generator and plot are authoritative while its chunk is unloaded.
            // If it is loaded, also verify that the physical barrel still exists.
            boolean registered=plot!=null&&plot.id().equals(device.plot())&&plot.owner().equals(device.owner())
                    &&(block==null||device.id().toString().equals(tag(block,ID)));
            boolean healthy=Bukkit.getTPS()[0]>=18&&Bukkit.getAverageTickTime()<45;
            updateHologram(device,block,registered,supply,healthy,now);
            if(registered&&healthy&&supply.fuel()>0&&!busy.contains(at)
                    &&deadlines.getOrDefault(at,0L)<=now)produce(device,supply,plot.ownerName());
        }
    }

    private static final int[] GLOW={0x56DDEB,0x68E6B6,0xFFD66E,0x68E6B6};

    private void updateHologram(Device device,Block block,boolean registered,Power supply,boolean healthy,long now){
        Pos at=device.pos();
        if(block==null||!registered){
            removeHologram(at);
            return;
        }
        long frame=now/250L;
        if(hologramFrames.getOrDefault(at,-1L)==frame)return;
        hologramFrames.put(at,frame);
        Location anchor=block.getLocation().add(.5,1.9,.5);
        if(anchor.getWorld().getNearbyPlayers(anchor,24).isEmpty()){
            TextDisplay display=holograms.remove(at);
            if(display!=null)display.remove();
            return;
        }
        var hologram=holograms.compute(at,(key,current)->current!=null&&current.isValid()?current:
                anchor.getWorld().spawn(anchor,TextDisplay.class,display->{
                    display.setPersistent(false);
                    display.setBillboard(Display.Billboard.CENTER);
                    display.setShadowed(true);
                    display.setViewRange(.6f);
                }));
        int phase=(int)(frame%GLOW.length);
        boolean working=supply.fuel()>0&&healthy&&!blockedStorage.contains(at);
        String status=working?TextWave.gradient("Zbiera"+".".repeat(phase+1),GLOW[phase],0xFFD976,true)
                :supply.fuel()==0?"&#FFCB71Brak węgla • PPM, aby zasilić"
                :blockedStorage.contains(at)?"&#FFCB71Oczekuje na magazyn":"&#FFCB71Przerwa wydajnościowa";
        hologram.text(Colors.color("&#FFE47A&lRAWSTONE &r&#687A8C• &#E8EEF6Poziom "+device.tier()
                +"\n"+status));
    }

    private void removeHologram(Pos at){
        hologramFrames.remove(at);
        TextDisplay display=holograms.remove(at);
        if(display!=null)display.remove();
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void chunkUnload(ChunkUnloadEvent event){
        for(Pos at:List.copyOf(hologramFrames.keySet())){
            if(at.world().equals(event.getWorld().getUID())&&(at.x()>>4)==event.getChunk().getX()
                    &&(at.z()>>4)==event.getChunk().getZ())removeHologram(at);
        }
    }

    private int productionPoints(String plotId){
        return devices.values().stream().filter(d->d.plot().equals(plotId)).mapToInt(d->RawStoneRules.points(d.tier())).sum();
    }

    private void produce(Device device,Power supply,String ownerName){
        Pos at=device.pos();
        if(!busy.add(at))return;
        int blocks=1200/RawStoneRules.tier(device.tier()).ticks();
        Map<String,Integer> output=new HashMap<>();
        output.put("COBBLESTONE",blocks);
        for(int i=0;i<blocks;i++){
            String drop=RawStoneRules.draw(ThreadLocalRandom.current());
            if(!drop.isEmpty())output.merge(drop,1,Integer::sum);
        }
        var next=new Power(supply.fuel()-1,supply.cycles()+1);
        deadlines.put(at,System.currentTimeMillis()+60_000L);
        plots.rawStoneWarehouse(device.plot(),device.owner(),Map.of(),output,productionPoints(device.plot()),
                (sql,before,after)->writePower(sql,device,supply,next)).whenComplete((ok,error)->main(()->{
            busy.remove(at);
            if(error!=null){blockedStorage.add(at);return;}
            blockedStorage.remove(at);
            power.put(at,next);
            if(next.cycles()%30==0){
                UUID owner=UUID.fromString(device.owner());
                String window="rawstone:"+owner+":"+(System.currentTimeMillis()/1_800_000L);
                economy.change(owner,ownerName,EconomyManager.Currency.MONEY,100,false,window,"RAWSTONE")
                        .exceptionally(failure->{plugin.getLogger().fine("RawStone MONEY: "+failure.getMessage());return null;});
            }
        }));
    }

    private static void writePower(java.sql.Connection sql,Device device,Power old,Power next)throws java.sql.SQLException{
        try(var update=sql.prepareStatement("UPDATE core_rawstone_devices SET fuel=?,cycles=? WHERE device_id=? AND world_uuid<>'' AND fuel=? AND cycles=?")){
            update.setInt(1,next.fuel());update.setLong(2,next.cycles());
            update.setString(3,device.id().toString());update.setInt(4,old.fuel());update.setLong(5,old.cycles());
            if(update.executeUpdate()!=1)throw new java.sql.SQLException("Nieaktualne zasilanie RawStone.");
        }
    }

    private void refuel(Player player,Device device){
        Pos at=device.pos();
        var supply=power.getOrDefault(at,new Power(0,0));
        if(supply.fuel()>120||!busy.add(at)){Messages.info(player,"Generator ma już zapas lub trwa zapis.");return;}
        var next=new Power(supply.fuel()+CYCLES_PER_COAL,supply.cycles());
        plots.rawStoneWarehouse(device.plot(),device.owner(),Map.of("COAL",1),Map.of(),productionPoints(device.plot()),
                (sql,before,after)->writePower(sql,device,supply,next)).whenComplete((ok,error)->main(()->{
            busy.remove(at);
            if(error!=null){if(player.isOnline())Messages.error(player,"Nie zasilono generatora. Sprawdź węgiel w magazynie działki.");return;}
            power.put(at,next);
            if(supply.fuel()==0)deadlines.put(at,System.currentTimeMillis()+60_000L);
            if(player.isOnline())Messages.success(player,"Pobrano 1 węgiel z magazynu. Zapas pracy: "+next.fuel()+" min.");
        }));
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
        String extra=RawStoneRules.draw(ThreadLocalRandom.current());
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
            Messages.error(player,"Do demontażu potrzebujesz Jedwabnego Dotyku i uprawnień działki.");return;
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
            deadlines.remove(at);
            blockedStorage.remove(at);
            removeHologram(at);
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
        if(!player.isSneaking())refuel(player,device);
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
        if(!active.test(player)||plot==null||!plot.owner(player.getUniqueId())){
            Messages.error(player,"Poziom generatora może ulepszyć właściciel działki.");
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
                device.plot(),productionPoints(device.plot())+RawStoneRules.points(1),(sql,before,after)->{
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
                    if(player.isOnline())Messages.error(player,"Ulepszenie kosztuje "+next.dollars()+" $.");
                }else if(cause instanceof IllegalArgumentException){
                    if(player.isOnline())Messages.error(player,cause.getMessage());
                }else{
                    failure("Ulepszenie RawStone "+tx,error);
                    if(player.isOnline())Messages.error(player,"Nie udało się potwierdzić ulepszenia. Spróbuj ponownie.");
                }
                return;
            }
            devices.put(at,new Device(device.id(),device.holder(),device.plot(),device.owner(),at,device.tier()+1));
            if(player.isOnline()){
                Messages.success(player,"Generator RawStone osiągnął poziom "+(device.tier()+1)+".");
                plots.refreshRawStone(player,plotId);
            }
        }));
    }

    private List<Device> plotDevices(String plotId){
        return devices.values().stream().filter(d->d.plot().equals(plotId)).toList();
    }

    public List<String> describe(String plotId){
        var rows=plotDevices(plotId);
        var result=new ArrayList<String>();
        result.add("&#70D6E8Generatory RawStone: "+rows.size()+"/"+plots.state().meta(plotId).rawStoneSlots());
        result.add("&#BBC8D7Więcej miejsc kupisz w Ulepszeniach działki.");
        for(var device:rows){
            var block=loaded(device.pos());
            String state=blockedStorage.contains(device.pos())?"Oczekuje na magazyn":
                    block==null?"Produkcja offline":samePlot(device,block)?"Gotowy":"Nieodpowiednie warunki";
            result.add("&#BBC8D7Poziom "+device.tier()+" • "+state+" • paliwo "+power.getOrDefault(device.pos(),new Power(0,0)).fuel()+" min");
        }
        return result;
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
        holograms.values().forEach(TextDisplay::remove);
        holograms.clear();
        hologramFrames.clear();
    }
}
