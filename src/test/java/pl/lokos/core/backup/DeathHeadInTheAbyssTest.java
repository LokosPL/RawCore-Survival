package pl.lokos.core.backup;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.*;

/** Heads in the Nether and the End: the real service, a small island in the void and a door that closes. */
class DeathHeadInTheAbyssTest {
    private record Db(String url) implements DatabaseExecutor {
        public SqlDialect dialect() { return new SqlDialect(DatabaseType.SQLITE); }
        public synchronized <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> sql) {
            try (var c = java.sql.DriverManager.getConnection(url)) { return CompletableFuture.completedFuture(sql.run(c)); }
            catch (java.sql.SQLException | RuntimeException error) { return CompletableFuture.failedFuture(error); }
        }
    }
    @TempDir Path folder;
    private final Queue<Runnable> work = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean open = new AtomicBoolean(true);
    private final List<String> heard = new ArrayList<>();
    private final UUID id = UUID.randomUUID();
    private Server before;
    private World end;
    private Player player;
    private DeathRemainsService heads;
    private DeathPickupService pickups;

    private static void server(Server value) throws Exception {
        var field = Bukkit.class.getDeclaredField("server");
        field.setAccessible(true);
        field.set(null, value);
    }
    @BeforeEach void start() throws Exception {
        String url = "jdbc:sqlite:" + folder.resolve("heads.sqlite");
        Flyway.configure().dataSource(url, "", "").table("core_schema_history").locations("classpath:db/migration/sqlite").load().migrate();
        var db = new Db(url);
        before = Bukkit.getServer();
        Server server = mock(Server.class);
        var scheduler = mock(BukkitScheduler.class);
        when(server.getLogger()).thenReturn(Logger.getLogger("heads"));
        when(server.getScheduler()).thenReturn(scheduler);
        when(server.isPrimaryThread()).thenReturn(true);
        when(scheduler.runTask(any(), any(Runnable.class))).thenAnswer(call -> { work.add(call.getArgument(1)); return mock(BukkitTask.class); });
        when(scheduler.runTaskTimer(any(), any(Runnable.class), anyLong(), anyLong())).thenReturn(mock(BukkitTask.class));
        end = mock(World.class);
        when(end.getUID()).thenReturn(UUID.randomUUID());
        when(end.getName()).thenReturn("otchlan_end");
        when(end.getEnvironment()).thenReturn(World.Environment.THE_END);
        when(end.getMinHeight()).thenReturn(0);
        when(end.getMaxHeight()).thenReturn(256);
        when(server.getWorld(end.getUID())).thenReturn(end);
        when(server.getWorlds()).thenReturn(List.of(end));
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getWorld()).thenReturn(end);
        when(player.getOpenInventory()).thenReturn(mock(org.bukkit.inventory.InventoryView.class, RETURNS_DEEP_STUBS));
        when(player.isOnGround()).thenReturn(true);
        when(player.getLocation()).thenAnswer(call -> new Location(end, 4.5, 71, .5));
        doAnswer(call -> { heard.add(PlainTextComponentSerializer.plainText().serialize(call.getArgument(0, Component.class))); return null; }).when(player).sendMessage(any(Component.class));
        doReturn(List.of(player)).when(server).getOnlinePlayers();
        when(server.getPlayer(id)).thenReturn(player);
        server(server);
        var plugin = mock(JavaPlugin.class);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("heads"));
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getName()).thenReturn("core");
        when(plugin.namespace()).thenReturn("core");
        heads = new DeathRemainsService(plugin, folder, db, new DeathRecordRepository(db));
        pickups = new DeathPickupService(plugin, folder, db, mock(DeathRemainsClaimService.class), at -> false, who -> true);
        // An island 11 blocks wide at height 70, nothing else.
        heads.terrain = world -> (x, y, z) -> y == 70 && Math.abs(x) <= 5 && Math.abs(z) <= 5 ? DeathRemainsPlacement.Cell.SOLID : DeathRemainsPlacement.Cell.AIR;
        heads.setPickups(pickups);
        heads.setAuthenticated(who -> true);
        heads.setAbyss(world -> open.get());
        heads.ready().join();
        until(pickups::ready);
    }
    @AfterEach void stop() throws Exception {
        heads.close();
        pickups.close();
        server(before);
    }
    private void until(BooleanSupplier done) throws Exception {
        for (int i = 0; i < 400; i++) {
            for (Runnable next; (next = work.poll()) != null; ) next.run();
            if (done.getAsBoolean()) return;
            Thread.sleep(10);
        }
        fail("nothing happened, heard: " + heard);
    }
    private DeathRecordRepository.Capture death(int x, int y, int z) {
        return new DeathRecordRepository.Capture(UUID.randomUUID(), id, "Fjut", System.currentTimeMillis(), end.getUID(), end.getName(), x, y, z, "VOID", null, null, false, 3, new byte[]{1});
    }

    @Test void aHeadStandsWhereThePlayerDied() {
        var place = heads.place(id, new Location(end, 2.3, 71, -1.4));
        assertTrue(place.renderable());
        assertEquals(new Location(end, 2.3, 71, -1.4), place.point());
    }
    @Test void aFallIntoTheVoidLeavesItAtTheEdge() {
        assertEquals(DeathHeadReason.BRAK_MIEJSCA, heads.place(id, new Location(end, 30, -70, 0)).reason(), "nobody saw him on the ground yet");
        heads.tick();
        var place = heads.place(id, new Location(end, 30, -70, 0));
        assertTrue(place.renderable());
        assertEquals(new Location(end, 4.5, 71, .5), place.point());
    }
    @Test void aClosedAbyssHasNoHeads() {
        open.set(false);
        assertEquals(DeathHeadReason.SWIAT, heads.place(id, new Location(end, 2, 71, 0)).reason());
    }
    @Test void theOwnerHearsWhereItStandsAndGetsEverythingAtSpawnWhenTheDoorCloses() throws Exception {
        heads.tick();
        var death = death(30, -70, 0);
        var place = heads.place(id, new Location(end, 30, -70, 0));
        heads.recorded(death, place.point(), true, new DeathCaptureListener.Skin(null, null), place.reason());
        until(() -> !heard.isEmpty());
        String text = String.join("\n", heard);
        assertTrue(text.contains("• End") && text.contains("X 4 • Y 71 • Z 0"), text);
        assertTrue(text.contains("gdzie ostatnio byłeś na ziemi"), text);
        assertTrue(pickups.waiting(id).isEmpty());
        heads.tick();
        assertEquals(1, heard.size(), "once is enough");

        open.set(false);
        heads.tick();
        until(() -> pickups.waiting(id).containsKey(death.id()));
        var pickup = pickups.waiting(id).get(death.id());
        assertEquals(DeathHeadReason.ZAMKNIETA, pickup.reason());
        assertTrue(pickup.escrowed());
        assertEquals(death.occurredAt() + DeathRemainsWindow.PICKUP_MILLIS, pickup.expires());
        assertTrue(pickups.holds(death.id()), "the public chest has to wait");
        open.set(true);
        heads.tick();
        until(() -> true);
        assertTrue(pickups.holds(death.id()), "it does not go back when the Abyss opens again");
        assertEquals(1, heard.stream().filter(line -> line.contains("GŁÓWKA CZEKA")).count());
        assertEquals(1, heard.stream().filter(line -> line.contains("RZECZY SĄ BEZPIECZNE")).count());
    }
    @Test void theCardSaysWhatToDoNow() {
        var plain = PlainTextComponentSerializer.plainText();
        String away = plain.serialize(DeathPickupService.card(DeathHeadReason.BRAK_MIEJSCA, 16, false).build());
        assertTrue(away.contains("Wróć na spawn") && away.contains("Odbierz rzeczy") && away.contains("16 min"), away);
        String here = plain.serialize(DeathPickupService.card(DeathHeadReason.ZAMKNIETA, 16, true).build());
        assertFalse(here.contains("Wróć na spawn"), here);
        // Every sentence fits in one line: no single words below each other.
        for (var reason : DeathHeadReason.values()) assertEquals(3, rows(plain.serialize(DeathPickupService.card(reason, 30, false).build())), reason.name());
        assertEquals(4, rows(plain.serialize(DeathRemainsService.card(org.bukkit.World.Environment.THE_END, -1200, 64, -1300, "02:40", true, false).build())));
        assertEquals(2, rows(plain.serialize(DeathRemainsService.card(org.bukkit.World.Environment.NETHER, 120, 64, -300, "02:40", false, true).build())));
        String home = plain.serialize(DeathRemainsService.card(org.bukkit.World.Environment.NORMAL, 512, 71, -88, "02:58", false, false).build());
        assertTrue(home.contains("zwykły świat") && home.contains("X 512") && home.contains("Y 71") && home.contains("Z -88"), home);
        assertFalse(home.contains("Nether"), home);
    }
    private static long rows(String card) { return card.lines().filter(line -> line.contains("▏")).count(); }
}
