package pl.lokos.core.production;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.market.MarketCategory;
import pl.lokos.core.market.MarketItemCodec;
import pl.lokos.core.market.MarketService;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.security.GuiInteractionPolicy;

public final class SpawnerService implements Listener, AutoCloseable {
    private static final NamespacedKey SERIAL = new NamespacedKey("core","production_spawner");
    private static final NamespacedKey MOB = new NamespacedKey("core","production_spawner_mob");
    private static final int[] SLOTS={28,29,30,31,32,33,34,37,38,39,40,41,42,43};
    private static final int[] QUANTITIES={1,16,64};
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

    private record Order(SpawnerCatalog mob,int quantity,int unit,UUID id){}
    private static final class Menu implements InventoryHolder {
        Inventory inventory;
        final Map<Integer,java.util.function.Consumer<Player>> actions=new HashMap<>();
        boolean submitted;
        @Override public Inventory getInventory(){return inventory;}
    }
    private int price(SpawnerCatalog mob){return Math.clamp(plugin.getConfig().getInt("production.spawners."+mob.name()+".price",mob.dollars),mob.dollars,1_000_000);}
    private int interval(SpawnerCatalog mob){return Math.clamp(plugin.getConfig().getInt("production.spawners."+mob.name()+".seconds",mob.seconds),mob.seconds,3600);}
    private int nearbyLimit(){return Math.clamp(plugin.getConfig().getInt("production.spawners.nearby-limit",6),1,12);}
    private boolean performance(){return Bukkit.getTPS()[0]>=18&&Bukkit.getAverageTickTime()<45;}

    private java.util.function.Consumer<Player> shop=Player::closeInventory,inbox=Player::closeInventory;
    public void shopNavigation(java.util.function.Consumer<Player> shop,java.util.function.Consumer<Player> inbox){
        this.shop=shop;
        this.inbox=inbox;
    }

    private Menu frame(Player player,java.util.function.Consumer<Player> back){
        Menu menu=new Menu();
        menu.inventory=Bukkit.createInventory(menu,54,Colors.guiTitle("SKLEP SERWERA"));
        pl.lokos.core.helpers.ProfileGuiStyle.fill(menu.inventory);
        put(menu,4,GuiTheme.button(Material.GOLD_INGOT,"&#FFE47A&lTWOJE PIENIĄDZE",
                "&#E8EEF6Saldo: &#FFE47A"+money(economy.money(player.getUniqueId()))),null);
        put(menu,6,GuiTheme.button(Material.SPAWNER,"&#FFE47A&lSPAWNERY MOBÓW"),this::open);
        put(menu,8,GuiTheme.action(Material.BARRIER,"&#FF727FZamknij sklep"),Player::closeInventory);
        put(menu,48,GuiTheme.action(Material.ARROW,"&#70D6E8Powrót"),back);
        put(menu,50,GuiTheme.button(Material.CHEST,"&#FFE47ASKRZYNKA RYNKU"),inbox);
        return menu;
    }

    private static void put(Menu menu,int slot,ItemStack icon,java.util.function.Consumer<Player> action){
        menu.inventory.setItem(slot,icon);
        if(action!=null)menu.actions.put(slot,action);
    }

    private static String money(long cents){return EconomyManager.format(cents)+" $";}

    public void open(Player player){
        if(!ready||!market.allowed(player)){
            Messages.info(player,"Sklep spawnerów chwilowo niedostępny.");
            return;
        }
        Menu menu=frame(player,shop);
        int index=0;
        for(var mob:SpawnerCatalog.values()){
            put(menu,SLOTS[index++],GuiTheme.button(Material.SPAWNER,"&#FFE47ASpawner • "+mob.label,
                    "&#E8EEF6Cena: &#FFE47A"+money(price(mob)*100L),
                    "&#BBC8D7Próba spawnu co "+interval(mob)+" s.",
                    "&#89E5B0Kliknij, aby wybrać ilość."),p->quantity(p,mob));
        }
        player.openInventory(menu.inventory);
    }

