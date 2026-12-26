package pl.lokos.core.raid;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.events.StateFile;
import pl.lokos.core.gui.CoreSounds;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.items.SpecialItemService;
import pl.lokos.core.plots.PlotPolitics;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.plots.PlotsState;
import pl.lokos.core.security.GuiInteractionPolicy;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * "Napad na magazyn": with a Wytrych Złodzieja a player can try to pick the lock of somebody else's plot core during the
 * owner's raid window. Success takes a share of the virtual warehouse (never blocks); failure costs the deposit.
 * All balance numbers live in {@link RaidRules}; this class is the Bukkit glue (events, sessions, money, items).
 */
public final class RaidService implements Listener {
    private enum Outcome { WIN, LOSE, CANCEL }

    /** One running lock-picking attempt. Touched only on the server thread. */
    static final class Session {
        final UUID id = UUID.randomUUID();
        final UUID thief;
        final String thiefName;
        final String plotId;
        final UUID owner;
        final String ownerName;
        final int guard;
        final long startedAt;
        final long deadline;
        /** Where the thief stood when the attempt started (the core itself may be buried or hidden). */
        final Location core;
        final BossBar bar;
        int lives = RaidRules.LIVES;
        int progress;
        int units;
        /** The needle: its slot, the slot it was on one step ago, direction, and the 2-tick units per step. */
        int needle;
        int previous;
        int dir = 1;
        int interval = 4;
        int wait;
        int steps;
        int zoneStart;
        int zoneWidth = 1;
        boolean alarmed;
        boolean finished;
        /** Plot member whose hit broke the lockpick (null: the thief failed alone). */
        UUID catcher;
        String catcherName = "";
        RaidLockGui.Holder gui;
        /** Test run of the mini-game: no plot, deposit, loot or record. */
        final boolean demo;

        Session(UUID thief, String thiefName, int guard, Location core, long now, Random random) {
            this.thief = thief;
            this.thiefName = thiefName;
            this.plotId = "demo:" + thief;
            this.owner = thief;
            this.ownerName = thiefName;
            this.guard = guard;
            this.startedAt = now;
            this.deadline = now + RaidRules.timeLimitSeconds(guard) * 1000L;
            this.core = core;
            this.demo = true;
            this.bar = BossBar.bossBar(Colors.color("&#FFE47A🔓 TEST • " + RaidRules.timeLimitSeconds(guard) + " s"), 1f,
                    BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
        }

        Session(UUID thief, String thiefName, PlotsState.Plot plot, int guard, Location core, long now, Random random) {
            this.thief = thief;
            this.thiefName = thiefName;
            this.plotId = plot.id();
            this.owner = UUID.fromString(plot.owner());
            this.ownerName = plot.ownerName();
            this.guard = guard;
            this.startedAt = now;
            this.deadline = now + RaidRules.timeLimitSeconds(guard) * 1000L;
            this.core = core;
            this.demo = false;
            this.bar = BossBar.bossBar(Colors.color("&#FF727F🔓 Włamanie • " + RaidRules.timeLimitSeconds(guard) + " s"), 1f,
                    BossBar.Color.RED, BossBar.Overlay.PROGRESS);
        }
    }

    private final JavaPlugin plugin;
    private final PlotsManager plots;
    private final EconomyManager economy;
    private final SpecialItemService items;
    private final Predicate<Player> allowed;
    private final StateFile<RaidState> store;
    private final Random random = new Random();
    private final Map<String, Session> byPlot = new HashMap<>();
    private final Map<UUID, Session> byThief = new HashMap<>();
    private final Set<UUID> starting = new HashSet<>();
    private final Map<String, Long> offlineAlarmAt = new HashMap<>();
    private volatile BiConsumer<UUID, String> offlineAlarm = (id, text) -> { };
    private volatile pl.lokos.core.notifications.DiscordFeed discord = pl.lokos.core.notifications.DiscordFeed.NONE;
    private final BukkitTask ticker;
    private final BukkitTask needleTicker;
    private boolean closed;

    public RaidService(JavaPlugin plugin, DatabaseExecutor database, PlotsManager plots, EconomyManager economy,
                       SpecialItemService items, Predicate<Player> allowed) throws IOException {
        this.plugin = plugin;
        this.plots = plots;
        this.economy = economy;
        this.items = items;
        this.allowed = allowed;
        this.store = new StateFile<>(plugin.getDataFolder().toPath(), "PlotRaidState.json", RaidState.class,
                RaidState::new, RaidState::validate, database);
        this.ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 5L, 5L);
        this.needleTicker = Bukkit.getScheduler().runTaskTimer(plugin, this::needleTick, 2L, 2L);
    }

    public CompletableFuture<Void> ready() {
        return store.ready();
    }

    /** Offline plot members get this text (e.g. as a Discord DM); wired by the plugin once the bot exists. */
    public void setOfflineAlarm(BiConsumer<UUID, String> notifier) {
        this.offlineAlarm = notifier == null ? (id, text) -> { } : notifier;
    }

    /** Raid start and result go to the Discord events channel (no coordinates, ever). */
    public void setDiscordFeed(pl.lokos.core.notifications.DiscordFeed feed) {
        this.discord = feed == null ? pl.lokos.core.notifications.DiscordFeed.NONE : feed;
    }

