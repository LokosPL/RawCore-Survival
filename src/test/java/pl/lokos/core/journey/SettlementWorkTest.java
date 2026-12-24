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

        // Level four: a key for the owner and the member, once.
        UUID owner = UUID.randomUUID(), member = UUID.randomUUID();
        var land = pl.lokos.core.plots.PlotsState.Plot.initial(owner, "Ala", UUID.randomUUID(), 1000, 70, 1000, 0);
        var json = new com.google.gson.Gson().toJsonTree(new pl.lokos.core.plots.PlotsState(Map.of(plot, land))).getAsJsonObject();
        json.getAsJsonObject("plots").getAsJsonObject(plot).add("members", com.google.gson.JsonParser.parseString("{\"" + member + "\":{\"name\":\"Ola\"}}"));
        database.query(sql -> {
            try (var statement = sql.createStatement()) {
                statement.execute("CREATE TABLE core_state_documents(module TEXT,document_key TEXT,payload_json TEXT)");
                statement.execute("INSERT INTO core_state_documents VALUES('PlotsState','root','" + json + "')");
                statement.execute("CREATE TABLE core_key_inbox(player_uuid TEXT,crate_type TEXT,amount INT,PRIMARY KEY(player_uuid,crate_type))");
                statement.execute("UPDATE core_journey_settlements SET level_number=3,work_units=5900,invested_cents=1500000");
            }
            return null;
        }).join();
        repository.work(Map.of(plot, Map.of("abyss", 5))).join();
        repository.work(Map.of(plot, Map.of("abyss", 5))).join();
        assertEquals(4, repository.load(plot).join().level());
        assertEquals("2:2", database.query(sql -> {
            try (var row = sql.createStatement().executeQuery("SELECT COUNT(*),SUM(amount) FROM core_key_inbox WHERE crate_type='premium'")) {
                row.next(); return row.getInt(1) + ":" + row.getInt(2);
            }
        }).join());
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
        assertEquals(353_000_00L, money);
        assertEquals(147_000, points);
        assertEquals(36, SettlementText.blank("FORGE", Settlement.MAX_LEVEL).energyDiscount());
    }
}
