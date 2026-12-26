package pl.lokos.core.production;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.economy.IncomeBudget;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.helpers.PolishMaterials;
import pl.lokos.core.items.SpecialItemService;
import pl.lokos.core.market.AutoSellPrices;
import pl.lokos.core.market.DemandRotation;
import pl.lokos.core.market.MarketOrdersService;
import pl.lokos.core.market.MarketOrdersState;
import pl.lokos.core.plots.FarmerActivity;
import pl.lokos.core.plots.PlotEconomy;
import pl.lokos.core.plots.PlotIndustry;
import pl.lokos.core.plots.SellerSetup;
import pl.lokos.core.plots.PlotIndustry.Facing;
import pl.lokos.core.plots.PlotIndustry.Kind;
import pl.lokos.core.plots.PlotIndustry.Metric;
import pl.lokos.core.plots.PlotIndustry.Mode;
import pl.lokos.core.plots.PlotIndustry.Pos;
import pl.lokos.core.plots.PlotIndustry.Rule;
import pl.lokos.core.plots.PlotWarehouseCapacity;
import pl.lokos.core.plots.PlotRight;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.plots.PlotsState;

/**
 * RawCraft Industry on the server: the warehouse port, the AutoSprzedawca and the industry centre of a plot. All goods and
 * settings live in {@link PlotIndustry} inside the plot document; blocks are only the visible side of it. Movement needs
 * no loaded chunks, runs only while the server runs and stops when the server is short of time.
 */
public final class IndustryService implements Listener,AutoCloseable {
    private static final NamespacedKey DEVICE=new NamespacedKey("core","industry_device");
    private static final long LIMIT_RETRY_MS=30*60_000L;
    private static final int[] GRID={10,11,12,13,14,15,16,19,20,21,22,23,24,25,28,29,30,31,32,33,34};
    private final JavaPlugin plugin;
    private final PlotsManager plots;
    private final SpecialItemService items;
    private final EconomyManager economy;
    private final Supplier<MarketOrdersService> orders;
    private final RawStoneService rawStone;
    private final SpawnerService spawners;
    private final Predicate<Player> active;
    private final ProductionMenu menus;
    private final List<BukkitTask> tasks=new ArrayList<>();
    private final Set<String> selling=new HashSet<>();
    private final Set<String> changing=new HashSet<>();
    private static final long OFFER_EVERY_MS=60_000L;
    private final Map<String,Long> nextOffer=new HashMap<>(),listed=new HashMap<>();
    /** Why no new offer goes on the market. */
    private final Map<String,String> offerRefusal=new HashMap<>();
    private boolean moving,closed,hooked;
    private final TreasuryService treasury;
    private final FarmPicker farms;
    private final DeviceHolograms holograms;
    private Set<Block> labelled=Set.of();
    public TreasuryService treasury(){return treasury;}

    public IndustryService(JavaPlugin plugin,PlotsManager plots,SpecialItemService items,EconomyManager economy,Supplier<MarketOrdersService> orders,
                           RawStoneService rawStone,SpawnerService spawners,Predicate<Player> active){
        this.plugin=plugin;this.plots=plots;this.items=items;this.economy=economy;this.orders=orders;
        this.rawStone=rawStone;this.spawners=spawners;this.active=active;holograms=rawStone.holograms();
        menus=new ProductionMenu(plugin,active);
        rawStone.menus(menus,this::centre);
        spawners.menus(menus,this::centre);
        treasury=new TreasuryService(plugin,plots,economy,menus,this::centre);
        farms=new FarmPicker(plugin,plots,menus,(player,id)->plots.show(player,id,"farmer"));
        plots.setIndustryOpener((player,id,view)->{
            var plot=plots.state().plots().get(id);
            if(plot==null){Messages.error(player,"Tej działki już nie ma.");return;}
            if(!view.equals("skarbiec")&&!plots.mayUse(player,plot,"magazyn")){Messages.error(player,PlotRight.MAGAZYN.missing());return;}
            if(view.equals("spawnery"))spawners.openPlot(player,plot.id());else if(view.equals("skarbiec"))treasury.open(player,plot.id());else if(view.equals("farmy"))farms.open(player,plot.id());else centre(player,plot.id());
        });
        var scheduler=Bukkit.getScheduler();
        tasks.add(scheduler.runTaskTimer(plugin,this::transport,200L,200L));
        tasks.add(scheduler.runTaskTimer(plugin,this::sell,260L,100L));
        tasks.add(scheduler.runTaskTimer(plugin,this::reconcile,600L,600L));
        tasks.add(scheduler.runTaskTimer(plugin,this::labels,100L,20L));
        tasks.add(scheduler.runTaskTimer(plugin,this::looks,110L,40L));
    }

    // ---- movement and sales --------------------------------------------------------------------------------------

    private static boolean healthy(){return Bukkit.getTPS()[0]>=18&&Bukkit.getAverageTickTime()<45;}
    private void transport(){
        if(closed||moving||!healthy()||!plots.ready().isDone()||plots.ready().isCompletedExceptionally())return;
        boolean needed=false;
        for(var entry:plots.state().metadata().entrySet()){
            var industry=entry.getValue().industry();
            if(industry.treasury()&&industry.seller().placed()&&industry.seller().enabled())needed=true;
        }
        if(!needed)return;
        moving=true;
        long now=System.currentTimeMillis();
        // One write for the whole server; the paths are computed on the storage thread from the newest state.
        plots.industry(old->{
            PlotsState next=old;
            for(var entry:old.metadata().entrySet()){
                var plot=old.plots().get(entry.getKey());
                if(plot==null)continue;
                var industry=entry.getValue().industry();
                if(!industry.treasury())continue; // nowhere to put the money: the goods stay in the warehouse
                var move=industry.transport(plot.warehouse(),now);
                if(move!=null){industry=move.industry();next=next.update(plot.id(),p->p.withWarehouse(move.stock()));}
                // What the owner sells to the server goes in the same write.
                var sale=industry.serverSale(now,IncomeBudget.day(now));
                var treasury=entry.getValue().treasury();
                if(sale!=null)try{treasury=treasury.earn(sale.cents(),IncomeBudget.day(now),now);industry=sale.industry();}
                catch(IllegalArgumentException|ArithmeticException fullTreasury){sale=null;}
                if(move==null&&sale==null)continue;
                var done=industry;var paid=treasury;
                next=next.withMeta(plot.id(),m->m.withIndustry(done).withTreasury(paid));
            }
            return next;
        }).whenComplete((ok,error)->main(()->{
            moving=false;
            if(error!=null)plugin.getLogger().log(Level.WARNING,"Transport przemysłowy: cykl nie został zapisany, ponowię.",error);
        }));
    }
    private void sell(){
        var market=orders.get();
        if(closed||market==null||!market.loaded()||!healthy())return;
        if(!hooked){hooked=true;market.market().setDeviceAccount(this::treasuryOf);}
        long now=System.currentTimeMillis();int started=0;
        // A different order every time: with many sellers nobody waits behind the same four plots.
        var waiting=new ArrayList<>(plots.state().plots().values());
        java.util.Collections.shuffle(waiting);
        for(var plot:waiting){
            if(started>=4)return;
            var industry=plots.state().meta(plot.id()).industry();
            if(!industry.treasury()||!industry.seller().placed()||!industry.seller().enabled()||industry.seller().buffer().isEmpty()||selling.contains(plot.id()))continue;
            if(sellToPlayers(market,plot,industry,now)||offerOnMarket(market,plot,industry,now))started++;
        }
    }
    private boolean sellToPlayers(MarketOrdersService market,PlotsState.Plot plot,PlotIndustry industry,long now){
        for(var order:market.state().activeOrders(now)){
            int have=industry.seller().buffer().getOrDefault(order.material(),0);
            if(have<1||!industry.marketAllowed(order.material())||order.unitCents()<industry.seller().rules().get(order.material()).minCents())continue;
            if(plot.memberOrOwner(UUID.fromString(order.buyer())))continue;
            int amount=Math.min(have,order.left());
            String id=plot.id(),owner=plot.owner();
            selling.add(id);
            market.autoFill(plots.document(),old->{
                var current=owned(old,id,owner);var fresh=old.meta(id).industry();
                if(current.memberOrOwner(UUID.fromString(order.buyer()))||!fresh.marketAllowed(order.material())
                        ||order.unitCents()<fresh.seller().rules().get(order.material()).minCents())
                    throw new IllegalArgumentException("Ustawienia AutoSprzedawcy zmieniły się.");
                long at=System.currentTimeMillis();
                long income=Math.multiplyExact(order.unitCents(),(long)amount);
                return old.withMeta(id,m->m.withIndustry(fresh.sold(order.material(),amount,income,false,order.buyerName(),at,IncomeBudget.day(at)))
                        .withTreasury(m.treasury().earn(income,IncomeBudget.day(at),at)));
            },order.id(),owner,plot.ownerName(),amount).whenComplete((ok,error)->finished(id,error));
            return true;
        }
        return false;
    }
    /** In its last hour every market offer is 5% cheaper; the price is raised so that even then it is not below the owner's minimum. */
    static long offerPrice(long minCents,int amount){return Math.ceilDiv(Math.multiplyExact(minCents*100,(long)amount),95L);}
    private boolean offerOnMarket(MarketOrdersService market,PlotsState.Plot plot,PlotIndustry industry,long now){
        String id=plot.id(),owner=plot.owner();
        if(nextOffer.getOrDefault(id,0L)>now)return false;
        for(String material:new TreeMap<>(industry.seller().buffer()).keySet()){
            Material type=Material.matchMaterial(material);
            int amount=type==null?0:industry.offerReady(material,type.getMaxStackSize(),now);
            if(amount<1||listed.getOrDefault(id+":"+material,0L)>now)continue;
            Rule rule=industry.seller().rules().get(material);
            var offer=market.market().deviceOffer(UUID.fromString(owner),plot.ownerName(),type,amount,offerPrice(rule.minCents(),amount));
            int most=PlotIndustry.offers(industry.seller().level());
            nextOffer.put(id,now+OFFER_EVERY_MS);selling.add(id);
            plots.document().updateCommitted(old->{
                owned(old,id,owner);var fresh=old.meta(id).industry();
                if(!rule.equals(fresh.seller().rules().get(material))||fresh.offerReady(material,amount,System.currentTimeMillis())!=amount)
                    throw new IllegalArgumentException("Ustawienia AutoSprzedawcy zmieniły się.");
                return old.withMeta(id,m->m.withIndustry(fresh.offered(material,amount)));
            },(sql,before,after)->market.market().repository().listFromDevice(sql,offer,most)).whenComplete((ok,error)->main(()->{
                selling.remove(id);
                if(error==null){offerRefusal.remove(id);listed.put(id+":"+material,now+OFFER_EVERY_MS);market.market().announce(offer);return;}
                Throwable cause=error;while(cause.getCause()!=null)cause=cause.getCause();
                // One offer per material and the owner's limit are ordinary situations: look again later.
                listed.put(id+":"+material,System.currentTimeMillis()+LIMIT_RETRY_MS);
                if(cause instanceof IllegalArgumentException){if(cause.getMessage()!=null&&!cause.getMessage().startsWith("Oferta tego"))offerRefusal.put(id,cause.getMessage());}
                else plugin.getLogger().log(Level.WARNING,"AutoSprzedawca działki "+id+": oferta nie została zapisana, ponowię.",error);
            }));
            return true;
        }
        return false;
    }
    /** A device's offer is being bought: its income and statistics go to the plot in the same commit as the sale. */
    private pl.lokos.core.market.MarketService.Settlement<PlotsState> treasuryOf(pl.lokos.core.market.MarketListing offer,String buyer,long income){
        String owner=offer.sellerId().toString();
        for(var plot:plots.state().plots().values()){
            var seller=plots.state().meta(plot.id()).industry().seller();
            if(!plot.owner().equals(owner)||seller.items()+seller.rules().size()<1)continue;
            String id=plot.id();
            return new pl.lokos.core.market.MarketService.Settlement<>(plots.document(),old->{
                owned(old,id,owner);long at=System.currentTimeMillis();
                return old.withMeta(id,m->m.withIndustry(m.industry().offerSold(offer.material(),offer.quantity(),income,buyer==null?"gracz":buyer,at))
                        .withTreasury(m.treasury().earn(income,IncomeBudget.day(at),at)));
            });
        }
        return null; // The plot is gone: the owner is paid like for an ordinary offer.
    }
    private static PlotsState.Plot owned(PlotsState state,String id,String owner){
        var plot=state.plots().get(id);
        if(plot==null||!plot.owner().equals(owner))throw new IllegalArgumentException("Działka zmieniła właściciela.");
        return plot;
    }
    private void finished(String id,Throwable error){
        main(()->{
            selling.remove(id);
            if(error==null)return;
            Throwable cause=error;
            while(cause.getCause()!=null)cause=cause.getCause();
            if(!(cause instanceof IllegalArgumentException)&&!(cause instanceof IllegalStateException))
                plugin.getLogger().log(Level.WARNING,"AutoSprzedawca działki "+id+": sprzedaż nie została zapisana, ponowię.",error);
        });
    }

