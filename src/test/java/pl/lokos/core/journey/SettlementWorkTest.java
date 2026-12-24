package pl.lokos.core.journey;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.database.DatabaseManager;
import pl.lokos.core.database.DatabaseType;
import pl.lokos.core.database.SqlDialect;

import static org.junit.jupiter.api.Assertions.*;

class SettlementWorkTest {
    @TempDir Path temp;

    @Test void collectedWorkRaisesTheSettlementAndSkipsOtherPlots() {
        DatabaseExecutor database = new DatabaseExecutor() {
            @Override public SqlDialect dialect() { return new SqlDialect(DatabaseType.SQLITE); }
            @Override public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> operation) {
                try (var connection = DriverManager.getConnection("jdbc:sqlite:" + temp.resolve("osada.db"))) {
                    return CompletableFuture.completedFuture(operation.run(connection));
                } catch (Exception error) { return CompletableFuture.failedFuture(error); }
            }
        };
        String plot = UUID.randomUUID().toString(), other = UUID.randomUUID().toString();
        database.query(sql -> {
            try (var statement = sql.createStatement()) {
                statement.execute("CREATE TABLE core_journey_settlements(plot_id TEXT PRIMARY KEY,focus_kind TEXT,level_number INT DEFAULT 0,work_units INT DEFAULT 0,invested_cents INT DEFAULT 0,treasury_cents INT DEFAULT 0,stock_units INT DEFAULT 0)");
                statement.execute("INSERT INTO core_journey_settlements(plot_id,focus_kind,invested_cents) VALUES('" + plot + "','WATCH',500000)");
            }
            return null;
        }).join();
        var repository = new SettlementRepository(database);
        repository.work(Map.of(plot, Map.of("hunt", 100, "harvest", 500), other, Map.of("hunt", 9))).join();
        var after = repository.load(plot).join();
        assertEquals(500, after.work(), "Strażnica: 5 punktów za potwora, 0 za plony");
        assertEquals(50, after.stock());
        repository.work(Map.of(plot, Map.of("abyss", 13))).join();
        after = repository.load(plot).join();
        assertEquals(1, after.level());
        assertEquals(20, after.work());
        assertNull(repository.load(other).join());

        database.query(sql -> {
            try (var statement = sql.createStatement()) {
                statement.execute("UPDATE core_journey_settlements SET level_number=3,work_units=4900,invested_cents=1200000");
            }
            return null;
        }).join();
        repository.work(Map.of(plot, Map.of("abyss", 5))).join();
        repository.work(Map.of(plot, Map.of("abyss", 5))).join();
        assertEquals(4, repository.load(plot).join().level());
    }

    /** The keys belong to the plot: they wait in its treasury, one for each person, and every level pays once. */
    @Test void aNewLevelPutsKeysIntoTheTreasuryOfThePlot() {
        UUID owner = UUID.randomUUID(); String plot = UUID.randomUUID().toString();
        var land = pl.lokos.core.plots.PlotsState.Plot.initial(owner, "Ala", UUID.randomUUID(), 1000, 70, 1000, 0)
                .withMember(UUID.randomUUID(), pl.lokos.core.plots.PlotsState.Member.defaults());
        var state = new pl.lokos.core.plots.PlotsState(Map.of(plot, land)).settlement(plot, 3, 1);
        assertEquals(0, state.meta(plot).treasury().keysTotal());
        state = state.settlement(plot, 4, 2);
        assertEquals(2, state.meta(plot).treasury().keys("premium"));
        assertSame(state, state.settlement(plot, 4, 3));
        state = state.settlement(plot, Settlement.MAX_LEVEL, 4);
        assertEquals(12, state.meta(plot).treasury().keys("premium"));
        assertEquals(2, state.meta(plot).treasury().keys("specjalna"));
        assertEquals(0, new pl.lokos.core.plots.PlotsState(Map.of(plot, land)).settlement(plot, 9, 1).meta(plot).treasury().keysTotal(), "Old levels were already paid");
    }

    @Test void everyLevelCostsMoreAndNeverMakesThePlotWeaker() {
        long money = 0, points = 0;
        for (int level = 0; level < Settlement.MAX_LEVEL; level++) for (String focus : new String[]{"FARM", "FORGE", "WATCH"}) {
            var now = SettlementText.blank(focus, level); var next = SettlementText.blank(focus, level + 1);
            assertTrue(next.bounty() > now.bounty() && next.dailyRuns() >= now.dailyRuns());
            assertTrue(next.channel() <= now.channel() && next.energy(100) <= now.energy(100));
            if (level + 1 < Settlement.MAX_LEVEL) assertTrue(next.cost() > now.cost() && next.goal() > now.goal());
            if (focus.equals("FARM")) { money += now.cost(); points += now.goal(); }
        }
        assertEquals(220_000_00L, money);
        assertEquals(97_000, points);
        assertEquals(36, SettlementText.blank("FORGE", Settlement.MAX_LEVEL).energyDiscount());
    }
}
