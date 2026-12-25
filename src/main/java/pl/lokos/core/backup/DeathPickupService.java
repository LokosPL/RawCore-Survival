package pl.lokos.core.backup;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.events.StateFile;
import pl.lokos.core.helpers.ChatCard;
import pl.lokos.core.helpers.ClickCommands;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.helpers.ProfileGuiStyle;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * Private pickup at spawn for deaths without a head: /odbierz smierc. It only knows that a pickup is allowed; the
 * items are released by {@link DeathRemainsClaimService} under the SQL lease shared with /backup, so one death is
 * paid out once no matter how many places offer it. Server thread only.
 */
public final class DeathPickupService implements Listener, AutoCloseable {
    public static final String COMMAND="/odbierz smierc";
    private static final int MAX_RECENT=200;

    private final JavaPlugin plugin;
    private final StateFile<DeathPickupState> store;
    private final DeathRemainsClaimService claims;
    private final Predicate<Location> spawn;
    private final Predicate<UUID> authenticated;
    private final BukkitTask ticker;
    private DeathLootService loot;
    /** Not confirmed by SQL yet, so an outage never hides a pickup from the player. */
    private final Map<UUID,DeathPickupState.Pickup> unsaved=new HashMap<>();
    /** Finished here; a late write must not bring the pickup back. */
    private final Set<UUID> finished=new HashSet<>();
    private final Set<UUID> told=new HashSet<>();
    private final Map<UUID,DeathPickupState.Case> recent=new LinkedHashMap<>(){
        @Override protected boolean removeEldestEntry(Map.Entry<UUID,DeathPickupState.Case> eldest){return size()>MAX_RECENT;}
    };
    private int seconds;
    private boolean closed;

    private static final class View implements InventoryHolder {
        final UUID player;final Map<Integer,UUID> deaths=new HashMap<>();Inventory inventory;
        View(UUID player){this.player=player;}
        @Override public Inventory getInventory(){return inventory;}
    }

