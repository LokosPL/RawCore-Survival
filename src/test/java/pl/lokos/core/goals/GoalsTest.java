package pl.lokos.core.goals;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.crates.CrateType;
import pl.lokos.core.database.*;
import pl.lokos.core.economy.EconomyState;
import pl.lokos.core.goals.GoalRules.Day;
import pl.lokos.core.goals.GoalRules.Tier;
import pl.lokos.core.goals.GoalRules.Track;
import pl.lokos.core.journey.Settlement;
import pl.lokos.core.pass.BattlePassRules;
import pl.lokos.core.quests.QuestCatalog;

import static org.junit.jupiter.api.Assertions.*;

class GoalsTest {
    @TempDir Path folder;
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000002a");

    @Test void tasksDifferEveryDayAndSwapGivesANewOne() {
        var seen = new HashSet<Track>();
        for (int d = 1; d <= 28; d++) {
            String day = "2027-02-" + (d < 10 ? "0" + d : d);
            var today = Day.fresh(PLAYER, day, Map.of());
            assertEquals(3, Set.copyOf(today.tracks()).size());
            assertEquals(today, Day.fresh(PLAYER, day, Map.of()), "ten sam dzień to te same zadania");
            seen.addAll(today.tracks());
            var swapped = today.swap(PLAYER, 1, Map.of());
            assertEquals(3, Set.copyOf(swapped.tracks()).size());
            assertFalse(today.tracks().contains(swapped.tracks().get(1)));
            assertThrows(IllegalArgumentException.class, () -> swapped.swap(PLAYER, 0, Map.of()));
        }
        assertEquals(8, seen.size(), "każde zadanie trafia się w ciągu miesiąca");
        assertEquals("2027-02-01", GoalRules.monday("2027-02-07"));
    }

    @Test void progressCountsFromTheStartOfTheDay() {
        var day = new Day("2027-02-01", List.of(Track.ORES, Track.MOBS, Track.FISH), List.of(1000L, 50L, 5L), 0, false);
        assertEquals(0, day.progress(0, Map.of(Track.ORES, 1000L)));
        assertEquals(15, day.progress(0, Map.of(Track.ORES, 1015L)));
        assertEquals(Track.ORES.daily, day.progress(0, Map.of(Track.ORES, 9000L)));
        assertEquals(7, day.progress(1, Map.of(Track.MOBS, 7L)), "wyzerowane statystyki nie blokują zadania");
        assertEquals(day, Day.read(day.day(), day.write(), 0, false));
    }

    @Test void achievementsGrowAndTheFirstOnesComeQuickly() {
        for (Track track : Track.values()) {
            for (int n = 2; n <= GoalRules.TIERS; n++) assertTrue(track.tier(n) >= 2 * track.tier(n - 1) || track == Track.DAYS && track.tier(n) > track.tier(n - 1), track + " " + n);
            if (track.daily > 0) assertTrue(track.tier(1) <= 5L * track.daily, track + ": pierwszy próg w kilka dni");
        }
        assertEquals(CrateType.SPECJALNA, GoalRules.reward(6).key());
        assertEquals(List.of(new Tier(Track.FISH, 1), new Tier(Track.FISH, 2)), GoalRules.due(Map.of(Track.FISH, 120L), Set.of()));
        assertEquals("2 500 bloków", GoalRules.amount(Track.STONE, 2500));
        assertEquals("2,5 km", GoalRules.amount(Track.DISTANCE, 2590));
        assertEquals("10 km", GoalRules.amount(Track.DISTANCE, 10_000));
    }

    @Test void nearestGoalsUseTheRealRules() {
        assertEquals(50, NearGoals.pass((BattlePassRules.threshold(10) + BattlePassRules.threshold(11)) / 2).percent(), 1);
        assertTrue(NearGoals.pass(BattlePassRules.threshold(50) + 100).title().contains("mistrzowski 1"));
        assertEquals("Do klucza zostało 1 zlecenie", NearGoals.orders(QuestCatalog.Patron.DRWAL, 19).detail());
        assertNull(NearGoals.orders(QuestCatalog.Patron.DRWAL, 50));
        assertEquals(50, NearGoals.settlement(new Settlement("", "FARM", 0, 500, 300_000, 0, 0)).percent());
        assertNull(NearGoals.settlement(new Settlement("", "FARM", Settlement.MAX_LEVEL, 0, 0, 0, 0)));
    }