    private void quantity(Player player,SpawnerCatalog mob){
        Menu menu=frame(player,this::open);
        put(menu,22,GuiTheme.button(Material.SPAWNER,"&#FFE47ASpawner • "+mob.label,
                "&#BBC8D7Urządzenie produkcyjne na działkę."),null);
        for(int i=0;i<QUANTITIES.length;i++){
            int count=QUANTITIES[i],unit=price(mob);
            ItemStack icon=GuiTheme.button(Material.SPAWNER,"&#FFE47A"+count+" szt.",
                    "&#E8EEF6Do zapłaty: &#FFE47A"+money(unit*100L*count));
            icon.setAmount(count);
            put(menu,29+i*2,icon,p->confirmation(p,new Order(mob,count,price(mob),UUID.randomUUID())));
        }
        player.openInventory(menu.inventory);
    }

    private void confirmation(Player player,Order order){
        Menu menu=frame(player,p->quantity(p,order.mob()));
        long cost=order.unit()*100L*order.quantity();
        put(menu,22,GuiTheme.button(Material.SPAWNER,"&#FFE47ASpawner • "+order.mob().label,
                "&#E8EEF6Ilość: &#FFE47A"+order.quantity()+" szt.",
                "&#E8EEF6Cena: &#FFE47A"+money(cost),
                "&#BBC8D7Zakupy trafią do skrzynki rynku."),null);
        if(economy.money(player.getUniqueId())<cost){
            put(menu,30,GuiTheme.button(Material.GRAY_DYE,"&#FFB366ZA MAŁO PIENIĘDZY",
                    "&#E8EEF6Potrzebujesz: "+money(cost)),null);
        }else put(menu,30,GuiTheme.button(Material.LIME_DYE,"&#89E5B0&lPOTWIERDŹ ZAKUP",
                "&#E8EEF6Do zapłaty: &#FFE47A"+money(cost)),p->buy(p,menu,order));
        player.openInventory(menu.inventory);
    }

