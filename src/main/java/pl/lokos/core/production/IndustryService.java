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
import org.bukkit.Particle;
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
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.plots.PlotsState;

/**
 * RawCraft Industry on the server: transport blocks, the AutoSprzedawca and the industry centre of a plot. All goods and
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
    private final Map<String,Long> nextServerSale=new HashMap<>();
    private static final long OFFER_EVERY_MS=60_000L;
    private final Map<String,Long> nextOffer=new HashMap<>(),listed=new HashMap<>();
    /** Why no new offer goes on the market. */
    private final Map<String,String> offerRefusal=new HashMap<>();
    private boolean moving,closed,hooked;
    private final TreasuryService treasury;
    private final FarmPicker farms;
    private final DeviceHolograms holograms=new DeviceHolograms();
    public TreasuryService treasury(){return treasury;}

    public IndustryService(JavaPlugin plugin,PlotsManager plots,SpecialItemService items,EconomyManager economy,Supplier<MarketOrdersService> orders,
                           RawStoneService rawStone,SpawnerService spawners,Predicate<Player> active){
        this.plugin=plugin;this.plots=plots;this.items=items;this.economy=economy;this.orders=orders;
        this.rawStone=rawStone;this.spawners=spawners;this.active=active;
        menus=new ProductionMenu(plugin,active);
        rawStone.menus(menus,this::centre);
        spawners.menus(menus,this::centre);
        treasury=new TreasuryService(plugin,plots,economy,menus,this::centre);
        farms=new FarmPicker(plugin,plots,menus,(player,id)->plots.show(player,id,"farmer"));
        plots.setIndustryOpener((player,view)->{
            var plot=plots.memberPlot(player);
            if(plot==null){Messages.error(player,"Nie należysz do działki.");return;}
            if(!plots.mayUse(player,plot,"magazyn")){Messages.error(player,"Przemysł widzą członkowie z prawem „Magazyn”. Poproś właściciela.");return;}
            if(view.equals("spawnery"))spawners.openPlot(player,plot.id());else if(view.equals("skarbiec"))treasury.open(player,plot.id());else if(view.equals("farmy"))farms.open(player,plot.id());else centre(player,plot.id());
        });
        var scheduler=Bukkit.getScheduler();
        tasks.add(scheduler.runTaskTimer(plugin,this::transport,200L,200L));
        tasks.add(scheduler.runTaskTimer(plugin,this::sell,260L,100L));
        tasks.add(scheduler.runTaskTimer(plugin,this::reconcile,600L,600L));
        tasks.add(scheduler.runTaskTimer(plugin,this::labels,100L,20L));
    }

    // ---- movement and sales --------------------------------------------------------------------------------------

    private static boolean healthy(){return Bukkit.getTPS()[0]>=18&&Bukkit.getAverageTickTime()<45;}
    private void transport(){
        if(closed||moving||!healthy()||!plots.ready().isDone()||plots.ready().isCompletedExceptionally())return;
        boolean needed=false;
        for(var entry:plots.state().metadata().entrySet()){
            var industry=entry.getValue().industry();
            if(industry.seller().placed()&&industry.seller().enabled())needed=true;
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
                var move=entry.getValue().industry().transport(plot.warehouse(),now);
                if(move==null)continue;
                next=next.update(plot.id(),p->p.withWarehouse(move.stock())).withMeta(plot.id(),m->m.withIndustry(move.industry()));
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
            if(!industry.seller().placed()||!industry.seller().enabled()||industry.seller().buffer().isEmpty()||selling.contains(plot.id()))continue;
            if(sellToPlayers(market,plot,industry,now)||offerOnMarket(market,plot,industry,now)||sellToServer(market,plot,industry,now))started++;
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
    private boolean sellToServer(MarketOrdersService market,PlotsState.Plot plot,PlotIndustry industry,long now){
        String id=plot.id(),owner=plot.owner();
        if(nextServerSale.getOrDefault(id,0L)>now)return false;
        var ready=new TreeMap<String,Integer>();
        industry.seller().buffer().forEach((material,amount)->{if(industry.serverAllowed(material,now))ready.put(material,amount);});
        var batch=AutoSellPrices.batch(ready,PlotIndustry.serverSaleCents(industry.seller().level()));
        if(batch.isEmpty())return false;
        long total=0;for(var entry:batch.entrySet())total+=AutoSellPrices.cents(entry.getKey(),entry.getValue());
        nextServerSale.put(id,now+PlotIndustry.SERVER_SALE_MS);
        selling.add(id);
        long payout=total;
        market.autoSellToServer(plots.document(),old->{
            owned(old,id,owner);
            var fresh=old.meta(id).industry();long at=System.currentTimeMillis();String day=IncomeBudget.day(at);
            for(var entry:batch.entrySet()){
                if(!fresh.serverAllowed(entry.getKey(),at))throw new IllegalArgumentException("Ustawienia AutoSprzedawcy zmieniły się.");
                fresh=fresh.sold(entry.getKey(),entry.getValue(),AutoSellPrices.cents(entry.getKey(),entry.getValue()),true,"",at,day);
            }
            var done=fresh;
            return old.withMeta(id,m->m.withIndustry(done).withTreasury(m.treasury().earn(payout,day,at)));
        }).whenComplete((ok,error)->finished(id,error));
        return true;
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
    /** Is this block one of the plot devices (port, hopper, seller)? */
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
        var plot=plots.at(event.getBlockPlaced().getLocation());
        String problem=null;
        if(plot==null)problem="To urządzenie postawisz tylko na działce.";
        else if(!plots.mayUse(player,plot,"buduj"))problem="Nie masz prawa budowania na tej działce. Włączy je właściciel: /dzialka → Ekipa i uprawnienia.";
        else if(player.getGameMode()!=org.bukkit.GameMode.SURVIVAL)problem="To urządzenie postawisz w trybie Survival.";
        else if(!active.test(player))problem="Nie możesz teraz postawić urządzenia. Skończ walkę i spróbuj ponownie.";
        else{
            var industry=plots.state().meta(plot.id()).industry();
            if(industry.count(kind)>=kind.limit())problem=kind==Kind.SPRZEDAWCA?"Na działce może stać tylko jeden AutoSprzedawca.":"Limit na działkę: "+kind.limit()+"× "+kind.label()+".";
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
            if(!player.isOnline())return;
            Messages.success(player,"Postawiono: "+kind.label()+". Kliknij prawym, aby otworzyć ustawienia.");
            if(kind==Kind.LEJ||kind==Kind.FILTR)Messages.hint(player,"Przesuwa materiały "+facing.label()+".");
            // A finished set-up needs no message for every next hopper.
            if(kind==Kind.SPRZEDAWCA||kind==Kind.PORT||setup(id).next()!=null)tellNext(player,id);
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
            block.setType(Material.AIR,false);give(player,block,items.create(kind.item()));return;
        }
        String id=plot.id();
        if(kind==Kind.SPRZEDAWCA&&!plots.mayManage(player,plot)){Messages.error(player,"AutoSprzedawcę zdejmuje właściciel albo zarządca.");return;}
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
            give(player,block,items.create(kind.item()));
            if(player.isOnline())Messages.success(player,kind==Kind.SPRZEDAWCA?"Zdjęto AutoSprzedawcę. Towar wrócił do magazynu, a poziom i ustawienia zostają na działce.":"Zdjęto: "+kind.label()+".");
        }));
    }
    private static void give(Player player,Block block,ItemStack item){
        if(player.isOnline()){
            for(ItemStack extra:player.getInventory().addItem(item).values())block.getWorld().dropItem(block.getLocation().add(.5,.5,.5),extra).setOwner(player.getUniqueId());
        }else block.getWorld().dropItem(block.getLocation().add(.5,.5,.5),item).setOwner(player.getUniqueId());
    }
    /** After a crash the world may be older than the database: an entry without its block is dropped (goods return first). */
    private void reconcile(){
        if(closed||!plots.ready().isDone())return;
        for(var plot:plots.state().plots().values()){
            var industry=plots.state().meta(plot.id()).industry();
            if(industry.devices().isEmpty()||changing.contains(plot.id())||selling.contains(plot.id()))continue;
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
        if(plot==null||!plots.mayUse(player,plot,"magazyn")){Messages.error(player,"To urządzenie obsługuje ekipa działki.");return;}
        if(!plots.state().meta(plot.id()).industry().devices().containsKey(pos(block).key())){Messages.info(player,"To urządzenie nie jest podłączone. Zdejmij je i postaw ponownie.");return;}
        if(kind==Kind.SPRZEDAWCA)seller(player,plot.id());else device(player,plot.id(),pos(block));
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
        return new Open(plot,plots.state().meta(id).industry(),plots.mayManage(player,plot));
    }
    /** Saves a setting. Every setting is checked again on the newest state, so two clicks cannot overwrite each other. */
    private void change(Player player,String id,UnaryOperator<PlotIndustry> edit){
        var plot=plots.state().plots().get(id);
        if(plot==null||!plots.mayManage(player,plot)){Messages.error(player,"Ustawienia zmienia właściciel albo zarządca.");return;}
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
                :"&#FFE47AKrok "+step.number()+" z 7: &#E8EEF6"+step.title()+". &#BBC8D7"+how(id,setup,step).getFirst()+button;
        player.sendMessage(pl.lokos.core.helpers.Colors.color(line).clickEvent(net.kyori.adventure.text.event.ClickEvent.callback(
                audience->{if(audience instanceof Player reader&&reader.isOnline()&&reader.getUniqueId().equals(player.getUniqueId()))guide(reader,id);},
                net.kyori.adventure.text.event.ClickCallback.Options.builder().uses(net.kyori.adventure.text.event.ClickCallback.UNLIMITED_USES)
                        .lifetime(java.time.Duration.ofMinutes(30)).build())));
    }
    private static String names(List<String> materials){
        return String.join(", ",materials.stream().limit(3).map(IndustryService::name).toList())+(materials.size()>3?" i inne":"");
    }
    private static String place(PlotIndustry industry,Kind kind){
        return industry.devices().entrySet().stream().filter(e->e.getValue().kind()==kind).map(e->Pos.parse(e.getKey()))
                .map(at->at.x()+", "+at.y()+", "+at.z()).findFirst().orElse("brak");
    }
    /** What exactly to do now. The first line stands alone in the chat message. */
    private List<String> how(String id,SellerSetup setup,SellerSetup.Step step){
        var industry=plots.state().meta(id).industry();
        return switch(step){
            case SELLER->List.of("Zrób go w /crafting → Działkowe i postaw na działce.","Na działce może stać tylko jeden.");
            case PORT->List.of("Zrób go w /crafting → Działkowe i postaw tak, aby dotykał AutoSprzedawcy.",
                    "Wygląda jak beczka. Bierze towar z magazynu działki","i podaje go do AutoSprzedawcy.");
            case LINE->List.of("Przestaw port tuż obok AutoSprzedawcy albo połącz je lejami transportowymi.",
                    "Port stoi na: "+place(industry,Kind.PORT),"AutoSprzedawca stoi na: "+place(industry,Kind.SPRZEDAWCA),
                    "Wylot każdego leja ma wskazywać następny lej,","a ostatniego AutoSprzedawcę. Zwykłe leje nie działają.");
            case PORT_MATERIAL->List.of("Kliknij port prawym i wybierz, co ma wysyłać, np. żelazo.","Możesz wybrać kilka materiałów.");
            case RULE->setup.blocked().isEmpty()
                    ?List.of("Port wysyła: "+names(setup.sent())+". Dodaj to samo w AutoSprzedawcy.","Potem ustaw, komu i za ile ma sprzedawać.")
                    :List.of("Lej filtrujący nie przepuszcza: "+names(setup.blocked())+". Kliknij go i wybierz ten materiał.");
            case STOCK->List.of("W magazynie brakuje: "+names(setup.ready())+". Włóż towar przez /dzialka → Magazyn.",
                    "Towar w zwykłej skrzyni się nie sprzeda.","Minimalny zapas też zostaje na działce.");
            case ENABLED->List.of("Kliknij AutoSprzedawcę prawym i włącz sprzedaż.","Od tej chwili sam bierze towar z magazynu.");
        };
    }
    private static Material icon(SellerSetup.Step step){
        return switch(step){case SELLER->Material.BLAST_FURNACE;case PORT->Material.BARREL;case LINE->Material.HOPPER;case PORT_MATERIAL->Material.IRON_INGOT;
            case RULE->Material.NAME_TAG;case STOCK->Material.CHEST;case ENABLED->Material.LEVER;};
    }
    private static String clickText(SellerSetup.Step step){
        return switch(step){case SELLER,PORT->"Kliknij, aby otworzyć /crafting";case LINE->"Kliknij, aby zobaczyć drogę materiałów";case PORT_MATERIAL->"Kliknij, aby wybrać materiał";
            case RULE->"Kliknij, aby dodać materiał";case STOCK->"Kliknij, aby otworzyć magazyn";case ENABLED->"Kliknij, aby włączyć";};
    }
    public void guide(Player player,String id){
        menus.open(player,45,"AutoSprzedawca krok po kroku",view->{
            Open now=open(player,id);var setup=setup(id);var next=setup.next();
            long ready=java.util.Arrays.stream(SellerSetup.Step.values()).filter(setup::done).count();
            view.put(4,next==null?Material.LIME_DYE:Material.WRITABLE_BOOK,next==null?"&#89E5B0Wszystko gotowe":"&#FFE47ACo teraz zrobić?",next==null
                    ?List.of("&#BBC8D7AutoSprzedawca sam bierze towar i go sprzedaje.","&#BBC8D7Pieniądze trafiają do skarbca działki.")
                    :List.of("&#E8EEF6Gotowe: &#FFE47A"+ready+" z 7","&#E8EEF6Następny krok: &#FFE47A"+next.title(),"&#BBC8D7To okno odświeża się samo."),null);
            for(var step:SellerSetup.Step.values()){
                boolean done=setup.done(step),current=step==next;
                boolean allowed=now.manager()||step!=SellerSetup.Step.RULE&&step!=SellerSetup.Step.PORT_MATERIAL&&step!=SellerSetup.Step.ENABLED;
                var lines=new ArrayList<String>();
                lines.add(done?"&#89E5B0Zrobione":current?"&#FFB366Zrób to teraz":"&#BBC8D7Później");
                if(!done){
                    if(current)for(String line:how(id,setup,step))lines.add("&#E8EEF6"+line);
                    lines.add(!current?"&#BBC8D7Najpierw dokończ wcześniejsze kroki.":allowed?"&#70D6E8"+clickText(step):"&#FF727FZrobi to właściciel albo zarządca.");
                }
                view.put(18+step.number(),icon(step),(done?"&#89E5B0✔ ":current?"&#FFE47A➤ ":"&#BBC8D7")+step.number()+". "+step.title(),lines,
                        current&&allowed?(p,c)->act(p,id,step):null);
            }
            view.put(39,Material.EMERALD,"&#FFE47AJak szybciej sprzedać?",List.of(
                    "&#E8EEF6Rynek graczy: &#BBC8D7czeka na zamówienie kupna innego gracza.","&#BBC8D7Niższa cena sprzeda się szybciej.",
                    "&#E8EEF6Skup serwera: &#BBC8D7nie czeka na gracza, kupuje co 5 minut,","&#BBC8D7ale płaci 20% ceny bazowej, jednorazowo do "+money(PlotIndustry.serverSaleCents(1))+"–"+money(PlotIndustry.serverSaleCents(5))+",","&#BBC8D7zależnie od poziomu. &#89E5B0Bez dziennego limitu.",
                    "&#BBC8D7Zmienisz to, klikając materiał w AutoSprzedawcy."),null);
            if(now.industry().seller().placed())view.put(41,Material.BLAST_FURNACE,"&#FFB366Panel AutoSprzedawcy",List.of("&#70D6E8Kliknij, aby otworzyć"),(p,c)->seller(p,id));
            view.back(40,"Wróć do przemysłu",p->centre(p,id));
        });
    }
    private void act(Player player,String id,SellerSetup.Step step){
        var industry=plots.state().meta(id).industry();
        switch(step){
            case SELLER,PORT->player.performCommand("crafting");
            case LINE->industry.devices().entrySet().stream().filter(e->e.getValue().kind()==Kind.PORT).findFirst()
                    .ifPresent(e->{player.closeInventory();trail(player,id,List.of(Pos.parse(e.getKey())));});
            case PORT_MATERIAL->industry.devices().entrySet().stream().filter(e->e.getValue().kind()==Kind.PORT)
                    .map(e->Pos.parse(e.getKey())).filter(at->industry.receivers(at,null).stream()
                            .anyMatch(to->industry.devices().get(to.key())!=null&&industry.devices().get(to.key()).kind()==Kind.SPRZEDAWCA))
                    .findFirst().ifPresent(at->device(player,id,at));
            case RULE->{if(setup(id).blocked().isEmpty())add(player,id);else devices(player,id,false);}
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
    private boolean generator(String id,Pos at){return rawStone.generatorAt(id,at);}

    public void centre(Player player,String id){
        menus.open(player,54,"Centrum przemysłowe",view->{
            Open now=open(player,id);var industry=now.industry();long time=System.currentTimeMillis();
            var generators=rawStone.summary(id);var mobs=spawners.summary(id);
            view.put(4,Material.BLAST_FURNACE,"&#FFE47APrzemysł działki",List.of("&#BBC8D7Tu widzisz wszystkie urządzenia, ich stan",
                    "&#BBC8D7i zarobki. Kliknij urządzenie, aby je ustawić."),null);
            view.put(10,Material.BARREL,"&#70D6E8Generatory RawStone",status(generators.working(),generators.all(),generators.problems(),"Zrobisz generator w /crafting."),(p,c)->rawstone(p,now.plot()));
            FarmerActivity farmer=plots.farmerActivity(now.plot());
            view.put(12,Material.ALLAY_SPAWN_EGG,"&#89E5B0Duszek Farmer",List.of("&#E8EEF6Poziom: &#FFE47A"+now.plot().farmer()+"/10",
                    "&#E8EEF6Stan: "+(farmer.reason()==null?"&#89E5B0pracuje":"&#FFB366"+farmer.status()),"&#BBC8D7"+(farmer.reason()==null?"Zbiera plony i sadzi nowe.":farmer.reason()),
                    "&#70D6E8Kliknij, aby otworzyć"),(p,c)->plots.show(p,id,"farmer"));
            view.put(14,Material.SPAWNER,"&#FFE47ASpawnery",status(mobs.working(),mobs.all(),mobs.problems(),"Kupisz je w /sklep → Spawnery."),(p,c)->spawners.openPlot(p,id));
            var seller=industry.seller();String trouble=sellerProblem(id,industry);
            view.put(16,Material.BLAST_FURNACE,"&#FFB366AutoSprzedawca",seller.placed()?List.of("&#E8EEF6Poziom: &#FFE47A"+seller.level()+"/5",
                    "&#E8EEF6Stan: "+(trouble==null?"&#89E5B0pracuje":"&#FF727Fstoi"),"&#BBC8D7"+(trouble==null?"Sprzedaje wybrane materiały.":trouble),"&#70D6E8Kliknij, aby otworzyć")
                    :List.of("&#BBC8D7Sam sprzedaje nadwyżki z magazynu.","&#FF727FNie stoi jeszcze na działce.","&#70D6E8Kliknij, aby zobaczyć, jak zacząć krok po kroku"),(p,c)->{if(plots.state().meta(id).industry().seller().placed())seller(p,id);else guide(p,id);});
            var jams=industry.jams(now.plot().warehouse());var first=firstTrouble(stages(id,now));
            view.put(22,Material.FILLED_MAP,"&#9CF2FFSchemat: gdzie jest korek?",List.of(first==null?"&#89E5B0Wszystko płynie bez przeszkód.":"&#FFB366"+first.title()+": &#E8EEF6"+first.what(),
                    "&#BBC8D7Zobacz całą drogę: od kopania do pieniędzy.","&#70D6E8Kliknij, aby otworzyć"),(p,c)->scheme(p,id));
            long bad=industry.devices().entrySet().stream().filter(e->e.getValue().kind()!=Kind.SPRZEDAWCA&&trouble(id,industry,jams,Pos.parse(e.getKey()))!=null).count();
            long lines=industry.devices().size()-industry.count(Kind.SPRZEDAWCA);
            view.put(28,Material.HOPPER,"&#9CF2FFLinie transportowe",List.of("&#E8EEF6Urządzenia: &#FFE47A"+lines,
                    lines==0?"&#BBC8D7Połącz magazyn z AutoSprzedawcą.":bad==0?"&#89E5B0Wszystkie są połączone.":"&#FFB366Wymagają uwagi: "+bad,
                    "&#70D6E8Kliknij, aby zobaczyć połączenia"),(p,c)->devices(p,id,false));
            view.put(30,Material.CHEST,"&#89E5B0Porty magazynu",List.of("&#E8EEF6Postawione: &#FFE47A"+industry.count(Kind.PORT)+"/"+Kind.PORT.limit(),
                    "&#BBC8D7Wybierasz w nich, co i ile może opuścić magazyn.","&#70D6E8Kliknij, aby otworzyć listę"),(p,c)->devices(p,id,true));
            view.put(32,Material.COAL,"&#FFE47APaliwo generatorów",List.of("&#E8EEF6Zapas we wszystkich: &#FFE47A"+generators.fuelMinutes()+" min",
                    "&#E8EEF6Węgiel w magazynie: &#FFE47A"+now.plot().warehouse().getOrDefault("COAL",0),
                    "&#E8EEF6Minimalny zapas węgla: &#FFE47A"+industry.reserve("COAL"),
                    "&#E8EEF6Na godzinę: &#FFB366spalają "+RawStoneService.rate(generators.burned())+"&#E8EEF6, same wykopią &#89E5B0"+RawStoneService.rate(generators.dug()),
                    coalLeft(generators,now),
                    generators.all()==0?"&#BBC8D7Nie masz jeszcze generatora.":"&#70D6E8Lewy klik: dołóż paliwo wszystkim",
                    now.manager()?"&#70D6E8Prawy klik: ustaw minimalny zapas":"&#BBC8D7Zapas ustawia właściciel albo zarządca."),
                    (p,c)->{if(c.isRightClick()){if(open(p,id).manager())reserve(p,id,"COAL",q->centre(q,id));}else if(generators.all()>0)rawStone.refuelAll(p,id);});
            view.put(34,Material.NETHER_STAR,"&#FFE47AUlepszenia działki",List.of("&#BBC8D7Teren, magazyn, farmer i miejsca na generatory.",
                    now.manager()?"&#70D6E8Kliknij, aby otworzyć":"&#FF727FUlepsza właściciel albo zarządca."),now.manager()?(p,c)->plots.show(p,id,"upgrades"):null);
            view.put(39,Material.CLOCK,"&#9CF2FFOstatnie 24 godziny",totals(industry,false,time),null);
            view.put(37,Material.GOLD_BLOCK,"&#FFE47ASkarbiec działki",List.of("&#E8EEF6W skarbcu: &#FFE47A"+money(plots.state().meta(id).treasury().cents()),
                    "&#BBC8D7Wspólne pieniądze ekipy z AutoSprzedawcy.","&#70D6E8Kliknij, aby wpłacić lub wypłacić"),(p,c)->treasury.open(p,id));
            view.put(40,Material.FILLED_MAP,"&#9CF2FFOstatnie 7 dni",totals(industry,true,time),null);
            view.put(41,Material.BOOK,"&#9CF2FFJak to działa?",List.of("&#E8EEF61. &#BBC8D7Generatory, farmer i Ty zapełniacie magazyn.",
                    "&#E8EEF62. &#BBC8D7Port wysyła wybrane materiały do lejów.","&#BBC8D7Każde urządzenie przepuszcza tylko część towaru, więc długa linia może się zakorkować.","&#E8EEF63. &#BBC8D7Lej filtrujący przepuszcza tylko to, co wskażesz.",
                    "&#E8EEF64. &#BBC8D7AutoSprzedawca sprzedaje towar, a pieniądze trafiają do skarbca."," ",
                    "&#BBC8D7Przykład: port → lej filtrujący → AutoSprzedawca.","&#BBC8D7Urządzenia działają tylko w obrębie jednej działki."),null);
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
        var jams=industry.jams(plot.warehouse());
        String trouble=seller.placed()?sellerProblem(id,industry):null;
        out.add(new Stage(25,Material.BLAST_FURNACE,"AutoSprzedawca",!seller.placed()?3:trouble!=null?2:0,!seller.placed()?"Nie stoi jeszcze na działce.":trouble!=null?trouble:seller.buffer().isEmpty()?"Czeka na towar.":"Sprzedaje.",
                List.of("&#E8EEF6Bufor: &#FFE47A"+seller.buffered()+"/"+PlotIndustry.buffer(seller.level())+" szt."),(p,c)->{if(plots.state().meta(id).industry().seller().placed())seller(p,id);else guide(p,id);}));
        long devices=industry.devices().size()-industry.count(Kind.SPRZEDAWCA);
        var step=seller.placed()?setup(id).next():null;
        boolean broken=step==SellerSetup.Step.PORT||step==SellerSetup.Step.LINE||step==SellerSetup.Step.PORT_MATERIAL||step==SellerSetup.Step.RULE;
        var slow=jams.entrySet().stream().filter(e->!e.getValue().full()).min(java.util.Comparator.comparing(e->e.getKey().key())).orElse(null);
        boolean full=jams.values().stream().anyMatch(PlotIndustry.Jam::full);
        out.add(new Stage(23,Material.HOPPER,"Port i leje",devices==0&&!seller.placed()?3:broken||full?2:slow!=null?1:0,
                devices==0&&!seller.placed()?"Nie ma jeszcze linii.":broken?step.title()+".":full?"Towar stoi, bo AutoSprzedawca nie ma miejsca.":slow!=null?jamText(industry,slow.getKey(),slow.getValue()):"Towar płynie.",
                List.of("&#E8EEF6Urządzenia: &#FFE47A"+devices),(p,c)->{if(broken)guide(p,id);else devices(p,id,false);}));
        long used=PlotWarehouseCapacity.used(plot,plots.state().meta(id));int limit=PlotWarehouseCapacity.limit(plot,plots.state().meta(id));
        out.add(new Stage(21,Material.CHEST,"Magazyn działki",used>=limit?2:used*10>=limit*9L?1:0,used>=limit?"Pełny. "+RawStoneService.crowded(plot):used*10>=limit*9L?"Prawie pełny. "+RawStoneService.crowded(plot):"Ma wolne miejsce.",
                List.of("&#E8EEF6Zajęte miejsca: &#FFE47A"+used+"/"+limit),(p,c)->plots.show(p,id,"warehouse:0")));
        var g=rawStone.summary(id);
        out.add(new Stage(19,Material.BARREL,"Generatory RawStone",g.all()==0?3:g.working()==0?2:g.working()<g.all()||g.jammed()>0?1:0,
                g.all()==0?"Nie masz jeszcze generatora.":!g.problems().isEmpty()?g.problems().getFirst():g.jammed()>0?"Korek: urobek z "+g.jammed()+" generatorów czeka na miejsce w magazynie.":"Kopią.",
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
                    "&#E8EEF6Pełny bufor: &#BBC8D7nikt nie kupuje w Twojej cenie.","&#E8EEF6Wolny lej: &#BBC8D7przepuszcza "+PlotIndustry.capacity(Kind.LEJ)+" szt. co 10 s, filtrujący "+PlotIndustry.capacity(Kind.FILTR)+".",
                    "&#BBC8D7Druga linia z własnym portem podwaja tempo.","&#E8EEF6Pełny magazyn: &#BBC8D7urobek czeka "+RawStoneTray.MINUTES+" minut na tacy,","&#BBC8D7a potem generator się zapycha.",
                    "&#E8EEF6Brak węgla: &#BBC8D7generator sam wykopie tylko część."),null);
            view.put(41,Material.SPYGLASS,"&#9CF2FFPokaż linie w terenie",List.of("&#BBC8D7Białe iskry płyną, pomarańczowe zwalniają,","&#BBC8D7a czerwone stoją w korku.","&#70D6E8Kliknij, aby zobaczyć"),(p,c)->{
                var ports=plots.state().meta(id).industry().devices().entrySet().stream().filter(e->e.getValue().kind()==Kind.PORT).map(e->Pos.parse(e.getKey())).toList();
                if(ports.isEmpty()){Messages.info(p,"Na działce nie ma jeszcze portu magazynu.");return;}
                p.closeInventory();trail(p,id,ports);});
            view.back(40,"Wróć do przemysłu",p->centre(p,id));
        });
    }
    private static void arrow(ProductionMenu.View view,Map<Integer,Integer> states,int from,int to,int... slots){
        int a=states.getOrDefault(from,3),b=states.getOrDefault(to,3),state=a==3||b==3?3:b==2?2:b==1||a==1?1:a==2?2:0;
        Material pane=switch(state){case 0->Material.LIME_STAINED_GLASS_PANE;case 1->Material.ORANGE_STAINED_GLASS_PANE;case 2->Material.RED_STAINED_GLASS_PANE;default->Material.LIGHT_GRAY_STAINED_GLASS_PANE;};
        String text=switch(state){case 0->"Płynie ➜";case 1->"Zwalnia ➜";case 2->"Korek ✖";default->"Niepołączone";};
        for(int slot:slots)view.put(slot,pane,STATE_COLOR[state]+text,List.of(),null);
    }
    /** What is wrong with a transport device: a wrong connection first, then a jam; null while the goods flow. */
    private String trouble(String id,PlotIndustry industry,Map<Pos,PlotIndustry.Jam> jams,Pos at){
        String problem=industry.problem(at,g->generator(id,g));
        if(problem!=null)return problem;
        var jam=jams.get(at);
        return jam==null?null:jamText(industry,at,jam);
    }
    private static String jamText(PlotIndustry industry,Pos at,PlotIndustry.Jam jam){
        if(jam.full())return "Korek: AutoSprzedawca jest pełny. Najwięcej w nim zajmuje: "+name(jam.material())+".";
        var kind=industry.devices().get(at.key()).kind();
        return "Zwalnia: "+kind.label()+" przepuszcza "+PlotIndustry.capacity(kind)+" szt. co 10 sekund, a towar czeka. Dołóż drugą linię.";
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
            World world=player.getWorld();var jams=industry.jams(plot.warehouse());
            for(var entry:industry.devices().entrySet()){
                Pos at=Pos.parse(entry.getKey());Kind kind=entry.getValue().kind();
                if(!world.isChunkLoaded(at.x()>>4,at.z()>>4))continue;
                Block block=world.getBlockAt(at.x(),at.y(),at.z());
                String text=label(plot,industry,jams,at,kind);
                if(text==null||kind(block)!=kind)continue;
                shown.add(block);holograms.show(block,text);
            }
        }
        holograms.keep(shown);
    }
    /** At most two short lines; hoppers speak only when something is wrong. */
    private String label(PlotsState.Plot plot,PlotIndustry industry,Map<Pos,PlotIndustry.Jam> jams,Pos at,Kind kind){
        var jam=jams.get(at);
        if(kind==Kind.SPRZEDAWCA){
            var seller=industry.seller();
            String state=!seller.enabled()?"&#FF727F● Wyłączony":seller.rules().isEmpty()?"&#FFB366● Wybierz materiały":jam!=null&&jam.full()?"&#FF727F● Korek: "+name(jam.material())
                    :sellerProblem(plot.id(),industry)!=null?"&#FF727F● Niepołączony":seller.buffer().isEmpty()?"&#BBC8D7● Czeka na towar":"&#89E5B0● Sprzedaje &#BBC8D7• "+seller.buffered()+"/"+PlotIndustry.buffer(seller.level());
            return "&#FFB366AutoSprzedawca &#BBC8D7• poziom "+seller.level()+"\n"+state;
        }
        boolean wrong=industry.problem(at,g->generator(plot.id(),g))!=null;
        if(kind==Kind.PORT){
            var meta=plots.state().meta(plot.id());long used=PlotWarehouseCapacity.used(plot,meta);int limit=PlotWarehouseCapacity.limit(plot,meta);
            var sent=industry.devices().get(at.key()).filters();
            String state=used>=limit?"&#FF727F● Pełny":sent.isEmpty()?"&#FFB366● Wybierz materiały":wrong?"&#FF727F● Niepołączony":jam!=null?jam.full()?"&#FF727F● Korek w linii":"&#FFB366● Zwalnia"
                    :"&#89E5B0● Wysyła &#BBC8D7• "+(sent.size()==1?name(sent.getFirst()):"rodzajów: "+sent.size());
            return "&#70D6E8Magazyn &#BBC8D7• "+used+"/"+limit+"\n"+state;
        }
        return wrong?"&#FF727F● "+(kind==Kind.FILTR&&industry.devices().get(at.key()).filters().isEmpty()?"Pusty filtr":"Niepołączony"):jam==null?null:jam.full()?"&#FF727F● Korek":"&#FFB366● Zwalnia";
    }

    private void rawstone(Player player,PlotsState.Plot plot){
        if(plots.mayManage(player,plot)){plots.show(player,plot.id(),"rawstone");return;}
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

    private void devices(Player player,String id,boolean ports){
        menus.open(player,54,ports?"Porty magazynu":"Linie transportowe",view->{
            Open now=open(player,id);var industry=now.industry();
            var limits=new ArrayList<String>();
            for(Kind kind:Kind.values())if(kind!=Kind.SPRZEDAWCA)limits.add("&#E8EEF6"+kind.label()+": &#FFE47A"+industry.count(kind)+"/"+kind.limit());
            limits.add("&#BBC8D7Zielony: działa. Pomarańczowy: coś trzeba poprawić.");
            view.put(4,Material.HOPPER,ports?"&#89E5B0Porty magazynu":"&#9CF2FFLinie transportowe",limits,null);
            int index=0;
            var jams=industry.jams(now.plot().warehouse());
            var rows=industry.devices().entrySet().stream().filter(e->e.getValue().kind()!=Kind.SPRZEDAWCA&&(!ports||e.getValue().kind()==Kind.PORT))
                    .sorted(java.util.Comparator.comparing((Map.Entry<String,PlotIndustry.Device> e)->trouble(id,industry,jams,Pos.parse(e.getKey()))==null)
                            .thenComparing(e->e.getValue().kind()).thenComparing(Map.Entry::getKey)).limit(GRID.length).toList();
            for(var row:rows){
                Pos at=Pos.parse(row.getKey());var device=row.getValue();String problem=trouble(id,industry,jams,at);
                var lines=new ArrayList<String>(describe(industry,id,at,device));
                lines.add(problem==null?"&#89E5B0Działa":"&#FFB366"+problem);
                lines.add("&#70D6E8Kliknij, aby otworzyć");
                view.put(GRID[index++],block(device.kind()),(problem==null?"&#89E5B0":"&#FFB366")+device.kind().label(),lines,(p,c)->device(p,id,at));
            }
            if(rows.isEmpty())view.put(22,Material.GRAY_DYE,"&#BBC8D7Nic tu jeszcze nie stoi",List.of("&#BBC8D7Zrób urządzenia w /crafting → Działkowe","&#BBC8D7i postaw je na działce."),null);
            view.back(49,"Wróć do przemysłu",p->centre(p,id));
        });
    }
    private static Material block(Kind kind){return switch(kind){case LEJ,FILTR->Material.HOPPER;case ROZDZIELACZ->Material.DROPPER;case PORT->Material.BARREL;case SPRZEDAWCA->Material.BLAST_FURNACE;};}
    private List<String> describe(PlotIndustry industry,String id,Pos at,PlotIndustry.Device device){
        var out=new ArrayList<String>();
        out.add("&#BBC8D7Stoi na: "+at.x()+", "+at.y()+", "+at.z());
        if(device.kind()==Kind.LEJ||device.kind()==Kind.FILTR)out.add("&#E8EEF6Przesuwa materiały: &#FFE47A"+device.facing().label());
        if(device.kind()==Kind.ROZDZIELACZ)out.add("&#E8EEF6Wysyła do urządzeń ze wszystkich stron.");
        if(device.kind().filters())out.add("&#E8EEF6"+(device.kind()==Kind.PORT?"Wysyła":"Przepuszcza")+": &#FFE47A"+(device.filters().isEmpty()?"nic":device.filters().size()<=4
                ?String.join(", ",device.filters().stream().map(IndustryService::name).toList()):device.filters().size()+" materiałów"));
        var ends=industry.receivers(at,null).stream().map(r->{
            var other=industry.devices().get(r.key());
            return other!=null&&other.kind()==Kind.SPRZEDAWCA?"AutoSprzedawca":generator(id,r)?"generator RawStone":null;
        }).filter(java.util.Objects::nonNull).distinct().toList();
        out.add("&#E8EEF6Przepuszcza: &#FFE47A"+PlotIndustry.capacity(device.kind())+" szt.&#E8EEF6 co 10 sekund");
        out.add("&#E8EEF6Prowadzi do: "+(ends.isEmpty()?"&#FF727Fniczego":"&#89E5B0"+String.join(", ",ends)));
        return out;
    }
    private void device(Player player,String id,Pos at){
        menus.open(player,54,"Urządzenie transportowe",view->{
            Open now=open(player,id);var industry=now.industry();var device=industry.devices().get(at.key());
            if(device==null)throw new ProductionMenu.Gone();
            String problem=trouble(id,industry,industry.jams(now.plot().warehouse()),at);
            var head=new ArrayList<String>(describe(industry,id,at,device));
            head.add(problem==null?"&#89E5B0Działa":"&#FFB366"+problem);
            view.put(4,block(device.kind()),"&#FFE47A"+device.kind().label(),head,null);
            view.put(48,Material.SPYGLASS,"&#9CF2FFPokaż drogę materiałów",List.of("&#BBC8D7Cząsteczki pokażą, dokąd płyną materiały.","&#70D6E8Kliknij, aby zobaczyć"),(p,c)->{p.closeInventory();trail(p,id,List.of(at));});
            if(!device.kind().filters()){
                view.put(22,Material.BOOK,"&#9CF2FFJak to działa?",device.kind()==Kind.LEJ?List.of("&#BBC8D7Lej podaje materiały do urządzenia,","&#BBC8D7na które wskazuje jego wylot.",
                        "&#BBC8D7Aby zmienić kierunek, zdejmij go","&#BBC8D7i postaw na innej ścianie bloku."):List.of("&#BBC8D7Rozdzielacz wysyła materiały do wszystkich","&#BBC8D7urządzeń, które się z nim stykają.",
                        "&#BBC8D7Generator RawStone nie potrzebuje linii: sam bierze węgiel."),null);
            }else materials(view,now,device.filters(),device.kind()==Kind.PORT,(p,material,click)->{
                if(device.kind()==Kind.PORT&&click.isRightClick())reserve(p,id,material,q->device(q,id,at));
                else change(p,id,i->i.toggleFilter(at,material));
            });
            view.put(50,Material.WRITABLE_BOOK,"&#9CF2FFAutoSprzedawca krok po kroku",List.of("&#BBC8D7Zobacz, co już działa i czego brakuje.","&#70D6E8Kliknij, aby otworzyć"),(p,c)->guide(p,id));
            view.back(49,"Wróć do listy",p->devices(p,id,false));
        });
    }
    @FunctionalInterface private interface Pick { void run(Player player,String material,ClickType click); }
    /** All 31 storable materials; chosen ones shine. A port also shows the reserve that stays in the warehouse. */
    private static void materials(ProductionMenu.View view,Open now,java.util.Collection<String> chosen,boolean port,Pick pick){
        int slot=9;
        for(String material:PlotEconomy.depositMaterials().stream().sorted(java.util.Comparator.comparing(IndustryService::name)).toList()){
            boolean on=chosen.contains(material);
            var lines=new ArrayList<String>();
            lines.add(on?"&#89E5B0Wybrany":"&#BBC8D7Niewybrany");
            lines.add("&#E8EEF6W magazynie: &#FFE47A"+now.plot().warehouse().getOrDefault(material,0));
            if(port)lines.add("&#E8EEF6Zawsze zostaje: &#FFE47A"+now.industry().reserve(material));
            if(now.manager()){
                lines.add("&#70D6E8Lewy klik: "+(on?"usuń":"dodaj"));
                if(port)lines.add("&#70D6E8Prawy klik: ustaw minimalny zapas");
            }else lines.add("&#FF727FZmienia właściciel albo zarządca.");
            ItemStack icon=pl.lokos.core.helpers.GuiTheme.button(icon(material),(on?"&#89E5B0":"&#E8EEF6")+name(material),lines.toArray(String[]::new));
            if(on)icon.editMeta(meta->meta.setEnchantmentGlintOverride(true));
            view.put(slot++,icon,now.manager()?(p,click)->pick.run(p,material,click):null);
        }
    }
    private void reserve(Player player,String id,String material,java.util.function.Consumer<Player> back){
        menus.open(player,27,"Minimalny zapas",view->{
            Open now=open(player,id);int kept=now.industry().reserve(material);
            view.put(4,icon(material),"&#FFE47A"+name(material),List.of("&#E8EEF6Zawsze zostaje na działce: &#FFE47A"+kept+" szt.",
                    "&#E8EEF6Teraz w magazynie: &#FFE47A"+now.plot().warehouse().getOrDefault(material,0),material.equals("COAL")?"&#BBC8D7Generatory i linie nie wezmą węgla poniżej tego zapasu.":"&#BBC8D7Linie wysyłają tylko nadwyżkę ponad ten zapas."),null);
            int[] steps={-500,-64,-1,1,64,500},slots={10,11,12,14,15,16};
            for(int i=0;i<steps.length;i++){
                int step=steps[i];
                view.put(slots[i],step<0?Material.RED_DYE:Material.LIME_DYE,(step<0?"&#FF727F":"&#89E5B0+")+step,List.of("&#E8EEF6Po zmianie: &#FFE47A"+Math.clamp(kept+step,0,PlotIndustry.MAX_RESERVE)),
                        (p,c)->change(p,id,industry->industry.withReserve(material,industry.reserve(material)+step)));
            }
            view.back(22,"Wróć",back);
        });
    }
    /** A line of particles along every path from the device, only for this player. */
    private void trail(Player player,String id,List<Pos> from){
        var plot=plots.state().plots().get(id);
        if(plot==null)return;
        World world=Bukkit.getWorld(UUID.fromString(plot.world()));
        if(world==null||player.getWorld()!=world)return;
        var links=new ArrayList<Pos[]>();var industry=plots.state().meta(id).industry();var jams=industry.jams(plot.warehouse());
        var queue=new java.util.ArrayDeque<Pos>(from);var seen=new HashSet<Pos>(queue);
        while(!queue.isEmpty()&&links.size()<80){
            Pos at=queue.remove();
            for(Pos next:industry.next(at)){
                boolean device=industry.devices().containsKey(next.key());
                if(!device&&!generator(id,next))continue;
                links.add(new Pos[]{at,next});
                if(device&&seen.add(next))queue.add(next);
            }
        }
        if(links.isEmpty()){Messages.info(player,"Z tego urządzenia nic dalej nie płynie.");return;}
        Messages.info(player,"Droga materiałów świeci przez 8 sekund."+(jams.isEmpty()?"":" Pomarańczowy odcinek zwalnia, a czerwony stoi."));
        new org.bukkit.scheduler.BukkitRunnable(){
            int step;
            @Override public void run(){
                if(++step>40||!player.isOnline()||player.getWorld()!=world){cancel();return;}
                double t=step%8/8d;
                for(Pos[] link:links){
                    var jam=jams.get(link[0]);
                    // Goods in a full line stand still, so its sparks do not travel either.
                    double go=jam!=null&&jam.full()?.5:t,x=link[0].x()+.5+(link[1].x()-link[0].x())*go,y=link[0].y()+.6+(link[1].y()-link[0].y())*go,z=link[0].z()+.5+(link[1].z()-link[0].z())*go;
                    if(jam==null)player.spawnParticle(Particle.END_ROD,x,y,z,1,0,0,0,0);
                    else player.spawnParticle(Particle.DUST,x,y,z,1,0,0,0,0,new Particle.DustOptions(org.bukkit.Color.fromRGB(jam.full()?0xFF727F:0xFFB366),1.2f));
                }
            }
        }.runTaskTimer(plugin,0L,4L);
    }

    // ---- AutoSprzedawca --------------------------------------------------------------------------------------------

    private String sellerProblem(String id,PlotIndustry industry){
        var seller=industry.seller();
        if(!seller.placed())return "AutoSprzedawca nie stoi na działce.";
        if(!seller.enabled())return "Sprzedaż jest wyłączona. Włącz ją w panelu.";
        if(seller.rules().isEmpty())return "Wybierz materiały na sprzedaż.";
        if(industry.supplied().stream().noneMatch(at->industry.devices().get(at.key()).kind()==Kind.SPRZEDAWCA)&&seller.buffer().isEmpty())
            return "Nic do niego nie dochodzi. Połącz go lejami z portem magazynu.";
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
                view.put(GRID[index++],icon(material),"&#FFE47A"+name(material),List.of("&#E8EEF6Sprzedaż: &#FFE47A"+rule.mode().label(),
                        rule.mode()==Mode.SKUP?"&#E8EEF6Serwer płaci: &#FFE47A"+serverPrice(material):"&#E8EEF6Najniższa cena: &#FFE47A"+money(rule.minCents())+" za szt.",
                        "&#E8EEF6Wystawia na rynku: "+(rule.offers()?"&#89E5B0tak":"&#BBC8D7nie"),"&#E8EEF6W buforze: &#FFE47A"+seller.buffer().getOrDefault(material,0),"&#E8EEF6Zawsze zostaje w magazynie: &#FFE47A"+industry.reserve(material),
                        "&#70D6E8Kliknij, aby zmienić"),(p,c)->rule(p,id,material));
            }
            int limit=PlotIndustry.filters(level);
            if(index<limit&&now.manager())view.put(GRID[index],Material.LIME_DYE,"&#89E5B0Dodaj materiał",List.of("&#E8EEF6Wybrane: &#FFE47A"+seller.rules().size()+"/"+limit,"&#70D6E8Kliknij, aby wybrać"),(p,c)->add(p,id));
            view.put(37,seller.enabled()?Material.LIME_DYE:Material.GRAY_DYE,seller.enabled()?"&#89E5B0Sprzedaż włączona":"&#FF727FSprzedaż wyłączona",
                    List.of("&#BBC8D7Wyłączony sprzedawca nie bierze towaru z magazynu.",now.manager()?"&#70D6E8Kliknij, aby "+(seller.enabled()?"wyłączyć":"włączyć"):"&#FF727FZmienia właściciel albo zarządca."),
                    now.manager()?(p,c)->change(p,id,i->i.withSeller(i.seller().withEnabled(!seller.enabled()))):null);
            var buffer=new ArrayList<String>();
            buffer.add("&#E8EEF6Zajęte: &#FFE47A"+seller.buffered()+"/"+PlotIndustry.buffer(level)+" szt.");
            new TreeMap<>(seller.buffer()).forEach((k,v)->buffer.add("&#E8EEF6"+name(k)+": &#FFE47A"+v));
            buffer.add("&#BBC8D7Towar bez kupującego czeka tutaj bezpiecznie.");
            if(now.manager()&&!seller.buffer().isEmpty())buffer.add("&#70D6E8Kliknij, aby zwrócić wszystko do magazynu");
            view.put(38,Material.CHEST,"&#9CF2FFBufor",buffer,now.manager()&&!seller.buffer().isEmpty()?(p,c)->empty(p,id):null);
            view.put(39,Material.HOPPER,"&#9CF2FFPodłączenie",List.of("&#E8EEF6Stan: "+(industry.supplied().stream().anyMatch(at->industry.devices().get(at.key()).kind()==Kind.SPRZEDAWCA)?"&#89E5B0połączony z portem":"&#FF727Fbrak połączenia"),
                    "&#E8EEF6Przyjmuje do &#FFE47A"+PlotIndustry.throughput(level)+" szt.&#E8EEF6 co 10 sekund.","&#70D6E8Kliknij, aby zobaczyć linie"),(p,c)->devices(p,id,false));
            var history=new ArrayList<String>();
            if(seller.history().isEmpty())history.add("&#BBC8D7Nic jeszcze nie sprzedano.");
            for(var sale:seller.history().subList(0,Math.min(level>=5?PlotIndustry.MAX_HISTORY:9,seller.history().size())))
                history.add("&#BBC8D7"+when(sale.at())+" &#E8EEF6"+sale.amount()+"× "+name(sale.material())+" &#89E5B0+"+money(sale.cents())+" &#BBC8D7("+(sale.server()?"serwer":sale.buyer())+")");
            var setup=setup(id);var step=setup.next();
            view.put(40,step==null?Material.LIME_CONCRETE:Material.ORANGE_CONCRETE,step==null?"&#89E5B0Wszystko gotowe":"&#FFB366Co teraz zrobić?",step==null
                    ?List.of("&#BBC8D7Masz wszystko, czego potrzebuje AutoSprzedawca.","&#70D6E8Kliknij, aby zobaczyć kroki")
                    :List.of("&#E8EEF6Krok "+step.number()+" z 7: &#FFE47A"+step.title(),"&#BBC8D7"+how(id,setup,step).getFirst(),"&#70D6E8Kliknij, aby zobaczyć wszystkie kroki"),(p,c)->guide(p,id));
            view.put(41,Material.WRITABLE_BOOK,"&#9CF2FFOstatnie sprzedaże",history,null);
            var stats=new ArrayList<String>(List.of("&#E8EEF6Sprzedane sztuki: &#FFE47A"+seller.items(),"&#E8EEF6Od graczy: &#89E5B0"+money(seller.marketCents()),"&#E8EEF6Od serwera: &#89E5B0"+money(seller.serverCents()),
                    "&#E8EEF6Skup dzisiaj: &#FFE47A"+money(seller.paidToday(IncomeBudget.day(time))),"&#E8EEF6Tempo skupu: &#FFE47A"+money(PlotIndustry.serverSaleCents(seller.level()))+" co 5 minut &#89E5B0(bez dziennego limitu)"));
            if(level>=5)for(boolean week:List.of(false,true))stats.add("&#E8EEF6"+(week?"7 dni":"24 godziny")+": &#89E5B0"+money(industry.total(Metric.MARKET_CENTS,week,time)+industry.total(Metric.SERVER_CENTS,week,time)));
            if(offerRefusal.containsKey(id))stats.add("&#FFB366"+offerRefusal.get(id));
            view.put(42,Material.GOLD_INGOT,"&#FFE47AZarobki",stats,null);
            view.put(43,Material.NETHER_STAR,"&#FFE47AUlepsz AutoSprzedawcę",upgradeLines(player,now),level<5&&now.manager()?(p,c)->upgrade(p,id,level):null);
            view.put(45,Material.BOOK,"&#9CF2FFJak to działa?",List.of("&#E8EEF61. &#BBC8D7Postaw port magazynu i wybierz materiały.","&#E8EEF62. &#BBC8D7Doprowadź lejami towar do AutoSprzedawcy.",
                    "&#E8EEF63. &#BBC8D7Dodaj tu te same materiały i ustaw ceny."," ","&#E8EEF6Rynek graczy: &#BBC8D7realizuje zamówienia kupna z /rynek,","&#BBC8D7a gdy pozwolisz, wystawia też własne oferty.",
                    "&#E8EEF6Skup serwera: &#BBC8D7co 5 minut, za 20% ceny bazowej,","&#BBC8D7dzień i noc, bez dziennego limitu.","&#E8EEF6Inteligentna: &#BBC8D7najpierw gracze, a po 2 godzinach","&#BBC8D7skup, tylko jeśli na to pozwolisz."),null);
            view.back(49,"Wróć do przemysłu",p->centre(p,id));
        });
    }
    private static String serverPrice(String material){
        if(!AutoSellPrices.buys(material))return "nie kupuje";
        return money(AutoSellPrices.cents(material,64))+" za 64 szt.";
    }
    private static String when(long at){return java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(IncomeBudget.ZONE).format(java.time.Instant.ofEpochMilli(at));}
    private List<String> upgradeLines(Player player,Open now){
        int level=now.industry().seller().level(),next=level+1;
        var out=new ArrayList<String>();
        out.add("&#E8EEF6Poziom: &#FFE47A"+level+(next>5?"":" → "+next));
        if(next>5){out.add("&#89E5B0Najwyższy poziom.");return out;}
        out.add("&#E8EEF6Materiały na liście: &#FFE47A"+PlotIndustry.filters(level)+" → "+PlotIndustry.filters(next));
        out.add("&#E8EEF6Bufor: &#FFE47A"+PlotIndustry.buffer(level)+" → "+PlotIndustry.buffer(next)+" szt.");
        out.add("&#E8EEF6Towar co 10 sekund: &#FFE47A"+PlotIndustry.throughput(level)+" → "+PlotIndustry.throughput(next)+" szt.");
        out.add("&#E8EEF6Oferty na rynku: &#FFE47A"+PlotIndustry.offers(level)+" → "+PlotIndustry.offers(next));
        if(next==PlotIndustry.SMART_LEVEL)out.add("&#89E5B0Odblokuje inteligentną sprzedaż.");
        if(next==5)out.add("&#89E5B0Odblokuje dłuższą historię i statystyki.");
        out.add("&#E8EEF6Skup serwera co 5 minut: &#FFE47A"+money(PlotIndustry.serverSaleCents(level))+" → "+money(PlotIndustry.serverSaleCents(next)));
        out.add(" ");
        long price=PlotIndustry.upgradeCents(next),have=economy.money(player.getUniqueId());
        out.add("&#E8EEF6Pieniądze: "+(have>=price?"&#89E5B0":"&#FF727F")+money(price)+(have>=price?"":" (brakuje "+money(price-have)+")"));
        out.addAll(PlotsManager.costLines(now.plot(),PlotIndustry.upgradeMaterials(next)));
        out.add(now.manager()?"&#70D6E8Kliknij, aby ulepszyć":"&#FF727FUlepsza właściciel albo zarządca.");
        return out;
    }
    private void upgrade(Player player,String id,int from){
        var plot=plots.state().plots().get(id);
        if(plot==null||!plots.mayManage(player,plot)||from>=5||!changing.add(id))return;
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
                Messages.success(player,"AutoSprzedawca ma teraz poziom "+(from+1)+".");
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
                    "&#E8EEF6W magazynie: &#FFE47A"+now.plot().warehouse().getOrDefault(material,0),"&#E8EEF6Skup serwera: &#FFE47A"+serverPrice(material)),null);
            int slot=11;
            for(Mode mode:Mode.values()){
                boolean on=rule.mode()==mode,locked=mode==Mode.SMART&&industry.seller().level()<PlotIndustry.SMART_LEVEL,refused=mode==Mode.SKUP&&!AutoSellPrices.buys(material);
                view.put(slot,switch(mode){case RYNEK->Material.EMERALD;case SKUP->Material.GOLD_NUGGET;case SMART->Material.COMPARATOR;},(on?"&#89E5B0":"&#E8EEF6")+mode.label(),List.of(
                        "&#BBC8D7"+switch(mode){case RYNEK->"Sprzedaje tylko do zamówień kupna innych graczy.";case SKUP->"Serwer kupuje od razu, ale bardzo tanio.";case SMART->"Czeka na gracza, a potem może sprzedać serwerowi.";},
                        on?"&#89E5B0Wybrany":locked?"&#FF727FDziała od "+PlotIndustry.SMART_LEVEL+". poziomu urządzenia.":refused?"&#FF727FSerwer nie kupuje tego materiału.":manager?"&#70D6E8Kliknij, aby wybrać":"&#FF727FZmienia właściciel albo zarządca."),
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
                            !manager?"&#FF727FZmienia właściciel albo zarządca.":!AutoSellPrices.buys(material)?"&#FF727FSerwer nie kupuje tego materiału.":"&#70D6E8Kliknij, aby "+(rule.fallback()?"zabronić":"pozwolić")),
                    manager&&AutoSellPrices.buys(material)?(p,c)->change(p,id,x->x.withRule(material,new Rule(Mode.SMART,rule.minCents(),!rule.fallback(),rule.offers()))):null);
            if(rule.mode()!=Mode.SKUP){
                int stack=icon(material).getMaxStackSize();
                view.put(30,rule.offers()?Material.LIME_DYE:Material.GRAY_DYE,rule.offers()?"&#89E5B0Wystawianie na rynku: tak":"&#FF727FWystawianie na rynku: nie",List.of(
                        "&#BBC8D7Gdy przez 10 minut nie ma zamówienia,","&#BBC8D7wystawi "+stack+" szt. na 7 dni w /rynek.",
                        "&#E8EEF6Cena oferty: &#FFE47A"+money(offerPrice(rule.minCents(),stack)),"&#E8EEF6Prowizja rynku po sprzedaży: &#FFE47A3%",
                        "&#BBC8D7Oferta zajmuje jedno z Twoich miejsc na rynku.","&#BBC8D7Niesprzedany towar wraca do skrzynki w /rynek.",
                        manager?"&#70D6E8Kliknij, aby "+(rule.offers()?"wyłączyć":"włączyć"):"&#FF727FZmienia właściciel albo zarządca."),
                        manager?(p,c)->change(p,id,x->{var old=x.seller().rules().get(material);if(old==null)throw new IllegalArgumentException("Ten materiał nie jest już sprzedawany.");
                            return x.withRule(material,new Rule(old.mode(),old.minCents(),old.fallback(),!old.offers()));}):null);
            }
            view.put(28,Material.CHEST,"&#9CF2FFMinimalny zapas",List.of("&#E8EEF6Zawsze zostaje w magazynie: &#FFE47A"+industry.reserve(material),manager?"&#70D6E8Kliknij, aby zmienić":"&#FF727FZmienia właściciel albo zarządca."),
                    manager?(p,c)->reserve(p,id,material,q->rule(q,id,material)):null);
            if(manager)view.put(34,Material.BARRIER,"&#FF727FNie sprzedawaj tego",List.of("&#BBC8D7Towar z bufora możesz potem zwrócić do magazynu.","&#70D6E8Kliknij, aby usunąć z listy"),(p,c)->{change(p,id,i->i.withRule(material,null));seller(p,id);});
            view.back(40,"Wróć do AutoSprzedawcy",p->seller(p,id));
        });
    }

    private void main(Runnable action){if(!closed&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{if(!closed)action.run();});}
    @Override public void close(){closed=true;tasks.forEach(BukkitTask::cancel);menus.close();holograms.close();}
}
