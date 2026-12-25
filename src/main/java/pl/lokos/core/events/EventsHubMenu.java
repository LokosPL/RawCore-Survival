package pl.lokos.core.events;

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
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.gui.GuiSoundService;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.ProfileGuiStyle;
import pl.lokos.core.security.GuiInteractionPolicy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Full committed month, paged by week; three short information cards for every day. */
public final class EventsHubMenu implements Listener, AutoCloseable {
    private static final int CURRENT=4, NOW=40, CLOSE=53;
    private static final int PREV_MONTH=45, PREV_WEEK=46, TODAY=49, NEXT_WEEK=50, NEXT_MONTH=51, ABYSS=52;
    private static final int[] DAYS={10,11,12,13,14,15,16};
    private static final int[] NIGHTS={19,20,21,22,23,24,25};
    private static final int[] WORLDS={28,29,30,31,32,33,34};
    private static final Locale PL=Locale.forLanguageTag("pl-PL");
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("dd.MM",PL);
    private static final String HEAD="&#FFB366", TEXT="&#E8EEF6", VALUE="&#FFE47A", MUTED="&#8D99A8";

    private static final class Holder implements InventoryHolder {
        final UUID viewer;
        final Map<Integer,Consumer<Player>> actions=new HashMap<>();
        Inventory inventory;
        YearMonth month;
        int page;
        boolean followCurrentMonth=true,staff;
        long renderedBucket=-1,revision;
        Holder(UUID viewer,LocalDate today){
            this.viewer=viewer;month=YearMonth.from(today);page=EventMonthWeeks.page(month,today);
        }
        @Override public Inventory getInventory(){return inventory;}
    }

    private final JavaPlugin plugin;
    private final EventManager events;
    private final WeeklyCycleService cycle;
    private final BukkitTask refresh;
    private java.util.function.Supplier<List<String>> bankNow=List::of;
    private java.util.function.Function<LocalDate,List<String>> bankDay=day->List.of();

    public EventsHubMenu(JavaPlugin plugin,EventManager events,WeeklyCycleService cycle){
        this.plugin=plugin;this.events=events;this.cycle=cycle;
        refresh=Bukkit.getScheduler().runTaskTimer(plugin,this::refreshViews,20L,20L);
    }

    /** The scheduled top-ups of the server bank appear in the calendar next to the other events. */
    public void setBank(java.util.function.Supplier<List<String>> now,java.util.function.Function<LocalDate,List<String>> day){
        bankNow=now==null?List::of:now;bankDay=day==null?d->List.of():day;
    }

    private java.util.function.Predicate<Player> staff=player->false;
    /** Who may start events: they also get the button that opens the Abyss. */
    public void setStaff(java.util.function.Predicate<Player> allowed){staff=java.util.Objects.requireNonNull(allowed);}

    /** Compatibility with startup wiring; the calendar never executes a market shortcut. */
    public void setDemand(Consumer<Player> opener){}

    public void open(Player player){
        LocalDate today=LocalDate.now(SeasonCalendar.ZONE);
        Holder holder=new Holder(player.getUniqueId(),today);
        holder.inventory=Bukkit.createInventory(holder,54,Colors.guiTitle(
                pl.lokos.core.helpers.UiTextFormatter.inventoryTitle(HEAD+"&lWYDARZENIA")));
        ProfileGuiStyle.fill(holder.inventory);
        holder.staff=staff.test(player);
        publish(holder.month);
        render(holder,System.currentTimeMillis());
        GuiSoundService.play(player,GuiSoundService.Cue.OPEN);
        player.openInventory(holder.inventory);
    }

    private void publish(YearMonth month){
        YearMonth current=YearMonth.now(SeasonCalendar.ZONE);
        if(month.isBefore(current)||month.isAfter(current.plusMonths(1)))return;
        events.publishMonth(month).exceptionally(error->{
            plugin.getLogger().warning("Nie opublikowano miesiaca wydarzen "+month+": "+error.getClass().getSimpleName());
            return null;
        });
    }