    @EventHandler(priority=EventPriority.HIGHEST)
    public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Menu view))return;
        event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player player)||!GuiInteractionPolicy.action(event.getRawSlot(),54,event.getClick(),
                event.getCursor()==null||event.getCursor().getType().isAir()))return;
        var action=view.actions.get(event.getRawSlot());
        if(action!=null)main(()->{
            if(player.isOnline()&&player.getOpenInventory().getTopInventory()==view.inventory&&market.allowed(player))
                action.accept(player);
        });
    }

    @EventHandler public void drag(InventoryDragEvent event){
        if(event.getView().getTopInventory().getHolder() instanceof Menu)event.setCancelled(true);
    }

    private record SpawnerDelivery(UUID serial,byte[] payload){}

    private void buy(Player player,Menu menu,Order order){
        UUID buyer=player.getUniqueId();
        int current=price(order.mob());
        if(current!=order.unit()){
            Messages.info(player,"Cena się zmieniła. Sprawdź ją przed zakupem.");
            confirmation(player,new Order(order.mob(),order.quantity(),current,UUID.randomUUID()));
            return;
        }
        if(!ready||menu.submitted||!market.allowed(player)||!market.beginCheckout(buyer))return;
        menu.submitted=true;
        long cost=order.unit()*100L;
        List<SpawnerDelivery> items=new ArrayList<>(order.quantity());
        for(int i=0;i<order.quantity();i++){
            UUID serial=UUID.randomUUID();
            items.add(new SpawnerDelivery(serial,MarketItemCodec.encode(token(serial,order.mob()))));
        }
        economy.purchaseBuilding(buyer,player.getName(),cost*order.quantity(),order.id(),(sql,before,after)->{
            for(var item:items){
                repository.issue(sql,item.serial(),buyer,order.mob());
                market.repository().recordServerDelivery(sql,item.serial(),buyer,"SPAWNER","Spawner • "+order.mob().label,
                        MarketCategory.SPECIAL,1,cost,System.currentTimeMillis(),item.payload());
            }
        }).whenComplete((result,error)->main(()->{
            market.finishCheckout(buyer);
            if(error!=null){
                Throwable cause=error;
                while(cause.getCause()!=null)cause=cause.getCause();
                if(cause instanceof EconomyManager.InsufficientFundsException){
                    if(player.isOnline())Messages.error(player,"Brakuje pieniędzy na spawnery.");
                }else failure(player,"Nie potwierdzono zakupu spawnerów. Sprawdź skrzynkę rynku.",error);
                if(player.isOnline()&&player.getOpenInventory().getTopInventory()==menu.inventory)
                    open(player);
                return;
            }
            if(player.isOnline()){
                Messages.success(player,"Zakupione spawnery czekają w skrzynce rynku.");
                if(player.getOpenInventory().getTopInventory()==menu.inventory)inbox.accept(player);
            }
        }));
    }

    private ItemStack token(UUID id,SpawnerCatalog mob){
        ItemStack stack=GuiTheme.button(Material.SPAWNER,"&#FFE47ASpawner • "+mob.label,
                "&#BBC8D7Interwał próby: "+interval(mob)+" s","&#BBC8D7Postaw na własnej działce.");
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
        if(raw==null||replaying.contains(at))return;
        event.setCancelled(true);
        Player player=event.getPlayer();
        var plot=plots.at(block.getLocation());
        if(!ready||!active.test(player)||plot==null||!plot.permitted(player.getUniqueId(),"buduj")
                ||player.getGameMode()!=org.bukkit.GameMode.SURVIVAL||event.getHand()!=EquipmentSlot.HAND
                ||placed.containsKey(at)||!changing.add(at)){
            Messages.error(player,"Spawner postawisz w trybie Survival na działce z uprawnieniami do budowania.");
            return;
        }
        long plotCount=placed.values().stream().filter(d->d.plot().equals(plot.id())).count();
        long ownerCount=placed.values().stream().filter(d->d.owner().equals(plot.owner())).count();
        if(plotCount>=4||ownerCount>=6){
            changing.remove(at);
            Messages.error(player,"Osiągnięto limit 4 spawnerów na działkę lub 6 na jej właściciela.");
            return;
        }
        UUID id;
        SpawnerCatalog mob;
        try{
            id=UUID.fromString(raw);
            mob=SpawnerCatalog.valueOf(event.getItemInHand().getItemMeta().getPersistentDataContainer().get(MOB,PersistentDataType.STRING));
        }catch(IllegalArgumentException|NullPointerException invalid){changing.remove(at);return;}
        if(!movingTokens.add(id)){changing.remove(at);return;}
        var desired=new SpawnerRepository.Device(id,player.getUniqueId(),mob,plot.id(),plot.owner(),at);
        // Include pending placements in the next limit decision.
        placed.put(at,desired);
        Block against=event.getBlockAgainst();
        repository.place(desired).whenComplete((ok,error)->main(()->{
            if(error!=null||!Boolean.TRUE.equals(ok)){
                clearPending(desired);
                if(error!=null)failure(player,"Nie potwierdzono aktywacji spawnera.",error);
                else Messages.error(player,"Ten spawner jest już aktywny lub należy do innego gracza.");
                return;
            }
            if(!replay(player,block,against,desired)){
                repository.release(desired,id,desired.holder(),null).whenComplete((released,failed)->main(()->{
                    if(failed==null&&Boolean.TRUE.equals(released))clearPending(desired);
                    else failure(player,"Spawner wymaga weryfikacji po nieudanym postawieniu.",failed);
                }));
                return;
            }
            changing.remove(at);
            movingTokens.remove(id);
            refresh.addLast(at);
            Messages.success(player,"Spawner "+mob.label+" jest aktywny.");
        }));
    }

    private boolean replay(Player player,Block block,Block against,SpawnerRepository.Device device){
        if(!player.isOnline()||!active.test(player)||player.getWorld()!=block.getWorld()
                ||!block.getWorld().isChunkLoaded(block.getX()>>4,block.getZ()>>4)
                ||player.getLocation().distanceSquared(block.getLocation())>49||!block.getType().isAir())return false;
        var plot=plots.at(block.getLocation());
        var held=player.getInventory().getItemInMainHand();
        if(plot==null||!plot.id().equals(device.plot())||!plot.permitted(player.getUniqueId(),"buduj")
                ||!device.serial().toString().equals(serial(held)))return false;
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
        int delay=interval(device.mob())*20;
        spawner.setSpawnedType(device.mob().type());
        // Set max first to keep the min/max invariant while applying new intervals.
        spawner.setMaxSpawnDelay(Math.max(spawner.getMaxSpawnDelay(),delay));
        spawner.setMinSpawnDelay(delay);
        spawner.setMaxSpawnDelay(delay);
        spawner.setDelay(delay);
        spawner.setSpawnCount(java.util.concurrent.ThreadLocalRandom.current().nextInt(1,5));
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
                ||!plot.permitted(player.getUniqueId(),"niszcz")||!active.test(player)
                ||player.getInventory().getItemInMainHand().getEnchantmentLevel(Enchantment.SILK_TOUCH)<1
                ||!changing.add(at)){
            Messages.error(player,"Do demontażu potrzebujesz Jedwabnego Dotyku oraz uprawnień działki.");
            return;
        }
        UUID replacement=UUID.randomUUID();
        byte[] payload=MarketItemCodec.encode(token(replacement,device.mob()));
        repository.release(device,replacement,player.getUniqueId(),sql->
            market.repository().recordServerDelivery(sql,replacement,player.getUniqueId(),"SPAWNER","Spawner • "+device.mob().label,
                    MarketCategory.SPECIAL,1,0,System.currentTimeMillis(),payload)
        ).whenComplete((ok,error)->main(()->{
            changing.remove(at);
            if(error!=null||!Boolean.TRUE.equals(ok)){failure(player,"Demontaż spawnera wymaga weryfikacji.",error);return;}
            placed.remove(at,device);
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
                current.setSpawnCount(java.util.concurrent.ThreadLocalRandom.current().nextInt(1,5));
                current.update(false,false);
            }
        });
    }

    private String status(CreatureSpawner spawner,SpawnerRepository.Device device){
        if(!performance())return "Wstrzymany przez ochronę wydajności";
        var location=spawner.getLocation().add(.5,.5,.5);
        var plot=plots.at(location);
        if(plot==null||!plot.id().equals(device.plot())||!plot.owner().equals(device.owner())
                ||location.getWorld().getDifficulty()==org.bukkit.Difficulty.PEACEFUL&&device.mob().type().getEntityClass()!=null
                &&org.bukkit.entity.Enemy.class.isAssignableFrom(device.mob().type().getEntityClass()))
            return "Nieodpowiednie warunki";
        if(location.getWorld().getNearbyPlayers(location,16).stream().noneMatch(p->active.test(p)&&plot.memberOrOwner(p.getUniqueId())))
            return "Brak gracza w pobliżu";
        if(location.getWorld().getNearbyEntities(location,6,6,6,e->e.getType()==device.mob().type()).size()>=nearbyLimit())
            return "Limit mobów";
        return "Aktywny";
    }

    public List<String> describe(String plotId){
        var rows=placed.values().stream().filter(d->d.plot().equals(plotId)).toList();
        List<String> lines=new ArrayList<>();
        lines.add("&#FFE47ASpawnery: "+rows.size()+"/4");
        for(var row:rows){
            var at=row.position();
            World world=Bukkit.getWorld(at.world());
            String state="Chunk nieaktywny";
            if(world!=null&&world.isChunkLoaded(at.x()>>4,at.z()>>4)
                    &&world.getBlockAt(at.x(),at.y(),at.z()).getState() instanceof CreatureSpawner spawner)
                state=status(spawner,row);
            lines.add("&#BBC8D7"+row.mob().label+" • "+state);
        }
        return lines;
    }

    public void tick(){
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
                    entity.setViewRange(.6f);
                });
                labels.put(at,label);
            }
            String status=status(spawner,device);
            var text=Colors.color("&#FFE47A&lSPAWNER &#687A8C• &#FAFAF7"+device.mob().label+
                    "\n&#BBC8D7Interwał: &#FFE47A"+interval(device.mob())+" s"+
                    "\n&#BBC8D7Następna próba: &#FFE47A"+("Aktywny".equals(status)?Math.max(0,(spawner.getDelay()+19)/20)+" s":"—")+
                    "\n&#70D6E8"+status);
            if(!text.equals(label.text()))label.text(text);
        }
    }

    private void clearPending(SpawnerRepository.Device device){
        changing.remove(device.position());
        movingTokens.remove(device.serial());
        placed.remove(device.position(),device);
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
        closed=true;
        for(var label:labels.values())label.remove();
        labels.clear();
        refresh.clear();
    }
}
