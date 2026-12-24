package pl.lokos.core.production;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.SpawnerSpawnEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.gui.market.BuildingShopMenu;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.market.MarketCategory;
import pl.lokos.core.market.MarketItemCodec;
import pl.lokos.core.market.MarketService;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.plots.PlotsState;

public final class SpawnerService implements Listener, AutoCloseable, BuildingShopMenu.SpawnerShop {
    private static final NamespacedKey SERIAL = new NamespacedKey("core","production_spawner");
    private static final NamespacedKey MOB = new NamespacedKey("core","production_spawner_mob");
    private static final int PLOT_LIMIT=4,OWNER_LIMIT=6;
    private final JavaPlugin plugin;
    private final SpawnerRepository repository;
    private final EconomyManager economy;
    private final MarketService market;
    private final PlotsManager plots;
    private final Predicate<Player> active;
    private final Map<SpawnerRepository.Position,SpawnerRepository.Device> placed=new HashMap<>();
    private final ArrayDeque<SpawnerRepository.Position> refresh=new ArrayDeque<>();
    private final Map<SpawnerRepository.Position,TextDisplay> labels=new HashMap<>();
    private final Set<SpawnerRepository.Position> changing=new HashSet<>();
    private final Set<UUID> movingTokens=new HashSet<>();
    private final Set<SpawnerRepository.Position> replaying=new HashSet<>();
    private final Set<SpawnerRepository.Position> pendingSpawnRolls=new HashSet<>();
    private boolean ready,closed;

    public SpawnerService(JavaPlugin plugin,DatabaseExecutor database,EconomyManager economy,
                          MarketService market,PlotsManager plots,Predicate<Player> active){
        this.plugin=plugin;
        this.repository=new SpawnerRepository(database);
        this.economy=economy;
        this.market=market;
        this.plots=plots;
        this.active=active;
        repository.placed().whenComplete((rows,error)->main(()->{
            if(error!=null){plugin.getLogger().log(Level.SEVERE,"Nie wczytano spawnerów produkcyjnych",error);return;}
            for(var row:rows){placed.put(row.position(),row);refresh.addLast(row.position());}
            ready=true;
        }));
    }

    private int price(SpawnerCatalog mob){return Math.clamp(plugin.getConfig().getInt("production.spawners."+mob.name()+".price",mob.dollars),mob.dollars,1_000_000);}
    private int interval(SpawnerCatalog mob){return Math.clamp(plugin.getConfig().getInt("production.spawners."+mob.name()+".seconds",mob.seconds),mob.seconds,3600);}
    private int nearbyLimit(){return Math.clamp(plugin.getConfig().getInt("production.spawners.nearby-limit",6),1,12);}
    private int interval(SpawnerRepository.Device device){return SpawnerCatalog.interval(interval(device.mob()),device.level());}
    private static int roll(SpawnerRepository.Device device){
        return java.util.concurrent.ThreadLocalRandom.current().nextInt(SpawnerCatalog.fewest(device.level()),SpawnerCatalog.most(device.level())+1);
    }
    private boolean performance(){return Bukkit.getTPS()[0]>=18&&Bukkit.getAverageTickTime()<45;}

    private static String money(long cents){return EconomyManager.format(cents)+" $";}

