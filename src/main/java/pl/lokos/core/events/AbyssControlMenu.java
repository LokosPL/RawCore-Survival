package pl.lokos.core.events;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.abyss.AbyssDragonElement;
import pl.lokos.core.abyss.AbyssManager;
import pl.lokos.core.abyss.NetherScheduleService;
import pl.lokos.core.abyss.NetherStatusText;
import pl.lokos.core.gui.GuiSoundService;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.helpers.ProfileGuiStyle;
import pl.lokos.core.security.GuiInteractionPolicy;

/** Staff window next to the events: open the Abyss for some time, close it, go back to the plan, or open the End for one dragon. */
public final class AbyssControlMenu implements Listener,AutoCloseable {
    private static final String HEAD="&#FFB366",TEXT="&#E8EEF6",VALUE="&#FFE47A",MUTED="&#BBC8D7",GOOD="&#89E5B0",BAD="&#FF727F";
    private static final int STATUS=4,BACK=40;
    /** Openings offered by the window and by /event wlacz otchlan. */
    record Opening(int slot,int minutes,String label){}
    static final java.util.List<Opening> OPENINGS=java.util.List.of(new Opening(10,30,"30 minut"),new Opening(11,60,"1 godzinę"),
            new Opening(12,120,"2 godziny"),new Opening(13,240,"4 godziny"));
    private static final int ENDLESS=14,CLOSE=15,PLAN=16,VISIT=34;
    static final int[] DRAGONS={28,29,30,31,32,33};
    private static final class Holder implements InventoryHolder{
        final UUID viewer;final Map<Integer,Consumer<Player>> actions=new HashMap<>();
        Inventory inventory;int confirming=-1;long confirmUntil;
        Holder(UUID viewer){this.viewer=viewer;}
        @Override public Inventory getInventory(){return inventory;}
    }
    private final JavaPlugin plugin;
    private final AbyssManager abyss;
    private final Predicate<Player> staff;
    private final Consumer<Player> back;
    private final org.bukkit.scheduler.BukkitTask refresh;

