package pl.lokos.core.goals;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.Tag;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.database.PlayerCareerStats;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.goals.GoalRepository.Snapshot;
import pl.lokos.core.goals.GoalRules.Tier;
import pl.lokos.core.goals.GoalRules.Track;
import pl.lokos.core.gui.Celebration;
import pl.lokos.core.gui.GuiSoundService;
import pl.lokos.core.helpers.ChatCard;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.helpers.ProfileGuiStyle;
import pl.lokos.core.manager.ActionBarBridge;
import pl.lokos.core.quests.QuestRules;
import pl.lokos.core.security.GuiInteractionPolicy;

/** /cele: today's tasks, the nearest goals of the whole server and achievements, all in one window. Rewards come by themselves. */
public final class GoalService implements Listener, AutoCloseable {
    /** Something the player is already working towards. {@code percent} 100 means it can be taken now. */
    public record Near(String title, int percent, String detail) {}
    public interface PassSink { void award(UUID player, String source, int units); }

    private static final class View implements InventoryHolder {
        final UUID owner; Inventory inventory; final Map<Integer, Consumer<Player>> actions = new HashMap<>();
        View(UUID owner) { this.owner = owner; }
        @Override public Inventory getInventory() { return inventory; }
    }
    private static final List<Material> LOGS = Tag.LOGS.getValues().stream().filter(m -> !m.name().contains("STRIPPED") && (m.name().endsWith("_LOG") || m.name().endsWith("_STEM"))).toList();
    private static final List<Material> STONE = List.of(Material.STONE, Material.DEEPSLATE, Material.GRANITE, Material.DIORITE, Material.ANDESITE, Material.TUFF);
    private static final List<Material> CROPS = List.of(Material.WHEAT, Material.CARROTS, Material.POTATOES, Material.BEETROOTS, Material.NETHER_WART);
    private static final List<Statistic> DISTANCE = List.of(Statistic.WALK_ONE_CM, Statistic.SPRINT_ONE_CM, Statistic.SWIM_ONE_CM, Statistic.HORSE_ONE_CM, Statistic.BOAT_ONE_CM);
    private static final int[] TASK_SLOTS = {11, 13, 15}, SWAP_SLOTS = {20, 22, 24}, TRACK_SLOTS = {28, 29, 30, 31, 32, 33, 34, 39, 41};

    private final JavaPlugin plugin;
    private final GoalRepository repository;
    private final EconomyManager economy;
    private final Predicate<Player> allowed;
    private final ToLongFunction<UUID> contracts;
    private final PassSink pass;
    private final Map<UUID, Snapshot> cache = new HashMap<>();
    private final Set<UUID> loading = new HashSet<>(), busy = new HashSet<>(), reminded = new HashSet<>();
    private final Map<UUID, int[]> quarters = new HashMap<>();
    private final List<Function<Player, Near>> near = new ArrayList<>();
    private final BukkitTask task;
    private int ticks;
    private boolean closed;