    // ---- sale: the same pages, quantities and delivery as every other product of /sklep --------------------------
    @Override public List<BuildingShopMenu.Offer> offers(){
        return java.util.Arrays.stream(SpawnerCatalog.values()).map(mob->new BuildingShopMenu.Offer(mob.name(),mob.label,price(mob)*100L,List.of(
                "&#E8EEF6Moby co: &#FFE47A"+interval(mob)+" s",
                "&#E8EEF6Ile naraz: &#FFE47A"+SpawnerCatalog.fewest(1)+"–"+SpawnerCatalog.most(1),
                "&#BBC8D7Działa, gdy ktoś z ekipy stoi do 16 bloków od niego.",
                "&#89E5B0Po postawieniu ulepszysz go do "+SpawnerCatalog.MAX_LEVEL+". poziomu.",
                "&#FFB366Na działce mogą stać "+PLOT_LIMIT+" spawnery, razem masz ich "+OWNER_LIMIT+"."))).toList();
    }
    @Override public void buy(Player player,String id,int amount,long quotedUnitCents,UUID purchaseId,Runnable completed){
        if(!ready){Messages.info(player,"Spawnery jeszcze się wczytują. Spróbuj za chwilę.");return;}
        SpawnerCatalog mob=SpawnerCatalog.valueOf(id);
        if(price(mob)*100L!=quotedUnitCents){Messages.info(player,"Cena się zmieniła. Sprawdź ją przed zakupem.");return;}
        if(!Set.of(1,16,64).contains(amount)||!market.allowed(player))return;
        UUID buyer=player.getUniqueId();
        if(!market.beginCheckout(buyer)){Messages.info(player,"Poczekaj na zakończenie poprzedniego zakupu.");return;}
        long total;byte[] payload;
        try{
            total=Math.multiplyExact(quotedUnitCents,(long)amount);
            ItemStack stack=fresh(mob);stack.setAmount(amount);
            payload=MarketItemCodec.encode(stack);
        }catch(RuntimeException invalid){
            market.finishCheckout(buyer);failure(player,"Nie udało się przygotować zakupu. Nic nie zapłaciłeś.",invalid);return;
        }
        economy.purchaseBuilding(buyer,player.getName(),total,purchaseId,(sql,before,after)->
                market.repository().recordServerDelivery(sql,purchaseId,buyer,"SPAWNER","Spawner • "+mob.label,
                        MarketCategory.SPECIAL,amount,total,System.currentTimeMillis(),payload)).whenComplete((result,error)->main(()->{
            market.finishCheckout(buyer);
            if(error!=null){
                Throwable cause=error;
                while(cause.getCause()!=null)cause=cause.getCause();
                if(cause instanceof EconomyManager.InsufficientFundsException)Messages.error(player,"Brakuje pieniędzy. Zakup kosztuje "+money(total)+". Nic nie zapłaciłeś.");
                else failure(player,"Nie potwierdzono zakupu. Sprawdź pieniądze i skrzynkę rynku.",error);
                return;
            }
            if(!result.changed())return;
            Messages.success(player,"Kupiono "+amount+"× Spawner • "+mob.label+" za "+money(total)+". Odbiór: /rynek → Skrzynka odbiorcza.");
            if(player.isOnline()&&market.allowed(player)&&completed!=null)completed.run();
        }));
    }
    /** A new spawner has no number yet, so it stacks and trades like a block. It gets its number when it is placed. */
    private ItemStack fresh(SpawnerCatalog mob){
        ItemStack stack=token(new UUID(0,0),mob);
        stack.editMeta(meta->meta.getPersistentDataContainer().remove(SERIAL));
        return stack;
    }
    private static SpawnerCatalog freshMob(ItemStack item){
        if(item==null||item.getType()!=Material.SPAWNER||!item.hasItemMeta()||serial(item)!=null)return null;
        String name=item.getItemMeta().getPersistentDataContainer().get(MOB,PersistentDataType.STRING);
        try{return name==null?null:SpawnerCatalog.valueOf(name);}catch(IllegalArgumentException unknown){return null;}
    }

    private ItemStack token(UUID id,SpawnerCatalog mob){return token(id,mob,1);}
    private ItemStack token(UUID id,SpawnerCatalog mob,int level){
        ItemStack stack=GuiTheme.button(Material.SPAWNER,"&#FFE47ASpawner • "+mob.label,
                "&#E8EEF6Poziom: &#FFE47A"+level+"/"+SpawnerCatalog.MAX_LEVEL,
                "&#E8EEF6Moby co &#FFE47A"+SpawnerCatalog.interval(interval(mob),level)+" s","&#E8EEF6Ile naraz: &#FFE47A"+SpawnerCatalog.fewest(level)+"–"+SpawnerCatalog.most(level),
                "&#70D6E8Postaw na swojej działce i kliknij prawym.");
        stack.editMeta(meta->{
            var data=meta.getPersistentDataContainer();
            data.set(SERIAL,PersistentDataType.STRING,id.toString());
            data.set(MOB,PersistentDataType.STRING,mob.name());
        });
        return stack;
    }

    private static String serial(ItemStack item){
        if(item==null||item.getType()!=Material.SPAWNER||!item.hasItemMeta())return null;
        return item.getItemMeta().getPersistentDataContainer().get(SERIAL,PersistentDataType.STRING);
    }

