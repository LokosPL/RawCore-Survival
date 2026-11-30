package pl.lokos.core.quests;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.market.BuildingShopCatalog;
import pl.lokos.core.helpers.*;
import pl.lokos.core.npc.*;
import java.util.*;

/** Explicit survival-money purchases; payment and durable /odbierz item share one SQL commit. */
public final class TimberTrader implements Listener {
    public record Offer(Material material,int amount,long cents,String title){}
    public static final List<Offer> OFFERS=List.of(new Offer(Material.OAK_SAPLING,8,12000,"Sadzonki dębu"),new Offer(Material.SPRUCE_SAPLING,8,12000,"Sadzonki świerku"),new Offer(Material.BIRCH_SAPLING,8,12000,"Sadzonki brzozy"),new Offer(Material.DARK_OAK_SAPLING,8,16000,"Sadzonki ciemnego dębu"),new Offer(Material.CHERRY_SAPLING,4,20000,"Sadzonki wiśni"),new Offer(Material.BONE_MEAL,32,20000,"Mączka kostna"),new Offer(Material.IRON_AXE,1,30000,"Żelazna siekiera"));
    private static Offer offer(Material material,int amount,long cents,String name){return new Offer(material,amount,cents,name);}
    public static List<Offer> offers(NpcKind kind){List<Offer> stock=switch(kind){
        case DRWAL,TARTAK->OFFERS;
        case FARMER->List.of(offer(Material.WHEAT_SEEDS,32,8000,"Nasiona pszenicy"),offer(Material.BEETROOT_SEEDS,16,8000,"Nasiona buraków"),offer(Material.PUMPKIN_SEEDS,8,10000,"Nasiona dyni"),offer(Material.MELON_SEEDS,8,10000,"Nasiona arbuza"),offer(Material.IRON_HOE,1,25000,"Żelazna motyka"),offer(Material.BONE_MEAL,32,20000,"Mączka kostna"),offer(Material.WATER_BUCKET,1,18000,"Wiadro wody"));
        case GORNIK->List.of(offer(Material.TORCH,32,12000,"Pochodnie"),offer(Material.IRON_PICKAXE,1,35000,"Żelazny kilof"),offer(Material.WATER_BUCKET,1,18000,"Wiadro wody"),offer(Material.LADDER,16,10000,"Drabiny"),offer(Material.COOKED_BEEF,8,16000,"Prowiant"));
        case KOWAL->List.of(offer(Material.LAVA_BUCKET,1,30000,"Paliwo do pieca"),offer(Material.FURNACE,1,12000,"Piec"),offer(Material.ANVIL,1,80000,"Kowadło"),offer(Material.GRINDSTONE,1,18000,"Kamień szlifierski"),offer(Material.IRON_PICKAXE,1,35000,"Żelazny kilof"));
        case KARTOGRAF->List.of(offer(Material.COMPASS,1,20000,"Kompas"),offer(Material.PAPER,32,14000,"Papier do map"),offer(Material.OAK_BOAT,1,12000,"Łódka"),offer(Material.COOKED_BEEF,8,16000,"Prowiant"),offer(Material.TORCH,32,12000,"Pochodnie"));
        case WEDKARZ->List.of(offer(Material.FISHING_ROD,1,18000,"Wędka"),offer(Material.OAK_BOAT,1,12000,"Łódka"),offer(Material.CAMPFIRE,1,14000,"Ognisko"),offer(Material.BUCKET,1,6000,"Wiadro"),offer(Material.COOKED_SALMON,8,14000,"Wędzony prowiant"));
        default->throw new IllegalArgumentException("Ten NPC nie prowadzi sklepu z zapasami.");
    };long now=System.currentTimeMillis();return stock.stream().map(o->new Offer(o.material(),o.amount(),price(o,now),o.title())).toList();}
    /** One catalog, with a 20% convenience fee at an NPC; promotions are respected too. */
    public static long price(Offer offer,long now){
        var product=BuildingShopCatalog.product(offer.material().name());
        if(product==null)return offer.cents();
        long canonical=Math.multiplyExact(BuildingShopCatalog.price(product,now),(long)offer.amount());
        return Math.max(1,Math.addExact(Math.multiplyExact(canonical,120L),99)/100);
    }
    private java.util.function.BiConsumer<Player,NpcKind> returnToQuest=(p,k)->{};
    public void setReturnToQuest(java.util.function.BiConsumer<Player,NpcKind> action){returnToQuest=Objects.requireNonNull(action);}
    private java.util.function.BiPredicate<Player,NpcKind> localAccess=(p,k)->false;
    /** Must be backed by the authoritative placed-trophy service, not a player-provided location. */
    public void setLocalAccess(java.util.function.BiPredicate<Player,NpcKind> access){localAccess=Objects.requireNonNull(access);}
    private final pl.lokos.core.gui.GuiRejectionCooldown rejected=new pl.lokos.core.gui.GuiRejectionCooldown(2000);
    private final JavaPlugin plugin;private final EconomyManager economy;private final NpcService npcs;private final java.util.function.Predicate<Player> allowed;
    private final Set<UUID> busy=new HashSet<>();
    private static final class View implements InventoryHolder{
        final UUID owner,order=UUID.randomUUID();final NpcKind kind;final Map<Integer,Offer> offers=new HashMap<>();boolean used;Inventory inv;
        View(UUID owner,NpcKind kind){this.owner=owner;this.kind=kind;}public Inventory getInventory(){return inv;}
    }
    public TimberTrader(JavaPlugin plugin,EconomyManager economy,NpcService npcs,java.util.function.Predicate<Player> allowed){this.plugin=plugin;this.economy=economy;this.npcs=npcs;this.allowed=allowed;}
    private boolean access(Player p,NpcKind kind){
        return TimberTraderAccess.permitted(allowed.test(p),()->localAccess.test(p,kind),
                ()->npcs.list().stream().anyMatch(n->n.kind()==kind&&npcs.isSpawned(n.id())
                        &&n.worldId().equals(p.getWorld().getUID())&&new Location(p.getWorld(),n.x(),n.y(),n.z()).distanceSquared(p.getLocation())<=36));
    }
    private void reject(Player p,String reason,String message){
        if(rejected.allow(p.getUniqueId(),reason,System.currentTimeMillis()))Messages.info(p,message);
    }
    public boolean open(Player p){return open(p,NpcKind.TARTAK);}
    public boolean open(Player p,NpcKind kind){
        if(!access(p,kind)){reject(p,"access","Podejdź do zadaniodawcy lub trofeum swojej ekipy poza walką.");return true;}
        List<Offer> stock=offers(kind);var patron=QuestCatalog.Patron.parse(kind.id());
        View view=new View(p.getUniqueId(),kind);view.inv=Bukkit.createInventory(view,27,Colors.guiTitle(GuiTheme.title(patron==null?"Wędrowiec Tartaku":patron.title()+" • Zapasy")));ProfileGuiStyle.frame(view.inv);
        for(int i=0;i<stock.size();i++){Offer offer=stock.get(i);int slot=10+i;view.offers.put(slot,offer);view.inv.setItem(slot,GuiTheme.action(offer.material(),offer.title()+" ×"+offer.amount(),"Cena: "+EconomyManager.format(offer.cents())+" $ survivalowych","Kliknij, aby kupić. Przedmiot trafi do /odbierz."));}
        view.inv.setItem(22,patron==null?GuiTheme.button(Material.OAK_LOG,"Drwal • 50 zleceń","Zadania przyjmujesz u Drwala.","50/50: tytuł Mistrz Tartaku i własny efekt."):GuiTheme.action(Material.ARROW,"Wróć do zleceń",patron.title()+" • 50 zleceń i tytuł mistrza."));p.openInventory(view.inv);return true;
    }
    /** Player-facing balance feedback without leaking transactional/SQL errors. */
    public static String insufficientMessage(long price,long balance){
        return "Za mało pieniędzy! Brakuje "+EconomyManager.format(Math.max(0,price-balance))
                +" $ survivalowych.";
    }
    private static boolean insufficient(Throwable failure){
        for(Throwable current=failure;current!=null&&current.getCause()!=current;current=current.getCause())
            if(current instanceof EconomyManager.InsufficientFundsException)return true;
        return false;
    }
    @EventHandler(priority=EventPriority.HIGHEST)public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof View view))return;e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!view.owner.equals(p.getUniqueId())||e.getClick()!=ClickType.LEFT||e.getClickedInventory()!=view.inv||view.used
                ||e.getCursor()!=null&&!e.getCursor().getType().isAir())return;
        if(!access(p,view.kind)){reject(p,"access","Podejdź do zadaniodawcy lub trofeum swojej ekipy poza walką.");return;}
        if(e.getRawSlot()==22&&QuestCatalog.Patron.parse(view.kind.id())!=null){
            defer(p,view,()->returnToQuest.accept(p,view.kind));return;
        }
        Offer offer=view.offers.get(e.getRawSlot());if(offer==null||busy.contains(view.owner))return;
        if(price(offer,System.currentTimeMillis())!=offer.cents()){
            reject(p,"price","Cena zapasów właśnie się zmieniła. Sprawdź odświeżoną ofertę.");defer(p,view,()->open(p,view.kind));return;
        }
        // A common mistake is not having enough survival MONEY. Do not even
        // submit an SQL job for this deterministic rejection.
        long balance=economy.money(view.owner);
        if(balance<offer.cents()){
            reject(p,"funds",insufficientMessage(offer.cents(),balance));return;
        }
        if(!busy.add(view.owner))return;
        view.used=true;byte[] payload=new ItemStack(offer.material(),offer.amount()).serializeAsBytes();String receipt=view.order.toString();
        economy.timberPurchase(view.owner,p.getName(),offer.cents(),"timber:"+receipt,deliveryHook(view.owner,view.order,payload,System.currentTimeMillis())).whenComplete((result,error)->{if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{
            busy.remove(view.owner);if(Bukkit.getPlayer(view.owner)!=p)return;
            if(error!=null){
                view.used=false;
                if(insufficient(error)){
                    Messages.info(p,insufficientMessage(offer.cents(),economy.money(view.owner)));
                }else{
                    plugin.getLogger().log(java.util.logging.Level.WARNING,
                            "Zakup NPC nie został zatwierdzony ("+view.kind+"), gracz "+view.owner,error);
                    Messages.error(p,"Sklep jest chwilowo niedostępny. Spróbuj ponownie.");
                }
            }else if(result!=null&&result.changed()){
                Messages.success(p,"Zakup zapisany! Przedmiot czeka w /odbierz.");
                if(p.getOpenInventory().getTopInventory()==view.inv)open(p,view.kind);
            }else{
                Messages.info(p,"Zamówienie zostało już rozliczone. Sprawdź /odbierz.");
                if(p.getOpenInventory().getTopInventory()==view.inv)p.closeInventory();
            }
        });});
    }
    /** Inventory transitions run after the click transaction; ESC or a newer page cancels them. */
    private void defer(Player player,View from,Runnable action){
        from.used=true;
        Bukkit.getScheduler().runTask(plugin,()->{
            try{if(player.isOnline()&&Bukkit.getPlayer(player.getUniqueId())==player
                    &&player.getOpenInventory().getTopInventory()==from.inv&&access(player,from.kind))action.run();}
            finally{from.used=false;}
        });
    }
    public static pl.lokos.core.events.StateFile.SqlChangeHook<pl.lokos.core.economy.EconomyState> deliveryHook(UUID player,UUID order,byte[] bytes,long now){
        if(player==null||order==null||bytes==null||bytes.length==0||bytes.length>65536)throw new IllegalArgumentException("Niepoprawne zamówienie wędrowca.");
        byte[] payload=bytes.clone();return (c,old,next)->{
            try(var q=c.prepareStatement("INSERT INTO core_pass_deliveries(delivery_id,season_id,player_uuid,level_number,track,item_payload,created_at) VALUES(?,'timber',?,0,'TIMBER',?,?)")){q.setString(1,order.toString());q.setString(2,player.toString());q.setBytes(3,payload);q.setLong(4,now);q.executeUpdate();}
        };
    }
    @EventHandler(priority=EventPriority.HIGHEST)public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof View)e.setCancelled(true);}
    @EventHandler public void quit(org.bukkit.event.player.PlayerQuitEvent e){rejected.forget(e.getPlayer().getUniqueId());}
}