    private void render(Holder holder,long now){
        Inventory inv=holder.inventory;
        LocalDate today=Instant.ofEpochMilli(now).atZone(SeasonCalendar.ZONE).toLocalDate();
        YearMonth current=YearMonth.from(today);
        holder.page=Math.clamp(holder.page,0,EventMonthWeeks.pages(holder.month)-1);
        holder.actions.clear();holder.revision++;holder.renderedBucket=now/5_000L;
        String month=holder.month.getMonth().getDisplayName(TextStyle.FULL_STANDALONE,PL);
        month=Character.toUpperCase(month.charAt(0))+month.substring(1);
        inv.setItem(0,GuiTheme.button(Material.WRITABLE_BOOK,HEAD+"&l"+month+" "+holder.month.getYear(),
                TEXT+"Tydzień "+VALUE+(holder.page+1)+TEXT+"/"+VALUE+EventMonthWeeks.pages(holder.month),
                TEXT+"Rząd I: eventy dzienne i sezon.",
                TEXT+"Rząd II: nocne zlecenia NPC.",
                TEXT+"Rząd III: Nether i rytm tygodnia.",
                MUTED+"Każdy dzień ma komplet opisów na kartach."));
        var currentLines=new ArrayList<>(events.currentProgramme(now));
        currentLines.addAll(bankNow.get());
        inv.setItem(CURRENT,GuiTheme.button(Material.CLOCK,HEAD+"&lTERAZ NA RAWCRAFT",
                currentLines.toArray(String[]::new)));
        inv.setItem(8,GuiTheme.action(Material.BOOK,HEAD+"Aktywności świata",
                TEXT+"Kampania, kontrakty, projekty osad i warsztat."));
        holder.actions.put(8,events::openWorldActivities);
        for(int column=0;column<7;column++){
            LocalDate day=EventMonthWeeks.week(holder.month,holder.page).get(column);
            if(!YearMonth.from(day).equals(holder.month)){
                for(int slot:List.of(DAYS[column],NIGHTS[column],WORLDS[column]))
                    inv.setItem(slot,GuiTheme.button(Material.GRAY_STAINED_GLASS_PANE,MUTED+day.format(DATE),
                            MUTED+"Ten dzień należy do sąsiedniego miesiąca."));
                continue;
            }
            boolean isToday=day.equals(today);
            String name=day.getDayOfWeek().getDisplayName(TextStyle.FULL,PL);
            name=Character.toUpperCase(name.charAt(0))+name.substring(1);
            String label=name+" "+day.format(DATE)+(isToday?" • dziś":"");
            var cards=events.dayCards(day);
            infoCard(inv,DAYS[column],Material.FIREWORK_STAR,HEAD+label+" • Eventy",cards.daily(),isToday);
            infoCard(inv,NIGHTS[column],Material.CLOCK,HEAD+label+" • Nocne zlecenia",cards.night(),isToday);
            var world=new ArrayList<>(cards.world());
            var beat=WeeklyCycle.of(day.getDayOfWeek());
            if(beat!=null){
                world.add(" ");world.add(HEAD+"&l"+beat.title);
                for(String line:cycle.details(beat,day.atTime(12,0).atZone(SeasonCalendar.ZONE).toInstant().toEpochMilli()))
                    world.add(line.replaceAll("&#[0-9a-fA-F]{6}",TEXT));
            }
            var bank=bankDay.apply(day);
            if(!bank.isEmpty()){
                world.add(" ");
                world.addAll(bank);
            }
            var marketDay=pl.lokos.core.market.MarketDemandNotices.day(day);
            if(!marketDay.isEmpty()){
                world.add(" ");
                for(String line:marketDay)world.add(TEXT+line);
            }
            world.add(" ");
            for(String line:pl.lokos.core.vouchers.ExchangeNotices.day(day))world.add(TEXT+line);
            infoCard(inv,WORLDS[column],Material.CRYING_OBSIDIAN,HEAD+label+" • Świat",world,isToday);
        }
        EventType active=events.liveProgramme().stream().filter(session->now>=session.startedAt()&&now<session.endsAt())
                .map(EventProgramme.Live::type).findFirst().orElse(null);
        inv.setItem(NOW,active==null?GuiTheme.button(Material.PAPER,HEAD+"Plan miesiąca",
                TEXT+"Przeglądasz wszystkie dni miesiąca.",
                MUTED+"Strzałki zmieniają tydzień lub miesiąc.")
                :GuiTheme.button(Material.LIME_DYE,HEAD+"Trwa: "+VALUE+active.title(),
                TEXT+active.description(),VALUE+"Otwórz aktywne wyzwania."));
        if(active!=null)holder.actions.put(NOW,events::openChallenges);
        if(holder.page>0){
            inv.setItem(PREV_WEEK,GuiTheme.action(Material.ARROW,HEAD+"Poprzedni tydzień"));
            holder.actions.put(PREV_WEEK,p->{holder.page--;holder.followCurrentMonth=false;render(holder,System.currentTimeMillis());});
        }else inv.setItem(PREV_WEEK,GuiTheme.border(Material.GRAY_STAINED_GLASS_PANE));
        if(holder.page+1<EventMonthWeeks.pages(holder.month)){
            inv.setItem(NEXT_WEEK,GuiTheme.action(Material.ARROW,HEAD+"Następny tydzień"));
            holder.actions.put(NEXT_WEEK,p->{holder.page++;holder.followCurrentMonth=false;render(holder,System.currentTimeMillis());});
        }else inv.setItem(NEXT_WEEK,GuiTheme.border(Material.GRAY_STAINED_GLASS_PANE));
        if(holder.month.isAfter(current.minusMonths(1))){
            inv.setItem(PREV_MONTH,GuiTheme.action(Material.BOOK,HEAD+"Poprzedni miesiąc"));
            holder.actions.put(PREV_MONTH,p->move(holder,holder.month.minusMonths(1),0,false));
        }else inv.setItem(PREV_MONTH,GuiTheme.border(Material.GRAY_STAINED_GLASS_PANE));
        if(holder.month.isBefore(current.plusMonths(1))){
            inv.setItem(NEXT_MONTH,GuiTheme.action(Material.BOOK,HEAD+"Następny miesiąc"));
            holder.actions.put(NEXT_MONTH,p->move(holder,holder.month.plusMonths(1),0,false));
        }else inv.setItem(NEXT_MONTH,GuiTheme.border(Material.GRAY_STAINED_GLASS_PANE));
        inv.setItem(TODAY,GuiTheme.action(Material.SUNFLOWER,HEAD+"Dzisiaj",MUTED+"Wróć do aktualnego miesiąca i tygodnia."));
        holder.actions.put(TODAY,p->{
            LocalDate date=LocalDate.now(SeasonCalendar.ZONE);
            move(holder,YearMonth.from(date),EventMonthWeeks.page(YearMonth.from(date),date),true);
        });
        if(holder.staff&&events.abyssControl()!=null){
            inv.setItem(ABYSS,GuiTheme.action(Material.CRYING_OBSIDIAN,HEAD+"Otwórz Otchłań",
                    TEXT+"Tylko dla administracji.",TEXT+"Otwórz lub zamknij Nether i wrota Endu ze Smokiem."));
            holder.actions.put(ABYSS,p->{if(staff.test(p))events.abyssControl().menu(p);});
        }
        inv.setItem(CLOSE,GuiTheme.action(Material.BARRIER,HEAD+"Zamknij"));
        holder.actions.put(CLOSE,Player::closeInventory);
    }

