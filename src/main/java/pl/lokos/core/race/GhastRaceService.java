package pl.lokos.core.race;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.events.StateFile;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.Messages;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * "Wyścig Ghastów": administrators lay out a track of gates; anyone riding a (Happy) Ghast who flies through the first gate starts
 * the clock and must pass the remaining gates in order. The best time of every rider is kept per track.
 */
public final class GhastRaceService implements Listener {
    private static final class Run {
        final String track;
        final long startedAt;
        long lastGateAt;
        int next = 1;

        Run(String track, long now) {
            this.track = track;
            this.startedAt = now;
            this.lastGateAt = now;
        }
    }

    private final JavaPlugin plugin;
    private final Predicate<Player> allowed;
    private final StateFile<RaceState> store;
    private final Map<UUID, Run> runs = new HashMap<>();
    private final BukkitTask ticker;
    private int ticks;

    public GhastRaceService(JavaPlugin plugin, DatabaseExecutor database, Predicate<Player> allowed) throws IOException {
        this.plugin = plugin;
        this.allowed = allowed;
        this.store = new StateFile<>(plugin.getDataFolder().toPath(), "GhastRaceState.json", RaceState.class,
                RaceState::new, RaceState::validate, database);
        this.ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 4L, 4L);
    }

    public CompletableFuture<Void> ready() {
        return store.ready();
    }

    public RaceState state() {
        return store.get();
    }

    public void close() {
        ticker.cancel();
        runs.clear();
        store.close();
    }

    private static boolean riding(Player player) {
        return player.isOnline() && !player.isDead() && player.getVehicle() instanceof HappyGhast;
    }

    private void tick() {
        if (!store.ready().isDone() || store.ready().isCompletedExceptionally()) return;
        ticks++;
        RaceState state = store.get();
        if (state.tracks().isEmpty() && runs.isEmpty()) return;
        long now = System.currentTimeMillis();
        for (Player player : Bukkit.getOnlinePlayers()) {
            try {
                step(player, state, now);
            } catch (RuntimeException failure) {
                plugin.getLogger().log(Level.WARNING, "Wyścig: błąd gracza " + player.getName(), failure);
                runs.remove(player.getUniqueId());
            }
        }
        if (ticks % 5 == 0) drawGates(state);
    }

    private void step(Player player, RaceState state, long now) {
        UUID id = player.getUniqueId();
        Run run = runs.get(id);
        if (!riding(player) || !allowed.test(player)) {
            if (run != null) {
                runs.remove(id);
                if (player.isOnline()) Messages.info(player, "Wyścig przerwany: zszedłeś z Ghasta.");
            }
            return;
        }
        Location at = player.getLocation();
        String world = at.getWorld().getUID().toString();
        if (run == null) {
            for (var entry : state.tracks().entrySet()) {
                RaceState.Track track = entry.getValue();
                if (!track.world().equals(world) || track.gates().size() < RaceRules.MIN_GATES) continue;
                RaceState.Gate start = track.gates().get(0);
                if (!RaceRules.inGate(at.getX(), at.getY(), at.getZ(), start.x(), start.y(), start.z())) continue;
                runs.put(id, new Run(entry.getKey(), now));
                player.playSound(at, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, SoundCategory.PLAYERS, 0.8f, 1.2f);
                player.showTitle(net.kyori.adventure.title.Title.title(Colors.color("&#89E5B0🏁 START!"),
                        Colors.color("&7Tor „" + entry.getKey() + "” • bramek: " + track.gates().size())));
                return;
            }
            return;
        }
        RaceState.Track track = state.tracks().get(run.track);
        if (track == null || !track.world().equals(world) || now - run.lastGateAt > RaceRules.LEG_TIMEOUT_MS
                || run.next >= track.gates().size()) {
            runs.remove(id);
            Messages.info(player, "Wyścig przerwany: za wolno albo tor się zmienił.");
            return;
        }
        RaceState.Gate gate = track.gates().get(run.next);
        if (RaceRules.inGate(at.getX(), at.getY(), at.getZ(), gate.x(), gate.y(), gate.z())) {
            run.next++;
            run.lastGateAt = now;
            if (run.next >= track.gates().size()) {
                finish(player, run, track, now);
                return;
            }
            player.playSound(at, Sound.BLOCK_NOTE_BLOCK_PLING, SoundCategory.PLAYERS, 0.8f, 0.8f + 0.06f * run.next);
        }
        if (ticks % 2 == 0)
            // Through the shared HUD (its own lane), so it never flickers against the location row.
            pl.lokos.core.manager.ActionBarBridge.live(player, "&#FFE47ABramka " + run.next + "/" + track.gates().size()
                    + " &#BBC8D7• &#FAFAF7" + RaceRules.format(now - run.startedAt), "race", 400L);
    }

    private void finish(Player player, Run run, RaceState.Track track, long now) {
        UUID id = player.getUniqueId();
        runs.remove(id);
        long time = now - run.startedAt;
        RaceState.Best old = track.best().get(id.toString());
        boolean record = old == null || time < old.millis();
        store.updateCommitted(s -> s.finished(run.track, id.toString(), player.getName(), time, now))
                .exceptionally(error -> {
                    plugin.getLogger().log(Level.WARNING, "Wyścig: nie zapisano czasu " + id, error);
                    return null;
                });
        player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.9f, 1.1f);
        player.showTitle(net.kyori.adventure.title.Title.title(Colors.color("&#89E5B0🏁 META!"),
                Colors.color("&7Czas: &f" + RaceRules.format(time) + (record ? " &#FFE47A★ rekord życiowy" : ""))));
        Messages.success(player, "Tor „" + run.track + "”: " + RaceRules.format(time)
                + (old == null ? "" : " (Twój najlepszy: " + RaceRules.format(Math.min(old.millis(), time)) + ")") + ".");
    }

    /** Rings of particles mark the gates for riders nearby. */
    private void drawGates(RaceState state) {
        if (ticks % 10 != 0) return;
        for (Player player : Bukkit.getOnlinePlayers()) {
            Location at = player.getLocation();
            String world = at.getWorld().getUID().toString();
            Run run = runs.get(player.getUniqueId());
            for (var entry : state.tracks().entrySet()) {
                RaceState.Track track = entry.getValue();
                if (!track.world().equals(world)) continue;
                for (int i = 0; i < track.gates().size(); i++) {
                    RaceState.Gate gate = track.gates().get(i);
                    double dx = gate.x() - at.getX(), dz = gate.z() - at.getZ();
                    if (dx * dx + dz * dz > 80 * 80) continue;
                    boolean next = run != null && run.track.equals(entry.getKey()) && run.next == i;
                    Particle particle = i == 0 ? Particle.HAPPY_VILLAGER : next ? Particle.END_ROD : Particle.SOUL_FIRE_FLAME;
                    if (run != null && run.track.equals(entry.getKey()) && i < run.next && i != 0) continue;
                    for (int k = 0; k < 16; k++) {
                        double angle = Math.PI * 2 * k / 16;
                        player.spawnParticle(particle, gate.x() + Math.cos(angle) * RaceRules.GATE_RADIUS * 0.8,
                                gate.y() + Math.sin(angle) * RaceRules.GATE_RADIUS * 0.8, gate.z(), 1, 0, 0, 0, 0);
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ administration
    public void createTrack(Player admin, String name) {
        if (!RaceRules.validName(name)) {
            Messages.error(admin, "Nazwa toru: 2-16 znaków a-z, 0-9, - lub _.");
            return;
        }
        String world = admin.getWorld().getUID().toString();
        store.updateCommitted(old -> {
            if (!old.tracks().containsKey(name) && old.tracks().size() >= RaceRules.MAX_TRACKS)
                throw new IllegalArgumentException("Za dużo torów.");
            return old.with(name, t -> new RaceState.Track(world, List.of(), java.util.Map.of()), world);
        }).whenComplete((ignored, error) -> main(() -> {
            if (error != null) Messages.error(admin, "Nie udało się utworzyć toru (limit " + RaceRules.MAX_TRACKS + ").");
            else Messages.success(admin, "Tor „" + name + "” jest pusty. Dodawaj bramki: /wyscig brama " + name + " (min. " + RaceRules.MIN_GATES + ").");
        }));
    }

    public void addGate(Player admin, String name) {
        RaceState.Track track = state().tracks().get(name);
        if (track == null) {
            Messages.error(admin, "Nie ma takiego toru.");
            return;
        }
        if (!track.world().equals(admin.getWorld().getUID().toString())) {
            Messages.error(admin, "Ta bramka musi być w świecie toru.");
            return;
        }
        if (track.gates().size() >= RaceRules.MAX_GATES) {
            Messages.error(admin, "Maksymalnie " + RaceRules.MAX_GATES + " bramek.");
            return;
        }
        Location at = admin.getLocation();
        RaceState.Gate gate = new RaceState.Gate(Math.round(at.getX() * 2) / 2.0, Math.round(at.getY() * 2) / 2.0, Math.round(at.getZ() * 2) / 2.0);
        store.updateCommitted(old -> old.with(name, t -> t.withGate(gate).clearedBest(), track.world()))
                .whenComplete((ignored, error) -> main(() -> {
                    if (error != null) Messages.error(admin, "Nie udało się dodać bramki.");
                    else Messages.success(admin, "Bramka #" + (track.gates().size() + 1) + " dodana (stare czasy toru wyczyszczono).");
                }));
    }

    public void deleteTrack(Player admin, String name) {
        store.updateCommitted(old -> old.without(name)).whenComplete((ignored, error) -> main(() -> {
            if (error != null) Messages.error(admin, "Nie udało się usunąć toru.");
            else Messages.success(admin, "Tor „" + name + "” usunięty.");
        }));
    }

    // ------------------------------------------------------------------ info
    public void info(Player player, String trackName) {
        RaceState state = state();
        if (state.tracks().isEmpty()) {
            Messages.info(player, "Na serwerze nie ma jeszcze toru wyścigowego.");
            return;
        }
        List<String> names = new ArrayList<>(state.tracks().keySet());
        java.util.Collections.sort(names);
        if (trackName == null || !state.tracks().containsKey(trackName)) {
            Messages.title(player, "Wyścigi Ghastów");
            Messages.line(player, "&7Wsiądź na Ghasta i przeleć przez pierwszą bramkę (zielone kręgi) - start!");
            Messages.line(player, "&7Tory: &f" + String.join("&7, &f", names) + " &8• &7/wyscig <tor> pokazuje ranking.");
            return;
        }
        RaceState.Track track = state.tracks().get(trackName);
        Messages.title(player, "Tor „" + trackName + "” • bramek: " + track.gates().size());
        List<RaceState.Best> top = track.top(RaceRules.TOP);
        if (top.isEmpty()) Messages.line(player, "&7Jeszcze nikt nie ukończył toru. Bądź pierwszy!");
        for (int i = 0; i < top.size(); i++)
            Messages.line(player, "&f" + (i + 1) + ". &#FFE47A" + top.get(i).name() + " &8- &f" + RaceRules.format(top.get(i).millis()));
    }

    public List<String> trackNames() {
        List<String> names = new ArrayList<>(state().tracks().keySet());
        java.util.Collections.sort(names);
        return names;
    }

    private void main(Runnable task) {
        if (Bukkit.isPrimaryThread()) task.run();
        else try {
            Bukkit.getScheduler().runTask(plugin, task);
        } catch (org.bukkit.plugin.IllegalPluginAccessException stopped) {
            // shutting down
        }
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        runs.remove(event.getPlayer().getUniqueId());
    }
}
