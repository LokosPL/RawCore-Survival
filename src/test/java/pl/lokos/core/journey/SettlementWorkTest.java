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
    }
}