    private void move(Holder holder,YearMonth month,int page,boolean follow){
        holder.month=month;holder.page=page;holder.followCurrentMonth=follow;
        publish(month);render(holder,System.currentTimeMillis());
    }

    private void refreshViews(){
        long now=System.currentTimeMillis();
        LocalDate today=Instant.ofEpochMilli(now).atZone(SeasonCalendar.ZONE).toLocalDate();
        for(Player player:Bukkit.getOnlinePlayers()){
            if(!(player.getOpenInventory().getTopInventory().getHolder() instanceof Holder holder))continue;
            if(holder.followCurrentMonth&&(!holder.month.equals(YearMonth.from(today))
                    ||holder.page!=EventMonthWeeks.page(YearMonth.from(today),today))){
                move(holder,YearMonth.from(today),EventMonthWeeks.page(YearMonth.from(today),today),true);
            }else if(holder.renderedBucket!=now/5_000L)render(holder,now);
        }
    }

    private static void infoCard(Inventory inventory,int slot,Material icon,String title,List<String> lore,boolean today){
        ItemStack item=GuiTheme.button(icon,title,lore.toArray(String[]::new));
        if(today)item.editMeta(meta->meta.setEnchantmentGlintOverride(true));
        ItemStack old=inventory.getItem(slot);
        if(old==null||!old.isSimilar(item))inventory.setItem(slot,item);
    }

    @EventHandler(priority=EventPriority.HIGHEST)
    public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Holder holder))return;
        event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player player)||!holder.viewer.equals(player.getUniqueId())
                ||event.getClickedInventory()!=holder.inventory
                ||!GuiInteractionPolicy.action(event.getRawSlot(),holder.inventory.getSize(),event.getClick(),
                event.getCursor()==null||event.getCursor().getType().isAir()))return;
        Consumer<Player> action=holder.actions.get(event.getRawSlot());
        if(action==null)return;
        long revision=holder.revision;
        Bukkit.getScheduler().runTask(plugin,()->{
            if(!player.isOnline()||player.getOpenInventory().getTopInventory()!=holder.inventory||holder.revision!=revision)return;
            GuiSoundService.play(player,GuiSoundService.Cue.NAVIGATE);action.accept(player);
        });
    }

    @EventHandler(priority=EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event){
        if(event.getView().getTopInventory().getHolder() instanceof Holder)event.setCancelled(true);
    }

    @Override public void close(){refresh.cancel();}
}
