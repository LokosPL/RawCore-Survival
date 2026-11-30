package pl.lokos.core.zone;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.events.StateFile;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RegionManager;
import pl.lokos.core.region.Region;
import pl.lokos.core.plots.PlotPolitics;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.plots.PlotsState;

import java.io.IOException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * "Wojna o Strefę": a zone at the spawn is held by the side (a plot or a group of allied plots) that has strictly more
 * players inside. The holder scores a point every 10 s; every Monday (Warsaw time) the three best plots of the week
 * are rewarded per member. Pacts matter: allied plots fight as one side.
 *
 * <p>Nobody places the zone: it is the circle inscribed in the spawn region (the configured main spawn, otherwise a
 * region named spawn) and follows the region when it changes. Without such a region the war simply waits.
 */
public final class ZoneService {
    private final JavaPlugin plugin;
    private final PlotsManager plots;
    private final RegionManager regions;
    private final EconomyManager economy;
    private final Predicate<Player> allowed;
    private final StateFile<ZoneState> store;
    private final BukkitTask ticker;
    private int seconds;
    private boolean rolling;
    /** Text shown to players inside the zone, refreshed every second. */
    private String status = "";
    /** Zone line of each player inside the zone, painted by the shared HUD (PlayerStatusBar), never a raw action bar. */
    private final Map<UUID, String> hud = new java.util.concurrent.ConcurrentHashMap<>();

    /** Where the zone is right now: the world, the centre and the radius. */
    public record Zone(UUID world, double x, double y, double z, int radius) {}