    private static SpawnerRepository.Position position(Block block){
        return new SpawnerRepository.Position(block.getWorld().getUID(),block.getX(),block.getY(),block.getZ());
    }
    private static String serial(Block block){
        return block.getState() instanceof CreatureSpawner spawner
                ?spawner.getPersistentDataContainer().get(SERIAL,PersistentDataType.STRING):null;
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void place(BlockPlaceEvent event){
        String raw=serial(event.getItemInHand());
        Block block=event.getBlockPlaced();
        var at=position(block);
        SpawnerCatalog bought=freshMob(event.getItemInHand());
        if(raw==null&&bought==null||replaying.contains(at))return;
        event.setCancelled(true);
        Player player=event.getPlayer();
        var plot=plots.at(block.getLocation());
        String problem=!ready?"Spawnery jeszcze się wczytują. Spróbuj za chwilę."
                :plot==null?"Spawner postawisz tylko na działce."
                :!plots.mayUse(player,plot,"buduj")?"Nie masz prawa budowania na tej działce. Włączy je właściciel: /dzialka → Ekipa i uprawnienia."
                :player.getGameMode()!=org.bukkit.GameMode.SURVIVAL?"Spawner postawisz w trybie Survival."
                :event.getHand()!=EquipmentSlot.HAND?"Weź spawner do głównej ręki, a nie do drugiej."
                :!active.test(player)?"Nie możesz teraz postawić spawnera. Skończ walkę i spróbuj ponownie."
                :placed.containsKey(at)||!changing.add(at)?"To miejsce jeszcze się zapisuje. Spróbuj za chwilę.":null;
        if(problem!=null){Messages.error(player,problem);return;}
        long plotCount=placed.values().stream().filter(d->d.plot().equals(plot.id())).count();
        long ownerCount=placed.values().stream().filter(d->d.owner().equals(plot.owner())).count();
        if(plotCount>=PLOT_LIMIT||ownerCount>=OWNER_LIMIT){
            changing.remove(at);
            Messages.error(player,"Na działce mogą stać "+PLOT_LIMIT+" spawnery, a właściciel może mieć ich razem "+OWNER_LIMIT+".");
            return;
        }
        UUID id;
        SpawnerCatalog mob;
        try{
            id=bought!=null?UUID.randomUUID():UUID.fromString(raw);
            mob=bought!=null?bought:SpawnerCatalog.valueOf(event.getItemInHand().getItemMeta().getPersistentDataContainer().get(MOB,PersistentDataType.STRING));
        }catch(IllegalArgumentException|NullPointerException invalid){changing.remove(at);return;}
        if(!movingTokens.add(id)){changing.remove(at);return;}
        var desired=new SpawnerRepository.Device(id,player.getUniqueId(),mob,plot.id(),plot.owner(),at);
        // Include pending placements in the next limit decision.
        placed.put(at,desired);
        Block against=event.getBlockAgainst();
        (bought!=null?repository.placeNew(desired):repository.place(desired)).thenCompose(ok->Boolean.TRUE.equals(ok)?repository.stored(desired)
                :CompletableFuture.<SpawnerRepository.Device>completedFuture(null)).whenComplete((stored,error)->main(()->{
            if(error!=null||stored==null){
                clearPending(desired);
                if(error!=null)failure(player,"Nie potwierdzono aktywacji spawnera.",error);
                else Messages.error(player,"Ten spawner stoi już w innym miejscu.");
                return;
            }
            placed.replace(at,desired,stored);
            if(!replay(player,block,against,stored,bought!=null)){
                (bought!=null?repository.forget(desired):repository.release(desired,id,desired.holder(),null)).whenComplete((released,failed)->main(()->{
                    if(failed==null&&Boolean.TRUE.equals(released))clearPending(desired);
                    else failure(player,"Spawner wymaga weryfikacji po nieudanym postawieniu.",failed);
                }));
                return;
            }
            changing.remove(at);
            movingTokens.remove(id);
            refresh.addLast(at);
            Messages.success(player,"Spawner "+mob.label+" stoi. Kliknij go prawym, aby go ulepszyć.");
            Messages.hint(player,"Zostań do 16 bloków od niego. Pierwsze moby pojawią się za "+interval(stored)+" s.");
        }));
    }

    /** Members with the right to break, or an ally taking back the spawner he put here himself. */
    private boolean mayDismantle(Player player,PlotsState.Plot plot,SpawnerRepository.Device device){
        return plot.permitted(player.getUniqueId(),"niszcz")
                ||device.holder().equals(player.getUniqueId())&&plots.mayUse(player,plot,"niszcz");
    }
    private boolean replay(Player player,Block block,Block against,SpawnerRepository.Device device,boolean bought){
        if(!player.isOnline()||!active.test(player)||player.getWorld()!=block.getWorld()
                ||!block.getWorld().isChunkLoaded(block.getX()>>4,block.getZ()>>4)
                ||player.getLocation().distanceSquared(block.getLocation())>49||!block.getType().isAir())return false;
        var plot=plots.at(block.getLocation());
        var held=player.getInventory().getItemInMainHand();
        if(plot==null||!plot.id().equals(device.plot())||!plots.mayUse(player,plot,"buduj")
                ||(bought?freshMob(held)!=device.mob():!device.serial().toString().equals(serial(held))))return false;
        var old=block.getState();
        block.setType(Material.SPAWNER,false);
        replaying.add(device.position());
        try{
            var replay=new BlockPlaceEvent(block,old,against,held.clone(),player,true,EquipmentSlot.HAND);
            Bukkit.getPluginManager().callEvent(replay);
            if(replay.isCancelled()||!replay.canBuild()||!(block.getState() instanceof CreatureSpawner spawner)){
                old.update(true,false);
                return false;
            }
            configure(spawner,device);
            if(!spawner.update(true,false)){old.update(true,false);return false;}
            ItemStack consumed=held.clone();
            consumed.setAmount(held.getAmount()-1);
            player.getInventory().setItemInMainHand(consumed);
            return true;
        }finally{replaying.remove(device.position());}
    }

    private void configure(CreatureSpawner spawner,SpawnerRepository.Device device){
        int delay=interval(device)*20;
        spawner.setSpawnedType(device.mob().type());
        // Set max first to keep the min/max invariant while applying new intervals.
        spawner.setMaxSpawnDelay(Math.max(spawner.getMaxSpawnDelay(),delay));
        spawner.setMinSpawnDelay(delay);
        spawner.setMaxSpawnDelay(delay);
        spawner.setDelay(delay);
        spawner.setSpawnCount(roll(device));
        spawner.setRequiredPlayerRange(16);
        spawner.setMaxNearbyEntities(nearbyLimit());
        spawner.getPersistentDataContainer().set(SERIAL,PersistentDataType.STRING,device.serial().toString());
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void breakBlock(BlockBreakEvent event){
        Block block=event.getBlock();
        String marker=serial(block);
        if(marker==null)return;
        event.setCancelled(true);
        var at=position(block);
        var device=placed.get(at);
        Player player=event.getPlayer();
        var plot=plots.at(block.getLocation());
        if(device==null||!marker.equals(device.serial().toString())||plot==null||!plot.id().equals(device.plot())
                ||!mayDismantle(player,plot,device)||!active.test(player)
                ||player.getInventory().getItemInMainHand().getEnchantmentLevel(Enchantment.SILK_TOUCH)<1
                ||!changing.add(at)){
            Messages.error(player,"Spawner zdejmiesz kilofem z Jedwabnym Dotykiem. Potrzebujesz też prawa niszczenia na działce.");
            return;
        }
        UUID replacement=UUID.randomUUID();
        byte[] payload=MarketItemCodec.encode(token(replacement,device.mob(),device.level()));
        repository.release(device,replacement,player.getUniqueId(),sql->
            market.repository().recordServerDelivery(sql,replacement,player.getUniqueId(),"SPAWNER","Spawner • "+device.mob().label,
                    MarketCategory.SPECIAL,1,0,System.currentTimeMillis(),payload)
        ).whenComplete((ok,error)->main(()->{
            changing.remove(at);
            if(error!=null||!Boolean.TRUE.equals(ok)){failure(player,"Demontaż spawnera wymaga weryfikacji.",error);return;}
            placed.remove(at);
            removeLabel(at);
            if(block.getWorld().isChunkLoaded(at.x()>>4,at.z()>>4)&&marker.equals(serial(block)))block.setType(Material.AIR,false);
            if(player.isOnline())Messages.success(player,"Spawner czeka w skrzynce rynku.");
        }));
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void eggs(PlayerInteractEvent event){
        if(event.getClickedBlock()!=null&&event.getItem()!=null&&event.getItem().getType().name().endsWith("_SPAWN_EGG")
                &&serial(event.getClickedBlock())!=null)event.setCancelled(true);
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void entityBlast(EntityExplodeEvent event){event.blockList().removeIf(b->serial(b)!=null);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void blockBlast(BlockExplodeEvent event){event.blockList().removeIf(b->serial(b)!=null);}

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void spawns(SpawnerSpawnEvent event){
        CreatureSpawner spawner=event.getSpawner();
        if(spawner==null)return;
        String marker=spawner.getPersistentDataContainer().get(SERIAL,PersistentDataType.STRING);
        if(marker==null)return;
        var device=placed.get(position(spawner.getBlock()));
        if(device==null||!marker.equals(device.serial().toString())||changing.contains(device.position())
                ||!"Aktywny".equals(status(spawner,device))){
            event.setCancelled(true);
            spawner.setDelay(40);
            spawner.update(false,false);
            return;
        }
        counted.merge(device.serial(),1,Integer::sum);
        // Large slime farms amplify one operation into many descendants. Keep bought slimes small.
        if(event.getEntity() instanceof org.bukkit.entity.Slime slime)slime.setSize(1);
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void rollNextSpawnBatch(SpawnerSpawnEvent event){
        CreatureSpawner spawner=event.getSpawner();
        if(spawner==null)return;
        var at=position(spawner.getBlock());
        var device=placed.get(at);
        if(device==null||!device.serial().toString().equals(serial(spawner.getBlock()))
                ||!pendingSpawnRolls.add(at))return;
        // Update the next cycle after vanilla completes the current batch and resets the timer.
        main(()->{
            pendingSpawnRolls.remove(at);
            World world=Bukkit.getWorld(at.world());
            if(world==null||!world.isChunkLoaded(at.x()>>4,at.z()>>4))return;
            Block block=world.getBlockAt(at.x(),at.y(),at.z());
            if(block.getState() instanceof CreatureSpawner current
                    &&device.serial().toString().equals(serial(block))){
                current.setSpawnCount(roll(placed.getOrDefault(at,device)));
                current.update(false,false);
            }
        });
    }

    private String status(CreatureSpawner spawner,SpawnerRepository.Device device){
        if(device.paused())return "Wyłączony przez ekipę";
        if(!performance())return "Krótka przerwa serwera";
        var location=spawner.getLocation().add(.5,.5,.5);
        var plot=plots.at(location);
        if(plot==null||!plot.id().equals(device.plot())||!plot.owner().equals(device.owner())
                ||location.getWorld().getDifficulty()==org.bukkit.Difficulty.PEACEFUL&&device.mob().type().getEntityClass()!=null
                &&org.bukkit.entity.Enemy.class.isAssignableFrom(device.mob().type().getEntityClass()))
            return "Nie może tu działać";
        if(location.getWorld().getNearbyPlayers(location,16).stream().noneMatch(p->active.test(p)&&plot.memberOrOwner(p.getUniqueId())))
            return "Brak gracza w pobliżu";
        if(location.getWorld().getNearbyEntities(location,6,6,6,e->e.getType()==device.mob().type()).size()>=nearbyLimit())
            return "Za dużo mobów obok";
        return "Aktywny";
    }

    // ---- levels, control and statistics ------------------------------------------------------------------------
    private final Map<UUID,Integer> counted=new HashMap<>();
    private final Set<UUID> upgrading=new HashSet<>();
    private ProductionMenu menus;
    private java.util.function.BiConsumer<Player,String> back=(player,plot)->player.closeInventory();
    public void menus(ProductionMenu menus,java.util.function.BiConsumer<Player,String> back){this.menus=menus;this.back=back;}
    public record Summary(int working,int all,List<String> problems){}
    private List<SpawnerRepository.Device> of(String plotId){
        return placed.values().stream().filter(d->d.plot().equals(plotId))
                .sorted(java.util.Comparator.comparing((SpawnerRepository.Device d)->d.mob()).thenComparing(d->d.serial())).toList();
    }
    /** null while mobs are appearing; otherwise the reason and what to do. */
    private String problem(SpawnerRepository.Device device){
        if(device.paused())return "Wyłączony przez ekipę. Włącz go w panelu.";
        var at=device.position();
        World world=Bukkit.getWorld(at.world());
        if(world==null||!world.isChunkLoaded(at.x()>>4,at.z()>>4))return "Nikogo nie ma w pobliżu. Podejdź na 16 bloków.";
        if(!(world.getBlockAt(at.x(),at.y(),at.z()).getState() instanceof CreatureSpawner spawner))return "Nie widać spawnera w zapisanym miejscu. Napisz /helpop.";
        return switch(status(spawner,device)){
            case "Aktywny"->null;
            case "Brak gracza w pobliżu"->"Ktoś z ekipy musi stać w odległości do 16 bloków.";
            case "Za dużo mobów obok"->"Obok jest już "+nearbyLimit()+" mobów. Pokonaj je, aby pojawiły się nowe.";
            case "Krótka przerwa serwera"->"Serwer jest przeciążony. Spawner wznowi pracę sam.";
            default->"Działka zmieniła właściciela albo świat jest w trybie pokojowym.";
        };
    }
    public Summary summary(String plotId){
        int working=0;var problems=new java.util.LinkedHashMap<String,Integer>();var rows=of(plotId);
        for(var row:rows){String problem=problem(row);if(problem==null)working++;else problems.merge(problem,1,Integer::sum);}
        return new Summary(working,rows.size(),problems.entrySet().stream().map(e->e.getValue()+"× "+e.getKey()).toList());
    }
    public void openPlot(Player player,String plotId){
        if(menus==null)return;
        menus.open(player,45,"Spawnery działki",view->{
            var plot=plots.state().plots().get(plotId);
            if(plot==null||!plots.mayUse(player,plot,"magazyn"))throw new ProductionMenu.Gone();
            var rows=of(plotId);
            view.put(4,Material.SPAWNER,"&#FFE47ASpawnery działki",List.of("&#E8EEF6Postawione: &#FFE47A"+rows.size()+"/4",
                    "&#BBC8D7Jeden właściciel może mieć ich razem "+OWNER_LIMIT+".",
                    rows.isEmpty()?"&#BBC8D7Kupisz je w /sklep → Spawnery.":"&#BBC8D7Wybierz spawner, aby go sprawdzić i ulepszyć."),null);
            view.put(38,Material.BOOK,"&#9CF2FFJak to działa?",List.of(
                    "&#E8EEF61. &#BBC8D7Kup spawner w /sklep → Spawnery i odbierz go ze skrzyni odbiorczej.",
                    "&#E8EEF62. &#BBC8D7Postaw go na działce i zostań do 16 bloków od niego.",
                    "&#E8EEF63. &#BBC8D7Pokonuj moby. Gdy obok jest ich "+nearbyLimit()+", nowe czekają.",
                    "&#E8EEF64. &#BBC8D7Ulepszaj: moby pojawiają się częściej i jest ich więcej."),null);
            int slot=19;
            for(var row:rows){
                String problem=problem(row);
                view.put(slot,Material.SPAWNER,"&#FFE47A"+row.mob().label,List.of("&#E8EEF6Poziom: &#FFE47A"+row.level()+"/5",
                        "&#E8EEF6Daje: &#FFE47A"+SpawnerCatalog.fewest(row.level())+"–"+SpawnerCatalog.most(row.level())+" co "+interval(row)+" s",
                        "&#E8EEF6Stan: "+(problem==null?"&#89E5B0pracuje":"&#FF727Fstoi"),problem==null?"&#BBC8D7Moby pojawiają się regularnie.":"&#FFB366"+problem,
                        "&#BBC8D7Stoi na: "+row.position().x()+", "+row.position().y()+", "+row.position().z(),"&#70D6E8Kliknij, aby otworzyć"),(p,click)->open(p,row.serial()));
                slot+=2;
            }
            view.back(40,"Wróć do przemysłu",p->back.accept(p,plotId));
        });
    }
    private SpawnerRepository.Device current(UUID serial){
        for(var device:placed.values())if(device.serial().equals(serial))return device;
        throw new ProductionMenu.Gone();
    }
    private void open(Player player,UUID serial){
        menus.open(player,45,"Spawner",view->{
            var device=current(serial);var plot=plots.state().plots().get(device.plot());
            if(plot==null||!plots.mayUse(player,plot,"magazyn"))throw new ProductionMenu.Gone();
            boolean manager=plots.mayManage(player,plot);
            int level=device.level(),next=level+1;String problem=problem(device);
            view.put(4,Material.SPAWNER,"&#FFE47ASpawner • "+device.mob().label,List.of("&#E8EEF6Poziom: &#FFE47A"+level+"/5",
                    "&#E8EEF6Stan: "+(problem==null?"&#89E5B0pracuje":"&#FF727Fstoi"),problem==null?"&#BBC8D7Wszystko w porządku.":"&#FFB366"+problem),null);
            view.put(19,Material.CLOCK,"&#9CF2FFWydajność",List.of("&#E8EEF6Moby co: &#FFE47A"+interval(device)+" s",
                    "&#E8EEF6Ile naraz: &#FFE47A"+SpawnerCatalog.fewest(level)+"–"+SpawnerCatalog.most(level),
                    "&#E8EEF6Pojawiło się łącznie: &#FFE47A"+(device.spawned()+counted.getOrDefault(serial,0))),null);
            view.put(21,Material.PLAYER_HEAD,"&#9CF2FFKiedy działa?",List.of("&#E8EEF6Ktoś z ekipy stoi do 16 bloków od spawnera.",
                    "&#E8EEF6Obok jest mniej niż "+nearbyLimit()+" takich mobów.","&#E8EEF6Świat nie jest w trybie pokojowym.",
                    "&#BBC8D7Ulepszenia nie zmieniają tych zasad."),null);
            view.put(23,device.paused()?Material.GRAY_DYE:Material.LIME_DYE,device.paused()?"&#FF727FWyłączony":"&#89E5B0Włączony",
                    List.of("&#BBC8D7Możesz zatrzymać spawner, gdy nie potrzebujesz mobów.",manager?"&#70D6E8Kliknij, aby "+(device.paused()?"włączyć":"wyłączyć"):"&#FF727FZmienia właściciel albo zarządca."),
                    manager?(p,click)->pause(p,serial):null);
            var lines=new ArrayList<String>();
            lines.add("&#E8EEF6Poziom: &#FFE47A"+level+(next>5?"":" → "+next));
            boolean can=manager&&next<=5;
            if(next<=5){
                long cost=SpawnerCatalog.upgradeCents(price(device.mob()),next),have=economy.money(player.getUniqueId());
                lines.add("&#E8EEF6Moby co: &#FFE47A"+interval(device)+" s → "+interval(device.withLevel(next))+" s");
                lines.add("&#E8EEF6Ile naraz: &#FFE47A"+SpawnerCatalog.fewest(level)+"–"+SpawnerCatalog.most(level)+" → "+SpawnerCatalog.fewest(next)+"–"+SpawnerCatalog.most(next));
                lines.add("&#E8EEF6Koszt: "+(have>=cost?"&#89E5B0":"&#FF727F")+money(cost)+(have>=cost?"":" (brakuje "+money(cost-have)+")"));
                lines.add(can?"&#70D6E8Kliknij, aby ulepszyć":"&#FF727FUlepsza właściciel albo zarządca.");
            }else lines.add("&#89E5B0Najwyższy poziom.");
            view.put(25,Material.NETHER_STAR,"&#FFE47AUlepsz spawner",lines,can?(p,click)->upgrade(p,serial,level):null);
            var levels=new ArrayList<String>();
            for(int step=1;step<=SpawnerCatalog.MAX_LEVEL;step++)levels.add((step==level?"&#89E5B0":"&#E8EEF6")+"Poziom "+step+": &#FFE47A"
                    +SpawnerCatalog.fewest(step)+"–"+SpawnerCatalog.most(step)+" co "+SpawnerCatalog.interval(interval(device.mob()),step)+" s"
                    +(step==1?"":" &#BBC8D7• &#FFE47A"+money(SpawnerCatalog.upgradeCents(price(device.mob()),step))));
            levels.add("&#BBC8D7Płacisz za każdy poziom osobno, po kolei.");
            view.put(42,Material.EXPERIENCE_BOTTLE,"&#9CF2FFWszystkie poziomy",levels,null);
            view.put(38,Material.BOOK,"&#9CF2FFPrzenoszenie",List.of("&#BBC8D7Zdejmiesz go kilofem z Jedwabnym Dotykiem.",
                    "&#BBC8D7Trafi do skrzynki rynku razem z poziomem.","&#BBC8D7Rodzaju moba nie można zmienić."),null);
            view.back(40,"Wróć do listy",p->openPlot(p,device.plot()));
        });
    }
    private void pause(Player player,UUID serial){
        var device=current(serial);boolean paused=!device.paused();
        if(!upgrading.add(serial))return;
        repository.pause(serial,paused).whenComplete((ok,error)->main(()->{
            upgrading.remove(serial);
            if(error!=null||!Boolean.TRUE.equals(ok)){failure(player,"Nie udało się zmienić ustawienia spawnera.",error);return;}
            placed.computeIfPresent(device.position(),(at,now)->now.serial().equals(serial)?now.withPaused(paused):now);
            menus.refresh(player);
        }));
    }
    private void upgrade(Player player,UUID serial,int from){
        var device=current(serial);var plot=plots.state().plots().get(device.plot());
        if(plot==null||!plots.mayManage(player,plot)||device.level()!=from||from>=SpawnerCatalog.MAX_LEVEL
                ||changing.contains(device.position())||!upgrading.add(serial))return;
        long cost=SpawnerCatalog.upgradeCents(price(device.mob()),from+1);
        economy.purchaseBuilding(player.getUniqueId(),player.getName(),cost,UUID.randomUUID(),(sql,before,after)->SpawnerRepository.upgrade(sql,serial,from))
                .whenComplete((result,error)->main(()->{
            upgrading.remove(serial);
            if(error!=null){
                Throwable cause=error;
                while(cause.getCause()!=null)cause=cause.getCause();
                if(cause instanceof EconomyManager.InsufficientFundsException)Messages.error(player,"Ulepszenie kosztuje "+money(cost)+".");
                else failure(player,"Nie udało się ulepszyć spawnera. Pieniądze nie zostały pobrane.",error);
                return;
            }
            placed.computeIfPresent(device.position(),(at,now)->now.serial().equals(serial)?now.withLevel(from+1):now);
            Block block=block(device.position());
            if(block!=null&&block.getState() instanceof CreatureSpawner spawner&&serial.toString().equals(serial(block))){
                configure(spawner,placed.get(device.position()));spawner.update(true,false);
            }
            Messages.success(player,"Spawner „"+device.mob().label+"” ma teraz poziom "+(from+1)+".");
            pl.lokos.core.gui.Celebration.play(player,"POZIOM "+(from+1),"Spawner "+device.mob().label+" działa szybciej",from+1==5);
            menus.refresh(player);
        }));
    }
    private static Block block(SpawnerRepository.Position at){
        World world=Bukkit.getWorld(at.world());
        return world!=null&&world.isChunkLoaded(at.x()>>4,at.z()>>4)?world.getBlockAt(at.x(),at.y(),at.z()):null;
    }
    /** Mob counters are written in one batch a minute; a failed write is added to the next one. */
    private CompletableFuture<Void> flush(){
        if(counted.isEmpty())return CompletableFuture.completedFuture(null);
        var batch=Map.copyOf(counted);counted.clear();
        placed.replaceAll((at,device)->device.withSpawned(device.spawned()+batch.getOrDefault(device.serial(),0)));
        return repository.count(batch).whenComplete((ok,error)->main(()->{
            if(error==null)return;
            placed.replaceAll((at,device)->device.withSpawned(device.spawned()-batch.getOrDefault(device.serial(),0)));
            batch.forEach((serial,count)->counted.merge(serial,count,Integer::sum));
        }));
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void panel(PlayerInteractEvent event){
        Block block=event.getClickedBlock();
        if(menus==null||block==null||event.getHand()!=EquipmentSlot.HAND||event.getAction()!=org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK
                ||event.getPlayer().isSneaking()||block.getType()!=Material.SPAWNER)return;
        String marker=serial(block);var device=placed.get(position(block));
        if(marker==null||device==null||!marker.equals(device.serial().toString()))return;
        var plot=plots.at(block.getLocation());
        if(plot==null||!plots.mayUse(event.getPlayer(),plot,"magazyn"))return;
        event.setCancelled(true);
        open(event.getPlayer(),device.serial());
    }
    private int ticks;

    public void tick(){
        if(++ticks%120==0)flush();
        int count=Math.min(24,refresh.size());
        for(int i=0;i<count;i++){
            var at=refresh.removeFirst();
            var device=placed.get(at);
            if(device==null){removeLabel(at);continue;}
            refresh.addLast(at);
            World world=Bukkit.getWorld(at.world());
            if(world==null||!world.isChunkLoaded(at.x()>>4,at.z()>>4)){removeLabel(at);continue;}
            Block block=world.getBlockAt(at.x(),at.y(),at.z());
            var location=block.getLocation().add(.5,1.4,.5);
            if(world.getNearbyPlayers(location,22).isEmpty()
                    ||!(block.getState() instanceof CreatureSpawner spawner)
                    ||!device.serial().toString().equals(serial(block))){
                removeLabel(at);
                continue;
            }
            TextDisplay label=labels.get(at);
            if(label==null||!label.isValid()){
                label=world.spawn(location,TextDisplay.class,entity->{
                    entity.setPersistent(false);
                    entity.setBillboard(Display.Billboard.CENTER);
                    entity.setShadowed(true);
                    entity.setDefaultBackground(false);
                    entity.setBackgroundColor(org.bukkit.Color.fromARGB(0,0,0,0));
                    entity.setViewRange(.6f);
                });
                labels.put(at,label);
            }
            String status=status(spawner,device);
            var text=Colors.color("&#FFE47A&lSPAWNER &#687A8C• &#FAFAF7"+device.mob().label+" &#687A8C• &#FFE47Apoz. "+device.level()+
                    "\n&#BBC8D7Interwał: &#FFE47A"+interval(device)+" s"+
                    "\n&#BBC8D7Następna próba: &#FFE47A"+("Aktywny".equals(status)?Math.max(0,(spawner.getDelay()+19)/20)+" s":"—")+
                    "\n&#70D6E8"+status);
            if(!text.equals(label.text()))label.text(text);
        }
    }

    private void clearPending(SpawnerRepository.Device device){
        changing.remove(device.position());
        movingTokens.remove(device.serial());
        var current=placed.get(device.position());
        if(current!=null&&current.serial().equals(device.serial()))placed.remove(device.position());
    }
    private void removeLabel(SpawnerRepository.Position at) {
        TextDisplay label=labels.remove(at);
        if(label!=null)label.remove();
    }
    private void main(Runnable action){if(!closed&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{if(!closed)action.run();});}
    private void failure(Player player,String message,Throwable error){
        if(error!=null)plugin.getLogger().log(Level.WARNING,message,error);
        if(player.isOnline())Messages.error(player,message);
    }
    @Override public void close(){
        try{flush().get(5,java.util.concurrent.TimeUnit.SECONDS);}
        catch(InterruptedException stopped){Thread.currentThread().interrupt();}
        catch(java.util.concurrent.ExecutionException|java.util.concurrent.TimeoutException lost){plugin.getLogger().warning("Nie zapisano ostatnich statystyk spawnerów.");}
        closed=true;
        for(var label:labels.values())label.remove();
        labels.clear();
        refresh.clear();
    }
}