    private void discordPost(String title, String text, int color) {
        try {
            discord.post(title, text, color);
        } catch (RuntimeException failure) {
            plugin.getLogger().warning("Napad: Discord pominięty (" + failure.getClass().getSimpleName() + ").");
        }
    }

    /** The newest finished raids, newest first (for the chronicle in /napad and the Sunday summary). */
    public List<RaidState.Chronicle> chronicle() {
        return state().chronicle();
    }

    private void chronicle(RaidState.Chronicle entry) {
        store.updateCommitted(old -> old.withChronicle(entry)).exceptionally(failure -> {
            plugin.getLogger().log(Level.WARNING, "Napad: nie zapisano kroniki", failure);
            return null;
        });
    }

    public RaidState state() {
        return store.get();
    }

    public void close() {
        closed = true;
        for (Session session : new ArrayList<>(byThief.values())) finish(session, Outcome.CANCEL, "Serwer się zatrzymuje.");
        ticker.cancel();
        needleTicker.cancel();
        store.close();
    }

    private void main(Runnable task) {
        if (Bukkit.isPrimaryThread()) {
            task.run();
            return;
        }
        try {
            Bukkit.getScheduler().runTask(plugin, task);
        } catch (IllegalStateException | org.bukkit.plugin.IllegalPluginAccessException stopped) {
            plugin.getLogger().warning("Napad: zadanie pominięte, plugin się zatrzymuje.");
        }
    }