    @Test void returningPlayerSeesWhatHisPlotEarned() {
        var left = new ReturnReport.Mark("a", 0, 10_000, 5);
        assertEquals(left, ReturnReport.Mark.read(left.write()));
        assertNull(ReturnReport.Mark.read("stary zapis"));
        long hours = 8 * 3_600_000L;
        var lines = ReturnReport.lines(left, new ReturnReport.Mark("a", hours, 44_000, 1205));
        assertEquals("Nie było Cię 8 h.", lines.getFirst());
        assertTrue(lines.get(1).contains("340") && lines.get(2).contains("1.200"), lines.toString());
        assertTrue(ReturnReport.lines(left, new ReturnReport.Mark("b", hours, 44_000, 1205)).isEmpty(), "inna działka");
        assertTrue(ReturnReport.lines(left, new ReturnReport.Mark("a", hours, 10_000, 5)).isEmpty());
        assertTrue(ReturnReport.lines(left, new ReturnReport.Mark("a", 60_000, 44_000, 5)).isEmpty(), "krótka przerwa");
    }

    @Test void everyTaskDayWeekAndAchievementPaysOnce() {
        String url = "jdbc:sqlite:" + folder.resolve("goals.db");
        Flyway.configure().table("core_schema_history").dataSource(url, "", "").locations("classpath:db/migration/sqlite").load().migrate();
        DatabaseExecutor db = new DatabaseExecutor() {
            public SqlDialect dialect() { return new SqlDialect(DatabaseType.SQLITE); }
            public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> op) {
                try (var c = DriverManager.getConnection(url)) { return CompletableFuture.completedFuture(op.run(c)); }
                catch (SQLException | RuntimeException e) { return CompletableFuture.failedFuture(e); }
            }
        };
        var repository = new GoalRepository(db);
        var before = new EconomyState(Map.of(PLAYER.toString(), new EconomyState.Account("Ala", 0, 0)), List.of(), List.of());
        var after = before.change(PLAYER, "Ala", false, GoalRules.TASK_CENTS, false, "journey:goal", "JOURNEY", 1);
        GoalRepository.Snapshot last = null;
        for (int d = 1; d <= 6; d++) {
            String day = "2027-02-0" + d;
            var state = repository.load(PLAYER, day, Map.of()).join();
            assertEquals(state, repository.load(PLAYER, day, Map.of(Track.ORES, 99L)).join(), "drugie wczytanie nie przesuwa startu");
            for (int task = 0; task < 3; task++) {
                var out = new AtomicReference<GoalRepository.Snapshot>();
                int index = task;
                org.junit.jupiter.api.function.Executable pay = () -> db.query(c -> {
                    c.setAutoCommit(false);
                    try { repository.finish(PLAYER, day, index, state.day().tracks().get(index), out).write(c, before, after); c.commit(); return null; }
                    catch (SQLException error) { c.rollback(); throw error; }
                }).join();
                assertDoesNotThrow(pay);
                assertThrows(CompletionException.class, pay);
                last = out.get();
            }
            assertTrue(last.day().full());
            assertEquals(d, last.week());
        }
        assertEquals(6, last.fullDays());
        assertEquals(6, keys(db, "zwykla"));
        assertEquals(1, keys(db, "premium"), "tydzień płaci raz, za piąty dzień");
        var due = GoalRules.due(Map.of(Track.DAYS, 14L), Set.of());
        assertEquals(2, repository.pay(PLAYER, due).join().size());
        assertTrue(repository.pay(PLAYER, due).join().isEmpty());
        assertEquals(6 + 1 + 3, keys(db, "zwykla"));
        assertEquals(2, repository.load(PLAYER, "2027-02-08", Map.of()).join().paid().size());
        assertEquals(0, repository.load(PLAYER, "2027-02-08", Map.of()).join().week());
    }
    private static int keys(DatabaseExecutor db, String type) {
        return db.query(c -> { try (var p = c.prepareStatement("SELECT COALESCE(SUM(amount),0) FROM core_key_inbox WHERE crate_type=?")) {
            p.setString(1, type); try (var r = p.executeQuery()) { r.next(); return r.getInt(1); }
        } }).join();
    }
}
