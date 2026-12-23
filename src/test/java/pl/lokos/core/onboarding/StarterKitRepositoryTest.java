package pl.lokos.core.onboarding;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.database.DatabaseManager;
import pl.lokos.core.database.DatabaseType;
import pl.lokos.core.database.SqlDialect;
import pl.lokos.core.onboarding.StarterKitRepository.State;

import static org.junit.jupiter.api.Assertions.*;

class StarterKitRepositoryTest {
    @TempDir Path temp;
    private DatabaseExecutor database;

    @BeforeEach void schema() throws Exception {
        database = new DatabaseExecutor() {
            @Override public SqlDialect dialect() { return new SqlDialect(DatabaseType.SQLITE); }
            @Override public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> operation) {
                try (var connection = DriverManager.getConnection("jdbc:sqlite:" + temp.resolve("kit.db"))) {
                    return CompletableFuture.completedFuture(operation.run(connection));
                } catch (Exception error) { return CompletableFuture.failedFuture(error); }
            }
        };
        String ddl;
        try (var input = getClass().getResourceAsStream("/db/migration/sqlite/V191__industry_starter_kit_antibot.sql")) {
            ddl = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        database.query(sql -> {
            try (var statement = sql.createStatement()) {
                for (String part : ddl.split(";")) if (part.contains("core_starter")) statement.execute(part);
            }
            return null;
        }).join();
    }

    @Test void newPlayerGetsItOnceAlsoAfterRestart() {
        UUID player = UUID.randomUUID();
        var repository = new StarterKitRepository(database);
        assertEquals(State.PENDING, repository.claim(player, 3, 0, 1000).join());
        // Left before delivery: still waiting at the next entry, although the player "has played before" now.
        assertEquals(State.PENDING, new StarterKitRepository(database).claim(player, 3, 1001, 2000).join());
        repository.delivered(player, 3, 2100).join();
        assertEquals(State.DELIVERED, new StarterKitRepository(database).claim(player, 3, 1001, 9000).join());
        assertEquals(State.PENDING, repository.claim(player, 4, 0, 10_000).join(), "nowa edycja daje nowy zestaw");
    }

    @Test void playersFromBeforeTheUpdateGetNothing() {
        var repository = new StarterKitRepository(database);
        assertEquals(State.NONE, repository.claim(UUID.randomUUID(), 3, 500, 1000).join());
        assertEquals(State.PENDING, repository.claim(UUID.randomUUID(), 3, 1500, 2000).join());
    }
}