    public AbyssControlMenu(JavaPlugin plugin,AbyssManager abyss,Predicate<Player> staff,Consumer<Player> back){
        this.plugin=plugin;this.abyss=Objects.requireNonNull(abyss);this.staff=staff;this.back=back;
        refresh=Bukkit.getScheduler().runTaskTimer(plugin,()->{
            for(Player player:Bukkit.getOnlinePlayers())
                if(player.getOpenInventory().getTopInventory().getHolder() instanceof Holder holder)render(holder);
        },20L,20L);
    }
    public void open(Player player){
        if(!staff.test(player)){Messages.unknown(player);return;}
        if(abyss.netherAdmission()==null){Messages.error(player,"Otchłań nie jest jeszcze gotowa. Spróbuj za chwilę.");return;}
        Holder holder=new Holder(player.getUniqueId());
        holder.inventory=Bukkit.createInventory(holder,45,Colors.guiTitle(GuiTheme.title("OTCHŁAŃ • STEROWANIE")));
        ProfileGuiStyle.fill(holder.inventory);
        render(holder);
        GuiSoundService.play(player,GuiSoundService.Cue.OPEN);
        player.openInventory(holder.inventory);
    }
    private static Material icon(AbyssDragonElement element){
        return switch(element){
            case FLAME->Material.BLAZE_POWDER;case PLAGUE->Material.SPIDER_EYE;case FROST->Material.SNOWBALL;
            case STORM->Material.LIGHTNING_ROD;case VOID->Material.ENDER_PEARL;case SOUL->Material.SOUL_LANTERN;
        };
    }
    private void render(Holder holder){
        var gate=abyss.netherAdmission();
        if(gate==null)return;
        Inventory inv=holder.inventory;Instant now=Instant.now();var view=gate.view(now);var clock=view.clock();
        boolean open=view.cause()==pl.lokos.core.abyss.NetherAvailability.Cause.OPEN;
        if(holder.confirming>=0&&System.currentTimeMillis()>holder.confirmUntil)holder.confirming=-1;
        holder.actions.clear();
        String how=clock.mode()==NetherScheduleService.Mode.AUTO?"według planu":open?"otwarta przez administrację":"zamknięta przez administrację";
        inv.setItem(STATUS,GuiTheme.button(Material.CRYING_OBSIDIAN,HEAD+"Otchłań: "+(open?GOOD+"otwarta":BAD+NetherStatusText.state(view.cause()).toLowerCase(java.util.Locale.ROOT)),
                TEXT+"Teraz: "+VALUE+how,
                TEXT+NetherStatusText.boundary(view.cause(),clock,now),
                " ",
                MUTED+"Gracze dostają wiadomość i dźwięk, gdy ją otworzysz albo zamkniesz."));
        for(Opening option:OPENINGS){
            inv.setItem(option.slot(),GuiTheme.action(Material.CLOCK,GOOD+"Otwórz na "+option.label(),
                    TEXT+"Potem Otchłań sama wróci do planu.",
                    option.minutes()<=45?MUTED+"Za krótko na Smoka: rytuał potrzebuje ponad 45 minut.":MUTED+"Wystarczy na budowle, rytuał i Smoka."));
            holder.actions.put(option.slot(),player->gate.acknowledge(player,gate.openFor(Duration.ofMinutes(option.minutes()))));
        }
        inv.setItem(ENDLESS,GuiTheme.action(Material.LIME_DYE,GOOD+"Otwórz do odwołania",
                TEXT+"Nie zamknie się sama.",MUTED+"Pamiętaj, aby potem wrócić do planu."));
        holder.actions.put(ENDLESS,player->gate.acknowledge(player,gate.mode(NetherScheduleService.Mode.OPEN)));
        confirmed(holder,CLOSE,Material.RED_DYE,BAD+"Zamknij teraz",player->gate.acknowledge(player,gate.closeNow()),
                TEXT+"Gracze z Netheru wrócą na spawn.",MUTED+"Następne otwarcie będzie już według planu.");
        inv.setItem(PLAN,GuiTheme.action(Material.WRITABLE_BOOK,HEAD+"Wróć do planu",
                TEXT+"Otchłań otwiera się i zamyka o stałych godzinach.",MUTED+"Godziny zmienisz: /otchlan harmonogram ustaw."));
        holder.actions.put(PLAN,player->gate.acknowledge(player,gate.mode(NetherScheduleService.Mode.AUTO)));
        int index=0;
        for(var element:AbyssDragonElement.values())
            confirmed(holder,DRAGONS[index++],icon(element),element.color()+"Wrota Endu: "+element.title(),player->abyss.openByStaff(player,element),
                    TEXT+"Otwiera End od razu, bez rytuału.",TEXT+"Smok budzi się 15 sekund po wejściu pierwszego gracza.",MUTED+"Nagrody są takie jak zawsze.");
        inv.setItem(VISIT,GuiTheme.action(Material.ENDER_EYE,HEAD+"Obejrzyj End",TEXT+"Przenosi Cię na wyspę Smoka. Administracja nie walczy i nie dostaje nagród."));
        holder.actions.put(VISIT,abyss::preview);
        inv.setItem(BACK,GuiTheme.action(Material.ARROW,HEAD+"Wydarzenia",MUTED+"Wróć do kalendarza."));
        holder.actions.put(BACK,back);
    }
    /** Two clicks: the second one within five seconds. */
    private void confirmed(Holder holder,int slot,Material icon,String name,Consumer<Player> action,String... lines){
        boolean asked=holder.confirming==slot;
        var all=new java.util.ArrayList<>(java.util.List.of(lines));
        if(asked){all.add(" ");all.add(VALUE+"Na pewno? Kliknij jeszcze raz.");}
        holder.inventory.setItem(slot,GuiTheme.action(icon,name,all.toArray(String[]::new)));
        holder.actions.put(slot,player->{
            if(holder.confirming==slot){holder.confirming=-1;action.accept(player);return;}
            holder.confirming=slot;holder.confirmUntil=System.currentTimeMillis()+5_000L;render(holder);
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Holder holder))return;
        event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player player)||!holder.viewer.equals(player.getUniqueId())||event.getClickedInventory()!=holder.inventory
                ||!GuiInteractionPolicy.action(event.getRawSlot(),holder.inventory.getSize(),event.getClick(),
                event.getCursor()==null||event.getCursor().getType().isAir()))return;
        int slot=event.getRawSlot();
        Bukkit.getScheduler().runTask(plugin,()->{
            if(!player.isOnline()||player.getOpenInventory().getTopInventory()!=holder.inventory)return;
            if(!staff.test(player)){player.closeInventory();Messages.unknown(player);return;}
            Consumer<Player> action=holder.actions.get(slot);
            if(action==null)return;
            GuiSoundService.play(player,GuiSoundService.Cue.NAVIGATE);
            action.accept(player);
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event){
        if(event.getView().getTopInventory().getHolder() instanceof Holder)event.setCancelled(true);
    }
    @Override public void close(){refresh.cancel();}
}