    /** {@code contracts}: finished NPC orders, or -1 before they were read. */
    public GoalService(JavaPlugin plugin, DatabaseExecutor db, EconomyManager economy, Predicate<Player> allowed, ToLongFunction<UUID> contracts, PassSink pass) {
        this.plugin = plugin; this.economy = economy; this.allowed = allowed; this.contracts = contracts; this.pass = pass;
        repository = new GoalRepository(db);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 100L, 100L);
    }
    private Function<Player, List<String>> returning = p -> List.of();
    /** What happened on the plot while the player was away. */
    public void returning(Function<Player, List<String>> lines) { returning = lines; }
    /** Another system tells how far the player is; null when it has nothing to show. */
    public void near(Function<Player, Near> source) { near.add(source); }

    // ---- counters ------------------------------------------------------------------------------------------------
    private static long mined(Player p, List<Material> blocks) { long sum = 0; for (Material m : blocks) sum += p.getStatistic(Statistic.MINE_BLOCK, m); return sum; }
    /** Null until every counter is known: a day must never start from a missing one. */
    private Map<Track, Long> values(Player p) {
        long orders = contracts.applyAsLong(p.getUniqueId());
        if (orders < 0) return null;
        var now = GoalRules.values();
        now.put(Track.ORES, PlayerCareerStats.ores(p).values().stream().mapToLong(Long::longValue).sum());
        now.put(Track.STONE, mined(p, STONE)); now.put(Track.LOGS, mined(p, LOGS)); now.put(Track.CROPS, mined(p, CROPS));
        now.put(Track.MOBS, (long) p.getStatistic(Statistic.MOB_KILLS)); now.put(Track.FISH, (long) p.getStatistic(Statistic.FISH_CAUGHT));
        long walked = 0; for (Statistic s : DISTANCE) walked += p.getStatistic(s);
        now.put(Track.DISTANCE, walked / 100); now.put(Track.CONTRACTS, orders);
        var known = cache.get(p.getUniqueId());
        now.put(Track.DAYS, known == null ? 0L : known.fullDays());
        return now;
    }

    // ---- progress and rewards ------------------------------------------------------------------------------------
    private void tick() {
        if (closed) return;
        ticks++;
        String today = QuestRules.day(System.currentTimeMillis());
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            if (!allowed.test(p) || busy.contains(id)) continue;
            var now = values(p);
            if (now == null) continue;
            var state = cache.get(id);
            if (state == null || !state.day().day().equals(today)) { load(p, today, now); continue; }
            if (!tasks(p, state, now) && (ticks + id.hashCode()) % 6 == 0) achievements(p, state, now);
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof View view) paint(view, p);
        }
    }
    private void load(Player p, String day, Map<Track, Long> now) {
        UUID id = p.getUniqueId();
        if (!loading.add(id)) return;
        repository.load(id, day, now).whenComplete((state, error) -> main(() -> {
            loading.remove(id);
            if (error != null) { plugin.getLogger().log(Level.WARNING, "Cele: nie wczytano gracza " + id, error); return; }
            if (!p.isOnline()) return;
            cache.put(id, state); quarters.remove(id);
            if (!reminded.add(id)) return;
            var earned = returning.apply(p);
            if (!earned.isEmpty()) {
                var card = ChatCard.titled("Witaj z powrotem").accent(ChatCard.TIP);
                earned.forEach(card::line);
                if (!state.day().full()) card.line("Zadania dnia: " + ChatCard.VALUE + state.day().finished() + "/" + GoalRules.TASKS + ChatCard.TEXT + " • " + ChatCard.LINK + "/cele");
                p.sendMessage(card.build());
            } else if (!state.day().full())
                Messages.info(p, "Zadania dnia: " + state.day().finished() + "/" + GoalRules.TASKS + ". Za wszystkie dostaniesz klucz. Sprawdź &#FFE47A/cele&#BBC8D7.");
        }));
    }
    /** Pays the first finished task, or shows how far an unfinished one has moved. True when a payment started. */
    private boolean tasks(Player p, Snapshot state, Map<Track, Long> now) {
        var day = state.day();
        int[] seen = quarters.get(p.getUniqueId());
        boolean first = seen == null;
        if (first) quarters.put(p.getUniqueId(), seen = new int[GoalRules.TASKS]);
        for (int i = 0; i < GoalRules.TASKS; i++) {
            if (day.done(i)) continue;
            Track track = day.tracks().get(i);
            long progress = day.progress(i, now);
            if (progress >= track.daily) { finish(p, state, i, track); return true; }
            int quarter = (int) (progress * 4 / track.daily);
            if (quarter > seen[i]) {
                seen[i] = quarter;
                if (!first) ActionBarBridge.send(p, "&#FFE47AZadanie dnia &#687A8C• &#E8EEF6" + track.task + ": &#89E5B0" + GoalRules.amount(track, progress) + " z " + GoalRules.amount(track, track.daily), "goal-day");
            }
        }
        return false;
    }
    private void finish(Player p, Snapshot state, int index, Track track) {
        UUID id = p.getUniqueId(); String day = state.day().day();
        if (!busy.add(id)) return;
        var result = new AtomicReference<Snapshot>();
        economy.journeyTransaction(id, p.getName(), GoalRules.TASK_CENTS, "journey:goal:" + id + ":" + day + ":" + index, repository.finish(id, day, index, track, result)).whenComplete((paid, error) -> main(() -> {
            busy.remove(id);
            if (error != null) {
                // Read the saved state again instead of paying the same task every five seconds.
                cache.remove(id); plugin.getLogger().log(Level.WARNING, "Cele: nie rozliczono zadania " + id + " " + day + " " + index, error); return;
            }
            var next = result.get();
            if (next == null || !paid.changed()) { cache.remove(id); return; }
            cache.put(id, next);
            pass.award(id, "goal:" + day + ":" + index, GoalRules.PASS_UNITS);
            if (!p.isOnline()) return;
            String money = EconomyManager.format(GoalRules.TASK_CENTS) + " $";
            if (!next.day().full()) {
                Celebration.play(p, "ZADANIE WYKONANE", "+" + money + " &#687A8C• &#E8EEF6dziś " + next.day().finished() + "/" + GoalRules.TASKS, false);
                Messages.success(p, "Zadanie dnia: " + track.task.toLowerCase(java.util.Locale.ROOT) + ". Dostajesz " + money + " i punkty karnetu.");
            } else {
                boolean week = next.week() == GoalRules.WEEK_GOAL;
                Celebration.play(p, week ? "TYDZIEŃ ZALICZONY" : "WSZYSTKIE ZADANIA DNIA", "Klucz " + (week ? "Zwykły i Premium czekają" : "Zwykły czeka") + " w /odbierz", true);
                var card = ChatCard.titled("Zadania dnia").accent(ChatCard.TIP).subject("3 z 3")
                        .line("Dostajesz " + ChatCard.VALUE + money + ChatCard.TEXT + " i Klucz Zwykły.");
                if (week) card.line("Za " + GoalRules.WEEK_GOAL + " dni w tym tygodniu: " + ChatCard.VALUE + "Klucz Premium" + ChatCard.TEXT + "!");
                else if (next.week() < GoalRules.WEEK_GOAL) card.line("Ten tydzień: " + ChatCard.VALUE + next.week() + "/" + GoalRules.WEEK_GOAL + ChatCard.TEXT + " do Klucza Premium.");
                p.sendMessage(card.line("Klucze odbierzesz w " + ChatCard.LINK + "/odbierz").build());
            }
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof View view) paint(view, p);
        }));
    }
    private void achievements(Player p, Snapshot state, Map<Track, Long> now) {
        var due = GoalRules.due(now, state.paid());
        UUID id = p.getUniqueId();
        if (due.isEmpty() || !busy.add(id)) return;
        repository.pay(id, due).whenComplete((paid, error) -> main(() -> {
            busy.remove(id);
            if (error != null) { plugin.getLogger().log(Level.WARNING, "Cele: nie zapisano osiągnięć " + id, error); return; }
            var all = new HashSet<>(state.paid()); all.addAll(due);
            cache.computeIfPresent(id, (k, s) -> new Snapshot(s.day(), s.week(), s.fullDays(), Set.copyOf(all)));
            if (paid.isEmpty() || !p.isOnline()) return;
            Tier best = paid.stream().max(Comparator.comparingInt(Tier::number)).orElseThrow();
            Celebration.play(p, "OSIĄGNIĘCIE", best.track().title + " &#687A8C• &#FFE47A" + GoalRules.rank(best.number()), true);
            var card = ChatCard.titled("Osiągnięcia").accent(ChatCard.TIP).subject(paid.size() == 1 ? GoalRules.rank(best.number()) : "nowe: " + paid.size());
            // A veteran may reach many at once after the update; the window lists the rest.
            for (Tier tier : paid.stream().sorted(Comparator.comparingInt(Tier::number).reversed()).limit(4).toList())
                card.line(tier.track().title + ": " + ChatCard.VALUE + GoalRules.amount(tier.track(), tier.track().tier(tier.number())) + ChatCard.TEXT + " → " + GoalRules.reward(tier.number()).text());
            if (paid.size() > 4) card.line("I jeszcze " + (paid.size() - 4) + ". Wszystkie zobaczysz w " + ChatCard.LINK + "/cele");
            p.sendMessage(card.line("Klucze odbierzesz w " + ChatCard.LINK + "/odbierz").build());
        }));
    }

    // ---- window --------------------------------------------------------------------------------------------------
    public void open(Player p) {
        if (closed || !allowed.test(p)) return;
        if (!cache.containsKey(p.getUniqueId())) { Messages.info(p, "Wczytuję Twoje cele. Spróbuj za kilka sekund."); return; }
        var view = new View(p.getUniqueId());
        view.inventory = Bukkit.createInventory(view, 54, Colors.guiTitle(GuiTheme.title("CELE")));
        ProfileGuiStyle.fill(view.inventory);
        paint(view, p);
        p.openInventory(view.inventory);
        GuiSoundService.play(p, GuiSoundService.Cue.OPEN);
    }
    static String bar(int percent) {
        int full = Math.clamp(percent / 10, 0, 10);
        return "&#89E5B0" + "▰".repeat(full) + "&#687A8C" + "▱".repeat(10 - full) + " &#E8EEF6" + percent + "%";
    }
    private static int percent(long have, long need) { return need <= 0 ? 100 : (int) Math.clamp(have * 100 / need, 0, 100); }

    private void paint(View view, Player p) {
        var state = cache.get(p.getUniqueId()); var now = values(p);
        if (state == null || now == null) return;
        view.actions.clear();
        var day = state.day();
        put(view, 4, GuiTheme.button(Material.NETHER_STAR, "&#FFE47A&lTWOJE CELE",
                "&#BBC8D7Grasz normalnie, a postęp liczy się sam.",
                "&#E8EEF6Dziś: &#89E5B0" + day.finished() + "/" + GoalRules.TASKS + " zadań",
                "&#E8EEF6Ten tydzień: " + "&#89E5B0" + "■".repeat(Math.min(GoalRules.WEEK_GOAL, state.week())) + "&#687A8C" + "■".repeat(Math.max(0, GoalRules.WEEK_GOAL - state.week())),
                state.week() >= GoalRules.WEEK_GOAL ? "&#89E5B0Klucz Premium za ten tydzień już masz." : "&#BBC8D7Zrób wszystkie zadania w " + GoalRules.WEEK_GOAL + " dni tygodnia,",
                state.week() >= GoalRules.WEEK_GOAL ? "&#BBC8D7Nowy tydzień zaczyna się w poniedziałek." : "&#BBC8D7a dostaniesz &#FFE47AKlucz Premium&#BBC8D7."), null);
        for (int i = 0; i < GoalRules.TASKS; i++) task(view, state, i, now);
        put(view, 2, nearest(p, state, now), null);
        put(view, 6, GuiTheme.button(Material.TRIPWIRE_HOOK, "&#89E5B0Nagroda za dziś",
                "&#E8EEF6Każde zadanie: &#FFE47A" + EconomyManager.format(GoalRules.TASK_CENTS) + " $ &#E8EEF6i &#FFE47A" + GoalRules.PASS_UNITS / 100 + " pkt. karnetu",
                "&#E8EEF6Wszystkie trzy: &#FFE47AKlucz Zwykły",
                day.full() ? "&#89E5B0Masz już wszystko. Nowe zadania o północy." : "&#BBC8D7Zostało zadań: " + (GoalRules.TASKS - day.finished())), null);
        for (int i = 0; i < Track.values().length; i++) put(view, TRACK_SLOTS[i], achievement(Track.values()[i], now), null);
        put(view, 45, GuiTheme.button(Material.BOOK, "&#9CF2FFJak to działa?",
                "&#E8EEF6Góra: &#BBC8D7trzy zadania na dziś. Nowe są o północy.",
                "&#E8EEF6Dół: &#BBC8D7osiągnięcia na całą edycję, po 6 progów.",
                "&#BBC8D7Niczego nie odbierasz ani nie włączasz.",
                "&#BBC8D7Pieniądze przychodzą od razu, a klucze do /odbierz."), null);
        put(view, 49, GuiTheme.action(Material.BARRIER, "&#FF727FZamknij"), Player::closeInventory);
    }
    private void task(View view, Snapshot state, int index, Map<Track, Long> now) {
        var day = state.day(); Track track = day.tracks().get(index);
        long progress = day.progress(index, now); boolean done = day.done(index);
        put(view, TASK_SLOTS[index], GuiTheme.button(done ? Material.LIME_DYE : Material.valueOf(track.icon), (done ? "&#89E5B0" : "&#FFE47A") + track.task,
                "&#E8EEF6Postęp: &#FFE47A" + GoalRules.amount(track, progress) + " z " + GoalRules.amount(track, track.daily), bar(percent(progress, track.daily)),
                done ? "&#89E5B0Zrobione. Nagroda jest już u Ciebie." : "&#E8EEF6Nagroda: &#FFE47A" + EconomyManager.format(GoalRules.TASK_CENTS) + " $ i " + GoalRules.PASS_UNITS / 100 + " pkt. karnetu"), null);
        boolean can = !done && !day.swapped();
        put(view, SWAP_SLOTS[index], GuiTheme.button(can ? Material.LIGHT_BLUE_DYE : Material.GRAY_DYE, can ? "&#70D6E8Wymień to zadanie" : "&#BBC8D7Wymiana niedostępna",
                can ? "&#BBC8D7Nie lubisz go? Dostaniesz inne." : done ? "&#BBC8D7To zadanie jest już zrobione." : "&#BBC8D7Dzisiejsza wymiana jest już wykorzystana.",
                can ? "&#FFB366Możesz to zrobić raz dziennie." : "&#BBC8D7Jutro będzie nowa."), can ? p -> swap(p, view, index) : null);
    }
    private void swap(Player p, View view, int index) {
        UUID id = p.getUniqueId(); var state = cache.get(id); var now = values(p);
        if (state == null || now == null || !busy.add(id)) return;
        repository.swap(id, state.day().day(), index, now).whenComplete((next, error) -> main(() -> {
            busy.remove(id);
            if (error != null) { cache.remove(id); Messages.error(p, "Nie udało się wymienić zadania. Otwórz /cele jeszcze raz."); return; }
            cache.put(id, next); quarters.remove(id);
            GuiSoundService.play(p, GuiSoundService.Cue.SUCCESS);
            if (p.isOnline() && p.getOpenInventory().getTopInventory() == view.inventory) paint(view, p);
        }));
    }
    private static ItemStack achievement(Track track, Map<Track, Long> now) {
        long value = now.get(track); int reached = track.reached(value);
        var lore = new ArrayList<String>();
        lore.add("&#E8EEF6Masz: &#FFE47A" + GoalRules.amount(track, value));
        lore.add("&#E8EEF6Ranga: " + (reached == 0 ? "&#BBC8D7jeszcze żadna" : "&#89E5B0" + GoalRules.rank(reached)));
        if (reached < GoalRules.TIERS) {
            long goal = track.tier(reached + 1);
            lore.add(" ");
            lore.add("&#E8EEF6Dalej: &#FFE47A" + GoalRules.rank(reached + 1) + " &#E8EEF6za " + GoalRules.amount(track, goal));
            lore.add(bar(percent(value, goal)));
            lore.add("&#E8EEF6Nagroda: &#FFE47A" + GoalRules.reward(reached + 1).text());
        } else lore.add("&#89E5B0Najwyższa ranga zdobyta!");
        ItemStack icon = GuiTheme.button(Material.valueOf(track.icon), (reached == GoalRules.TIERS ? "&#89E5B0" : "&#FFE47A") + track.title + " &#687A8C• &#E8EEF6" + reached + "/" + GoalRules.TIERS, lore.toArray(String[]::new));
        if (reached == GoalRules.TIERS) icon.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        return icon;
    }
    /** What is closest to done, so there is always a reason to play a little longer. */
    private ItemStack nearest(Player p, Snapshot state, Map<Track, Long> now) {
        var goals = new ArrayList<Near>();
        for (var source : near) {
            try { var goal = source.apply(p); if (goal != null) goals.add(goal); }
            catch (RuntimeException broken) { plugin.getLogger().log(Level.FINE, "Cele: źródło niedostępne", broken); }
        }
        Track best = null; int percent = -1;
        for (Track track : Track.values()) {
            int reached = track.reached(now.get(track));
            if (reached == GoalRules.TIERS) continue;
            int done = percent(now.get(track), track.tier(reached + 1));
            if (done > percent) { best = track; percent = done; }
        }
        if (best != null) {
            long goal = best.tier(best.reached(now.get(best)) + 1);
            goals.add(new Near("Osiągnięcie: " + best.title, percent, "Brakuje: " + GoalRules.amount(best, goal - now.get(best))));
        }
        goals.sort(Comparator.comparingInt(Near::percent).reversed());
        var lore = new ArrayList<String>();
        for (Near goal : goals.stream().limit(4).toList()) {
            lore.add("&#FFE47A" + goal.title()); lore.add(bar(goal.percent())); lore.add("&#BBC8D7" + goal.detail()); lore.add(" ");
        }
        if (lore.isEmpty()) lore.add("&#BBC8D7Zacznij od zlecenia u NPC na spawnie."); else lore.removeLast();
        return GuiTheme.button(Material.COMPASS, "&#9CF2FFNajbliżej ukończenia", lore.toArray(String[]::new));
    }
    private static void put(View view, int slot, ItemStack item, Consumer<Player> action) {
        if (!item.equals(view.inventory.getItem(slot))) view.inventory.setItem(slot, item);
        if (action != null) view.actions.put(slot, action);
    }
    @EventHandler(priority = EventPriority.HIGHEST) public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof View view)) return;
        event.setCancelled(true);
        if (closed || !(event.getWhoClicked() instanceof Player p) || !view.owner.equals(p.getUniqueId()) || !allowed.test(p)
                || !GuiInteractionPolicy.action(event.getRawSlot(), 54, event.getClick(), event.getCursor().getType().isAir())) return;
        var action = view.actions.get(event.getRawSlot());
        if (action != null) main(() -> { if (p.getOpenInventory().getTopInventory() == view.inventory) action.accept(p); });
    }
    @EventHandler(priority = EventPriority.HIGHEST) public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof View) event.setCancelled(true);
    }
    @EventHandler public void quit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        cache.remove(id); quarters.remove(id); reminded.remove(id);
    }
    private void main(Runnable action) { if (!closed && plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin, () -> { if (!closed) action.run(); }); }
    @Override public void close() { closed = true; task.cancel(); }
}