    public DeathPickupService(JavaPlugin plugin,Path folder,DatabaseExecutor database,DeathRemainsClaimService claims,
                              Predicate<Location> spawn,Predicate<UUID> authenticated) throws IOException {
        this.plugin=Objects.requireNonNull(plugin);this.claims=Objects.requireNonNull(claims);
        this.spawn=Objects.requireNonNull(spawn);this.authenticated=Objects.requireNonNull(authenticated);
        store=new StateFile<>(folder,"DeathPickup.json",DeathPickupState.class,DeathPickupState::new,DeathPickupState::validate,database);
        ticker=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,20L,20L);
    }
    public void setLoot(DeathLootService value){loot=value;}
    public boolean ready(){return !closed&&store.sqlAuthoritative();}
    private void main(Runnable work){if(!closed&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,work);}

    // ------------------------------------------------------------------ what is waiting
    public DeathPickupState.Pickup pickup(UUID death){
        if(finished.contains(death))return null;
        DeathPickupState.Pickup fresh=unsaved.get(death);
        return fresh!=null?fresh:store.get().pickup(death);
    }
    /** The owner may still collect it, so it must not go to the public chest yet. */
    public boolean holds(UUID death){
        var pickup=pickup(death);
        return pickup!=null&&pickup.active(System.currentTimeMillis());
    }
    public Map<UUID,DeathPickupState.Pickup> waiting(UUID player){
        Map<UUID,DeathPickupState.Pickup> all=new HashMap<>();
        store.get().entries().forEach((id,pickup)->all.put(UUID.fromString(id),pickup));
        all.putAll(unsaved);
        long now=System.currentTimeMillis();
        all.entrySet().removeIf(e->finished.contains(e.getKey())||!e.getValue().open(now)||!e.getValue().owner().equals(player.toString()));
        return all;
    }
    public int count(){
        long now=System.currentTimeMillis();
        Set<UUID> ids=new HashSet<>(unsaved.keySet());
        store.get().entries().forEach((id,pickup)->{if(pickup.active(now))ids.add(UUID.fromString(id));});
        ids.removeAll(finished);
        return ids.size();
    }
    /** {@code opensAt} in the future: a head may still appear, but after a restart the pickup opens by itself. */
    public void offer(UUID death,DeathPickupState.Pickup pickup){
        if(closed||finished.contains(death))return;
        unsaved.put(death,pickup);
        save(death,pickup);
        if(pickup.open(System.currentTimeMillis()))tell(death,pickup);
    }
    /** The head stood for a while, so its pickup was closed; now the head is gone and the items wait here after all. */
    void reopen(UUID death,DeathPickupState.Pickup pickup){
        if(closed)return;
        finished.remove(death);told.remove(death);
        offer(death,pickup);
    }
    private void save(UUID death,DeathPickupState.Pickup pickup){
        if(!store.sqlAuthoritative())return; // tried again by tick()
        store.updateCommitted(old->old.with(death,pickup)).whenComplete((ok,error)->main(()->{
            if(error!=null){plugin.getLogger().log(Level.WARNING,"Odbiór po śmierci "+death+" nie jest jeszcze zapisany, ponowię.",error);return;}
            unsaved.remove(death,pickup);
            if(finished.contains(death))drop(death);
        }));
    }
    /** The head appeared, the items were collected or the staff restored them. */
    public void withdraw(UUID death,String result){
        boolean known=pickup(death)!=null;
        finished.add(death);unsaved.remove(death);
        if(known)drop(death);
        result(death,result);
        for(Player online:Bukkit.getOnlinePlayers())
            if(online.getOpenInventory().getTopInventory().getHolder() instanceof View view&&view.deaths.containsValue(death))open(online);
    }
    private void drop(UUID death){
        store.updateCommitted(old->old.pickup(death)==null?old:old.with(death,null)).exceptionally(error->{
            // Harmless: the SQL lease of this death is already used, a stale entry cannot pay anything.
            plugin.getLogger().log(Level.WARNING,"Nie usunięto zakończonego odbioru "+death,error);return null;
        });
    }
    private void tick(){
        if(closed)return;
        long now=System.currentTimeMillis();
        for(Player player:Bukkit.getOnlinePlayers())if(!player.isDead())
            waiting(player.getUniqueId()).forEach(this::tell);
        if(++seconds%15!=0)return;
        unsaved.values().removeIf(p->!p.active(now));
        Map.copyOf(unsaved).forEach(this::save);
        if(store.sqlAuthoritative()&&store.get().entries().values().stream().anyMatch(p->!p.active(now))){
            for(var e:store.get().entries().entrySet())if(!e.getValue().active(now))
                result(UUID.fromString(e.getKey()),"czas minął, rzeczy idą do /smieci");
            store.updateCommitted(old->old.withoutExpired(System.currentTimeMillis())).exceptionally(error->null);
        }
        if(told.size()>2000)told.clear();
        if(finished.size()>2000)finished.clear();
    }

    // ------------------------------------------------------------------ player
    private void tell(UUID death,DeathPickupState.Pickup pickup){
        Player player=Bukkit.getPlayer(UUID.fromString(pickup.owner()));
        if(player==null||player.isDead()||!authenticated.test(player.getUniqueId())||!told.add(death))return;
        long minutes=Math.max(1,(pickup.expires()-System.currentTimeMillis())/60_000L);
        player.sendMessage(card(pickup.reason(),minutes,spawn.test(player.getLocation())).icon(player,"[prezent]").build());
    }
    /** {@code here}: the player already stands at spawn, so one click is enough. */
    static ChatCard card(DeathHeadReason reason,long minutes,boolean here){
        var card=ChatCard.titled("Twoje rzeczy są bezpieczne").accent(ChatCard.TIP).line(switch(reason){
            case BRAK_MIEJSCA->"Nie było tam miejsca na Twoją główkę.";
            case ZAMKNIETA->"Otchłań się zamknęła razem z Twoją główką.";
            case SWIAT->"Nie da się teraz wrócić w tamto miejsce.";
            default->"Nie udało się postawić Twojej główki.";
        });
        card.line("Czekają na spawnie jeszcze "+ChatCard.VALUE+minutes+" min"+ChatCard.TEXT+".").line("Nikt inny ich nie zabierze.");
        if(!here)card.button("Wróć na spawn","Przenosi na spawn: /spawn",ClickCommands.run("/spawn"));
        return card.button("Odbierz rzeczy",here?"Zrób miejsce w ekwipunku i kliknij: "+COMMAND:"Działa, gdy stoisz na spawnie: "+COMMAND,ClickCommands.run(COMMAND));
    }
    /** After a respawn, a login or a full /odbierz menu the player hears about it again. */
    private void remind(Player player,long delay){
        waiting(player.getUniqueId()).keySet().forEach(told::remove);
        Bukkit.getScheduler().runTaskLater(plugin,()->{if(!closed&&player.isOnline()&&!player.isDead())waiting(player.getUniqueId()).forEach(this::tell);},delay);
    }
    @EventHandler(priority=EventPriority.MONITOR) public void respawn(PlayerRespawnEvent event){remind(event.getPlayer(),30L);}
    @EventHandler(priority=EventPriority.MONITOR) public void join(PlayerJoinEvent event){remind(event.getPlayer(),100L);}
    @EventHandler public void quit(PlayerQuitEvent event){waiting(event.getPlayer().getUniqueId()).keySet().forEach(told::remove);}

    public void open(Player player){
        if(closed||!player.isOnline()||player.isDead()||!authenticated.test(player.getUniqueId()))return;
        var waiting=waiting(player.getUniqueId());
        if(waiting.isEmpty()){Messages.info(player,"Nic nie czeka na Ciebie po śmierci. Rzeczy zwykle leżą w główce w miejscu śmierci.");
            if(player.getOpenInventory().getTopInventory().getHolder() instanceof View)player.closeInventory();return;}
        if(!spawn.test(player.getLocation())){Messages.info(player,"Przedmioty po śmierci odbierzesz na spawnie. Wpisz /spawn, a potem "+COMMAND+".");return;}
        View view=new View(player.getUniqueId());
        view.inventory=Bukkit.createInventory(view,27,Colors.guiTitle(GuiTheme.title("ODBIÓR PO ŚMIERCI")));
        ProfileGuiStyle.fill(view.inventory);
        view.inventory.setItem(4,GuiTheme.button(Material.BOOK,"&#9CF2FFJak to działa?",
                "&#BBC8D7Po śmierci Twoje rzeczy trafiają do główki.","&#BBC8D7Tym razem nie dało się jej postawić,",
                "&#BBC8D7więc czekają tutaj. Widzisz je tylko Ty.","&#FFE47AMasz na to "+DeathRemainsWindow.PICKUP_MILLIS/60_000L+" minut od śmierci.",
                "&#FF727FPotem trafią do wspólnej skrzyni: /smieci."));
        int slot=10;
        long now=System.currentTimeMillis();
        for(var e:waiting.entrySet().stream().sorted(Comparator.comparingLong(e->e.getValue().occurredAt())).limit(7).toList()){
            var pickup=e.getValue();
            view.deaths.put(slot,e.getKey());
            view.inventory.setItem(slot++,GuiTheme.action(Material.CHEST,"&#89E5B0Twoje przedmioty",
                    "&#E8EEF6Śmierć: &#FFE47A"+Math.max(1,(now-pickup.occurredAt())/60_000L)+" min temu",
                    "&#E8EEF6Zostało: &#FFE47A"+Math.max(1,(pickup.expires()-now)/60_000L)+" min",
                    "&#BBC8D7Wszystko musi zmieścić się w ekwipunku.","&#70D6E8Kliknij, aby odebrać."));
        }
        view.inventory.setItem(22,GuiTheme.action(Material.BARRIER,"&#FF727FZamknij"));
        player.openInventory(view.inventory);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof View view))return;
        event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player player)||event.getClickedInventory()!=view.inventory
                ||!player.getUniqueId().equals(view.player)||event.isShiftClick()||!event.getClick().isLeftClick()&&!event.getClick().isRightClick())return;
        UUID death=view.deaths.get(event.getRawSlot());boolean close=event.getRawSlot()==22;
        main(()->{
            if(player.getOpenInventory().getTopInventory()!=view.inventory)return;
            if(close){player.closeInventory();return;}
            if(death!=null){player.closeInventory();claim(player,death);}
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void drag(InventoryDragEvent event){
        if(event.getView().getTopInventory().getHolder() instanceof View)event.setCancelled(true);
    }
    private void claim(Player player,UUID death){
        java.util.function.BooleanSupplier still=()->{
            var now=pickup(death);
            return now!=null&&now.owner().equals(player.getUniqueId().toString())&&now.open(System.currentTimeMillis())&&spawn.test(player.getLocation());
        };
        var pickup=pickup(death);
        if(pickup==null||!still.getAsBoolean()){Messages.error(player,"Ten odbiór już się skończył.");return;}
        java.util.function.Consumer<Boolean> done=ok->{if(ok)withdraw(death,"odebrane na spawnie");};
        if(pickup.escrowed())claims.claimAtSpawn(player,death,still,done);
        else if(loot!=null)claims.claimLoot(player,death,loot,still,done);
    }

    // ------------------------------------------------------------------ history for /glowkadiag
    /** Placed heads are remembered in memory only; every death without a head is also saved. */
    public void note(UUID death,DeathPickupState.Case value){
        recent.put(death,value);
        if(value.reason()!=DeathHeadReason.GLOWKA&&store.sqlAuthoritative())
            store.updateCommitted(old->old.noted(death,value)).exceptionally(error->null);
    }
    private void result(UUID death,String result){
        if(result==null)return;
        var old=recent.getOrDefault(death,store.get().cases().get(death.toString()));
        if(old!=null&&!result.equals(old.result()))note(death,old.with(result));
    }
    public Map<UUID,DeathPickupState.Case> cases(){
        Map<UUID,DeathPickupState.Case> all=new HashMap<>();
        store.get().cases().forEach((id,value)->all.put(UUID.fromString(id),value));
        all.putAll(recent);
        return all;
    }

    @Override public void close(){
        if(closed)return;
        closed=true;ticker.cancel();
        for(Player online:Bukkit.getOnlinePlayers())if(online.getOpenInventory().getTopInventory().getHolder() instanceof View)online.closeInventory();
        store.close();
    }
}