    // ---- blocks --------------------------------------------------------------------------------------------------

    private static String tag(Block block){
        return block.getState(false) instanceof TileState tile?tile.getPersistentDataContainer().get(DEVICE,PersistentDataType.STRING):null;
    }
    /** Is this block one of the plot devices (port, seller or a retired hopper)? */
    public static boolean device(Block block){return kind(block)!=null;}
    private static Kind kind(Block block){
        String name=switch(block.getType()){case HOPPER,DROPPER,BARREL,BLAST_FURNACE->tag(block);default->null;};
        if(name==null)return null;
        try{return Kind.valueOf(name);}catch(IllegalArgumentException old){return null;}
    }
    private Kind kind(ItemStack item){
        if(item==null||!item.hasItemMeta())return null;
        for(Kind kind:Kind.values())if(items.isSpecial(item,kind.item()))return kind;
        return null;
    }
    private static Pos pos(Block block){return new Pos(block.getX(),block.getY(),block.getZ());}

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void check(BlockPlaceEvent event){
        Kind kind=kind(event.getItemInHand());
        if(kind==null)return;
        Player player=event.getPlayer();
        if(kind.retired()){event.setCancelled(true);main(()->takeBack(player));return;}
        var plot=plots.at(event.getBlockPlaced().getLocation());
        String problem=null;
        if(plot==null)problem="To urządzenie postawisz tylko na działce.";
        else if(!plots.mayUse(player,plot,"buduj"))problem=PlotRight.BUDUJ.missing();
        else if(player.getGameMode()!=org.bukkit.GameMode.SURVIVAL)problem="To urządzenie postawisz w trybie Survival.";
        else if(!active.test(player))problem="Nie możesz teraz postawić urządzenia. Skończ walkę i spróbuj ponownie.";
        else{
            var industry=plots.state().meta(plot.id()).industry();
            if(industry.count(kind)>=kind.limit())problem=kind.limit()==1?"Na działce może stać tylko jeden "+(kind==Kind.SPRZEDAWCA?"AutoSprzedawca.":"Skarbiec."):"Limit na działkę: "+kind.limit()+"× "+kind.label()+".";
            else if(changing.contains(plot.id()))problem="Poprzednie urządzenie jeszcze się zapisuje. Spróbuj za chwilę.";
        }
        if(problem!=null){event.setCancelled(true);Messages.error(player,problem);}
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void place(BlockPlaceEvent event){
        Kind kind=kind(event.getItemInHand());
        if(kind==null)return;
        Block block=event.getBlockPlaced();Player player=event.getPlayer();
        var plot=plots.at(block.getLocation());
        DeviceModels.placed(block,player);
        if(plot==null||!(block.getState() instanceof TileState tile))return;
        tile.getPersistentDataContainer().set(DEVICE,PersistentDataType.STRING,kind.name());
        tile.update(false,false);
        Facing facing=block.getBlockData() instanceof Directional directional?Facing.of(directional.getFacing().name()):Facing.DOWN;
        Pos at=pos(block);String id=plot.id();
        changing.add(id);
        plots.industry(old->old.withMeta(id,m->m.withIndustry(m.industry().place(at,kind,facing)))).whenComplete((ok,error)->main(()->{
            changing.remove(id);
            if(error!=null){
                // Not registered: the block goes back to the player who placed it.
                if(kind(block)==kind){block.setType(Material.AIR,false);give(player,block,items.create(kind.item()));}
                explain(player,error,"Nie udało się zapisać urządzenia. Wróciło do Ciebie.");
                return;
            }
            looks();
            if(!player.isOnline())return;
            if(kind==Kind.SKARBIEC){
                Messages.success(player,"Skarbiec stoi! Tu trafiają pieniądze z AutoSprzedawcy i klucze za rangi działki. Kliknij go prawym.");
                pl.lokos.core.gui.Celebration.play(player,"SKARBIEC DZIAŁKI","Działka może zarabiać",false);
                if(plots.state().meta(id).industry().seller().placed())tellNext(player,id);
                return;
            }
            Messages.success(player,"Postawiono: "+kind.label()+". Kliknij prawym, aby otworzyć ustawienia. Kucnij i kliknij pustą ręką, aby obrócić.");
            tellNext(player,id);
        }));
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void dismantle(BlockBreakEvent event){
        Block block=event.getBlock();Kind kind=kind(block);
        if(kind==null)return;
        event.setCancelled(true);
        Player player=event.getPlayer();var plot=plots.at(block.getLocation());
        if(!active.test(player)||plot!=null&&!plots.mayUse(player,plot,"niszcz")){Messages.error(player,"Nie masz prawa niszczyć na tej działce.");return;}
        Pos at=pos(block);
        if(plot==null||!plots.state().meta(plot.id()).industry().devices().containsKey(at.key())){
            // The plot is gone or the entry was already removed: only the block is left.
            block.setType(Material.AIR,false);if(rawStone.models()!=null)rawStone.models().hide(block);
            if(kind.retired())refund(player,block.getLocation(),kind.refund(),1);else give(player,block,items.create(kind.item()));
            return;
        }
        if(kind.retired()){retire(plot);Messages.info(player,"Ten blok nie jest już potrzebny. Materiały wrócą do magazynu działki.");return;}
        String id=plot.id();
        if(kind!=Kind.PORT&&!plots.mayUse(player,plot,"urzadzenia")){Messages.error(player,PlotRight.URZADZENIA.missing());return;}
        if(selling.contains(id)||!changing.add(id)){Messages.info(player,"Urządzenie właśnie pracuje. Spróbuj za chwilę.");return;}
        plots.industry(old->{
            var industry=old.meta(id).industry();
            PlotsState next=old;
            if(kind==Kind.SPRZEDAWCA){
                var back=industry.emptyBuffer(old.plots().get(id).warehouse());
                next=old.update(id,p->p.withWarehouse(back.stock()));industry=back.industry();
                if(!old.meta(id).industry().seller().buffer().isEmpty())PlotWarehouseCapacity.requireRoom(next.plots().get(id),next.meta(id));
            }
            var left=industry.remove(at,kind);
            return next.withMeta(id,m->m.withIndustry(left));
        }).whenComplete((ok,error)->main(()->{
            changing.remove(id);
            if(error!=null){explain(player,error,"Nie udało się zdjąć urządzenia. Spróbuj ponownie.");return;}
            if(kind(block)==kind)block.setType(Material.AIR,false);
            if(rawStone.models()!=null)rawStone.models().hide(block);
            give(player,block,items.create(kind.item()));
            if(player.isOnline())Messages.success(player,kind==Kind.SPRZEDAWCA?"Zdjęto AutoSprzedawcę. Towar wrócił do magazynu, a poziom i ustawienia zostają na działce."
                    :kind==Kind.SKARBIEC?"Zdjęto Skarbiec. Pieniądze i klucze są bezpieczne i czekają, aż postawisz go znowu. Do tego czasu działka nie zarabia.":"Zdjęto: "+kind.label()+".");
        }));
    }
    private static void give(Player player,Block block,ItemStack item){
        if(player.isOnline()){
            for(ItemStack extra:player.getInventory().addItem(item).values())block.getWorld().dropItem(block.getLocation().add(.5,.5,.5),extra).setOwner(player.getUniqueId());
        }else block.getWorld().dropItem(block.getLocation().add(.5,.5,.5),item).setOwner(player.getUniqueId());
    }
    /** Materials of retired devices, straight to the player. */
    private static void refund(Player player,org.bukkit.Location at,Map<String,Integer> materials,int amount){
        materials.forEach((material,each)->{
            Material type=Material.valueOf(material);
            for(int left=each*amount;left>0;left-=type.getMaxStackSize()){
                var stack=new ItemStack(type,Math.min(left,type.getMaxStackSize()));
                for(ItemStack extra:player.getInventory().addItem(stack).values())at.getWorld().dropItem(at.clone().add(.5,.5,.5),extra).setOwner(player.getUniqueId());
            }
        });
    }
    /** Retired items in a player's inventory turn back into their materials. */
    private void takeBack(Player player){
        if(!player.isOnline()||!active.test(player)||player.getGameMode()!=org.bukkit.GameMode.SURVIVAL)return;
        var bag=player.getInventory();var found=new java.util.LinkedHashMap<String,Integer>();
        for(int slot=0;slot<bag.getSize();slot++){
            ItemStack item=bag.getItem(slot);String old=retiredItem(item);
            if(old==null)continue;
            found.merge(old,item.getAmount(),Integer::sum);bag.setItem(slot,null);
        }
        if(found.isEmpty())return;
        found.forEach((id,amount)->refund(player,player.getLocation(),pl.lokos.core.items.RetiredItems.refund(id),amount));
        Messages.info(player,"Nie są już potrzebne: "+found.entrySet().stream().map(e->pl.lokos.core.items.RetiredItems.name(e.getKey())+" ×"+e.getValue())
                .collect(java.util.stream.Collectors.joining(", "))+". Oddaliśmy Ci za nie materiały.");
    }
    /** Id of a genuine item no feature uses any more, or null. */
    private String retiredItem(ItemStack item){
        if(item==null||!item.hasItemMeta())return null;
        for(String id:pl.lokos.core.items.RetiredItems.ids())if(items.isSpecial(item,id))return id;
        return null;
    }
    /** Placed hoppers and splitters in loaded terrain: the blocks disappear, the materials go to the plot warehouse. Returns true when there was something to do. */
    private boolean retire(PlotsState.Plot plot){
        World world=Bukkit.getWorld(UUID.fromString(plot.world()));String id=plot.id();
        if(world==null||changing.contains(id))return false;
        var places=plots.state().meta(id).industry().devices().entrySet().stream().filter(e->e.getValue().kind().retired()).map(e->Pos.parse(e.getKey()))
                .filter(at->world.isChunkLoaded(at.x()>>4,at.z()>>4)).toList();
        if(places.isEmpty())return false;
        changing.add(id);
        plots.industry(old->{
            var current=old.plots().get(id);
            if(current==null)return old;
            var back=old.meta(id).industry().retire(places,current.warehouse());
            return old.update(id,p->p.withWarehouse(back.stock())).withMeta(id,m->m.withIndustry(back.industry()));
        }).whenComplete((ok,error)->main(()->{
            changing.remove(id);
            if(error!=null){plugin.getLogger().log(Level.WARNING,"Wycofane leje działki "+id+": ponowię.",error);return;}
            for(Pos at:places){
                if(!world.isChunkLoaded(at.x()>>4,at.z()>>4))continue;
                Block block=world.getBlockAt(at.x(),at.y(),at.z());Kind kind=kind(block);
                if(kind!=null&&kind.retired())block.setType(Material.AIR,false);
            }
            for(Player member:Bukkit.getOnlinePlayers())if(plot.memberOrOwner(member.getUniqueId()))
                Messages.info(member,"Zdjęliśmy z działki leje i rozdzielacze ("+places.size()+"). Port podaje towar bez nich, a materiały są w magazynie działki.");
        }));
        return true;
    }
    // ---- the block of the treasury for plots older than it ------------------------------------------------------------------
    private static boolean waitsForTreasury(pl.lokos.core.plots.PlotMeta meta){
        var treasury=meta.treasury();
        return !treasury.given()&&!meta.industry().treasury()&&(meta.industry().seller().placed()||treasury.cents()>0||treasury.earned()>0)
                &&meta.storageItems().size()<PlotWarehouseCapacity.MAX_ITEMS;
    }
    private boolean giving;
    /** A plot that already earned money gets the block for free, once: it waits in the warehouse. */
    private void giveTreasuries(){
        var state=plots.state();
        var waiting=giving?List.<String>of():state.plots().keySet().stream().filter(id->waitsForTreasury(state.meta(id))).toList();
        if(!waiting.isEmpty()){
            var blocks=new HashMap<String,String>();
            for(String id:waiting)blocks.put(id,pl.lokos.core.plots.PlotStorageCodec.encode(items.create(Kind.SKARBIEC.item())));
            giving=true;
            plots.industry(old->{
                PlotsState next=old;
                for(var entry:blocks.entrySet()){
                    if(!old.plots().containsKey(entry.getKey())||!waitsForTreasury(old.meta(entry.getKey())))continue;
                    next=next.withMeta(entry.getKey(),m->{var stored=new ArrayList<>(m.storageItems());stored.add(entry.getValue());return m.withStorageItems(stored).withTreasury(m.treasury().withGiven());});
                }
                return next;
            }).whenComplete((ok,error)->main(()->{giving=false;if(error!=null)plugin.getLogger().log(Level.WARNING,"Nie dodano skarbców do magazynów działek, ponowię.",error);}));
        }
        long now=System.currentTimeMillis();
        for(Player player:Bukkit.getOnlinePlayers()){
            var plot=plots.memberPlot(player);
            if(plot==null)continue;
            var meta=state.meta(plot.id());
            if(meta.industry().treasury()||!meta.industry().seller().placed()&&meta.treasury().keysTotal()==0||now-reminded.getOrDefault(player.getUniqueId(),0L)<30*60_000L)continue;
            reminded.put(player.getUniqueId(),now);
            Messages.info(player,(meta.industry().seller().placed()?"AutoSprzedawca stoi, bo działka nie ma Skarbca. ":"Klucze działki czekają na Skarbiec. ")
                    +(meta.treasury().given()?"Dostaliście go za darmo: leży w magazynie działki. Wyjmij go i postaw.":"Zrób go w /crafting → Działkowe i postaw na działce."));
        }
    }
    private final Map<UUID,Long> reminded=new HashMap<>();
    /** After a crash the world may be older than the database: an entry without its block is dropped (goods return first). */
    private void reconcile(){
        if(closed||!plots.ready().isDone()||plots.ready().isCompletedExceptionally())return;
        for(Player player:Bukkit.getOnlinePlayers())takeBack(player);
        giveTreasuries();
        for(var plot:plots.state().plots().values()){
            var industry=plots.state().meta(plot.id()).industry();
            if(industry.devices().isEmpty()||changing.contains(plot.id())||selling.contains(plot.id())||retire(plot))continue;
            World world=Bukkit.getWorld(UUID.fromString(plot.world()));
            if(world==null)continue;
            for(var entry:industry.devices().entrySet()){
                Pos at=Pos.parse(entry.getKey());
                if(!world.isChunkLoaded(at.x()>>4,at.z()>>4)||kind(world.getBlockAt(at.x(),at.y(),at.z()))==entry.getValue().kind())continue;
                String id=plot.id();Kind kind=entry.getValue().kind();
                changing.add(id);
                plots.industry(old->{
                    var fresh=old.meta(id).industry();
                    if(!fresh.devices().containsKey(at.key()))return old;
                    PlotsState next=old;
                    if(kind==Kind.SPRZEDAWCA){var back=fresh.emptyBuffer(old.plots().get(id).warehouse());next=old.update(id,p->p.withWarehouse(back.stock()));fresh=back.industry();}
                    var left=fresh.remove(at,kind);
                    return next.withMeta(id,m->m.withIndustry(left));
                }).whenComplete((ok,error)->main(()->changing.remove(id)));
                break;
            }
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void interact(PlayerInteractEvent event){
        Block block=event.getClickedBlock();
        if(event.getAction()!=Action.RIGHT_CLICK_BLOCK||block==null)return;
        Kind kind=kind(block);
        if(kind==null)return;
        // Sneaking with a block in hand still builds against the device.
        if(event.getPlayer().isSneaking()&&event.getItem()!=null&&event.getItem().getType().isBlock()){event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);return;}
        event.setCancelled(true);
        if(event.getHand()!=EquipmentSlot.HAND||!active.test(event.getPlayer()))return;
        var plot=plots.at(block.getLocation());Player player=event.getPlayer();
        if(plot==null||(kind==Kind.SKARBIEC?!plot.memberOrOwner(player.getUniqueId()):!plots.mayUse(player,plot,"magazyn"))){Messages.error(player,"To urządzenie obsługuje ekipa działki.");return;}
        if(kind.retired()){if(!retire(plot))Messages.info(player,"Ten blok nie jest już potrzebny. Zdejmij go, a odzyskasz materiały.");return;}
        if(!plots.state().meta(plot.id()).industry().devices().containsKey(pos(block).key())){Messages.info(player,"To urządzenie nie jest podłączone. Zdejmij je i postaw ponownie.");return;}
        if(player.isSneaking()&&event.getItem()==null){rawStone.turn(player,plot,block);return;}
        if(kind==Kind.SPRZEDAWCA)seller(player,plot.id());else if(kind==Kind.SKARBIEC)treasury.open(player,plot.id());else device(player,plot.id(),pos(block));
    }
    private static boolean industry(org.bukkit.inventory.Inventory inventory){
        var at=inventory.getLocation();
        return at!=null&&at.getWorld().isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4)&&kind(at.getBlock())!=null;
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void hopper(InventoryMoveItemEvent event){if(industry(event.getSource())||industry(event.getDestination()))event.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void pickup(InventoryPickupItemEvent event){if(industry(event.getInventory()))event.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void dispense(BlockDispenseEvent event){if(kind(event.getBlock())!=null)event.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void blast(EntityExplodeEvent event){event.blockList().removeIf(block->kind(block)!=null);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void blast(BlockExplodeEvent event){event.blockList().removeIf(block->kind(block)!=null);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void piston(BlockPistonExtendEvent event){if(event.getBlocks().stream().anyMatch(block->kind(block)!=null))event.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void piston(BlockPistonRetractEvent event){if(event.getBlocks().stream().anyMatch(block->kind(block)!=null))event.setCancelled(true);}

    // ---- panels --------------------------------------------------------------------------------------------------

    private record Open(PlotsState.Plot plot,PlotIndustry industry,boolean manager){}
    private Open open(Player player,String id){
        var plot=plots.state().plots().get(id);
        if(plot==null||!plots.mayUse(player,plot,"magazyn"))throw new ProductionMenu.Gone();
        return new Open(plot,plots.state().meta(id).industry(),plots.mayUse(player,plot,"urzadzenia"));
    }
    /** Saves a setting. Every setting is checked again on the newest state, so two clicks cannot overwrite each other. */
    private void change(Player player,String id,UnaryOperator<PlotIndustry> edit){
        var plot=plots.state().plots().get(id);
        if(plot==null||!plots.mayUse(player,plot,"urzadzenia")){Messages.error(player,PlotRight.URZADZENIA.missing());return;}
        if(!changing.add(id)){Messages.info(player,"Poprzednia zmiana jeszcze się zapisuje.");return;}
        var before=setup(id).next();
        plots.industry(old->{
            var current=old.plots().get(id);
            if(current==null)throw new IllegalArgumentException("Ta działka już nie istnieje.");
            return old.withMeta(id,m->m.withIndustry(edit.apply(m.industry())));
        }).whenComplete((ok,error)->main(()->{
            changing.remove(id);
            if(error!=null)explain(player,error,"Nie udało się zapisać. Spróbuj ponownie.");
            else if(player.isOnline()&&plots.state().plots().containsKey(id)){
                // Only a finished step moves the guide forward; ordinary price changes stay silent.
                var after=setup(id).next();
                if(before!=null&&(after==null||after.ordinal()>before.ordinal()))tellNext(player,id);
            }
            menus.refresh(player);
        }));
    }

    // ---- step by step guide ----------------------------------------------------------------------------------------

    private SellerSetup setup(String id){
        var plot=plots.state().plots().get(id);
        return new SellerSetup(plots.state().meta(id).industry(),plot==null?java.util.Map.of():plot.warehouse());
    }
    /** One chat message with the next missing thing; a click opens the whole guide. Quiet on plots without a seller or a port. */
    private void tellNext(Player player,String id){
        var setup=setup(id);var step=setup.next();
        String button=" &#70D6E8[Pokaż wszystkie kroki]";
        var line=step==null?"&#89E5B0AutoSprzedawca jest gotowy i sprzedaje."+button
                :"&#FFE47AKrok "+step.number()+" z "+SellerSetup.Step.COUNT+": &#E8EEF6"+step.title()+". &#BBC8D7"+how(id,setup,step).getFirst()+button;
        player.sendMessage(pl.lokos.core.helpers.Colors.color(line).clickEvent(net.kyori.adventure.text.event.ClickEvent.callback(
                audience->{if(audience instanceof Player reader&&reader.isOnline()&&reader.getUniqueId().equals(player.getUniqueId()))guide(reader,id);},
                net.kyori.adventure.text.event.ClickCallback.Options.builder().uses(net.kyori.adventure.text.event.ClickCallback.UNLIMITED_USES)
                        .lifetime(java.time.Duration.ofMinutes(30)).build())));
    }
    private static String names(List<String> materials){
        return String.join(", ",materials.stream().limit(3).map(IndustryService::name).toList())+(materials.size()>3?" i inne":"");
    }
    /** What exactly to do now. The first line stands alone in the chat message. */
    private List<String> how(String id,SellerSetup setup,SellerSetup.Step step){
        return switch(step){
            case SELLER->List.of("Zrób go w /crafting → Działkowe i postaw na działce.","Na działce może stać tylko jeden.");
            case TREASURY->List.of(plots.state().meta(id).treasury().given()?"Dostałeś go od nas: leży w magazynie działki. Wyjmij go i postaw.":"Zrób go w /crafting → Działkowe i postaw na działce.",
                    "Do niego trafiają wszystkie pieniądze z urządzeń.","Bez skarbca działka nie zarabia, a towar czeka w magazynie.");
            case PORT->List.of("Zrób go w /crafting → Działkowe i postaw w dowolnym miejscu działki.",
                    "Wygląda jak beczka. Bierze towar z magazynu działki","i sam podaje go do AutoSprzedawcy.");
            case PORT_MATERIAL->List.of("Kliknij port prawym i wybierz, co ma wysyłać, np. żelazo.","Możesz wybrać kilka materiałów.");
            case RULE->List.of("Port wysyła: "+names(setup.sent())+". Dodaj to samo w AutoSprzedawcy.","Potem ustaw, komu i za ile ma sprzedawać.");
            case STOCK->List.of("W magazynie brakuje: "+names(setup.ready())+". Włóż towar przez /dzialka → Magazyn.",
                    "Towar w zwykłej skrzyni się nie sprzeda.","Minimalny zapas też zostaje na działce.");
            case ENABLED->List.of("Kliknij AutoSprzedawcę prawym i włącz sprzedaż.","Od tej chwili sam bierze towar z magazynu.");
        };
    }
    private static Material icon(SellerSetup.Step step){
        return switch(step){case SELLER->Material.BLAST_FURNACE;case TREASURY->Material.GOLD_BLOCK;case PORT->Material.BARREL;case PORT_MATERIAL->Material.IRON_INGOT;
            case RULE->Material.NAME_TAG;case STOCK->Material.CHEST;case ENABLED->Material.LEVER;};
    }
    private static String clickText(SellerSetup.Step step){
        return switch(step){case SELLER,TREASURY,PORT->"Kliknij, aby otworzyć /crafting";case PORT_MATERIAL->"Kliknij, aby wybrać materiał";
            case RULE->"Kliknij, aby dodać materiał";case STOCK->"Kliknij, aby otworzyć magazyn";case ENABLED->"Kliknij, aby włączyć";};
    }
    public void guide(Player player,String id){
        menus.open(player,45,"AutoSprzedawca krok po kroku",view->{
            Open now=open(player,id);var setup=setup(id);var next=setup.next();
            long ready=java.util.Arrays.stream(SellerSetup.Step.values()).filter(setup::done).count();
            view.put(4,next==null?Material.LIME_DYE:Material.WRITABLE_BOOK,next==null?"&#89E5B0Wszystko gotowe":"&#FFE47ACo teraz zrobić?",next==null
                    ?List.of("&#BBC8D7AutoSprzedawca sam bierze towar i go sprzedaje.","&#BBC8D7Pieniądze trafiają do skarbca działki.")
                    :List.of("&#E8EEF6Gotowe: &#FFE47A"+ready+" z "+SellerSetup.Step.COUNT,"&#E8EEF6Następny krok: &#FFE47A"+next.title(),"&#BBC8D7To okno odświeża się samo."),null);
            for(var step:SellerSetup.Step.values()){
                boolean done=setup.done(step),current=step==next;
                boolean allowed=now.manager()||step!=SellerSetup.Step.RULE&&step!=SellerSetup.Step.PORT_MATERIAL&&step!=SellerSetup.Step.ENABLED;
                var lines=new ArrayList<String>();
                lines.add(done?"&#89E5B0Zrobione":current?"&#FFB366Zrób to teraz":"&#BBC8D7Później");
                if(!done){
                    if(current)for(String line:how(id,setup,step))lines.add("&#E8EEF6"+line);
                    lines.add(!current?"&#BBC8D7Najpierw dokończ wcześniejsze kroki.":allowed?"&#70D6E8"+clickText(step):"&#FF727FZrobi to gracz z prawem „Urządzenia”.");
                }
                view.put(18+step.number(),icon(step),(done?"&#89E5B0✔ ":current?"&#FFE47A➤ ":"&#BBC8D7")+step.number()+". "+step.title(),lines,
                        current&&allowed?(p,c)->act(p,id,step):null);
            }
            view.put(39,Material.EMERALD,"&#FFE47AJak szybciej sprzedać?",List.of(
                    "&#E8EEF6Rynek graczy: &#BBC8D7czeka na zamówienie kupna innego gracza.","&#BBC8D7Niższa cena sprzeda się szybciej.",
                    "&#E8EEF6Skup serwera: &#BBC8D7kupuje od razu wszystko,","&#BBC8D7ale płaci mało, a przy dużej ilości jeszcze mniej.","&#89E5B0Najwięcej dostaniesz sam w /sklep rotacja.",
                    "&#BBC8D7Zmienisz to, klikając materiał w AutoSprzedawcy."),null);
            if(now.industry().seller().placed())view.put(41,Material.BLAST_FURNACE,"&#FFB366Panel AutoSprzedawcy",List.of("&#70D6E8Kliknij, aby otworzyć"),(p,c)->seller(p,id));
            view.back(40,"Wróć do przemysłu",p->centre(p,id));
        });
    }
    private void act(Player player,String id,SellerSetup.Step step){
        var industry=plots.state().meta(id).industry();
        switch(step){
            case TREASURY->{if(plots.state().meta(id).treasury().given()&&plots.mayUse(player,plots.state().plots().get(id),"magazyn"))plots.show(player,id,"warehouse:0");else player.performCommand("crafting");}
            case SELLER,PORT->player.performCommand("crafting");
            case PORT_MATERIAL->industry.devices().entrySet().stream().filter(e->e.getValue().kind()==Kind.PORT)
                    .map(e->Pos.parse(e.getKey())).findFirst().ifPresent(at->device(player,id,at));
            case RULE->add(player,id);
            case STOCK->plots.show(player,id,"warehouse:0");
            case ENABLED->change(player,id,i->i.withSeller(i.seller().withEnabled(true)));
        }
    }
    private void explain(Player player,Throwable error,String otherwise){
        Throwable cause=error;
        while(cause.getCause()!=null)cause=cause.getCause();
        if(!(cause instanceof IllegalArgumentException))plugin.getLogger().log(Level.WARNING,"Przemysł działek",error);
        if(player.isOnline())Messages.error(player,cause instanceof IllegalArgumentException&&cause.getMessage()!=null?cause.getMessage():otherwise);
    }
    private static String money(long cents){return EconomyManager.format(cents)+" $";}
    private static String name(String material){return PolishMaterials.name(material);}
    private static Material icon(String material){Material type=Material.matchMaterial(material);return type==null?Material.PAPER:type;}

    public void centre(Player player,String id){
        menus.open(player,54,"Centrum przemysłowe",view->{
            Open now=open(player,id);var industry=now.industry();long time=System.currentTimeMillis();
            var generators=rawStone.summary(id);var mobs=spawners.summary(id);
            view.put(4,Material.BLAST_FURNACE,"&#FFE47APrzemysł działki",List.of("&#BBC8D7Tu widzisz wszystkie urządzenia, ich stan",
                    "&#BBC8D7i zarobki. Kliknij urządzenie, aby je ustawić."),null);
            view.put(10,Material.BARREL,"&#70D6E8Generatory",status(generators.working(),generators.all(),generators.problems(),"Zrobisz generator w /crafting."),(p,c)->rawstone(p,now.plot()));
            FarmerActivity farmer=plots.farmerActivity(now.plot());
            view.put(12,Material.ALLAY_SPAWN_EGG,"&#89E5B0Duszek Farmer",List.of("&#E8EEF6Poziom: &#FFE47A"+now.plot().farmer()+"/10",
                    "&#E8EEF6Stan: "+(farmer.reason()==null?"&#89E5B0pracuje":"&#FFB366"+farmer.status()),"&#BBC8D7"+(farmer.reason()==null?"Zbiera plony i sadzi nowe.":farmer.reason()),
                    "&#70D6E8Kliknij, aby otworzyć"),(p,c)->plots.show(p,id,"farmer"));
            view.put(14,Material.SPAWNER,"&#FFE47ASpawnery",status(mobs.working(),mobs.all(),mobs.problems(),"Kupisz je w /sklep → Spawnery."),(p,c)->spawners.openPlot(p,id));
            var seller=industry.seller();String trouble=sellerProblem(id,industry);
            view.put(16,Material.BLAST_FURNACE,"&#FFB366AutoSprzedawca",seller.placed()?List.of("&#E8EEF6Poziom: &#FFE47A"+seller.level()+"/5",
                    "&#E8EEF6Stan: "+(trouble==null?"&#89E5B0pracuje":"&#FF727Fstoi"),"&#BBC8D7"+(trouble==null?"Sprzedaje wybrane materiały.":trouble),"&#70D6E8Kliknij, aby otworzyć")
                    :List.of("&#BBC8D7Sam sprzedaje nadwyżki z magazynu.","&#FF727FNie stoi jeszcze na działce.","&#70D6E8Kliknij, aby zobaczyć, jak zacząć krok po kroku"),(p,c)->{if(plots.state().meta(id).industry().seller().placed())seller(p,id);else guide(p,id);});
            var first=firstTrouble(stages(id,now));
            view.put(22,Material.FILLED_MAP,"&#9CF2FFSchemat: gdzie jest korek?",List.of(first==null?"&#89E5B0Wszystko płynie bez przeszkód.":"&#FFB366"+first.title()+": &#E8EEF6"+first.what(),
                    "&#BBC8D7Zobacz całą drogę: od kopania do pieniędzy.","&#70D6E8Kliknij, aby otworzyć"),(p,c)->scheme(p,id));
            var ports=ports(industry);long bad=ports.stream().filter(at->industry.problem(at)!=null).count();
            view.put(30,Material.CHEST,"&#89E5B0Porty magazynu",List.of("&#E8EEF6Postawione: &#FFE47A"+ports.size()+"/"+Kind.PORT.limit(),
                    ports.isEmpty()?"&#BBC8D7Port podaje towar z magazynu do AutoSprzedawcy.":bad==0?"&#89E5B0Wszystkie działają.":"&#FFB366Wymagają uwagi: "+bad,
                    "&#BBC8D7Wybierasz w nich, co i ile może opuścić magazyn.","&#70D6E8Kliknij, aby otworzyć"),(p,c)->devices(p,id));
            view.put(32,Material.COAL,"&#FFE47APaliwo generatorów",List.of("&#E8EEF6Zapas we wszystkich: &#FFE47A"+generators.fuelMinutes()+" min",
                    "&#E8EEF6Węgiel w magazynie: &#FFE47A"+now.plot().warehouse().getOrDefault("COAL",0),
                    "&#E8EEF6Minimalny zapas węgla: &#FFE47A"+industry.reserve("COAL"),
                    "&#E8EEF6Na godzinę: &#FFB366spalają "+RawStoneService.rate(generators.burned())+"&#E8EEF6, same wykopią &#89E5B0"+RawStoneService.rate(generators.dug()),
                    coalLeft(generators,now),
                    generators.all()==0?"&#BBC8D7Nie masz jeszcze generatora.":"&#70D6E8Lewy klik: dołóż paliwo wszystkim",
                    now.manager()?"&#70D6E8Prawy klik: ustaw minimalny zapas":"&#BBC8D7Zapas ustawia gracz z prawem „Urządzenia”."),
                    (p,c)->{if(c.isRightClick()){if(open(p,id).manager())reserve(p,id,"COAL",q->centre(q,id));}else if(generators.all()>0)rawStone.refuelAll(p,id);});
            view.put(34,Material.NETHER_STAR,"&#FFE47AUlepszenia działki",List.of("&#BBC8D7Teren, magazyn, farmer i miejsca na generatory.",
                    plots.mayUse(player,now.plot(),"ulepszenia")?"&#70D6E8Kliknij, aby otworzyć":"&#FF727F"+PlotRight.ULEPSZENIA.missing()),plots.mayUse(player,now.plot(),"ulepszenia")?(p,c)->plots.show(p,id,"upgrades"):null);
            view.put(39,Material.CLOCK,"&#9CF2FFOstatnie 24 godziny",totals(industry,false,time),null);
            view.put(28,Material.GOLD_BLOCK,"&#FFE47ASkarbiec działki",List.of("&#E8EEF6W skarbcu: &#FFE47A"+money(plots.state().meta(id).treasury().cents())+"&#E8EEF6, klucze: &#FFE47A"+plots.state().meta(id).treasury().keysTotal(),
                    industry.treasury()?"&#BBC8D7Tu trafia wszystko, co zarobi działka.":"&#FF727FNie stoi na działce, więc nic nie zarabiasz.","&#70D6E8Kliknij, aby otworzyć"),(p,c)->treasury.open(p,id));
            view.put(40,Material.FILLED_MAP,"&#9CF2FFOstatnie 7 dni",totals(industry,true,time),null);
            view.put(41,Material.BOOK,"&#9CF2FFJak to działa?",List.of("&#E8EEF61. &#BBC8D7Generatory, farmer i Ty zapełniacie magazyn.",
                    "&#E8EEF62. &#BBC8D7Port podaje wybrane materiały do AutoSprzedawcy,","&#BBC8D7z każdego miejsca na działce.",
                    "&#E8EEF63. &#BBC8D7AutoSprzedawca sprzedaje towar, a pieniądze","&#BBC8D7trafiają do Skarbca. Bez niego nic nie zarobisz."," ",
                    "&#BBC8D7Urządzenia działają tylko w obrębie jednej działki."),null);
            view.back(49,"Wróć do działki",p->plots.show(p,id,"main"));
        });
    }
    /** How long the coal lasts when the generators burn more than they dig. */
    private static String coalLeft(RawStoneService.Summary generators,Open now){
        if(generators.all()==0)return "&#BBC8D7Generatory biorą węgiel z magazynu działki.";
        if(generators.missing()<=0)return "&#89E5B0Węgla nie ubywa.";
        int have=Math.max(0,now.plot().warehouse().getOrDefault("COAL",0)-now.industry().reserve("COAL"));
        long hours=(long)(have/generators.missing());
        return "&#FFB366Musisz dokładać "+RawStoneService.rate(generators.missing())+" na godzinę. &#E8EEF6Zapasu starczy na: "+(hours<6?"&#FF727F":"&#89E5B0")+(hours<1?"mniej niż godzinę":hours<48?hours+" h":hours/24+" dni");
    }

    // ---- the whole way of the goods: where it is blocked ----------------------------------------------------------------

    /** @param state 0 works, 1 slower than it could, 2 stands, 3 not built */
    private record Stage(int slot,Material icon,String title,int state,String what,List<String> lines,ProductionMenu.Click click){}
    private static final String[] STATE_COLOR={"&#89E5B0","&#FFB366","&#FF727F","&#BBC8D7"};
    private static Stage first(List<Stage> stages,int state){for(Stage stage:stages)if(stage.state()==state)return stage;return null;}
    /** The stage to repair first: the one nearest to the end, because it stops everything before it. */
    private static Stage firstTrouble(List<Stage> stages){Stage stands=first(stages,2);return stands!=null?stands:first(stages,1);}
    /** From the end of the way to its beginning. */
    private List<Stage> stages(String id,Open now){
        var plot=now.plot();var industry=now.industry();var seller=industry.seller();var out=new ArrayList<Stage>();
        String trouble=seller.placed()?sellerProblem(id,industry):null;
        out.add(new Stage(25,Material.BLAST_FURNACE,"AutoSprzedawca",!seller.placed()?3:trouble!=null?2:0,!seller.placed()?"Nie stoi jeszcze na działce.":trouble!=null?trouble:selling(seller)?"Sprzedaje.":"Czeka na towar.",
                List.of("&#E8EEF6Bufor: &#FFE47A"+seller.buffered()+"/"+PlotIndustry.buffer(seller.level())+" szt."),(p,c)->{if(plots.state().meta(id).industry().seller().placed())seller(p,id);else guide(p,id);}));
        int devices=ports(industry).size();
        var step=seller.placed()?setup(id).next():null;
        boolean broken=step==SellerSetup.Step.TREASURY||step==SellerSetup.Step.PORT||step==SellerSetup.Step.PORT_MATERIAL||step==SellerSetup.Step.RULE;
        String jam=industry.jam();
        out.add(new Stage(23,Material.BARREL,"Port magazynu",devices==0&&!seller.placed()?3:broken||jam!=null?2:0,
                devices==0&&!seller.placed()?"Nie ma jeszcze portu.":broken?step.title()+".":jam!=null?"Towar stoi, bo AutoSprzedawca nie ma miejsca.":"Podaje towar.",
                List.of("&#E8EEF6Postawione porty: &#FFE47A"+devices+"/"+Kind.PORT.limit()),(p,c)->{if(broken)guide(p,id);else devices(p,id);}));
        long used=PlotWarehouseCapacity.used(plot,plots.state().meta(id));int limit=PlotWarehouseCapacity.limit(plot,plots.state().meta(id));
        out.add(new Stage(21,Material.CHEST,"Magazyn działki",used>=limit?2:used*10>=limit*9L?1:0,used>=limit?"Pełny. "+RawStoneService.crowded(plot,plots.state().meta(id)):used*10>=limit*9L?"Prawie pełny. "+RawStoneService.crowded(plot,plots.state().meta(id)):"Ma wolne miejsce.",
                List.of("&#E8EEF6Zajęte miejsca: &#FFE47A"+used+"/"+limit),(p,c)->plots.show(p,id,"warehouse:0")));
        var g=rawStone.summary(id);
        out.add(new Stage(19,Material.BARREL,"Generatory",g.all()==0?3:g.working()==0?2:g.working()<g.all()||g.jammed()>0?1:0,
                g.all()==0?"Nie masz jeszcze generatora.":!g.problems().isEmpty()?g.problems().getFirst():g.jammed()>0?"Magazyn działki jest pełny. Generatory, które czekają na miejsce: "+g.jammed()+".":"Kopią.",
                List.of("&#E8EEF6Pracuje: &#FFE47A"+g.working()+" z "+g.all(),coalLeft(g,now)),(p,c)->rawstone(p,plot)));
        FarmerActivity farmer=plots.farmerActivity(plot);
        out.add(new Stage(10,Material.ALLAY_SPAWN_EGG,"Duszek Farmer",plot.farmer()==0?3:farmer==FarmerActivity.FULL||farmer==FarmerActivity.ERROR?2:farmer==FarmerActivity.NO_SEEDS||farmer==FarmerActivity.NO_FIELD||farmer==FarmerActivity.SKIPPED?1:0,
                farmer.reason()==null?"Pracuje.":farmer.status(),List.of("&#E8EEF6Poziom: &#FFE47A"+plot.farmer()+"/10"),(p,c)->plots.show(p,id,"farmer")));
        return out;
    }
    public void scheme(Player player,String id){
        menus.open(player,45,"Schemat działki",view->{
            Open now=open(player,id);var stages=stages(id,now);var first=firstTrouble(stages);
            var states=new HashMap<Integer,Integer>();
            for(Stage stage:stages){
                states.put(stage.slot(),stage.state());
                var lines=new ArrayList<String>();
                lines.add(STATE_COLOR[stage.state()]+stage.what());lines.addAll(stage.lines());lines.add("&#70D6E8Kliknij, aby otworzyć");
                view.put(stage.slot(),stage.icon(),STATE_COLOR[stage.state()]+stage.title(),lines,stage.click());
            }
            view.put(4,first==null?Material.LIME_DYE:Material.ORANGE_DYE,first==null?"&#89E5B0Wszystko płynie":"&#FFB366Zacznij od: "+first.title(),first==null
                    ?List.of("&#BBC8D7Od kopania do pieniędzy nic się nie blokuje."):List.of("&#E8EEF6"+first.what(),"&#BBC8D7Korek dalej zatrzymuje wszystko, co jest przed nim.","&#70D6E8Kliknij, aby otworzyć"),first==null?null:first.click());
            // An arrow shows the state of the place it leads to: a full receiver is what stops the flow.
            arrow(view,states,10,21,11,12);arrow(view,states,19,21,20);arrow(view,states,21,23,22);arrow(view,states,23,25,24);
            var treasury=plots.state().meta(id).treasury();
            view.put(34,Material.GOLD_BLOCK,"&#FFE47ASkarbiec działki",List.of("&#BBC8D7Tu trafiają pieniądze ze sprzedaży.","&#E8EEF6W skarbcu: &#FFE47A"+money(treasury.cents()),"&#70D6E8Kliknij, aby otworzyć"),(p,c)->this.treasury.open(p,id));
            view.put(39,Material.BOOK,"&#9CF2FFSkąd się biorą korki?",List.of(
                    "&#E8EEF6Pełny bufor: &#BBC8D7nikt nie kupuje w Twojej cenie.","&#E8EEF6Pełny magazyn: &#BBC8D7generator kopie jeszcze "+RawStoneTray.MINUTES+" minut","&#BBC8D7i staje, aż zrobisz miejsce.",
                    "&#E8EEF6Brak węgla: &#BBC8D7generator sam wykopie tylko część."),null);
            view.back(40,"Wróć do przemysłu",p->centre(p,id));
        });
    }
    private static void arrow(ProductionMenu.View view,Map<Integer,Integer> states,int from,int to,int... slots){
        int a=states.getOrDefault(from,3),b=states.getOrDefault(to,3),state=a==3||b==3?3:b==2?2:b==1||a==1?1:a==2?2:0;
        Material pane=switch(state){case 0->Material.LIME_STAINED_GLASS_PANE;case 1->Material.ORANGE_STAINED_GLASS_PANE;case 2->Material.RED_STAINED_GLASS_PANE;default->Material.LIGHT_GRAY_STAINED_GLASS_PANE;};
        String text=switch(state){case 0->"Płynie ➜";case 1->"Zwalnia ➜";case 2->"Korek ✖";default->"Niepołączone";};
        for(int slot:slots)view.put(slot,pane,STATE_COLOR[state]+text,List.of(),null);
    }
    private static List<Pos> ports(PlotIndustry industry){
        return industry.devices().entrySet().stream().filter(e->e.getValue().kind()==Kind.PORT).sorted(Map.Entry.comparingByKey()).map(e->Pos.parse(e.getKey())).toList();
    }

    // ---- small labels over the devices ----------------------------------------------------------------------------------

    private void labels(){
        if(closed||!plots.ready().isDone()||plots.ready().isCompletedExceptionally())return;
        var shown=new HashSet<Block>();var done=new HashSet<String>();
        for(Player player:Bukkit.getOnlinePlayers()){
            var plot=plots.at(player.getLocation());
            if(plot==null||!done.add(plot.id()))continue;
            var industry=plots.state().meta(plot.id()).industry();
            if(industry.devices().isEmpty())continue;
            World world=player.getWorld();
            for(var entry:industry.devices().entrySet()){
                Pos at=Pos.parse(entry.getKey());Kind kind=entry.getValue().kind();
                if(kind.retired()||!world.isChunkLoaded(at.x()>>4,at.z()>>4))continue;
                Block block=world.getBlockAt(at.x(),at.y(),at.z());
                String text=label(plot,industry,at,kind);
                if(kind(block)!=kind)continue;
                shown.add(block);holograms.show(block,text);
            }
        }
        for(Block block:labelled)if(!shown.contains(block))holograms.hide(block);
        labelled=shown;
    }
    /** The core and the devices of every plot near a player, also of the neighbour's, as 3D models. */
    private void looks(){
        var models=rawStone.models();
        if(closed||models==null||!plots.ready().isDone()||plots.ready().isCompletedExceptionally())return;
        var watched=new HashMap<String,List<org.bukkit.Location>>();
        for(Player player:Bukkit.getOnlinePlayers())watched.computeIfAbsent(player.getWorld().getUID().toString(),world->new ArrayList<>()).add(player.getLocation());
        for(var plot:plots.state().plots().values()){
            var players=watched.get(plot.world());
            if(players==null)continue;
            double reach=plot.size()/2d+48;
            if(players.stream().noneMatch(at->Math.abs(at.getX()-plot.x())<reach&&Math.abs(at.getZ()-plot.z())<reach))continue;
            World world=players.getFirst().getWorld();
            if(world.isChunkLoaded(plot.x()>>4,plot.z()>>4)){
                Block core=world.getBlockAt(plot.x(),plot.y(),plot.z());
                if(core.getType()==Material.LODESTONE)models.show(core,DeviceModels.Look.CORE,true);
            }
            var industry=plots.state().meta(plot.id()).industry();
            for(var entry:industry.devices().entrySet()){
                Pos at=Pos.parse(entry.getKey());Kind kind=entry.getValue().kind();
                if(kind.retired()||!world.isChunkLoaded(at.x()>>4,at.z()>>4))continue;
                Block block=world.getBlockAt(at.x(),at.y(),at.z());
                if(kind(block)!=kind)continue;
                boolean seller=kind==Kind.SPRZEDAWCA;
                if(kind==Kind.SKARBIEC){models.show(block,DeviceModels.Look.TREASURY,true);continue;}
                models.show(block,seller?DeviceModels.Look.SELLER:DeviceModels.Look.PORT,seller
                        ?industry.seller().enabled()&&!industry.seller().rules().isEmpty()&&industry.jam()==null&&sellerProblem(plot.id(),industry)==null
                        :industry.seller().placed()&&!entry.getValue().filters().isEmpty()&&industry.jam()==null);
            }
        }
    }
    /** Goods wait for a buyer, or something was sold in the last minute. */
    private static boolean selling(PlotIndustry.Seller seller){
        return seller.buffered()>64||!seller.history().isEmpty()&&System.currentTimeMillis()-seller.history().getFirst().at()<60_000L;
    }
    /** Two short lines: what it is and the one thing worth knowing now. */
    private String label(PlotsState.Plot plot,PlotIndustry industry,Pos at,Kind kind){
        String jam=industry.jam();
        if(kind==Kind.SPRZEDAWCA){
            var seller=industry.seller();
            String state=!industry.treasury()?"&#FF727F● Postaw Skarbiec działki":!seller.enabled()?"&#FF727F● Wyłączony":seller.rules().isEmpty()?"&#FFB366● Wybierz materiały":jam!=null?"&#FF727F● Korek: "+name(jam)
                    :sellerProblem(plot.id(),industry)!=null?"&#FF727F● Brakuje portu":selling(seller)?"&#89E5B0● Sprzedaje &#BBC8D7• dziś "+money(seller.paidToday(today())):"&#BBC8D7● Czeka na towar";
            return "&#FFB366AutoSprzedawca "+RawStoneService.levels(seller.level())+"\n"+state;
        }
        if(kind==Kind.SKARBIEC){
            var treasury=plots.state().meta(plot.id()).treasury();
            return "&#FFE47ASkarbiec działki\n&#89E5B0"+money(treasury.cents())+(treasury.keysTotal()>0?" &#BBC8D7• klucze: &#FFE47A"+treasury.keysTotal():"");
        }
        var meta=plots.state().meta(plot.id());long used=PlotWarehouseCapacity.used(plot,meta);int limit=PlotWarehouseCapacity.limit(plot,meta);
        var sent=industry.devices().get(at.key()).filters();
        String state=used>=limit?"&#FF727F● Pełny":sent.isEmpty()?"&#FFB366● Wybierz materiały":!industry.seller().placed()?"&#FFB366● Brakuje AutoSprzedawcy":jam!=null?"&#FF727F● Korek w AutoSprzedawcy"
                :"&#89E5B0● Wysyła &#BBC8D7• "+(sent.size()==1?name(sent.getFirst()):"rodzajów: "+sent.size());
        return "&#70D6E8Magazyn &#BBC8D7• "+used+"/"+limit+"\n"+state;
    }

    private void rawstone(Player player,PlotsState.Plot plot){
        if(plots.mayUse(player,plot,"urzadzenia")){plots.show(player,plot.id(),"rawstone");return;}
        var list=rawStone.generators(plot.id());
        if(list.isEmpty())Messages.info(player,"Na działce nie ma jeszcze generatora.");else rawStone.open(player,plot.id(),list.getFirst());
    }
    private static List<String> status(int working,int all,List<String> problems,String none){
        var out=new ArrayList<String>();
        if(all==0){out.add("&#BBC8D7Nie masz jeszcze tego urządzenia.");out.add("&#BBC8D7"+none);}
        else{out.add("&#E8EEF6Pracuje: "+(working==all?"&#89E5B0":"&#FFB366")+working+" z "+all);problems.forEach(p->out.add("&#FFB366"+p));}
        out.add("&#70D6E8Kliknij, aby otworzyć");
        return out;
    }
    private static List<String> totals(PlotIndustry industry,boolean week,long now){
        return List.of("&#E8EEF6Generatory wydobyły: &#FFE47A"+industry.total(Metric.RAWSTONE,week,now)+" szt.",
                "&#E8EEF6Farmer zebrał: &#FFE47A"+industry.total(Metric.FARMER,week,now)+" szt.",
                "&#E8EEF6Sprzedaż graczom: &#89E5B0"+money(industry.total(Metric.MARKET_CENTS,week,now)),
                "&#E8EEF6Sprzedaż serwerowi: &#89E5B0"+money(industry.total(Metric.SERVER_CENTS,week,now)),
                "&#E8EEF6Zużyty węgiel: &#FFE47A"+industry.total(Metric.COAL,week,now)+" szt.");
    }

    private void devices(Player player,String id){
        menus.open(player,36,"Porty magazynu",view->{
            Open now=open(player,id);var industry=now.industry();var ports=ports(industry);
            view.put(4,Material.CHEST,"&#89E5B0Porty magazynu",List.of("&#E8EEF6Postawione: &#FFE47A"+ports.size()+"/"+Kind.PORT.limit(),
                    "&#BBC8D7Podają towar z magazynu do AutoSprzedawcy.","&#BBC8D7Mogą stać w dowolnym miejscu działki."),null);
            int slot=10;
            for(Pos at:ports){
                var lines=new ArrayList<String>(describe(industry,at));
                lines.add("&#70D6E8Kliknij, aby otworzyć");
                view.put(slot,Material.BARREL,(industry.problem(at)==null?"&#89E5B0":"&#FFB366")+"Port magazynu",lines,(p,c)->device(p,id,at));
                slot+=2;
            }
            if(ports.isEmpty())view.put(13,Material.GRAY_DYE,"&#BBC8D7Nie ma tu jeszcze portu",List.of("&#BBC8D7Zrób go w /crafting → Działkowe","&#BBC8D7i postaw na działce."),null);
            view.back(31,"Wróć do przemysłu",p->centre(p,id));
        });
    }
    private List<String> describe(PlotIndustry industry,Pos at){
        var out=new ArrayList<String>();var filters=industry.devices().get(at.key()).filters();String problem=industry.problem(at),jam=industry.jam();
        out.add("&#BBC8D7Stoi na: "+at.x()+", "+at.y()+", "+at.z());
        out.add("&#E8EEF6Wysyła: &#FFE47A"+(filters.isEmpty()?"nic":filters.size()<=4?String.join(", ",filters.stream().map(IndustryService::name).toList()):"rodzajów: "+filters.size()));
        out.add(problem!=null?"&#FFB366"+problem:jam!=null?"&#FFB366Korek: AutoSprzedawca jest pełny. Najwięcej w nim zajmuje: "+name(jam)+".":"&#89E5B0Działa");
        return out;
    }
    private void device(Player player,String id,Pos at){
        menus.open(player,54,"Port magazynu",view->{
            Open now=open(player,id);var industry=now.industry();var device=industry.devices().get(at.key());
            if(device==null||device.kind()!=Kind.PORT)throw new ProductionMenu.Gone();
            var head=new ArrayList<String>(describe(industry,at));head.addAll(best(now));
            view.put(4,Material.BARREL,"&#FFE47APort magazynu",head,null);
            materials(view,now,device.filters(),true,(p,material,click)->{
                if(click.isRightClick())reserve(p,id,material,q->device(q,id,at));
                else change(p,id,i->i.toggleFilter(at,material));
            });
            view.put(50,Material.WRITABLE_BOOK,"&#9CF2FFAutoSprzedawca krok po kroku",List.of("&#BBC8D7Zobacz, co już działa i czego brakuje.","&#70D6E8Kliknij, aby otworzyć"),(p,c)->guide(p,id));
            view.back(49,"Wróć do listy",p->devices(p,id));
        });
    }
    @FunctionalInterface private interface Pick { void run(Player player,String material,ClickType click); }
    /** "0,16 $", and "0,006 $" for things cheaper than a cent. */
    static String price(double cents){
        var symbols=java.text.DecimalFormatSymbols.getInstance(Locale.forLanguageTag("pl-PL"));symbols.setGroupingSeparator(' ');
        return new java.text.DecimalFormat(cents<10?"0.00##":"#,##0.00",symbols).format(cents/100d)+" $";
    }
    /** What the server pays for one piece, in cents with fractions. */
    private static double unit(String material){return AutoSellPrices.cents(material,900)/900d;}
    private static int stack(String material){return PlotWarehouseCapacity.stackSize(material);}
    /**
     * Who pays what, always with the same words: the AutoSprzedawca from the server, the player in the rotation of /sklep
     * and a proposal for other players.
     */
    static List<String> worth(String material){
        if(!AutoSellPrices.buys(material))return List.of("&#FFB366Serwer tego nie kupuje. AutoSprzedawca sprzeda to tylko graczom.");
        var lines=new ArrayList<String>(payouts(material));
        lines.add("&#E8EEF6Dobra cena dla graczy: &#9CF2FF"+price(unit(material)*5)+"&#E8EEF6 za 1 szt., &#9CF2FF"+price(unit(material)*5*stack(material))+"&#E8EEF6 za stack");
        return lines;
    }
    /** The AutoSprzedawca on the plot against selling by hand in /sklep. */
    private static List<String> payouts(String material){
        if(!AutoSellPrices.buys(material))return List.of("&#FFB366Serwer tego nie kupuje.","&#BBC8D7Sprzedasz to tylko graczom.");
        int stack=stack(material);
        long now=System.currentTimeMillis();var offer=DemandRotation.find(DemandRotation.period(now).key(),material);
        String hand="&#BBC8D7Ty w /sklep rotacja: teraz tego nie kupuje.";
        if(offer!=null){
            long cents=DemandRotation.effectiveDemand(offer,now).unitCents();
            hand="&#89E5B0Ty w /sklep rotacja: "+price(cents*(double)stack)+" za stack, "+Math.max(1,(int)(cents/unit(material)))+" razy więcej";
        }
        return List.of("&#E8EEF6AutoSprzedawca dostanie: &#FFE47A"+serverPrice(material),hand);
    }
    private static String today(){return IncomeBudget.day(System.currentTimeMillis());}
    /** What the server would really pay now, after today's sales of the same material. */
    private static long value(Open now,String material,int amount){
        var seller=now.industry().seller();
        return AutoSellPrices.sale(material,seller.soldToday(material,today()),amount,PlotIndustry.quotaCents(seller.level()));
    }
    private static int rate(PlotIndustry industry,String material){
        var seller=industry.seller();
        return AutoSellPrices.rate(material,seller.soldToday(material,today()),PlotIndustry.quotaCents(seller.level()));
    }
    private static String dollars(long cents){return cents%100==0?cents/100+" $":money(cents);}
    /** The price now and, as a bar, how much of today's full price is used up. */
    private static List<String> priceNow(PlotIndustry industry,String material){
        if(!AutoSellPrices.buys(material))return List.of();
        var seller=industry.seller();int rate=rate(industry,material);long quota=PlotIndustry.quotaCents(seller.level());
        if(rate<100)return List.of("&#E8EEF6Cena AutoSprzedawcy teraz: &#FFB366"+rate+"%","&#BBC8D7Dziś sprzedał dużo tego samego. O północy wróci 100%.");
        long used=Math.min(quota,AutoSellPrices.cents(material,seller.soldToday(material,today())));int lit=(int)(used*10/quota);
        return List.of("&#E8EEF6Dziś zarobił na tym: &#FFE47A"+money(used)+" &#BBC8D7z "+dollars(quota)+" w pełnej cenie","&#FFE47A"+"▮".repeat(lit)+"&#5B6675"+"▮".repeat(10-lit)+" &#BBC8D7Potem płaci 50%, 25% i 10%.");
    }
    /** Goods of this plot that are worth the most now, over the reserve that has to stay. */
    private static List<String> best(Open now){
        record Pile(String material,long cents){}
        var piles=now.plot().warehouse().entrySet().stream().map(e->new Pile(e.getKey(),value(now,e.getKey(),Math.max(0,e.getValue()-now.industry().reserve(e.getKey())))))
                .filter(pile->pile.cents()>0).sorted(java.util.Comparator.comparingLong(Pile::cents).reversed().thenComparing(Pile::material)).limit(3).toList();
        if(piles.isEmpty())return List.of("&#BBC8D7W magazynie nie ma teraz nic na sprzedaż.");
        var out=new ArrayList<String>();out.add("&#E8EEF6Najwięcej warte w Twoim magazynie:");
        for(var pile:piles)out.add("&#FFE47A"+name(pile.material())+" &#BBC8D7• skup zapłaci &#89E5B0"+money(pile.cents()));
        return out;
    }
    /** All materials that can be sold, the most expensive first; chosen ones shine. A port also shows the reserve that stays in the warehouse. */
    private static void materials(ProductionMenu.View view,Open now,java.util.Collection<String> chosen,boolean port,Pick pick){
        int slot=9;
        for(String material:PlotEconomy.tradeMaterials().stream()
                .sorted(java.util.Comparator.comparingDouble(IndustryService::unit).reversed().thenComparing(IndustryService::name)).toList()){
            boolean on=chosen.contains(material);
            var lines=new ArrayList<String>();
            lines.add(on?"&#89E5B0Wybrany":"&#BBC8D7Niewybrany");
            lines.addAll(worth(material));
            int rate=rate(now.industry(),material);
            if(AutoSellPrices.buys(material)&&rate<100)lines.add("&#FFB366Dziś dużo tego sprzedano. Cena teraz: "+rate+"%");
            int have=now.plot().warehouse().getOrDefault(material,0);long value=value(now,material,have);
            lines.add("&#E8EEF6W magazynie: &#FFE47A"+have+(value>0?"&#E8EEF6, w skupie warte &#89E5B0"+money(value):""));
            if(port)lines.add("&#E8EEF6Zawsze zostaje: &#FFE47A"+now.industry().reserve(material));
            if(now.manager()){
                lines.add("&#70D6E8Lewy klik: "+(on?"usuń":"dodaj"));
                if(port)lines.add("&#70D6E8Prawy klik: ustaw minimalny zapas");
            }else lines.add("&#FF727FZmienia gracz z prawem „Urządzenia”.");
            ItemStack icon=pl.lokos.core.helpers.GuiTheme.button(icon(material),(on?"&#89E5B0":"&#E8EEF6")+name(material),lines.toArray(String[]::new));
            if(on)icon.editMeta(meta->meta.setEnchantmentGlintOverride(true));
            view.put(slot++,icon,now.manager()?(p,click)->pick.run(p,material,click):null);
        }
    }
    private void reserve(Player player,String id,String material,java.util.function.Consumer<Player> back){
        menus.open(player,27,"Minimalny zapas",view->{
            Open now=open(player,id);int kept=now.industry().reserve(material);
            view.put(4,icon(material),"&#FFE47A"+name(material),List.of("&#E8EEF6Zawsze zostaje na działce: &#FFE47A"+kept+" szt.",
                    "&#E8EEF6Teraz w magazynie: &#FFE47A"+now.plot().warehouse().getOrDefault(material,0),material.equals("COAL")?"&#BBC8D7Generatory i porty nie wezmą węgla poniżej tego zapasu.":"&#BBC8D7Port wysyła tylko nadwyżkę ponad ten zapas."),null);
            int[] steps={-500,-64,-1,1,64,500},slots={10,11,12,14,15,16};
            for(int i=0;i<steps.length;i++){
                int step=steps[i];
                view.put(slots[i],step<0?Material.RED_DYE:Material.LIME_DYE,(step<0?"&#FF727F":"&#89E5B0+")+step,List.of("&#E8EEF6Po zmianie: &#FFE47A"+Math.clamp(kept+step,0,PlotIndustry.MAX_RESERVE)),
                        (p,c)->change(p,id,industry->industry.withReserve(material,industry.reserve(material)+step)));
            }
            view.back(22,"Wróć",back);
        });
    }
    // ---- AutoSprzedawca --------------------------------------------------------------------------------------------

    private String sellerProblem(String id,PlotIndustry industry){
        var seller=industry.seller();
        if(!seller.placed())return "AutoSprzedawca nie stoi na działce.";
        if(!industry.treasury())return "Brakuje Skarbca działki. Bez niego nie ma gdzie wpłacać pieniędzy.";
        if(!seller.enabled())return "Sprzedaż jest wyłączona. Włącz ją w panelu.";
        if(seller.rules().isEmpty())return "Wybierz materiały na sprzedaż.";
        if(ports(industry).isEmpty()&&seller.buffer().isEmpty())return "Brakuje portu magazynu. Postaw go na działce.";
        if(seller.buffered()>=PlotIndustry.buffer(seller.level()))return "Korek: bufor jest pełny. Najwięcej zajmuje: "+name(industry.crowding())+". Obniż cenę, włącz skup serwera albo zwróć towar do magazynu.";
        return null;
    }
    public void seller(Player player,String id){
        menus.open(player,54,"AutoSprzedawca RawCraft",view->{
            Open now=open(player,id);var industry=now.industry();var seller=industry.seller();
            if(!seller.placed())throw new ProductionMenu.Gone();
            int level=seller.level();String problem=sellerProblem(id,industry);long time=System.currentTimeMillis();
            view.put(4,Material.BLAST_FURNACE,"&#FFB366AutoSprzedawca RawCraft",List.of("&#E8EEF6Poziom: &#FFE47A"+level+"/5",
                    "&#E8EEF6Stan: "+(problem==null?"&#89E5B0pracuje":"&#FF727Fstoi"),"&#BBC8D7"+(problem==null?"Szuka kupujących i sprzedaje towar z bufora.":problem),
                    "&#89E5B0Pieniądze trafiają do skarbca działki.",
                    "&#E8EEF6W skarbcu: &#FFE47A"+money(plots.state().meta(id).treasury().cents()),"&#70D6E8Kliknij, aby otworzyć skarbiec"),(p,c)->treasury.open(p,id));
            int index=0;
            for(var entry:new TreeMap<>(seller.rules()).entrySet()){
                String material=entry.getKey();Rule rule=entry.getValue();
                var lines=new ArrayList<String>(List.of("&#E8EEF6Sprzedaje do: &#FFE47A"+rule.mode().label()));
                if(rule.mode()!=Mode.SKUP){
                    lines.add("&#E8EEF6Najniższa cena: &#FFE47A"+money(rule.minCents())+" za szt.");
                    lines.add("&#E8EEF6Wystawia na rynku: "+(rule.offers()?"&#89E5B0tak":"&#BBC8D7nie"));
                }
                if(rule.mode()==Mode.SKUP||rule.fallback()){
                    lines.addAll(payouts(material));
                    lines.addAll(priceNow(industry,material));
                }
                lines.add("&#E8EEF6W buforze: &#FFE47A"+seller.buffer().getOrDefault(material,0));
                lines.add("&#E8EEF6Zawsze zostaje w magazynie: &#FFE47A"+industry.reserve(material));
                lines.add("&#70D6E8Kliknij, aby zmienić");
                view.put(GRID[index++],icon(material),"&#FFE47A"+name(material),lines,(p,c)->rule(p,id,material));
            }
            int limit=PlotIndustry.filters(level);
            if(index<limit&&now.manager())view.put(GRID[index],Material.LIME_DYE,"&#89E5B0Dodaj materiał",List.of("&#E8EEF6Wybrane: &#FFE47A"+seller.rules().size()+"/"+limit,"&#70D6E8Kliknij, aby wybrać"),(p,c)->add(p,id));
            view.put(37,seller.enabled()?Material.LIME_DYE:Material.GRAY_DYE,seller.enabled()?"&#89E5B0Sprzedaż włączona":"&#FF727FSprzedaż wyłączona",
                    List.of("&#BBC8D7Wyłączony sprzedawca nie bierze towaru z magazynu.",now.manager()?"&#70D6E8Kliknij, aby "+(seller.enabled()?"wyłączyć":"włączyć"):"&#FF727FZmienia gracz z prawem „Urządzenia”."),
                    now.manager()?(p,c)->change(p,id,i->i.withSeller(i.seller().withEnabled(!seller.enabled()))):null);
            var buffer=new ArrayList<String>();
            buffer.add("&#E8EEF6Zajęte: &#FFE47A"+seller.buffered()+"/"+PlotIndustry.buffer(level)+" szt.");
            new TreeMap<>(seller.buffer()).forEach((k,v)->buffer.add("&#E8EEF6"+name(k)+": &#FFE47A"+v));
            buffer.add("&#BBC8D7Towar bez kupującego czeka tutaj bezpiecznie.");
            if(now.manager()&&!seller.buffer().isEmpty())buffer.add("&#70D6E8Kliknij, aby zwrócić wszystko do magazynu");
            view.put(38,Material.CHEST,"&#9CF2FFBufor",buffer,now.manager()&&!seller.buffer().isEmpty()?(p,c)->empty(p,id):null);
            view.put(39,Material.BARREL,"&#9CF2FFPort magazynu",List.of("&#E8EEF6Stan: "+(ports(industry).isEmpty()?"&#FF727Fbrakuje portu":"&#89E5B0połączony"),
                    "&#E8EEF6Bierze do &#FFE47A"+PlotIndustry.throughput(level)+" szt.&#E8EEF6 co 10 sekund.","&#70D6E8Kliknij, aby otworzyć porty"),(p,c)->devices(p,id));
            var history=new ArrayList<String>();
            if(seller.history().isEmpty())history.add("&#BBC8D7Nic jeszcze nie sprzedano.");
            for(var sale:seller.history().subList(0,Math.min(level>=5?PlotIndustry.MAX_HISTORY:9,seller.history().size())))
                history.add("&#BBC8D7"+when(sale.at())+" &#E8EEF6"+sale.amount()+"× "+name(sale.material())+" &#89E5B0+"+money(sale.cents())+" &#BBC8D7("+(sale.server()?"serwer":sale.buyer())+")");
            var setup=setup(id);var step=setup.next();
            view.put(40,step==null?Material.LIME_CONCRETE:Material.ORANGE_CONCRETE,step==null?"&#89E5B0Wszystko gotowe":"&#FFB366Co teraz zrobić?",step==null
                    ?List.of("&#BBC8D7Masz wszystko, czego potrzebuje AutoSprzedawca.","&#70D6E8Kliknij, aby zobaczyć kroki")
                    :List.of("&#E8EEF6Krok "+step.number()+" z "+SellerSetup.Step.COUNT+": &#FFE47A"+step.title(),"&#BBC8D7"+how(id,setup,step).getFirst(),"&#70D6E8Kliknij, aby zobaczyć wszystkie kroki"),(p,c)->guide(p,id));
            view.put(41,Material.WRITABLE_BOOK,"&#9CF2FFOstatnie sprzedaże",history,null);
            var stats=new ArrayList<String>(List.of("&#E8EEF6Sprzedane sztuki: &#FFE47A"+seller.items(),"&#E8EEF6Od graczy: &#89E5B0"+money(seller.marketCents()),"&#E8EEF6Od serwera: &#89E5B0"+money(seller.serverCents()),"&#E8EEF6Skup zapłacił dziś: &#89E5B0"+money(seller.paidToday(IncomeBudget.day(time))),
                    "&#E8EEF6Pełna cena: &#FFE47Akażdy materiał do "+dollars(PlotIndustry.quotaCents(level))+" dziennie",
                    "&#BBC8D7Potem serwer kupuje dalej, ale taniej: 50%, 25% i 10%.","&#BBC8D7Im więcej różnych materiałów, tym większy zarobek."));
            if(level>=5)for(boolean week:List.of(false,true))stats.add("&#E8EEF6"+(week?"7 dni":"24 godziny")+": &#89E5B0"+money(industry.total(Metric.MARKET_CENTS,week,time)+industry.total(Metric.SERVER_CENTS,week,time)));
            if(offerRefusal.containsKey(id))stats.add("&#FFB366"+offerRefusal.get(id));
            view.put(42,Material.GOLD_INGOT,"&#FFE47AZarobki",stats,null);
            view.put(43,Material.NETHER_STAR,"&#FFE47AUlepsz AutoSprzedawcę",upgradeLines(player,now),level<5&&now.manager()?(p,c)->upgrade(p,id,level):null);
            view.put(45,Material.BOOK,"&#9CF2FFJak to działa?",List.of("&#E8EEF61. &#BBC8D7Postaw port magazynu w dowolnym miejscu działki.","&#E8EEF62. &#BBC8D7Wybierz w nim materiały na sprzedaż.",
                    "&#E8EEF63. &#BBC8D7Dodaj tu te same materiały i ustaw ceny."," ","&#E8EEF6Rynek graczy: &#BBC8D7realizuje zamówienia kupna z /rynek,","&#BBC8D7a gdy pozwolisz, wystawia też własne oferty.",
                    "&#E8EEF6Skup serwera: &#BBC8D7od razu, ale tanio.","&#BBC8D7Dużo więcej dostaniesz sam w /sklep rotacja.","&#E8EEF6Inteligentna: &#BBC8D7najpierw gracze, a po 2 godzinach","&#BBC8D7skup, tylko jeśli na to pozwolisz."),null);
            view.back(49,"Wróć do przemysłu",p->centre(p,id));
        });
    }
    private static String serverPrice(String material){
        if(!AutoSellPrices.buys(material))return "nie kupuje";
        return price(unit(material))+" za 1 szt., "+price(unit(material)*stack(material))+" za stack ("+stack(material)+")";
    }
    private static String when(long at){return java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(IncomeBudget.ZONE).format(java.time.Instant.ofEpochMilli(at));}
    private List<String> upgradeLines(Player player,Open now){
        int level=now.industry().seller().level(),next=level+1;
        var out=new ArrayList<String>();
        out.add("&#E8EEF6Poziom: &#FFE47A"+level+(next>5?"":" → "+next));
        if(next>5){out.add("&#89E5B0Najwyższy poziom.");return out;}
        out.add("&#89E5B0Pełna cena w skupie: &#FFE47A"+dollars(PlotIndustry.quotaCents(level))+" → "+dollars(PlotIndustry.quotaCents(next))+"&#89E5B0 dziennie za każdy materiał");
        out.add("&#E8EEF6Materiały na liście: &#FFE47A"+PlotIndustry.filters(level)+" → "+PlotIndustry.filters(next));
        out.add("&#E8EEF6Bufor: &#FFE47A"+PlotIndustry.buffer(level)+" → "+PlotIndustry.buffer(next)+" szt.");
        out.add("&#E8EEF6Towar co 10 sekund: &#FFE47A"+PlotIndustry.throughput(level)+" → "+PlotIndustry.throughput(next)+" szt.");
        out.add("&#E8EEF6Oferty na rynku: &#FFE47A"+PlotIndustry.offers(level)+" → "+PlotIndustry.offers(next));
        if(next==PlotIndustry.SMART_LEVEL)out.add("&#89E5B0Odblokuje inteligentną sprzedaż.");
        if(next==5)out.add("&#89E5B0Odblokuje dłuższą historię i statystyki.");
        out.add(" ");
        long price=PlotIndustry.upgradeCents(next),have=economy.money(player.getUniqueId());
        out.add("&#E8EEF6Pieniądze: "+(have>=price?"&#89E5B0":"&#FF727F")+money(price)+(have>=price?"":" (brakuje "+money(price-have)+")"));
        out.addAll(PlotsManager.costLines(now.plot(),PlotIndustry.upgradeMaterials(next)));
        out.add(now.manager()?"&#70D6E8Kliknij, aby ulepszyć":"&#FF727FUlepsza gracz z prawem „Urządzenia”.");
        return out;
    }
    private void upgrade(Player player,String id,int from){
        var plot=plots.state().plots().get(id);
        if(plot==null||!plots.mayUse(player,plot,"urzadzenia")||from>=5||!changing.add(id))return;
        plots.industryPurchase(economy,player.getUniqueId(),player.getName(),PlotIndustry.upgradeCents(from+1),UUID.randomUUID(),old->{
            var current=old.plots().get(id);
            if(current==null)throw new IllegalArgumentException("Ta działka już nie istnieje.");
            var stock=PlotEconomy.consume(current.warehouse(),PlotIndustry.upgradeMaterials(from+1));
            return old.update(id,p->p.withWarehouse(stock)).withMeta(id,m->m.withIndustry(m.industry().upgradeSeller(from)));
        }).whenComplete((result,error)->main(()->{
            changing.remove(id);
            if(error!=null){
                Throwable cause=error;
                while(cause.getCause()!=null)cause=cause.getCause();
                if(cause instanceof EconomyManager.InsufficientFundsException)Messages.error(player,"Ulepszenie kosztuje "+money(PlotIndustry.upgradeCents(from+1))+".");
                else explain(player,error,"Nie udało się ulepszyć. Nic nie zostało pobrane.");
            }else{
                String quota=dollars(PlotIndustry.quotaCents(from))+" → "+dollars(PlotIndustry.quotaCents(from+1));
                Messages.success(player,"AutoSprzedawca ma poziom "+(from+1)+". Pełna cena w skupie: "+quota+" dziennie za każdy materiał.");
                player.showTitle(net.kyori.adventure.title.Title.title(pl.lokos.core.helpers.Colors.color("&#FFE47A&lPOZIOM "+(from+1)),
                        pl.lokos.core.helpers.Colors.color("&#89E5B0Pełna cena: "+quota),
                        net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(200),java.time.Duration.ofMillis(2200),java.time.Duration.ofMillis(500))));
                player.playSound(player.getLocation(),Sound.ENTITY_PLAYER_LEVELUP,.6f,1.3f);
            }
            menus.refresh(player);
        }));
    }
    private void empty(Player player,String id){
        if(selling.contains(id)||!changing.add(id)){Messages.info(player,"Trwa sprzedaż. Spróbuj za chwilę.");return;}
        plots.industry(old->{
            var current=old.plots().get(id);
            if(current==null)throw new IllegalArgumentException("Ta działka już nie istnieje.");
            var back=old.meta(id).industry().emptyBuffer(current.warehouse());
            var stopped=back.industry().withSeller(back.industry().seller().withEnabled(false));
            var next=old.update(id,p->p.withWarehouse(back.stock())).withMeta(id,m->m.withIndustry(stopped));
            PlotWarehouseCapacity.requireRoom(next.plots().get(id),next.meta(id));
            return next;
        }).whenComplete((ok,error)->main(()->{
            changing.remove(id);
            if(error!=null)explain(player,error,"Nie udało się zwrócić towaru.");
            else Messages.success(player,"Towar wrócił do magazynu. Sprzedaż jest wyłączona, dopóki jej nie włączysz.");
            menus.refresh(player);
        }));
    }
    private void add(Player player,String id){
        menus.open(player,54,"Wybierz materiał",view->{
            Open now=open(player,id);var rules=now.industry().seller().rules();
            view.put(4,Material.LIME_DYE,"&#89E5B0Co sprzedawać?",List.of("&#E8EEF6Wybrane: &#FFE47A"+rules.size()+"/"+PlotIndustry.filters(now.industry().seller().level()),
                    "&#BBC8D7Nowy materiał jest sprzedawany tylko graczom,","&#BBC8D7najtaniej za cenę bazową. Zmienisz to jednym klikiem."),null);
            view.put(48,Material.GOLD_INGOT,"&#FFE47ACo się opłaca?",best(now),null);
            materials(view,now,rules.keySet(),false,(p,material,click)->{
                if(rules.containsKey(material))change(p,id,i->i.withRule(material,null));
                else change(p,id,i->i.withRule(material,new Rule(Mode.RYNEK,Math.max(1,AutoSellPrices.cents(material,5)),false)));
            });
            view.back(49,"Wróć do AutoSprzedawcy",p->seller(p,id));
        });
    }
    private void rule(Player player,String id,String material){
        menus.open(player,45,"Sprzedaż materiału",view->{
            Open now=open(player,id);var industry=now.industry();Rule rule=industry.seller().rules().get(material);
            if(rule==null){view.put(22,Material.BARRIER,"&#FF727FTen materiał nie jest już sprzedawany",List.of(),null);view.back(40,"Wróć",p->seller(p,id));return;}
            boolean manager=now.manager();
            view.put(4,icon(material),"&#FFE47A"+name(material),List.of("&#E8EEF6W buforze: &#FFE47A"+industry.seller().buffer().getOrDefault(material,0),
                    "&#E8EEF6W magazynie: &#FFE47A"+now.plot().warehouse().getOrDefault(material,0),payouts(material).getFirst(),payouts(material).getLast()),null);
            int slot=11;
            for(Mode mode:Mode.values()){
                boolean on=rule.mode()==mode,locked=mode==Mode.SMART&&industry.seller().level()<PlotIndustry.SMART_LEVEL,refused=mode==Mode.SKUP&&!AutoSellPrices.buys(material);
                view.put(slot,switch(mode){case RYNEK->Material.EMERALD;case SKUP->Material.GOLD_NUGGET;case SMART->Material.COMPARATOR;},(on?"&#89E5B0":"&#E8EEF6")+mode.label(),List.of(
                        "&#BBC8D7"+switch(mode){case RYNEK->"Sprzedaje tylko do zamówień kupna innych graczy.";case SKUP->"Serwer kupuje od razu, ale bardzo tanio.";case SMART->"Czeka na gracza, a potem może sprzedać serwerowi.";},
                        on?"&#89E5B0Wybrany":locked?"&#FF727FDziała od "+PlotIndustry.SMART_LEVEL+". poziomu urządzenia.":refused?"&#FF727FSerwer nie kupuje tego materiału.":manager?"&#70D6E8Kliknij, aby wybrać":"&#FF727FZmienia gracz z prawem „Urządzenia”."),
                        on||locked||refused||!manager?null:(p,c)->change(p,id,i->i.withRule(material,new Rule(mode,i.seller().rules().get(material).minCents(),false,i.seller().rules().get(material).offers()))));
                slot+=2;
            }
            if(rule.mode()!=Mode.SKUP){
                view.put(22,Material.NAME_TAG,"&#FFE47ANajniższa cena",List.of("&#E8EEF6Nie sprzedam taniej niż: &#FFE47A"+money(rule.minCents())+" za szt.","&#BBC8D7Dotyczy zamówień graczy."),null);
                long[] steps={-100,-10,-1,1,10,100};int[] slots={19,20,21,23,24,25};
                for(int i=0;i<steps.length&&manager;i++){
                    long step=steps[i];
                    view.put(slots[i],step<0?Material.RED_DYE:Material.LIME_DYE,(step<0?"&#FF727F-":"&#89E5B0+")+money(Math.abs(step)),List.of("&#E8EEF6Po zmianie: &#FFE47A"+money(Math.max(1,rule.minCents()+step))),
                            (p,c)->change(p,id,x->{var old=x.seller().rules().get(material);if(old==null)throw new IllegalArgumentException("Ten materiał nie jest już sprzedawany.");
                                return x.withRule(material,new Rule(old.mode(),old.minCents()+step,old.fallback(),old.offers()));}));
                }
            }
            if(rule.mode()==Mode.SMART)view.put(32,rule.fallback()?Material.LIME_DYE:Material.GRAY_DYE,rule.fallback()?"&#89E5B0Skup po 2 godzinach: tak":"&#FF727FSkup po 2 godzinach: nie",
                    List.of("&#BBC8D7Gdy nikt nie kupi towaru przez 2 godziny,","&#BBC8D7serwer weźmie go za "+serverPrice(material)+".","&#FFB366To mniej niż Twoja najniższa cena dla graczy.",
                            !manager?"&#FF727FZmienia gracz z prawem „Urządzenia”.":!AutoSellPrices.buys(material)?"&#FF727FSerwer nie kupuje tego materiału.":"&#70D6E8Kliknij, aby "+(rule.fallback()?"zabronić":"pozwolić")),
                    manager&&AutoSellPrices.buys(material)?(p,c)->change(p,id,x->x.withRule(material,new Rule(Mode.SMART,rule.minCents(),!rule.fallback(),rule.offers()))):null);
            if(rule.mode()!=Mode.SKUP){
                int stack=icon(material).getMaxStackSize();
                view.put(30,rule.offers()?Material.LIME_DYE:Material.GRAY_DYE,rule.offers()?"&#89E5B0Wystawianie na rynku: tak":"&#FF727FWystawianie na rynku: nie",List.of(
                        "&#BBC8D7Gdy przez 10 minut nie ma zamówienia,","&#BBC8D7wystawi "+stack+" szt. na 7 dni w /rynek.",
                        "&#E8EEF6Cena oferty: &#FFE47A"+money(offerPrice(rule.minCents(),stack)),"&#E8EEF6Prowizja rynku po sprzedaży: &#FFE47A3%",
                        "&#BBC8D7Oferta zajmuje jedno z Twoich miejsc na rynku.","&#BBC8D7Niesprzedany towar wraca do skrzynki w /rynek.",
                        manager?"&#70D6E8Kliknij, aby "+(rule.offers()?"wyłączyć":"włączyć"):"&#FF727FZmienia gracz z prawem „Urządzenia”."),
                        manager?(p,c)->change(p,id,x->{var old=x.seller().rules().get(material);if(old==null)throw new IllegalArgumentException("Ten materiał nie jest już sprzedawany.");
                            return x.withRule(material,new Rule(old.mode(),old.minCents(),old.fallback(),!old.offers()));}):null);
            }
            view.put(28,Material.CHEST,"&#9CF2FFMinimalny zapas",List.of("&#E8EEF6Zawsze zostaje w magazynie: &#FFE47A"+industry.reserve(material),manager?"&#70D6E8Kliknij, aby zmienić":"&#FF727FZmienia gracz z prawem „Urządzenia”."),
                    manager?(p,c)->reserve(p,id,material,q->rule(q,id,material)):null);
            if(manager)view.put(34,Material.BARRIER,"&#FF727FNie sprzedawaj tego",List.of("&#BBC8D7Towar z bufora możesz potem zwrócić do magazynu.","&#70D6E8Kliknij, aby usunąć z listy"),(p,c)->{change(p,id,i->i.withRule(material,null));seller(p,id);});
            view.back(40,"Wróć do AutoSprzedawcy",p->seller(p,id));
        });
    }

    private void main(Runnable action){if(!closed&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{if(!closed)action.run();});}
    @Override public void close(){closed=true;tasks.forEach(BukkitTask::cancel);menus.close();}
}
