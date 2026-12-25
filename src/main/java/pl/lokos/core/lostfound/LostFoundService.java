package pl.lokos.core.lostfound;

import io.papermc.paper.command.brigadier.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.gui.GuiSoundService;
import pl.lokos.core.helpers.*;
import pl.lokos.core.manager.*;
import pl.lokos.core.market.MarketItemCodec;
import pl.lokos.core.pass.BattlePassService;
import pl.lokos.core.region.RegionFlag;
import pl.lokos.core.rewards.RewardNames;
import pl.lokos.core.security.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.function.BooleanSupplier;

/** One public SQL chest, many spawn access points. No SQL or item codecs on async Bukkit objects. */
public final class LostFoundService implements Listener,AutoCloseable {
    private final JavaPlugin plugin;private final LostFoundRepository repository;private final LostFoundSettings settings;
    private final RegionManager regions;private final RankManager ranks;private final BattlePassService inbox;private final Predicate<Player> allowed;
    private final BooleanSupplier operational;
    private final NamespacedKey token=new NamespacedKey("core","lost_found_chest");
    private final NamespacedKey pickupBefore=new NamespacedKey("core","lost_found_pickup_before");
    private volatile List<LostFoundRepository.Site> sites=List.of();
    private final Map<UUID,Item> checking=new LinkedHashMap<>();
    private final Map<UUID,Item> frozen=new HashMap<>();
    private final Map<UUID,Item> tracked=new HashMap<>();
    private final Map<UUID,Long> due=new HashMap<>();
    private final Set<UUID> known=new HashSet<>(),capturing=new HashSet<>();
    private final Map<UUID,Player> taking=new HashMap<>();
    private final Map<UUID,TextDisplay> holograms=new HashMap<>();
    private LostFoundRepository.Stats stats=new LostFoundRepository.Stats(0,0);
    private final CompletableFuture<Void> ready;private final BukkitTask task;
    private boolean closed,reading,checkingSql,captureSql,bootstrapped,indexing;private long step,retryAt,indexAfter;
    private static final class Menu implements InventoryHolder {
        final UUID owner;final int page;final boolean admin;Inventory inventory;List<LostFoundRepository.Entry> rows=List.of();
        Menu(UUID owner,int page,boolean admin){this.owner=owner;this.page=page;this.admin=admin;}
        public Inventory getInventory(){return inventory;}
    }
    public LostFoundService(JavaPlugin plugin,DatabaseExecutor db,LostFoundSettings settings,RegionManager regions,
                            RankManager ranks,BattlePassService inbox,Predicate<Player> allowed,BooleanSupplier operational){
        this.plugin=plugin;repository=new LostFoundRepository(db);this.settings=settings;this.regions=regions;
        this.ranks=ranks;this.inbox=inbox;this.allowed=allowed;
        this.operational=operational;
        ready=repository.ready().thenCompose(v->repository.sites()).thenAccept(rows->sites=rows);
        task=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,1,5);
    }
    public CompletableFuture<Void> ready(){return ready;}
    private void main(Runnable action){if(!closed&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{if(!closed)action.run();});}
    /**
     * Called by DeathRemainsService on the Paper thread. Deserialize and encode
     * ItemStacks here, never from the database executor. The repository handles
     * all slots and the death SQL custody state in ONE atomic transaction.
     */
    public CompletableFuture<LostFoundRepository.DeathTransfer> expireDeathEscrow(
            UUID death,UUID owner,byte[] inventory,long occurredAt,long now){
        if(!Bukkit.isPrimaryThread())return CompletableFuture.failedFuture(
                new IllegalStateException("Death escrow codec off main thread"));
        if(closed||!settings.enabled()||!operational.getAsBoolean()
                ||!ready.isDone()||ready.isCompletedExceptionally())
            return CompletableFuture.failedFuture(
                    new IllegalStateException("LostFound unavailable; death escrow remains in SQL"));
        try{
            var snapshot=pl.lokos.core.backup.DeathInventoryCodec.read(inventory);
            var items=new ArrayList<LostFoundRepository.DeathSlot>();
            int index=0;
            for(var section:snapshot.sections())for(ItemStack stack:section){
                if(stack!=null&&!stack.getType().isAir()){
                    // A death is one audit/deposit root; each nonempty slot
                    // gets a deterministic, independently withdrawable item ID.
                    items.add(new LostFoundRepository.DeathSlot(
                            index,MarketItemCodec.encode(stack.clone()),
                            RewardNames.of(stack),stack.getAmount()));
                }
                index++;
            }
            if(items.isEmpty())return CompletableFuture.failedFuture(
                    new IllegalStateException("Expired escrow unexpectedly empty"));
            return repository.transferExpiredDeath(death,owner,inventory,items,
                    occurredAt,now,settings.maximumStacks());
        }catch(java.io.IOException|RuntimeException unsafe){
            return CompletableFuture.failedFuture(unsafe);
        }
    }

    /**
     * Puts items straight into the spawn treasure chest (used for what nobody took from a death head). Paper thread
     * only. Keys must be stable for the same item, so a retry after a crash is acknowledged instead of paid twice.
     * Result per key: true = in the chest (or configured junk, discarded), false = no room in the chest yet.
     */
    public CompletableFuture<Map<UUID,Boolean>> depositDirect(Map<UUID,ItemStack> items){
        if(!Bukkit.isPrimaryThread())return CompletableFuture.failedFuture(
                new IllegalStateException("LostFound deposit off main thread"));
        if(closed||!settings.enabled()||!operational.getAsBoolean()
                ||!ready.isDone()||ready.isCompletedExceptionally())
            return CompletableFuture.failedFuture(new IllegalStateException("Skrzynia skarbów niedostępna"));
        Map<UUID,Boolean> done=new HashMap<>();
        List<LostFoundRepository.Candidate> all=new ArrayList<>();
        long now=System.currentTimeMillis();
        try{
            for(var e:items.entrySet()){
                ItemStack stack=e.getValue();
                if(stack==null||stack.getType().isAir()){done.put(e.getKey(),true);continue;}
                if(settings.discard(stack.getType().name(),stack.hasItemMeta())){done.put(e.getKey(),true);continue;}
                all.add(new LostFoundRepository.Candidate(e.getKey(),MarketItemCodec.encode(stack.clone()),
                        RewardNames.of(stack),stack.getAmount(),now,stackKey(stack),
                        Math.min(99,Math.max(1,stack.getMaxStackSize()))));
            }
        }catch(RuntimeException unsafe){
            return CompletableFuture.failedFuture(unsafe);
        }
        CompletableFuture<Map<UUID,Boolean>> chain=CompletableFuture.completedFuture(done);
        for(int from=0;from<all.size();from+=LostFoundRepository.CAPTURE_BATCH_LIMIT){
            var batch=List.copyOf(all.subList(from,Math.min(all.size(),from+LostFoundRepository.CAPTURE_BATCH_LIMIT)));
            chain=chain.thenCompose(acc->repository.captureBatch(batch,settings.maximumStacks()).thenApply(rows->{
                Map<UUID,Boolean> next=new HashMap<>(acc);next.putAll(rows);return next;
            }));
        }
        return chain;
    }
    private boolean onSpawn(Location location){var spawn=regions.mainSpawn();return spawn!=null&&location.getWorld()!=null&&spawn.contains(location.getWorld().getUID(),location.getBlockX(),location.getBlockZ());}
    private boolean access(Player p){return settings.enabled()&&ready.isDone()&&!ready.isCompletedExceptionally()&&p.isOnline()&&allowed.test(p)&&onSpawn(p.getLocation());}
    private boolean admin(Player p){return CoreAccess.admin(p,ranks,"core.smieci.admin");}
    private LostFoundRepository.Site at(Block block){
        if(block==null)return null;return sites.stream().filter(s->s.world().equals(block.getWorld().getUID())&&s.x()==block.getX()&&s.y()==block.getY()&&s.z()==block.getZ()).findFirst().orElse(null);
    }
    private int originalPickup(Item item){Integer old=item.getPersistentDataContainer().get(pickupBefore,PersistentDataType.INTEGER);return old==null?item.getPickupDelay():old;}
    private void freeze(Item item){
        if(frozen.putIfAbsent(item.getUniqueId(),item)!=null)return;
        var pdc=item.getPersistentDataContainer();if(!pdc.has(pickupBefore))pdc.set(pickupBefore,PersistentDataType.INTEGER,item.getPickupDelay());
        item.setPickupDelay(32767);
    }
    private void release(Item item){
        frozen.remove(item.getUniqueId());if(!item.isValid())return;
        item.setPickupDelay(originalPickup(item));item.getPersistentDataContainer().remove(pickupBefore);
    }
    private void forget(UUID id){known.remove(id);tracked.remove(id);due.remove(id);checking.remove(id);frozen.remove(id);capturing.remove(id);}
    /**
     * Only stackable items without PDC may merge. Unique PDC/HMAC items and
     * non-stackable equipment retain their individual lossless SQL receipts.
     */
    private String stackKey(ItemStack stack){
        if(stack.getMaxStackSize()<2||stack.hasItemMeta()
                &&!stack.getItemMeta().getPersistentDataContainer().isEmpty())return "";
        ItemStack normalized=stack.clone();normalized.setAmount(1);
        return MarketItemCodec.sha256(MarketItemCodec.encode(normalized));
    }
    private boolean hasRoom(Player player,ItemStack wanted){
        int left=wanted.getAmount();
        for(ItemStack existing:player.getInventory().getStorageContents()){
            if(existing==null||existing.getType().isAir())left-=wanted.getMaxStackSize();
            else if(existing.isSimilar(wanted))
                left-=Math.max(0,existing.getMaxStackSize()-existing.getAmount());
            if(left<=0)return true;
        }
        return false;
    }
    /** Every loaded entity must pass the durable spent-UUID check before player/hopper pickup.
     * Includes young copies restored from an earlier world save; age alone is insufficient. */
    private void verify(Item item){
        if(closed||!item.isValid()||capturing.contains(item.getUniqueId())||known.contains(item.getUniqueId()))return;
        freeze(item);checking.putIfAbsent(item.getUniqueId(),item);
    }
    private void track(Item item){
        UUID id=item.getUniqueId();
        if(originalPickup(item)>=32767||regions.protectedLocation(item.getLocation(),RegionFlag.ITEM_DESPAWN)){
            due.remove(id);tracked.remove(id);return;
        } // another Core escrow/region owns this drop
        tracked.put(item.getUniqueId(),item);
        due.put(item.getUniqueId(),System.currentTimeMillis()+Math.max(0,settings.groundSeconds()*1000L-item.getTicksLived()*50L));
    }
    private void checkBatch(){
        if(checkingSql||checking.isEmpty()||System.currentTimeMillis()<retryAt)return;
        var batch=new LinkedHashMap<UUID,Item>();for(var e:checking.entrySet()){batch.put(e.getKey(),e.getValue());if(batch.size()==128)break;}
        checkingSql=true;repository.captured(batch.keySet()).whenComplete((spent,error)->main(()->{
            checkingSql=false;
            if(error!=null){retryAt=System.currentTimeMillis()+10000;plugin.getLogger().warning("Depozyt: odłożono weryfikację przedmiotów po błędzie SQL.");return;}
            for(var e:batch.entrySet()){
                UUID id=e.getKey();Item item=e.getValue();checking.remove(id,item);
                if(!item.isValid()){forget(id);continue;}
                if(spent.contains(id)){item.remove();forget(id);}else{known.add(id);release(item);if(settings.enabled())track(item);}
            }
        }));
    }
    /**
     * Backpressure: at most one 32-item SQL transaction in flight.
     * World entities stay frozen from dispatch until the database ACK.
     */
    private void captureDue(long now){
        if(captureSql||!settings.enabled()||now<retryAt)return;
        var batch=new ArrayList<LostFoundRepository.Candidate>();
        var selected=new LinkedHashMap<UUID,Item>();
        for(UUID id:new ArrayList<>(tracked.keySet())){
            if(batch.size()>=LostFoundRepository.CAPTURE_BATCH_LIMIT)break;
            Item item=tracked.get(id);
            if(item==null||!item.isValid()){forget(id);continue;}
            if(due.getOrDefault(id,Long.MAX_VALUE)>now||capturing.contains(id)||checking.containsKey(id))continue;
            if(!known.contains(id)){verify(item);continue;}
            if(originalPickup(item)>=32767||regions.protectedLocation(item.getLocation(),RegionFlag.ITEM_DESPAWN)){
                due.remove(id);tracked.remove(id);continue;
            }
            ItemStack original=item.getItemStack();
            if(settings.discard(original.getType().name(),original.hasItemMeta())){
                item.remove();forget(id);continue;
            }
            try{
                var candidate=new LostFoundRepository.Candidate(id,MarketItemCodec.encode(original),
                        RewardNames.of(original),original.getAmount(),now,stackKey(original),
                        Math.min(99,Math.max(1,original.getMaxStackSize())));
                freeze(item);
                capturing.add(id);
                selected.put(id,item);
                batch.add(candidate);
            }catch(RuntimeException invalid){
                due.put(id,now+30000);
                plugin.getLogger().warning("Depozyt: nie można zapisać przedmiotu "+id+"; pozostaje na ziemi.");
            }
        }
        if(batch.isEmpty())return;
        captureSql=true;
        repository.captureBatch(batch,settings.maximumStacks()).whenComplete((accepted,error)->main(()->{
            captureSql=false;
            for(var candidate:batch){
                UUID id=candidate.id();
                Item item=selected.get(id);
                capturing.remove(id);
                if(error!=null){
                    known.remove(id);
                    if(item.isValid())checking.put(id,item);
                    else forget(id);
                }else if(Boolean.TRUE.equals(accepted.get(id))){
                    if(item.isValid())item.remove();
                    forget(id);
                    stats=new LostFoundRepository.Stats(stats.stacks()+1,stats.items()+candidate.amount());
                }else if(item.isValid()){
                    release(item);
                    due.put(id,System.currentTimeMillis()+30000);
                }else forget(id);
            }
            if(error!=null){
                retryAt=System.currentTimeMillis()+10000;
                plugin.getLogger().log(java.util.logging.Level.WARNING,
                        "Depozyt: paczka "+batch.size()+" przedmiotów nie została zatwierdzona; zabezpieczone obiekty pozostają na świecie.",error);
            }
        }));
    }
    private void indexLegacyStacks(){
        long now=System.currentTimeMillis();
        if(indexing||now<indexAfter)return;
        indexing=true;
        repository.legacyStacks().whenComplete((rows,error)->main(()->{
            if(error!=null){indexing=false;indexAfter=System.currentTimeMillis()+30000;return;}
            if(rows.isEmpty()){indexing=false;indexAfter=System.currentTimeMillis()+30000;return;}
            var batch=new ArrayList<LostFoundRepository.Candidate>();
            for(var row:rows){
                String key="";int limit=Math.max(1,row.amount());
                try{
                    ItemStack item=MarketItemCodec.decode(row.payload());
                    limit=Math.max(row.amount(),Math.min(99,Math.max(1,item.getMaxStackSize())));
                    key=stackKey(item);
                }catch(RuntimeException bad){
                    plugin.getLogger().warning("Stary stos Skarbów "+row.id()+" wymaga kontroli; zachowano oryginalne bajty.");
                }
                batch.add(new LostFoundRepository.Candidate(row.id(),row.payload(),row.label(),
                        row.amount(),now,key,limit));
            }
            repository.indexLegacyStacks(batch).whenComplete((unused,failure)->main(()->{
                indexing=false;indexAfter=System.currentTimeMillis()+(failure==null?1000:30000);
                if(failure!=null)plugin.getLogger().log(java.util.logging.Level.WARNING,
                        "Nie połączono starych stosów; transakcja wycofana.",failure);
                else updateStatsAndViews();
            }));
        }));
    }
    private void tick(){
        if(closed||!ready.isDone()||ready.isCompletedExceptionally()||!operational.getAsBoolean())return;step++;
        if(!bootstrapped){bootstrapped=true;for(World world:Bukkit.getWorlds())for(Item item:world.getEntitiesByClass(Item.class))verify(item);}
        checkBatch();
        if(step%4!=0)return;
        long now=System.currentTimeMillis();
        captureDue(now);
        indexLegacyStacks();
        if(step%20==0){known.removeIf(id->Bukkit.getEntity(id)==null);updateStatsAndViews();}
        if(step%240==0)expireOld(now);   // once a minute (tick runs every 5 server ticks)
        renderHolograms();
        for(Player p:Bukkit.getOnlinePlayers())if(p.getOpenInventory().getTopInventory().getHolder() instanceof Menu&&!access(p))p.closeInventory();
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void spawn(ItemSpawnEvent e){verify(e.getEntity());}
    @EventHandler(priority=EventPriority.MONITOR)public void load(EntitiesLoadEvent e){for(Entity entity:e.getEntities())if(entity instanceof Item item){known.remove(item.getUniqueId());verify(item);}}
    private boolean locked(Item item){if(!known.contains(item.getUniqueId()))verify(item);return !known.contains(item.getUniqueId())||frozen.containsKey(item.getUniqueId());}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void pickup(EntityPickupItemEvent e){if(locked(e.getItem()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void hopper(InventoryPickupItemEvent e){if(locked(e.getItem()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void merge(ItemMergeEvent e){if(frozen.containsKey(e.getEntity().getUniqueId())||frozen.containsKey(e.getTarget().getUniqueId()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void damage(EntityDamageEvent e){if(e.getEntity() instanceof Item item&&frozen.containsKey(item.getUniqueId()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void despawn(ItemDespawnEvent e){
        Item item=e.getEntity();if(frozen.containsKey(item.getUniqueId())){e.setCancelled(true);return;}
        if(!settings.enabled()||regions.protectedLocation(item.getLocation(),RegionFlag.ITEM_DESPAWN))return;
        if(originalPickup(item)>=32767)return;
        e.setCancelled(true);if(!due.containsKey(item.getUniqueId()))track(item);
        // Respect configured lifetime even when Paper's vanilla despawn interval is shorter.
        // Vanilla despawn is cancelled; the next bounded batch captures this item.
        // Never launch a separate unbounded SQL write from an entity event.
    }
    private boolean expiring;
    /** Stacks left in the chest longer than EXPIRY_HOURS are deleted for good, in batches of 500. */
    private void expireOld(long now){
        if(expiring)return;expiring=true;
        repository.expire(now-EXPIRY_HOURS*3_600_000L,500).whenComplete((removed,error)->main(()->{
            expiring=false;
            if(error!=null)plugin.getLogger().warning("Zaginione Skarby: nie usunięto starych przedmiotów: "+error.getMessage());
            else if(removed>0)plugin.getLogger().info("Zaginione Skarby: usunięto "+removed+" stosów starszych niż "+EXPIRY_HOURS+" h.");
        }));
    }
    private void updateStatsAndViews(){
        if(reading)return;reading=true;
        repository.stats().whenComplete((value,error)->main(()->{reading=false;if(error==null)stats=value;}));
        Map<Integer,List<Menu>> pages=new HashMap<>();
        for(Player p:Bukkit.getOnlinePlayers())if(p.getOpenInventory().getTopInventory().getHolder() instanceof Menu m&&!m.admin&&access(p))pages.computeIfAbsent(m.page,k->new ArrayList<>()).add(m);
        for(var page:pages.entrySet())repository.page(page.getKey()).whenComplete((rows,error)->main(()->{
            if(error!=null)return;
            for(Menu m:page.getValue()){Player p=Bukkit.getPlayer(m.owner);if(p!=null&&access(p)&&p.getOpenInventory().getTopInventory()==m.inventory)fill(m,rows);}
        }));
    }
    /** Chest icon of the RawCraft pack (core:treasure, tools/resourcepack/treasure_icon.py); white keeps its own colours. */
    static final char CHEST='\uEB20';
    /** Public items leave the chest for good this many hours after they arrived. */
    public static final int EXPIRY_HOURS=3;
    private static net.kyori.adventure.text.Component chest(){
        return net.kyori.adventure.text.Component.text(String.valueOf(CHEST))
                .font(net.kyori.adventure.key.Key.key("core","treasure"))
                .color(net.kyori.adventure.text.format.NamedTextColor.WHITE)
                .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC,false);
    }
    private void renderHolograms(){
        if(!settings.enabled()){for(var d:holograms.values())d.remove();holograms.clear();return;}
        Set<UUID> valid=new HashSet<>();
        long now=System.currentTimeMillis();long next=due.values().stream().mapToLong(Long::longValue).min().orElse(now+settings.groundSeconds()*1000L);
        long seconds=Math.max(0,(next-now+999)/1000);
        for(var site:sites){
            World world=Bukkit.getWorld(site.world());if(world==null||!world.isChunkLoaded(site.x()>>4,site.z()>>4))continue;
            Location loc=new Location(world,site.x()+.5,site.y()+1.8,site.z()+.5);
            if(!onSpawn(loc)||world.getBlockAt(site.x(),site.y(),site.z()).getType()!=Material.ENDER_CHEST)continue;
            valid.add(site.id());TextDisplay display=holograms.get(site.id());
            if(display==null||!display.isValid()){display=world.spawn(loc,TextDisplay.class,d->{d.setPersistent(false);d.setDefaultBackground(false);d.setBackgroundColor(org.bukkit.Color.fromARGB(0,0,0,0));d.setBillboard(Display.Billboard.CENTER);d.setShadowed(true);d.setViewRange(.75f);d.setLineWidth(320);});holograms.put(site.id(),display);}
            // Siblings of an empty root: a child of the chest would inherit its font (core:treasure) and turn the
            // whole text into missing-glyph boxes.
            display.text(net.kyori.adventure.text.Component.text().append(chest()).append(Colors.color(" &#FFE47AZaginione Skarby Spawna ")).append(chest())
                    .append(Colors.color("\n&#BBC8D7Czeka: &#89E5B0"+stats.items()+" przedmiotów &#BBC8D7• następne za &#70D6E8"+String.format(Locale.ROOT,"%d:%02d",seconds/60,seconds%60)
                            +"\n&#E8EDF2Kliknij, aby zajrzeć • &#FFE47Akto pierwszy, ten lepszy!\n&#FF9E7AKażdy przedmiot znika po "+EXPIRY_HOURS+" h")).build());
        }
        for(UUID id:new HashSet<>(holograms.keySet()))if(!valid.contains(id)){holograms.remove(id).remove();}
    }
    public void open(Player p){open(p,0);}
    private void open(Player p,int page){
        if(!access(p)){Messages.error(p,"Zaginione Skarby otworzysz tylko na spawnie.");return;}
        Inventory previous=p.getOpenInventory().getTopInventory();
        repository.page(page).whenComplete((rows,error)->main(()->{
            if(!access(p)||p.getOpenInventory().getTopInventory()!=previous)return;
            if(error!=null){Messages.error(p,"Skrzynia jest chwilowo niedostępna. Spróbuj za chwilę.");return;}
            Menu menu=new Menu(p.getUniqueId(),page,false);menu.inventory=Bukkit.createInventory(menu,54,Colors.guiTitle(GuiTheme.title("ZAGINIONE SKARBY")));
            fill(menu,rows);p.openInventory(menu.inventory);GuiSoundService.play(p,GuiSoundService.Cue.OPEN);
        }));
    }
    private void fill(Menu m,List<LostFoundRepository.Entry> rows){
        m.rows=List.copyOf(rows);m.inventory.clear();
        for(int i=0;i<Math.min(45,rows.size());i++){
            try{
                ItemStack stack=MarketItemCodec.decode(rows.get(i).payload());
                stack.setAmount(rows.get(i).amount());
                m.inventory.setItem(i,stack);
            }
            catch(RuntimeException bad){m.inventory.setItem(i,GuiTheme.button(Material.BARRIER,"&#FF737FTen przedmiot sprawdza administracja","&#BBC8D7Zgłoś administracji ID: "+rows.get(i).id()));}
        }
        for(int i=45;i<54;i++)m.inventory.setItem(i,GuiTheme.button(Material.BLACK_STAINED_GLASS_PANE," "));
        if(m.page>0)m.inventory.setItem(45,GuiTheme.action(Material.ARROW,"&#70D6E8Poprzednia strona"));
        m.inventory.setItem(49,GuiTheme.button(Material.BOOK,"&#FFE47AKto pierwszy, ten lepszy!",
                "&#BBC8D7Wartościowe przedmioty po "+settings.groundSeconds()/60+" min na ziemi trafiają tutaj.",
                "&#BBC8D7Lewy klik: cały stos. Prawy klik: połowa.",
                "&#BBC8D7Shift + klik: od razu do ekwipunku.",
                "&#BBC8D7Możesz też coś tu zostawić innym.",
                "&#BBC8D7Shift + klik w ekwipunku: odłóż stos.",
                "&#BBC8D7Kto wyjął najwięcej? &#FFE47A/topki &#BBC8D7→ Śmieciarze.",
                "&#BBC8D7Strona "+(m.page+1)+" • wspólna skrzynia: "+stats.stacks()+" stosów."));
        if(rows.size()>45)m.inventory.setItem(53,GuiTheme.action(Material.ARROW,"&#70D6E8Następna strona"));
        m.inventory.setItem(50,GuiTheme.action(Material.BARRIER,"&#FF737FZamknij"));
    }
    private void adminMenu(Player p){
        if(!admin(p)||!access(p)){Messages.error(p,"Panel stawiania otworzysz jako administrator na spawnie.");return;}
        Menu m=new Menu(p.getUniqueId(),0,true);m.inventory=Bukkit.createInventory(m,27,Colors.guiTitle(GuiTheme.title("SKARBY • ADMIN")));
        ProfileGuiStyle.fill(m.inventory);
        m.inventory.setItem(13,GuiTheme.button(Material.ENDER_CHEST,"&#FFE47ASkrzynia Zaginionych Skarbów","&#BBC8D7Kliknij, odbierz blok i postaw go na spawnie.","&#BBC8D7Wszystkie skrzynie korzystają ze wspólnego depozytu.","&#BBC8D7Usuwanie: /smieci usun, patrząc na blok."));p.openInventory(m.inventory);
    }
    public BasicCommand command(){return new BasicCommand(){
        @Override public void execute(CommandSourceStack source,String[] args){
            if(!(source.getSender() instanceof Player p))return;
            if(args.length==0){open(p);return;}
            if(args.length==1&&args[0].equalsIgnoreCase("gui")){adminMenu(p);return;}
            if(args.length==1&&args[0].equalsIgnoreCase("audyt")&&admin(p)){
                repository.reservedDeposits().whenComplete((rows,error)->main(()->{
                    if(error!=null){Messages.error(p,"Nie odczytano wstrzymanych depozytów SQL.");return;}
                    if(rows.isEmpty()){Messages.info(p,"Brak niepewnych depozytów.");return;}
                    Messages.title(p,"WSTRZYMANE WPŁATY • KONTROLA");
                    for(var entry:rows)Messages.info(p,entry.id()+" • "+entry.owner()+
                            " • "+entry.amount()+"x "+entry.label());
                    Messages.info(p,"Nie wydawaj kopii przed sprawdzeniem player.dat oraz logów.");
                }));
                return;
            }
            if(args.length==1&&args[0].equalsIgnoreCase("usun")&&admin(p)&&access(p)){
                Block target=p.getTargetBlockExact(6);var site=at(target);if(site==null){Messages.error(p,"Spójrz na skrzynię depozytu.");return;}
                repository.remove(site.id()).whenComplete((v,error)->main(()->{
                    if(error!=null){Messages.error(p,"Nie usunięto lokalizacji w SQL.");return;}
                    sites=sites.stream().filter(s->!s.id().equals(site.id())).toList();
                    if(target.getType()==Material.ENDER_CHEST)target.setType(Material.AIR);Messages.success(p,"Usunięto skrzynię. Zawartość depozytu została zachowana.");
                }));return;
            }
            Messages.usage(p,admin(p)?"/smieci [gui|usun|audyt]":"/smieci");
        }
        @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
            return source.getSender() instanceof Player p&&admin(p)?List.of("gui","usun","audyt"):List.of();
        }
    };}
    /**
     * The GUI stays virtual: Bukkit never moves client-preview stacks directly.
     * First reserve an invisible SQL escrow, then remove the original item from
     * the player's inventory and save player.dat, then publish it into the chest.
     * Uncertain interrupted escrows remain in SQL state=3 for admin audit.
     */
    private void deposit(Player player,Menu menu,boolean cursor,int slot,ItemStack seen,int count){
        if(seen==null||seen.getType().isAir()||count<1||count>seen.getAmount())return;
        UUID owner=player.getUniqueId();
        if(taking.putIfAbsent(owner,player)!=null)return;
        ItemStack snapshot=seen.clone();snapshot.setAmount(count);
        UUID depositId=UUID.randomUUID();
        byte[] payload;String fingerprint;
        try{payload=MarketItemCodec.encode(snapshot);fingerprint=stackKey(snapshot);}
        catch(RuntimeException invalid){
            taking.remove(owner,player);Messages.error(player,"Tego przedmiotu nie możesz tu odłożyć.");return;
        }
        repository.reserveDeposit(owner,depositId,payload,RewardNames.of(snapshot),
                count,System.currentTimeMillis(),fingerprint,
                Math.min(99,Math.max(1,snapshot.getMaxStackSize())),settings.maximumStacks())
                .whenComplete((reserved,error)->main(()->{
                    if(error!=null){
                        taking.remove(owner,player);
                        Throwable cause=error;while(cause.getCause()!=null)cause=cause.getCause();
                        Messages.error(player,cause instanceof IllegalArgumentException
                                ?cause.getMessage():"Nie można teraz odłożyć przedmiotu. Spróbuj ponownie.");
                        return;
                    }
                    // Until this point the player's real item has not moved.
                    if(!access(player)||player.getOpenInventory().getTopInventory()!=menu.inventory){
                        repository.cancelDeposit(owner,depositId);
                        taking.remove(owner,player);return;
                    }
                    ItemStack actual=cursor?player.getItemOnCursor():player.getInventory().getItem(slot);
                    if(actual==null||actual.getType().isAir()
                            ||!actual.isSimilar(snapshot)||actual.getAmount()<count){
                        repository.cancelDeposit(owner,depositId);
                        taking.remove(owner,player);
                        Messages.info(player,"Zawartość ekwipunku zmieniła się, spróbuj ponownie.");return;
                    }
                    ItemStack remainder=actual.getAmount()==count?null:actual.clone();
                    if(remainder!=null)remainder.setAmount(actual.getAmount()-count);
                    if(cursor)player.setItemOnCursor(remainder);
                    else player.getInventory().setItem(slot,remainder);
                    try{player.saveData();}
                    catch(RuntimeException uncertain){
                        taking.remove(owner,player);
                        plugin.getLogger().log(java.util.logging.Level.SEVERE,
                                "Niepewny zapis ekwipunku podczas depozytu "+depositId+
                                " gracza "+owner+"; wymaga /smieci audyt. Bez automatycznego wydania kopii.",uncertain);
                        Messages.error(player,"Odłożenie musi sprawdzić administracja (/helpop). Numer: "+
                                depositId.toString().substring(0,8));
                        return;
                    }
                    repository.publishDeposit(owner,depositId).whenComplete((published,failure)->main(()->{
                        taking.remove(owner,player);
                        if(failure!=null||!Boolean.TRUE.equals(published)){
                            plugin.getLogger().log(java.util.logging.Level.SEVERE,
                                    "Nie dokończono depozytu "+depositId+" gracza "+owner+
                                    ". Przedmiot pozostaje zarezerwowany (state=3), nie wydawaj kopii.",failure);
                            if(player.isOnline())Messages.error(player,
                                    "Ten przedmiot sprawdza administracja (/helpop). Numer: "+
                                            depositId.toString().substring(0,8));
                            return;
                        }
                        if(cursor)inbox.settleCursor(player);
                        if(access(player))Messages.success(player,"Odłożono "+count+"x "+
                                RewardNames.of(snapshot)+" do wspólnej skrzyni.");
                        updateStatsAndViews();
                    }));
                }));
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)
    public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;
        boolean wasCancelled=e.isCancelled();
        e.setCancelled(true); // never trust a client-side preview as a real item
        if(!(e.getWhoClicked() instanceof Player player)
                ||!player.getUniqueId().equals(m.owner)||!access(player))return;
        int raw=e.getRawSlot();
        if(wasCancelled||taking.containsKey(player.getUniqueId()))return;
        if(!m.admin&&LostFoundMenuPolicy.localInventoryClick(raw,m.inventory.getSize(),e.getClick(),e.getAction())){
            // Preserve earlier auth/protection cancellations; never un-cancel another listener.
            e.setCancelled(wasCancelled);return;
        }
        if(m.admin){
            if(!GuiInteractionPolicy.action(raw,m.inventory.getSize(),e.getClick(),
                    e.getCursor()==null||e.getCursor().getType().isAir()))return;
            if(raw!=13||!admin(player))return;
            main(()->{
                if(!access(player)||player.getOpenInventory().getTopInventory()!=m.inventory)return;
                ItemStack item=GuiTheme.button(Material.ENDER_CHEST,"&#FFE47AZaginione Skarby Spawna",
                        "&#BBC8D7Postaw na spawnie, aby utworzyć publiczny depozyt.");
                var meta=item.getItemMeta();meta.getPersistentDataContainer().set(token,PersistentDataType.BYTE,(byte)1);
                item.setItemMeta(meta);
                if(player.getInventory().firstEmpty()<0){
                    Messages.error(player,"Zwolnij miejsce w ekwipunku.");return;
                }
                player.getInventory().addItem(item);player.closeInventory();
            });return;
        }
        if(raw>=45&&raw<54){
            if(!GuiInteractionPolicy.action(raw,54,e.getClick(),
                    e.getCursor()==null||e.getCursor().getType().isAir()))return;
            if(raw==50){main(player::closeInventory);return;}
            if(raw==45&&m.page>0){main(()->open(player,m.page-1));return;}
            if(raw==53&&m.rows.size()>45){main(()->open(player,m.page+1));return;}
            return;
        }
        // Standard chest gesture: shift-click a stack in the lower inventory to store it.
        if(raw>=m.inventory.getSize()){
            if(e.getClick()!=ClickType.SHIFT_LEFT&&e.getClick()!=ClickType.SHIFT_RIGHT)return;
            if(e.getSlot()<0||e.getSlot()>=36||e.getCurrentItem()==null)return;
            ItemStack item=e.getCurrentItem().clone();
            deposit(player,m,false,e.getSlot(),item,item.getAmount());return;
        }
        if(raw<0||raw>=45)return;
        if(e.getClick()!=ClickType.LEFT&&e.getClick()!=ClickType.RIGHT
                &&e.getClick()!=ClickType.SHIFT_LEFT&&e.getClick()!=ClickType.SHIFT_RIGHT)return;
        ItemStack cursor=e.getCursor();
        if(cursor!=null&&!cursor.getType().isAir()){
            if(e.getClick()==ClickType.LEFT||e.getClick()==ClickType.RIGHT)
                deposit(player,m,true,-1,cursor.clone(),
                        e.getClick()==ClickType.RIGHT?1:cursor.getAmount());
            return;
        }
        if(raw>=m.rows.size()||taking.putIfAbsent(player.getUniqueId(),player)!=null)return;
        var entry=m.rows.get(raw);
        boolean toCursor=e.getClick()==ClickType.LEFT||e.getClick()==ClickType.RIGHT;
        int amount=e.getClick()==ClickType.RIGHT?(entry.amount()+1)/2:entry.amount();
        ItemStack contents;
        try{
            contents=MarketItemCodec.decode(entry.payload());
            // Never split a unique PDC/HMAC stack: its signature may cover count.
            if(contents.hasItemMeta()&&!contents.getItemMeta().getPersistentDataContainer().isEmpty())amount=entry.amount();
            contents.setAmount(amount);
            if(!toCursor&&!hasRoom(player,contents)){
                taking.remove(player.getUniqueId(),player);
                Messages.info(player,"Zwolnij miejsce w ekwipunku, aby wyjąć przedmiot.");return;
            }
        }catch(RuntimeException invalid){
            taking.remove(player.getUniqueId(),player);
            Messages.error(player,"Nie można odczytać tej rzeczy. Zgłoś jej ID administracji.");return;
        }
        byte[] delivery;
        try{delivery=MarketItemCodec.encode(contents);}
        catch(RuntimeException invalid){
            taking.remove(player.getUniqueId(),player);
            Messages.error(player,"Nie można przygotować tego przedmiotu do odbioru.");return;
        }
        repository.take(entry.id(),player.getUniqueId(),player.getName(),System.currentTimeMillis(),
                entry.amount(),amount,delivery).whenComplete((id,error)->main(()->{
            if(error!=null){
                taking.remove(player.getUniqueId(),player);
                plugin.getLogger().log(java.util.logging.Level.WARNING,
                        "Odbiór depozytu "+entry.id()+" nie został zatwierdzony.",error);
                Messages.error(player,"Nie udało się wyciągnąć przedmiotu. Spróbuj ponownie.");
                return;
            }
            updateStatsAndViews();
            if(id==null){taking.remove(player.getUniqueId(),player);Messages.info(player,"Stos został właśnie zmieniony lub zabrany. Odświeżono skrzynię.");return;}
            Runnable done=()->{taking.remove(player.getUniqueId(),player);updateStatsAndViews();};
            if(access(player)){
                if(toCursor)inbox.takeDeliveryToCursor(player,id,
                        ()->access(player)&&player.getOpenInventory().getTopInventory()==m.inventory,done);
                else inbox.takeDelivery(player,id,done);
            }else taking.remove(player.getUniqueId(),player);
            // Offline claims remain in the same durable inbox as before;
            // online, with room, they are issued directly into inventory.
        }));
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void drag(InventoryDragEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Menu menu))return;
        if(menu.admin||taking.containsKey(e.getWhoClicked().getUniqueId())
                ||!LostFoundMenuPolicy.localDrag(e.getRawSlots(),menu.inventory.getSize()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void interact(PlayerInteractEvent e){
        if(e.getAction()!=Action.RIGHT_CLICK_BLOCK||e.getHand()!=EquipmentSlot.HAND)return;
        Block block=e.getClickedBlock();if(at(block)==null||block.getType()!=Material.ENDER_CHEST)return;
        e.setCancelled(true);if(onSpawn(block.getLocation()))open(e.getPlayer());
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void place(BlockPlaceEvent e){
        ItemStack item=e.getItemInHand();if(!item.hasItemMeta()||!item.getItemMeta().getPersistentDataContainer().has(token))return;
        Player p=e.getPlayer();Block block=e.getBlockPlaced();
        if(!admin(p)||!access(p)||!onSpawn(block.getLocation())||block.getType()!=Material.ENDER_CHEST){e.setCancelled(true);Messages.error(p,"Tę skrzynię może postawić administrator w regionie spawna.");return;}
        var site=new LostFoundRepository.Site(UUID.randomUUID(),block.getWorld().getUID(),block.getX(),block.getY(),block.getZ());
        repository.place(site).whenComplete((v,error)->main(()->{
            if(error!=null){Messages.error(p,"Nie zapisano skrzyni w SQL. Blok nie otwiera depozytu.");return;}
            var copy=new ArrayList<>(sites);copy.add(site);sites=List.copyOf(copy);Messages.success(p,"Zaginione Skarby gotowe. Każdy gracz może zajrzeć do skrzyni.");
        }));
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)public void breakChest(BlockBreakEvent e){
        // Only /smieci usun changes the registered location. No repeated chat spam while mining.
        if(at(e.getBlock())!=null)e.setCancelled(true);
    }
    @EventHandler public void quit(PlayerQuitEvent e){taking.remove(e.getPlayer().getUniqueId(),e.getPlayer());}
    @Override public void close(){closed=true;task.cancel();for(var display:holograms.values())display.remove();holograms.clear();
        // Unknown/in-flight entities remain locked, with their original pickup delay persisted in PDC.
        // A fresh service verifies SQL before restoring pickup; never release a possible spent copy.
        checking.clear();tracked.clear();due.clear();known.clear();taking.clear();frozen.clear();capturing.clear();
    }
}
