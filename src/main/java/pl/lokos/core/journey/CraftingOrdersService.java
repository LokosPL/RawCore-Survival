package pl.lokos.core.journey;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.combat.CombatManager;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.helpers.*;
import pl.lokos.core.security.GuiInteractionPolicy;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.*;

/** Public procurement board; personal relic trials cannot be purchased. */
public final class CraftingOrdersService implements Listener,AutoCloseable {
    private final JavaPlugin plugin;private final CraftingOrdersRepository repository;private final EconomyManager economy;
    private final SurvivalProgressService journey;private final CombatManager combat;private final Predicate<UUID> blocked;private final BooleanSupplier ready;
    private final Set<UUID> busyPlayers=new HashSet<>(),busyOrders=new HashSet<>(),recovering=new HashSet<>();private boolean closed,scanning;private long seconds;
    private static final NamespacedKey PRODUCT=new NamespacedKey("core","journey_product_id"),RECEIPT=new NamespacedKey("core","journey_order_receipt"),UNCERTAIN=new NamespacedKey("core","journey_order_uncertain");
    /** Two rows of products to order, two rows of open offers: an offer must never share a slot with a product. */
    private static final int[] PRODUCTS={10,11,12,13,14,15,16,19,20,21,22,23,24,25};
    private static final int[] SLOTS={28,29,30,31,32,33,34,37,38,39,40,41,42,43};
    private static final List<WorkshopRecipes.Recipe> RECIPES=WorkshopRecipes.ALL.stream().filter(r->!r.output().startsWith("relic:")&&!WorkshopRecipes.dragon(r.id())).toList();
    private static final class Menu implements InventoryHolder{
        final UUID owner;final boolean mine;final int page;final Map<Integer,CraftingOrdersRepository.Order> orders=new HashMap<>();Inventory inventory;
        Menu(UUID owner,boolean mine,int page){this.owner=owner;this.mine=mine;this.page=page;}public Inventory getInventory(){return inventory;}
    }
    public CraftingOrdersService(JavaPlugin plugin,DatabaseExecutor db,EconomyManager economy,SurvivalProgressService journey,CombatManager combat,Predicate<UUID> blocked,BooleanSupplier ready){
        this.plugin=plugin;this.repository=new CraftingOrdersRepository(db);this.economy=economy;this.journey=journey;this.combat=combat;this.blocked=blocked;this.ready=ready;
    }
    public CompletableFuture<Void> ready(){return repository.ready();}
    private boolean allowed(Player p){return !closed&&ready.getAsBoolean()&&p.isOnline()&&!blocked.test(p.getUniqueId());}
    private boolean calm(Player p){return allowed(p)&&!p.isDead()&&pl.lokos.core.security.GameplayAccess.allModes(p)&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis());}
    private void main(Runnable r){if(!closed&&plugin.isEnabled())try{Bukkit.getScheduler().runTask(plugin,()->{if(!closed)r.run();});}catch(org.bukkit.plugin.IllegalPluginAccessException ignored){}}
    public void tick(){
        if(closed||!ready.getAsBoolean()||++seconds%15!=0)return;
        if(!scanning){scanning=true;repository.due(null,System.currentTimeMillis()).whenComplete((rows,error)->main(()->{
            scanning=false;if(error!=null){plugin.getLogger().warning("Nie wczytano rozliczeń zamówień: "+error);return;}
            for(var order:rows)settle(order);
        }));}
        for(Player p:Bukkit.getOnlinePlayers()){
            UUID id=p.getUniqueId();if(!calm(p)||busyPlayers.contains(id)||!recovering.add(id))continue;
            repository.due(id,System.currentTimeMillis()).whenComplete((rows,error)->main(()->{
                recovering.remove(id);if(error!=null||!calm(p)||busyPlayers.contains(id))return;
                for(var order:rows){
                    String target=WorkshopRecoveryPolicy.state(order.id().toString(),p.getPersistentDataContainer().get(RECEIPT,PersistentDataType.STRING),p.getPersistentDataContainer().get(UNCERTAIN,PersistentDataType.STRING));
                    if(!busyOrders.add(order.id()))continue;
                    repository.acknowledge(order.id(),id,target,System.currentTimeMillis()).whenComplete((v,e)->main(()->{busyOrders.remove(order.id());
                        if(e==null&&target.equals("REVIEW"))Messages.error(p,"Tę dostawę musi sprawdzić administracja. Napisz /helpop.");
                    }));
                }
            }));
        }
    }
    private void settle(CraftingOrdersRepository.Order order){
        if(!busyOrders.add(order.id()))return;
        boolean refund=order.state().equals("REFUND_DUE");UUID recipient=refund?order.buyer():UUID.fromString(order.seller());
        String name=refund?order.buyerName():order.sellerName();long amount=refund?order.price():CraftingOrdersRepository.payout(order.price());
        economy.journeyTransaction(recipient,name,amount,"journey:order:"+order.id(),refund?repository.cancel(order.id(),recipient,true):repository.settle(order.id(),recipient))
                .whenComplete((result,error)->main(()->{
                    busyOrders.remove(order.id());if(error!=null){plugin.getLogger().warning("Zamówienie czeka na rozliczenie "+order.id()+": "+error);return;}
                    Player p=Bukkit.getPlayer(recipient);if(p!=null&&allowed(p)&&result.changed())Messages.success(p,refund?"Zamówienie wygasło. Zwrócono "+EconomyManager.format(amount)+" $.":"Wyrób dostarczony: +"+EconomyManager.format(amount)+" $. Zamawiający odbierze wyrób przez /odbierz.");
                }));
    }
    private void create(Player p,String recipe){
        UUID player=p.getUniqueId();if(!calm(p)||!busyPlayers.add(player))return;UUID order=UUID.randomUUID();long price=CraftingOrdersRepository.price(recipe);
        economy.journeyTransaction(player,p.getName(),-price,"journey:order:create:"+order,repository.create(order,player,p.getName(),recipe,System.currentTimeMillis()))
                .whenComplete((result,error)->main(()->{busyPlayers.remove(player);if(!allowed(p))return;
                    if(error==null)Messages.success(p,"Zlecono: "+WorkshopRecipes.get(recipe).title()+". Zarezerwowano "+EconomyManager.format(price)+" $. Oferta ważna 48 godzin.");
                    else Messages.error(p,"Nie złożono zamówienia. Sprawdź pieniądze. Możesz mieć 3 zamówienia naraz.");
                }));
    }
    private void cancel(Player p,CraftingOrdersRepository.Order o){
        if(!calm(p)||!o.buyer().equals(p.getUniqueId())||!o.state().equals("OPEN")||!busyOrders.add(o.id()))return;
        economy.journeyTransaction(o.buyer(),p.getName(),o.price(),"journey:order:"+o.id(),repository.cancel(o.id(),o.buyer(),false)).whenComplete((v,error)->main(()->{
            busyOrders.remove(o.id());if(allowed(p)){if(error==null)Messages.success(p,"Anulowano zamówienie. Pełna kwota wróciła na konto.");else Messages.error(p,"Ktoś już zajął się tym zamówieniem. Odśwież listę.");}
        }));
    }
    private void deliver(Player p,CraftingOrdersRepository.Order order){
        UUID seller=p.getUniqueId();if(!calm(p)||!busyPlayers.add(seller))return;
        ItemStack held=p.getInventory().getItemInMainHand().clone();String raw=held.hasItemMeta()?held.getItemMeta().getPersistentDataContainer().get(PRODUCT,PersistentDataType.STRING):null;
        UUID product;try{product=UUID.fromString(raw);}catch(RuntimeException invalid){busyPlayers.remove(seller);Messages.error(p,"Weź do ręki nowy wyrób z warsztatu /dzialka → Technologie i rozwój.");return;}
        int slot=p.getInventory().getHeldItemSlot();
        repository.product(product).whenComplete((made,error)->main(()->{
            if(error!=null||!calm(p)){busyPlayers.remove(seller);if(allowed(p))Messages.error(p,"To nie jest wyrób z warsztatu działki.");return;}
            if(!made.recipe().equals(order.recipe())||!held.isSimilar(ItemStack.deserializeBytes(made.payload()))){busyPlayers.remove(seller);Messages.error(p,"Ten wyrób nie pasuje. Musi być nowy, nieużywany i bez zmienionej nazwy.");return;}
            ItemStack[] before=Arrays.stream(p.getInventory().getStorageContents()).map(i->i==null?null:i.clone()).toArray(ItemStack[]::new);
            if(!Objects.equals(before[slot],held)){busyPlayers.remove(seller);return;}
            repository.prepare(order.id(),seller,p.getName(),made,System.currentTimeMillis()).whenComplete((v,prepError)->main(()->{
                if(prepError!=null){busyPlayers.remove(seller);if(allowed(p))Messages.error(p,"Nie przyjęto wyrobu. To zamówienie jest już zajęte.");return;}
                if(!calm(p)||!Arrays.equals(before,p.getInventory().getStorageContents())){
                    repository.acknowledge(order.id(),seller,"CANCELLED",System.currentTimeMillis()).whenComplete((x,e)->main(()->busyPlayers.remove(seller)));return;
                }
                try{
                    ItemStack remaining=held.clone();remaining.setAmount(held.getAmount()-1);p.getInventory().setItem(slot,remaining.getAmount()==0?null:remaining);
                    p.getPersistentDataContainer().set(RECEIPT,PersistentDataType.STRING,order.id().toString());p.getPersistentDataContainer().remove(UNCERTAIN);p.saveData();
                }catch(RuntimeException failure){
                    p.getPersistentDataContainer().set(UNCERTAIN,PersistentDataType.STRING,order.id().toString());try{p.saveData();}catch(RuntimeException saveFailure){pl.lokos.core.diagnostics.ErrorReport.report(CraftingOrdersService.class,"zapis danych gracza po zleceniu",saveFailure);}
                    repository.acknowledge(order.id(),seller,"REVIEW",System.currentTimeMillis()).whenComplete((x,e)->main(()->busyPlayers.remove(seller)));
                    plugin.getLogger().severe("Niepewny zapis dostawy "+order.id()+": "+failure);return;
                }
                repository.acknowledge(order.id(),seller,"INPUTS",System.currentTimeMillis()).whenComplete((x,ackError)->main(()->{
                    busyPlayers.remove(seller);if(allowed(p))Messages.info(p,"Wyrób przyjęty. Pieniądze dostaniesz w ciągu około 15 sekund.");
                }));
            }));
        }));
    }
    private static String displayState(String state){return switch(state){
        case "OPEN"->"oferta otwarta";case "PREPARED"->"przygotowanie dostawy";case "INPUTS"->"rozliczanie dostawy";
        case "REVIEW"->"sprawdza administracja";case "DONE"->"zakończone";case "REFUND_DUE"->"czeka na zwrot";case "REFUNDED"->"wpłata zwrócona";default->"w toku";
    };}
    private ActionConfirmation confirmations;
    public void setConfirmations(ActionConfirmation value){confirmations=Objects.requireNonNull(value);}
    private void confirm(Player p,String title,String cost,String result,Runnable action,Runnable back){
        if(confirmations==null){Messages.info(p,"Panel potwierdzenia jest jeszcze niedostępny.");return;}
        confirmations.open(p,title,cost,result,()->calm(p),action,back);
    }
    public void open(Player p){open(p,false,0);}
    private void open(Player p,boolean mine,int page){
        if(!calm(p))return;int selected=Math.max(0,Math.min(10000,page));
        Inventory previous=p.getOpenInventory().getTopInventory();
        repository.list(p.getUniqueId(),mine,selected*SLOTS.length,System.currentTimeMillis()).whenComplete((rows,error)->main(()->{
            if(!calm(p)||p.getOpenInventory().getTopInventory()!=previous)return;if(error!=null){Messages.error(p,"Nie udało się wczytać zamówień. Spróbuj za chwilę.");return;}
            Menu m=new Menu(p.getUniqueId(),mine,selected);Inventory inv=Bukkit.createInventory(m,54,Colors.guiTitle(GuiTheme.title(mine?"MOJE ZAMÓWIENIA":"ZAMÓWIENIA RZEMIEŚLNICZE")));m.inventory=inv;ProfileGuiStyle.fill(inv);
            inv.setItem(4,GuiTheme.button(Material.WRITABLE_BOOK,"&#70D6E8Jak to działa?","&#BBC8D7Zamów wyrób z warsztatu albo zrób go dla kogoś.","&#BBC8D7Wykonawca dostaje 95% ceny. 5% to prowizja.","&#BBC8D7Płacisz od razu. Nikt nie zrobi w 48 godzin? Dostaniesz zwrot.","&#BBC8D7Możesz mieć 3 zamówienia naraz."));
            for(int i=0;i<Math.min(PRODUCTS.length,RECIPES.size());i++){var recipe=RECIPES.get(i);inv.setItem(PRODUCTS[i],GuiTheme.button(Material.CRAFTING_TABLE,"&#FFE47AZamów: "+recipe.title(),"&#BBC8D7Zapłacisz "+EconomyManager.format(CraftingOrdersRepository.price(recipe.id()))+" $.","&#BBC8D7Kliknij: sprawdź koszt i potwierdź zamówienie."));}
            for(int i=0;i<Math.min(SLOTS.length,rows.size());i++){
                var o=rows.get(i);boolean own=o.buyer().equals(p.getUniqueId());int slot=SLOTS[i];m.orders.put(slot,o);
                inv.setItem(slot,GuiTheme.button(Material.PAPER,"&#70D6E8"+WorkshopRecipes.get(o.recipe()).title(),"&#BBC8D7Zamawiający: "+o.buyerName(),"&#BBC8D7Cena: "+EconomyManager.format(o.price())+" $ • "+displayState(o.state()),
                        own?"&#FFE47AKliknij, aby anulować i odzyskać pieniądze.":"&#FFE47AWeź gotowy wyrób do ręki i kliknij, aby oddać.","&#BBC8D7Wypłata: "+EconomyManager.format(CraftingOrdersRepository.payout(o.price()))+" $."));
            }
            SystemPanels.explain(inv,"orders",mine?"Sprawdź stan swoich zamówień. Niewykonana oferta wygasa po 48 godzinach.":"Chcesz zarobić? Wybierz cudzą ofertę poniżej. Chcesz kupić? Wybierz wyrób u góry.");
            inv.setItem(45,GuiTheme.action(Material.CHEST,"&#70D6E8"+(mine?"Pokaż otwarte oferty":"Moje zamówienia")));inv.setItem(46,GuiTheme.action(Material.COMPASS,"&#70D6E8Rozwój działki"));
            if(selected>0)inv.setItem(48,GuiTheme.action(Material.ARROW,"&#FFE47APoprzednia strona"));inv.setItem(49,GuiTheme.action(Material.BARRIER,"&#FF737FZamknij"));
            if(rows.size()>SLOTS.length)inv.setItem(50,GuiTheme.action(Material.ARROW,"&#FFE47ANastępna strona"));inv.setItem(53,GuiTheme.action(Material.CLOCK,"&#70D6E8Odśwież"));p.openInventory(inv);
        }));
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!p.getUniqueId().equals(m.owner)||!calm(p)||!GuiInteractionPolicy.action(e.getRawSlot(),54,e.getClick(),e.getCursor().getType().isAir()))return;
        int slot=e.getRawSlot();boolean next=e.getCurrentItem()!=null&&e.getCurrentItem().getType()==Material.ARROW;
        main(()->{if(calm(p)&&p.getOpenInventory().getTopInventory()==m.inventory)activate(p,m,slot,next);});
    }
    private void activate(Player p,Menu m,int slot,boolean next){
        if(slot==49){p.closeInventory();return;}if(slot==45){open(p,!m.mine,0);return;}if(slot==46){journey.open(p);return;}
        if(slot==48&&m.page>0){open(p,m.mine,m.page-1);return;}if(slot==50&&next){open(p,m.mine,m.page+1);return;}if(slot==53){open(p,m.mine,m.page);return;}
        int product=Arrays.binarySearch(PRODUCTS,slot);
        if(product>=0&&product<RECIPES.size()){var r=RECIPES.get(product);confirm(p,"Zamów: "+r.title(),EconomyManager.format(CraftingOrdersRepository.price(r.id()))+" $ zapłacisz teraz. Czekasz najwyżej 48 godzin.","Wyrób trafi do /odbierz. Nikt nie zrobi? Dostaniesz zwrot.",()->create(p,r.id()),()->open(p,m.mine,m.page));return;}
        var o=m.orders.get(slot);if(o!=null){
            if(o.buyer().equals(p.getUniqueId()))confirm(p,"Anuluj swoje zamówienie","Rezygnujesz z otrzymania wyrobu.","Pieniądze wrócą, jeśli nikt jeszcze nie oddał wyrobu.",()->cancel(p,o),()->open(p,m.mine,m.page));
            else if(o.state().equals("OPEN"))confirm(p,"Dostarcz: "+WorkshopRecipes.get(o.recipe()).title(),"Oddajesz jeden wyrób z ręki.","95% ceny oferty. Wyrób dostanie zamawiający.",()->deliver(p,o),()->open(p,m.mine,m.page));
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
    public void close(){closed=true;busyPlayers.clear();busyOrders.clear();recovering.clear();}
}