    // ------------------------------------------------------------------ starting a raid
    @EventHandler(priority = EventPriority.HIGH)
    public void interact(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_BLOCK && action != Action.RIGHT_CLICK_AIR) return;
        if (event.getHand() != EquipmentSlot.HAND) return;
        ItemStack held = event.getItem();
        if (held == null || !items.isSpecial(held, "raid_lockpick")) return;
        Player player = event.getPlayer();
        Block block = event.getClickedBlock();
        // The lock works on the whole terrain of the plot, not only on the core: a core that is built over,
        // buried or hidden must not make a plot immune to raids.
        PlotsState.Plot plot = block == null ? null : plots.at(block.getLocation());
        if (plot == null) plot = plots.at(player.getLocation());
        if (plot == null) {
            event.setCancelled(true);
            Messages.info(player, "Stań na terenie cudzej działki i kliknij PPM wytrychem, aby zacząć napad.");
            return;
        }
        if (plot.memberOrOwner(player.getUniqueId())) {
            if (block != null && PlotsManager.isCore(block, plot))
                Messages.info(player, "Wytrych służy do cudzych działek. Własny rdzeń otwierasz zwykłym kliknięciem.");
            return;
        }
        event.setCancelled(true);
        Location at = player.getLocation();
        if (!RaidRules.nearTerrain(plot.box(), at.getX(), at.getZ())) {
            Messages.error(player, "Podejdź bliżej: musisz stać na terenie tej działki.");
            return;
        }
        start(player, plot, at.clone());
    }

    /** Returns the reason why this player cannot start a raid on the plot right now, or null. */
    String refusal(Player player, PlotsState.Plot plot, long now) {
        if (closed || !store.ready().isDone() || store.ready().isCompletedExceptionally())
            return "Napady jeszcze się uruchamiają. Spróbuj za chwilę.";
        UUID id = player.getUniqueId();
        if (plot.memberOrOwner(id)) return "To Twoja działka.";
        PlotsState.Plot own = plots.memberPlot(player);
        if (own != null && PlotPolitics.allied(plots.state(), own.id(), plot.id()))
            return "Nie okradniesz sojusznika.";
        if (!plots.raidable(plot)) return "Ta działka jest już zniszczona.";
        if (plot.protectedNow(now)) return "Nowa działka ma jeszcze ochronę początkową.";
        RaidState.Plot raid = state().plot(plot.id()).settled(now);
        int start = RaidRules.effectiveStart(raid, now);
        if (!RaidRules.inWindow(now, start))
            return "Ta działka jest dostępna dla włamywaczy tylko w godzinach " + RaidRules.windowText(start) + " (czas serwera).";
        String plotBlock = RaidRules.plotBlock(raid, now);
        if (plotBlock != null) return plotBlock;
        String thiefBlock = RaidRules.thiefBlock(state().thief(id.toString()), plot.id(), now);
        if (thiefBlock != null) return thiefBlock;
        if (byPlot.containsKey(plot.id())) return "Ktoś już włamuje się do tej działki.";
        if (byThief.containsKey(id) || starting.contains(id)) return "Już otwierasz jeden zamek.";
        if (RaidRules.loot(plot.warehouse(), raid.guard(), RaidRules.raidsToday(raid, now)).isEmpty())
            return "W magazynie tej działki jest teraz za mało surowców, aby coś zabrać. Wytrych by się zmarnował.";
        if (economy.money(id) < RaidRules.BAIL_CENTS)
            return "Potrzebujesz " + EconomyManager.format(RaidRules.BAIL_CENTS) + " kaucji. Wróci do Ciebie, jeśli się uda.";
        return null;
    }

    private void start(Player player, PlotsState.Plot plot, Location core) {
        if (!allowed.test(player)) return;
        long now = System.currentTimeMillis();
        String refusal = refusal(player, plot, now);
        if (refusal != null) {
            Messages.error(player, refusal);
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (!items.isSpecial(hand, "raid_lockpick")) return;
        UUID id = player.getUniqueId();
        int guard = state().plot(plot.id()).guard();
        UUID sessionId = UUID.randomUUID();
        starting.add(id);
        // The pick is used up the moment the attempt starts; it comes back only if the deposit cannot be taken.
        ItemStack spent = hand.clone();
        spent.setAmount(1);
        hand.setAmount(hand.getAmount() - 1);
        player.getInventory().setItemInMainHand(hand.getAmount() <= 0 ? null : hand);
        economy.change(id, player.getName(), EconomyManager.Currency.MONEY, -RaidRules.BAIL_CENTS, false,
                "raid:" + sessionId + ":bail", "RAID").whenComplete((result, error) -> main(() -> {
            starting.remove(id);
            if (error != null) {
                giveBack(player, spent);
                if (player.isOnline()) Messages.error(player, "Nie udało się pobrać kaucji. Wytrych wrócił do Ciebie.");
                return;
            }
            PlotsState.Plot current = plots.state().plots().get(plot.id());
            String again = !player.isOnline() || current == null ? "Włamanie przerwane."
                    : closed ? "Serwer się zatrzymuje."
                    : byPlot.containsKey(plot.id()) ? "Ktoś był szybszy." : null;
            if (again != null) {
                refundBail(id, player.getName(), sessionId);
                giveBack(player, spent);
                if (player.isOnline()) Messages.error(player, again + " Kaucja wróciła, wytrych też.");
                return;
            }
            begin(player, current, core, guard, now);
        }));
    }

    /** Test run for admins (/napad test [poziom]): the same lock and timing, but no plot, deposit, loot or records. */
    public void demo(Player player, int guard) {
        UUID id = player.getUniqueId();
        if (closed || byThief.containsKey(id) || starting.contains(id)) {
            Messages.error(player, "Już otwierasz jeden zamek.");
            return;
        }
        int level = Math.max(0, Math.min(RaidRules.MAX_GUARD, guard));
        Session session = new Session(id, player.getName(), level, player.getLocation().clone(), System.currentTimeMillis(), random);
        byThief.put(id, session);
        newPin(session);
        player.showBossBar(session.bar);
        CoreSounds.play(player, CoreSounds.RAID_START, 0.9f, 1.0f);
        Messages.info(player, "[TEST] Poziom obrony " + level + ": " + RaidRules.pins(level) + " zapadek, "
                + RaidRules.timeLimitSeconds(level) + " s, " + RaidRules.LIVES + " życia. Nic nie tracisz i nic nie zabierasz.");
        RaidLockGui.open(player, session);
    }

    private void begin(Player player, PlotsState.Plot plot, Location core, int guard, long now) {
        Session session = new Session(player.getUniqueId(), player.getName(), plot, guard, core, now, random);
        byPlot.put(session.plotId, session);
        byThief.put(session.thief, session);
        store.updateCommitted(old -> old.withThief(session.thief.toString(), t -> t.started(session.thiefName, session.plotId, now)))
                .exceptionally(error -> {
                    plugin.getLogger().log(Level.WARNING, "Napad: nie zapisano próby " + session.id, error);
                    return null;
                });
        broadcast(pl.lokos.core.helpers.ChatCard.ALERT, "Napad trwa", session.thiefName, "Cel: magazyn działki gracza &#FFE47A" + session.ownerName);
        discordPost("🔓 Napad trwa!", "**" + session.thiefName + "** włamuje się do magazynu działki gracza **"
                + session.ownerName + "**.\nZamek: " + RaidRules.pins(guard) + " zapadek, " + RaidRules.timeLimitSeconds(guard)
                + " s. Obrońcy, wejdźcie na serwer!", 0xFF727F);
        newPin(session);
        player.showBossBar(session.bar);
        CoreSounds.play(player, CoreSounds.RAID_START, 0.9f, 1.0f);
        Messages.info(player, "Zamek ma " + RaidRules.pins(guard) + " zapadek i masz " + RaidRules.timeLimitSeconds(guard)
                + " s. Po " + RaidRules.ALARM_AFTER_SECONDS + " s włączy się alarm u właścicieli.");
        RaidLockGui.open(player, session);
    }

    private void giveBack(Player player, ItemStack item) {
        if (!player.isOnline()) {
            plugin.getLogger().warning("Napad: gracz " + player.getUniqueId() + " wyszedł; utracony wytrych (kaucja nie została pobrana).");
            return;
        }
        for (ItemStack extra : player.getInventory().addItem(item).values())
            player.getWorld().dropItemNaturally(player.getLocation(), extra);
    }

    private void refundBail(UUID id, String name, UUID sessionId) {
        economy.change(id, name, EconomyManager.Currency.MONEY, RaidRules.BAIL_CENTS, false,
                "raid:" + sessionId + ":refund", "RAID").exceptionally(error -> {
            plugin.getLogger().log(Level.SEVERE, "Napad: nie zwrócono kaucji " + sessionId + " gracz " + id, error);
            return null;
        });
    }

    // ------------------------------------------------------------------ the game
    private void tick() {
        for (Session session : new ArrayList<>(byThief.values())) {
            try {
                step(session);
            } catch (RuntimeException failure) {
                plugin.getLogger().log(Level.SEVERE, "Napad: błąd sesji " + session.id, failure);
                finish(session, Outcome.CANCEL, "Wystąpił błąd. Kaucja wróciła.");
            }
        }
    }

    private void step(Session s) {
        if (s.finished) return;
        s.units++;
        Player player = Bukkit.getPlayer(s.thief);
        if (player == null || !player.isOnline()) {
            finish(s, Outcome.LOSE, "Wyszedłeś z gry.");
            return;
        }
        if (s.units % 4 != 0) return;
        long now = System.currentTimeMillis();
        if (now >= s.deadline) {
            finish(s, Outcome.LOSE, "Czas minął.");
            return;
        }
        if (!s.demo) {
            PlotsState.Plot target = plots.state().plots().get(s.plotId);
            if (target == null || !player.getWorld().equals(s.core.getWorld())
                    || !RaidRules.nearTerrain(target.box(), player.getLocation().getX(), player.getLocation().getZ())) {
                finish(s, Outcome.LOSE, "Opuściłeś teren działki.");
                return;
            }
            if (!s.alarmed && now - s.startedAt >= RaidRules.ALARM_AFTER_SECONDS * 1000L) alarm(s);
        }
        s.bar.progress(Math.max(0f, Math.min(1f, (float) (s.deadline - now) / (s.deadline - s.startedAt))));
        s.bar.name(Colors.color((s.demo ? "&#FFE47A🔓 TEST • " : "&#FF727F🔓 Włamanie • ") + Math.max(0, (s.deadline - now + 999) / 1000) + " s"));
    }

    /** A fresh pin: random zone, start, direction and speed, so no two pins (or attempts) look alike. */
    private void newPin(Session s) {
        s.zoneWidth = RaidRules.zoneWidth(s.guard);
        s.zoneStart = RaidRules.zoneStart(random, s.guard);
        int needle;
        int tries = 0;
        do {
            needle = random.nextInt(RaidRules.TRACK);
            tries++;
        } while (tries < 8 && Math.abs(needle - (s.zoneStart + s.zoneWidth / 2)) < 3);
        s.needle = needle;
        s.previous = needle;
        s.dir = random.nextBoolean() ? 1 : -1;
        s.interval = RaidRules.pinInterval(random, s.guard);
        s.wait = 0;
        s.steps = 0;
    }

    /** Every 2 ticks: moves every needle that is due, sometimes turning it round (and, on the best lock, sliding the zone). */
    private void needleTick() {
        for (Session s : new ArrayList<>(byThief.values())) {
            if (s.finished) continue;
            if (++s.wait < s.interval) continue;
            s.wait = 0;
            s.steps++;
            s.previous = s.needle;
            int percent = RaidRules.reversePercent(s.guard);
            if (percent > 0 && random.nextInt(100) < percent) s.dir = -s.dir;
            int next = s.needle + s.dir;
            if (next < 0 || next >= RaidRules.TRACK) {
                s.dir = -s.dir;
                next = s.needle + s.dir;
            }
            s.needle = Math.max(0, Math.min(RaidRules.TRACK - 1, next));
            if (RaidRules.zoneDrifts(s.guard) && s.steps % 6 == 0) {
                int moved = s.zoneStart + (random.nextBoolean() ? 1 : -1);
                s.zoneStart = Math.max(0, Math.min(RaidRules.TRACK - s.zoneWidth, moved));
            }
            RaidLockGui.renderTrack(s);
            if (RaidRules.inZone(s.needle, s.zoneStart, s.zoneWidth) && !RaidRules.inZone(s.previous, s.zoneStart, s.zoneWidth)) {
                Player player = Bukkit.getPlayer(s.thief);
                if (player != null) CoreSounds.play(player, CoreSounds.RAID_TONE, 0.25f, 1.9f);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof RaidLockGui.Holder holder)) return;
        event.setCancelled(true);
        Session s = holder.session;
        if (s.finished || !(event.getWhoClicked() instanceof Player player) || !player.getUniqueId().equals(s.thief)) return;
        if (event.getClickedInventory() != event.getView().getTopInventory()
                || !GuiInteractionPolicy.action(event.getRawSlot(), event.getView().getTopInventory().getSize(), event.getClick(),
                event.getCursor() == null || event.getCursor().getType().isAir())) return;
        int slot = event.getRawSlot();
        if (slot == RaidLockGui.ABORT_SLOT) {
            finish(s, Outcome.LOSE, "Przerwałeś włamanie.");
            return;
        }
        if (!RaidLockGui.latchSlot(slot)) return;
        latch(s, player);
    }

    private void latch(Session s, Player player) {
        if (RaidRules.latched(s.needle, s.previous, s.zoneStart, s.zoneWidth)) {
            s.progress++;
            CoreSounds.play(player, CoreSounds.RAID_TONE, 0.8f, RaidLockGui.pitch(s.progress, RaidRules.pins(s.guard)));
            if (s.progress >= RaidRules.pins(s.guard)) {
                finish(s, Outcome.WIN, "");
                return;
            }
            newPin(s);
            RaidLockGui.render(s);
            return;
        }
        s.lives--;
        CoreSounds.play(player, CoreSounds.RAID_ERROR, 0.9f, 1.0f);
        if (s.lives <= 0) {
            finish(s, Outcome.LOSE, "Zamek się zaciął — skończyły Ci się życia.");
            return;
        }
        Messages.error(player, "Pudło! Zapadka się przestawiła. Zostały życia: " + s.lives + ".");
        newPin(s);
        RaidLockGui.render(s);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof RaidLockGui.Holder) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void close(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof RaidLockGui.Holder holder)) return;
        if (event.getReason() == InventoryCloseEvent.Reason.PLUGIN || holder.session.finished) return;
        // Deferred: never close/open inventories from inside the close event itself.
        Session session = holder.session;
        Bukkit.getScheduler().runTask(plugin, () -> finish(session, Outcome.LOSE, "Zamknąłeś zamek — włamanie przerwane."));
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        Session s = byThief.get(event.getPlayer().getUniqueId());
        if (s != null) finish(s, Outcome.LOSE, "Wyszedłeś z gry.");
    }

    @EventHandler
    public void death(PlayerDeathEvent event) {
        Session s = byThief.get(event.getPlayer().getUniqueId());
        if (s != null) finish(s, Outcome.LOSE, "Zginąłeś podczas włamania.");
    }

    @EventHandler(ignoreCancelled = true)
    public void hurt(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player) || event.getFinalDamage() <= 0) return;
        Session s = byThief.get(player.getUniqueId());
        if (s == null) return;
        Player attacker = null;
        if (event instanceof org.bukkit.event.entity.EntityDamageByEntityEvent byEntity) {
            if (byEntity.getDamager() instanceof Player direct) attacker = direct;
            else if (byEntity.getDamager() instanceof org.bukkit.entity.Projectile projectile
                    && projectile.getShooter() instanceof Player shooter) attacker = shooter;
        }
        PlotsState.Plot plot = plots.state().plots().get(s.plotId);
        if (attacker != null && !attacker.equals(player) && plot != null
                && plots.memberIds(plot).contains(attacker.getUniqueId())) {
            s.catcher = attacker.getUniqueId();
            s.catcherName = attacker.getName();
        }
        finish(s, Outcome.LOSE, "Ktoś Cię zaatakował i zepsuł wytrych!");
    }

    // ------------------------------------------------------------------ results
    private void finish(Session s, Outcome outcome, String reason) {
        if (s.finished) return;
        s.finished = true;
        byPlot.remove(s.plotId, s);
        byThief.remove(s.thief, s);
        Player player = Bukkit.getPlayer(s.thief);
        if (player != null) {
            player.hideBossBar(s.bar);
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof RaidLockGui.Holder) player.closeInventory();
        }
        if (s.demo) {
            if (player != null) {
                if (outcome == Outcome.WIN) {
                    CoreSounds.play(player, CoreSounds.RAID_START, 0.9f, 1.2f);
                    Messages.success(player, "[TEST] Zamek otwarty! W prawdziwym napadzie zabrałbyś teraz część magazynu (" + Math.round(RaidRules.rate(s.guard) * 100) + "%).");
                } else {
                    Messages.info(player, "[TEST] " + (reason == null || reason.isBlank() ? "Koniec." : reason) + " To był tylko test, nic nie straciłeś.");
                }
            }
            return;
        }
        switch (outcome) {
            case WIN -> win(s, player);
            case CANCEL -> {
                refundBail(s.thief, s.thiefName, s.id);
                if (player != null) {
                    giveBack(player, items.create("raid_lockpick"));
                    Messages.info(player, reason + " Kaucja i wytrych wróciły do Ciebie.");
                }
            }
            default -> lose(s, player, reason);
        }
    }

    private void win(Session s, Player player) {
        long now = System.currentTimeMillis();
        int already = RaidRules.raidsToday(state().plot(s.plotId), now);
        plots.plunder(s.plotId, warehouse -> {
            Map<String, Integer> loot = new LinkedHashMap<>(RaidRules.loot(warehouse, s.guard, already));
            loot.keySet().removeIf(key -> {
                Material material = Material.matchMaterial(key);
                return material == null || !material.isItem() || material.isAir();
            });
            return loot;
        }, "Napad: " + s.thiefName + " (zamek " + s.guard + "/" + RaidRules.MAX_GUARD + ")").whenComplete((loot, error) -> main(() -> {
            if (error != null || loot == null || loot.isEmpty()) {
                if (error != null) plugin.getLogger().log(Level.WARNING, "Napad: nie zabrano łupu " + s.id, error);
                refundBail(s.thief, s.thiefName, s.id);
                if (player != null && player.isOnline())
                    Messages.info(player, "Magazyn zdążył się opróżnić albo zmienić — nic nie zabrałeś. Kaucja wróciła.");
                return;
            }
            store.updateCommitted(old -> old.withPlot(s.plotId, p -> p.raided(now))
                            .withThief(s.thief.toString(), t -> t.won(RaidRules.value(loot))))
                    .exceptionally(failure -> {
                        plugin.getLogger().log(Level.WARNING, "Napad: nie zapisano wyniku " + s.id, failure);
                        return null;
                    });
            refundBail(s.thief, s.thiefName, s.id);
            chronicle(new RaidState.Chronicle(now, s.thiefName, s.ownerName, false, describe(loot), RaidRules.value(loot), ""));
            discordPost("⚠ Magazyn okradziony", "**" + s.thiefName + "** okradł magazyn działki gracza **" + s.ownerName
                    + "**.\nŁup: " + describe(loot) + ".", 0xFFBE70);
            plugin.getLogger().info("NAPAD plot=" + s.plotId + " thief=" + s.thief + " loot=" + loot);
            if (player != null && player.isOnline()) deliver(player, loot);
            else plugin.getLogger().severe("Napad: gracz " + s.thief + " wyszedł przed odbiorem łupu " + loot + " z działki " + s.plotId);
            broadcast(pl.lokos.core.helpers.ChatCard.ALERT, "Udany napad", s.thiefName, "Okradziony magazyn gracza &#FFE47A" + s.ownerName,
                    "Ta działka ma teraz spokój przez &#FFE47A" + RaidRules.restText());
            tellMembers(s, "&#FF727F⚠ " + s.thiefName + " okradł magazyn Twojej działki! Zabrał: " + describe(loot)
                    + ". Przez " + RaidRules.restText() + " nikt nie może jej znów okraść. "
                    + (already + 1 >= RaidRules.MAX_PER_PLOT_DAY ? "To był ostatni możliwy napad dzisiaj. "
                    : "Następny napad dziś zabierze już tylko " + RaidRules.repeatPercent(already + 1) + "% tego co pierwszy. ")
                    + "Wzmocnij zamek Pieczęciami Strażnika: /napad.");
        }));
    }

    private void deliver(Player player, Map<String, Integer> loot) {
        for (var entry : loot.entrySet()) {
            Material material = Material.matchMaterial(entry.getKey());
            if (material == null) continue;
            for (ItemStack extra : player.getInventory().addItem(new ItemStack(material, entry.getValue())).values())
                player.getWorld().dropItemNaturally(player.getLocation(), extra);
        }
        CoreSounds.play(player, CoreSounds.RAID_OPEN, 1.0f, 1.0f);
        player.showTitle(Title.title(Colors.color("&#89E5B0🔓 Zamek otwarty!"), Colors.color("&7Łup: " + describe(loot))));
        Messages.success(player, "Włamanie udane! Zabrałeś: " + describe(loot) + ". Kaucja wróciła do Ciebie.");
    }

    private void lose(Session s, Player player, String reason) {
        // A failed attempt does not start the plot's cooldown: only a successful raid does.
        store.updateCommitted(old -> old.withThief(s.thief.toString(), t -> t.lost()))
                .exceptionally(failure -> {
                    plugin.getLogger().log(Level.WARNING, "Napad: nie zapisano porażki " + s.id, failure);
                    return null;
                });
        if (s.catcher == null) economy.change(s.owner, s.ownerName, EconomyManager.Currency.MONEY, RaidRules.BAIL_CENTS, false,
                "raid:" + s.id + ":pay", "RAID").exceptionally(error -> {
            plugin.getLogger().log(Level.SEVERE, "Napad: nie wypłacono kaucji właścicielowi " + s.id, error);
            return null;
        });
        if (player != null && player.isOnline()) {
            CoreSounds.play(player, CoreSounds.RAID_FAIL, 1.0f, 1.0f);
            Messages.error(player, "Włamanie nieudane: " + reason + " Kaucja " + EconomyManager.format(RaidRules.BAIL_CENTS) + " przepada.");
        }
        boolean caught = s.catcher != null;
        broadcast(pl.lokos.core.helpers.ChatCard.TIP, "Napad odparty", caught ? s.catcherName : s.ownerName,
                caught ? "Złapany złodziej: &#FFE47A" + s.thiefName : "Złodziej &#FFE47A" + s.thiefName + "&#E8EEF6 odszedł z niczym",
                caught ? "Magazyn gracza &#FFE47A" + s.ownerName + "&#E8EEF6 jest cały" : "Magazyn jest cały");
        chronicle(new RaidState.Chronicle(System.currentTimeMillis(), s.thiefName, s.ownerName, true, "", 0L, s.catcherName));
        discordPost("🛡 Obrona udana", caught
                ? "**" + s.catcherName + "** złapał **" + s.thiefName + "** na gorącym uczynku. Magazyn gracza **" + s.ownerName + "** jest cały."
                : "**" + s.thiefName + "** nie otworzył zamku magazynu gracza **" + s.ownerName + "**.", 0x89E5B0);
        if (caught) {
            UUID catcher = s.catcher;
            String catcherName = s.catcherName;
            economy.change(catcher, catcherName, EconomyManager.Currency.MONEY, RaidRules.DEFENSE_REWARD_CENTS, false,
                    "raid:" + s.id + ":defense", "RAID").whenComplete((ok, error) -> main(() -> {
                if (error != null) {
                    plugin.getLogger().log(Level.WARNING, "Napad: nie wypłacono nagrody za obronę " + s.id, error);
                    return;
                }
                Player hero = Bukkit.getPlayer(catcher);
                if (hero == null) return;
                hero.showTitle(Title.title(Colors.color("&#89E5B0🛡 Obrona udana!"),
                        Colors.color("&7Nagroda: &f" + EconomyManager.format(RaidRules.DEFENSE_REWARD_CENTS))));
                Messages.success(hero, "Złapałeś złodzieja! Nagroda za obronę: " + EconomyManager.format(RaidRules.DEFENSE_REWARD_CENTS) + ".");
            }));
        }
        PlotsState.Plot defended = plots.state().plots().get(s.plotId);
        if (defended != null)
            for (UUID member : plots.memberIds(defended)) {
                Player online = Bukkit.getPlayer(member);
                if (online != null) CoreSounds.play(online, CoreSounds.RAID_DEFENDED, 1.0f, 1.0f);
            }
        tellMembers(s, "&#89E5B0🛡 Magazyn obroniony! " + s.thiefName + " nie dał rady otworzyć zamku. "
                + (caught ? s.catcherName : "Właściciel") + " dostaje jego kaucję: " + EconomyManager.format(RaidRules.BAIL_CENTS) + ".");
    }

    private void alarm(Session s) {
        s.alarmed = true;
        PlotsState.Plot plot = plots.state().plots().get(s.plotId);
        if (plot == null) return;
        Player thief = Bukkit.getPlayer(s.thief);
        Location seen = thief != null && thief.isOnline() ? thief.getLocation() : s.core;
        String where = seen.getBlockX() + ", " + seen.getBlockY() + ", " + seen.getBlockZ();
        for (UUID member : plots.memberIds(plot)) {
            Player online = Bukkit.getPlayer(member);
            if (online != null) {
                CoreSounds.play(online, CoreSounds.RAID_ALARM, 1.0f, 1.0f);
                online.showTitle(Title.title(Colors.color("&#FF727F🚨 WŁAMANIE!"),
                        Colors.color("&7" + s.thiefName + " otwiera zamek Twojego rdzenia")));
                online.sendMessage(pl.lokos.core.helpers.ChatCard.titled("Włamanie na działkę").accent(pl.lokos.core.helpers.ChatCard.ALERT).icon(online, "[uwaga]")
                        .line("Miejsce: &#FFE47A" + where)
                        .line("Złap złodzieja, zanim skończy. Każde trafienie psuje mu wytrych.").build());
                continue;
            }
            long now = System.currentTimeMillis();
            Long last = offlineAlarmAt.get(s.plotId);
            if (last != null && now - last < 10 * 60_000L) continue;
            offlineAlarmAt.put(s.plotId, now);
            offlineAlarm.accept(member, s.thiefName + " próbuje okraść magazyn Twojej działki (" + where + "). Wejdź na serwer!");
        }
    }

    /** Server-wide chat line with a short quiet cue; never includes coordinates or loot. */
    private void broadcast(String accent, String title, String who, String... lines) {
        for (Player online : Bukkit.getOnlinePlayers()) {
            var card = pl.lokos.core.helpers.ChatCard.titled(title).accent(accent).icon(online, accent.equals(pl.lokos.core.helpers.ChatCard.TIP) ? "[puchar]" : "[uwaga]").subject(who);
            for (String line : lines) card.line(line);
            online.sendMessage(card.command("/napad").build());
            CoreSounds.play(online, CoreSounds.RAID_ALERT, 0.5f, 1.0f);
        }
    }

    private void tellMembers(Session s, String message) {
        PlotsState.Plot plot = plots.state().plots().get(s.plotId);
        if (plot == null) return;
        for (UUID member : plots.memberIds(plot)) {
            Player online = Bukkit.getPlayer(member);
            if (online != null) online.sendMessage(Colors.color(message));
        }
    }

    static String describe(Map<String, Integer> loot) {
        List<String> parts = new ArrayList<>();
        for (var entry : loot.entrySet())
            parts.add(entry.getValue() + "× " + pl.lokos.core.market.MarketMaterialNames.name(entry.getKey()));
        return String.join(", ", parts);
    }

    // ------------------------------------------------------------------ owner actions (used by the /napad menu)
    /** Spends Pieczęcie Strażnika from the owner's inventory to raise the guard of the plot by one level. */
    public void upgrade(Player player) {
        upgrade(player, plots.managed(player));
    }

    /** Strengthens the guard of {@code plot}; its owner or a manager may. */
    public void upgrade(Player player, PlotsState.Plot plot) {
        if (plot == null || !plot.manager(player.getUniqueId())) {
            Messages.error(player, "Strażnika ustawia właściciel albo zarządca działki.");
            return;
        }
        long now = System.currentTimeMillis();
        int level = state().plot(plot.id()).guard();
        if (level >= RaidRules.MAX_GUARD) {
            Messages.info(player, "Strażnik ma już maksymalny poziom.");
            return;
        }
        if (byPlot.containsKey(plot.id())) {
            Messages.error(player, "Ktoś właśnie włamuje się do Twojej działki.");
            return;
        }
        int need = RaidRules.sealsFor(level + 1);
        if (count(player, "raid_guard_seal") < need) {
            Messages.error(player, "Potrzebujesz " + need + " Pieczęci Strażnika (receptura: /crafting → Działkowe).");
            return;
        }
        removeSeals(player, need);
        store.updateCommitted(old -> {
            if (old.plot(plot.id()).guard() != level) throw new IllegalStateException("Poziom już się zmienił.");
            return old.withPlot(plot.id(), p -> p.withGuard(level + 1));
        }).whenComplete((ignored, error) -> main(() -> {
            if (error != null) {
                for (int i = 0; i < need; i++) giveBack(player, items.create("raid_guard_seal"));
                Messages.error(player, "Nie udało się wzmocnić zamku. Pieczęcie wróciły do Ciebie.");
                return;
            }
            Messages.success(player, "Zamek wzmocniony: Strażnik " + (level + 1) + "/" + RaidRules.MAX_GUARD + ". Łup z napadu: "
                    + (int) Math.round(RaidRules.rate(level + 1) * 100) + "% surowców.");
            CoreSounds.play(player, CoreSounds.RAID_DEFENDED, 0.8f, 1.1f);
        }));
    }

    /** Moves the raid window to the next preset; it applies after 24 hours so nobody dodges a planned raid. */
    public void changeWindow(Player player) {
        changeWindow(player, plots.managed(player));
    }

    /** Plots whose window payment is in flight, so a double click never pays twice. */
    private final java.util.Set<String> windowPaying = new java.util.HashSet<>();

    /**
     * Same for the plot given; its owner or a manager may. Moving the window must first be unlocked once, and every move
     * costs materials too; both are paid from the plot warehouse, like the other plot upgrades. A move goes to the
     * next preset, {@link RaidRules#WINDOW_STEP} hours later, and applies after 24 hours.
     */
    public void changeWindow(Player player, PlotsState.Plot plot) {
        if (plot == null || !plot.manager(player.getUniqueId())) {
            Messages.error(player, "Okno napadów ustawia właściciel albo zarządca działki.");
            return;
        }
        if (byPlot.containsKey(plot.id())) {
            Messages.error(player, "Ktoś właśnie włamuje się do Twojej działki.");
            return;
        }
        if (!windowPaying.add(plot.id())) return;
        long now = System.currentTimeMillis();
        RaidState.Plot raid = state().plot(plot.id()).settled(now);
        boolean unlock = !raid.windowUnlocked();
        java.util.Map<String, Integer> cost = unlock ? RaidRules.WINDOW_UNLOCK_COST : RaidRules.WINDOW_MOVE_COST;
        int current = raid.pendingStart() != 0 ? raid.pendingStart() : RaidRules.effectiveStart(raid, now);
        int next = RaidRules.nextPreset(current);
        long at = now + RaidRules.WINDOW_CHANGE_DELAY;
        String detail = unlock ? "Odblokowanie zmiany okna napadów"
                : "Okno napadów → " + RaidRules.windowText(next);
        plots.payFromWarehouse(plot.id(), cost, "NAPAD", detail).whenComplete((paid, payError) -> main(() -> {
            if (payError != null) {
                windowPaying.remove(plot.id());
                Throwable root = payError;
                while (root.getCause() != null) root = root.getCause();
                String reason = root instanceof IllegalArgumentException && root.getMessage() != null
                        ? root.getMessage() : "Nie udało się pobrać surowców z magazynu.";
                Messages.error(player, reason + " Koszt: " + PlotsManager.costText(cost) + ".");
                return;
            }
            store.updateCommitted(old -> old.withPlot(plot.id(), p -> {
                RaidState.Plot settled = p.settled(now);
                return unlock ? settled.unlocked() : settled.withPending(next, at);
            })).whenComplete((ignored, error) -> main(() -> {
                windowPaying.remove(plot.id());
                if (error != null) {
                    plots.refundToWarehouse(plot.id(), cost, "Zwrot: " + detail);
                    Messages.error(player, "Nie udało się zapisać zmiany. Surowce wrócą do magazynu.");
                    return;
                }
                if (unlock) {
                    Messages.success(player, "Odblokowano zmianę okna napadów. Każde przesunięcie o "
                            + RaidRules.WINDOW_STEP + " h kosztuje " + PlotsManager.costText(RaidRules.WINDOW_MOVE_COST)
                            + " z magazynu.");
                    return;
                }
                Messages.success(player, "Nowe okno napadów: " + RaidRules.windowText(next)
                        + ". Zacznie obowiązywać za 24 godziny. Pobrano z magazynu: " + PlotsManager.costText(cost) + ".");
            }));
        }));
    }

    int count(Player player, String id) {
        int total = 0;
        for (ItemStack stack : player.getInventory().getContents())
            if (stack != null && items.isSpecial(stack, id)) total += stack.getAmount();
        return total;
    }

    private void removeSeals(Player player, int amount) {
        int left = amount;
        ItemStack[] contents = player.getInventory().getContents();
        for (int slot = 0; slot < contents.length && left > 0; slot++) {
            ItemStack stack = contents[slot];
            if (stack == null || !items.isSpecial(stack, "raid_guard_seal")) continue;
            int take = Math.min(left, stack.getAmount());
            left -= take;
            if (take >= stack.getAmount()) player.getInventory().setItem(slot, null);
            else stack.setAmount(stack.getAmount() - take);
        }
    }

    /** Top raiders by loot value. */
    public List<Map.Entry<String, RaidState.Thief>> top(int limit) {
        List<Map.Entry<String, RaidState.Thief>> rows = new ArrayList<>(state().thieves().entrySet());
        rows.removeIf(entry -> entry.getValue().wins() + entry.getValue().fails() == 0);
        rows.sort((a, b) -> Long.compare(b.getValue().loot(), a.getValue().loot()));
        return rows.subList(0, Math.min(limit, rows.size()));
    }

    public PlotsManager plots() {
        return plots;
    }

    public SpecialItemService items() {
        return items;
    }
}