    public ZoneService(JavaPlugin plugin, DatabaseExecutor database, PlotsManager plots, RegionManager regions,
                       EconomyManager economy, Predicate<Player> allowed) throws IOException {
        this.plugin = plugin;
        this.plots = plots;
        this.regions = regions;
        this.economy = economy;
        this.allowed = allowed;
        this.store = new StateFile<>(plugin.getDataFolder().toPath(), "SpawnZoneState.json", ZoneState.class,
                ZoneState::new, ZoneState::validate, database);
        this.ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    public CompletableFuture<Void> ready() {
        return store.ready();
    }

    public ZoneState state() {
        return store.get();
    }

    public void close() {
        ticker.cancel();
        store.close();
    }

    /** The zone derived from the spawn region, or null when there is no such region (yet). */
    public Zone zone() {
        if (!regions.ready()) return null;
        Region region = regions.mainSpawn();
        if (region == null)
            for (Region candidate : regions.index().all().values())
                if (ZoneRules.isSpawnName(candidate.name())) {
                    region = candidate;
                    break;
                }
        if (region == null) return null;
        World world = Bukkit.getWorld(region.world());
        if (world == null) return null;
        ZoneRules.Area area = ZoneRules.areaOf(region.minX(), region.maxX(), region.minZ(), region.maxZ());
        double y = region.spawn() != null ? region.spawn().y() : world.getSpawnLocation().getY();
        return new Zone(region.world(), area.x(), y, area.z(), area.radius());
    }

    private boolean inside(Player player, Zone zone) {
        Location at = player.getLocation();
        if (at.getWorld() == null || !at.getWorld().getUID().equals(zone.world())) return false;
        double dx = at.getX() - zone.x(), dz = at.getZ() - zone.z();
        return dx * dx + dz * dz <= (double) zone.radius() * zone.radius() && Math.abs(at.getY() - zone.y()) <= 64;
    }

    private void tick() {
        if (!store.ready().isDone() || store.ready().isCompletedExceptionally()) return;
        seconds++;
        ZoneState data = store.get();
        long now = System.currentTimeMillis();
        String week = ZoneRules.weekKey(now);
        if (!data.week().equals(week)) rollover(data, week);
        Zone zone = zone();
        if (zone == null) { hud.clear(); return; }
        Map<String, Integer> present = new HashMap<>();
        List<Player> inZone = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.isDead() || player.getGameMode() != GameMode.SURVIVAL || !inside(player, zone) || !allowed.test(player)) continue;
            inZone.add(player);
            PlotsState.Plot plot = plots.memberPlot(player);
            if (plot != null) present.merge(plot.id(), 1, Integer::sum);
        }
        PlotsState state = plots.state();
        List<ZoneRules.Team> teams = ZoneRules.teams(present, (a, b) -> PlotPolitics.allied(state, a, b));
        ZoneRules.Team holder = ZoneRules.holder(teams);
        if (holder != null && seconds % ZoneRules.POINT_SECONDS == 0) {
            List<String> scoring = new ArrayList<>(holder.plots());
            int points = pl.lokos.core.events.WeeklyCycle.zoneMultiplier(now);
            store.updateCommitted(s -> s.scored(scoring, points)).exceptionally(error -> {
                plugin.getLogger().log(Level.WARNING, "Strefa: nie zapisano punktu", error);
                return null;
            });
        }
        status = describe(teams, holder, state);
        Map<UUID, String> next = new HashMap<>();
        for (Player player : inZone) {
            PlotsState.Plot own = plots.memberPlot(player);
            long mine = own == null ? 0 : data.points().getOrDefault(own.id(), 0L);
            next.put(player.getUniqueId(), own == null
                    ? "&#FFE47A⚔ Wojna o Strefę &#BBC8D7• załóż działkę, aby punktować"
                    : status + " &#BBC8D7• Twoje punkty: &#FAFAF7" + mine
                    + (pl.lokos.core.events.WeeklyCycle.zoneMultiplier(now) > 1 ? " &#BBC8D7• &#FF727F&lPIĄTEK ×2" : ""));
        }
        hud.keySet().retainAll(next.keySet());
        hud.putAll(next);
        if (seconds % 2 == 0) drawBorder(zone);
    }

    /** The zone line for this player (null outside the zone). */
    public String hud(Player player) {
        return player == null ? null : hud.get(player.getUniqueId());
    }
    /** "Strefa wojny" while the player stands in the zone: shown next to "Spawn" in the location row. */
    public String place(Player player) {
        return player != null && hud.containsKey(player.getUniqueId()) ? "Strefa wojny" : null;
    }

    private String describe(List<ZoneRules.Team> teams, ZoneRules.Team holder, PlotsState state) {
        if (teams.isEmpty()) return "&#FFE47A⚔ Strefa wolna";
        if (holder == null) return "&#FF727F⚔ Strefa sporna";
        PlotsState.Plot lead = state.plots().get(holder.key());
        String name = lead == null ? "?" : lead.ownerName();
        return "&#89E5B0⚔ Strefę trzyma &#FAFAF7" + name + (holder.plots().size() > 1 ? " &#BBC8D7i sojusznicy" : "") + " &#BBC8D7(" + holder.players() + ")";
    }

    private void drawBorder(Zone zone) {
        World world = Bukkit.getWorld(zone.world());
        if (world == null) return;
        int points = Math.min(96, Math.max(24, zone.radius() * 3));
        for (Player player : world.getPlayers()) {
            Location at = player.getLocation();
            double dx = at.getX() - zone.x(), dz = at.getZ() - zone.z();
            double far = zone.radius() + 48;
            if (dx * dx + dz * dz > far * far) continue;
            for (int i = 0; i < points; i++) {
                double angle = Math.PI * 2 * i / points;
                player.spawnParticle(Particle.END_ROD, zone.x() + Math.cos(angle) * zone.radius(), at.getY() + 1.0,
                        zone.z() + Math.sin(angle) * zone.radius(), 1, 0, 0.6, 0, 0);
            }
        }
    }

    // ------------------------------------------------------------------ the weekly reward
    private void rollover(ZoneState old, String week) {
        if (rolling) return;
        rolling = true;
        List<Map.Entry<String, Long>> podium = old.week().isEmpty() ? List.of() : ZoneRules.podium(old.points());
        List<ZoneState.Winner> winners = new ArrayList<>();
        List<CompletableFuture<?>> payments = new ArrayList<>();
        try {
            for (int i = 0; i < podium.size(); i++) {
                String plotId = podium.get(i).getKey();
                PlotsState.Plot plot = plots.state().plots().get(plotId);
                winners.add(new ZoneState.Winner(plotId, plot == null ? "?" : plot.ownerName(), podium.get(i).getValue()));
                if (plot == null) continue;
                for (UUID member : plots.memberIds(plot))
                    payments.add(economy.change(member, economy.knownName(member), EconomyManager.Currency.MONEY,
                            ZoneRules.REWARD_CENTS[i], false, "zone:" + old.week() + ":" + member, "STREFA"));
            }
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.SEVERE, "Strefa: nie przygotowano nagród za " + old.week(), failure);
            rolling = false;
            return;
        }
        // Transaction ids are unique per week and player, so a retry after a failure never pays twice.
        CompletableFuture.allOf(payments.toArray(new CompletableFuture[0])).whenComplete((ignored, error) -> {
            if (error != null) {
                plugin.getLogger().log(Level.SEVERE, "Strefa: wypłata nagród za " + old.week() + " nieudana; ponowię.", error);
                main(() -> rolling = false);
                return;
            }
            store.updateCommitted(s -> s.week().equals(old.week()) ? s.rolled(week, winners) : s)
                    .whenComplete((done, failure) -> main(() -> {
                        rolling = false;
                        if (failure != null) {
                            plugin.getLogger().log(Level.SEVERE, "Strefa: nie zapisano nowego tygodnia", failure);
                            return;
                        }
                        announce(old.week(), winners);
                    }));
        });
    }

    private void announce(String week, List<ZoneState.Winner> winners) {
        if (winners.isEmpty()) return;
        StringBuilder text = new StringBuilder("&#FFE47A⚔ Koniec tygodnia w Strefie! ");
        for (int i = 0; i < winners.size(); i++)
            text.append(i == 0 ? "" : " &8• ").append("&f").append(i + 1).append(". &#89E5B0").append(winners.get(i).ownerName());
        text.append(" &7— nagrody trafiły do członków działek.");
        for (Player player : Bukkit.getOnlinePlayers()) player.sendMessage(Colors.color(text.toString()));
        plugin.getLogger().info("ZONE week=" + week + " winners=" + winners);
    }

    private void main(Runnable task) {
        if (Bukkit.isPrimaryThread()) task.run();
        else try {
            Bukkit.getScheduler().runTask(plugin, task);
        } catch (org.bukkit.plugin.IllegalPluginAccessException stopped) {
            // shutting down
        }
    }

    // ------------------------------------------------------------------ command
    public void info(Player player) {
        ZoneState data = state();
        Messages.title(player, "Wojna o Strefę");
        Zone zone = zone();
        if (zone == null) {
            Messages.line(player, "&7Strefa ruszy sama, gdy na serwerze będzie region spawn.");
            return;
        }
        ZonedDateTime now = Instant.now().atZone(ZoneRules.ZONE);
        ZonedDateTime end = now.with(TemporalAdjusters.next(DayOfWeek.MONDAY)).truncatedTo(ChronoUnit.DAYS);
        long hours = ChronoUnit.HOURS.between(now, end);
        Messages.line(player, "&7Wejdź do strefy z działką (&f" + (int) zone.x() + ", " + (int) zone.z() + "&7, promień &f" + zone.radius()
                + "&7). Strefę trzyma strona z &fwiększą&7 liczbą graczy (sojusznicy liczą się razem) - punkt co "
                + ZoneRules.POINT_SECONDS + " s.");
        Messages.line(player, "&#FF727F⚔ Piątek 18:00–23:00: wojna o Strefę, każdy punkt liczy się podwójnie!");
        Messages.line(player, "&7Koniec tygodnia za &f" + (hours / 24) + " d " + (hours % 24) + " h&7. Nagroda za miejsca 1-3: &f"
                + EconomyManager.format(ZoneRules.REWARD_CENTS[0]) + "&7/&f" + EconomyManager.format(ZoneRules.REWARD_CENTS[1]) + "&7/&f"
                + EconomyManager.format(ZoneRules.REWARD_CENTS[2]) + " &7dla każdego członka działki (min. " + ZoneRules.MIN_POINTS + " pkt).");
        List<Map.Entry<String, Long>> rows = new ArrayList<>(data.points().entrySet());
        rows.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        if (rows.isEmpty()) Messages.line(player, "&7W tym tygodniu nikt jeszcze nie punktuje.");
        for (int i = 0; i < Math.min(5, rows.size()); i++) {
            PlotsState.Plot plot = plots.state().plots().get(rows.get(i).getKey());
            Messages.line(player, "&f" + (i + 1) + ". &#FFE47A" + (plot == null ? "?" : plot.ownerName()) + " &8- &f" + rows.get(i).getValue() + " pkt");
        }
        if (!data.lastWinners().isEmpty()) {
            StringBuilder last = new StringBuilder("&7Zeszły tydzień (" + data.lastWeek() + "): ");
            for (int i = 0; i < data.lastWinners().size(); i++)
                last.append(i == 0 ? "" : ", ").append("&f").append(i + 1).append(". ").append(data.lastWinners().get(i).ownerName());
            Messages.line(player, last.toString());
        }
    }
}
