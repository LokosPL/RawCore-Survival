package pl.lokos.core.rtp;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.database.DatabaseManager;
import pl.lokos.core.database.DatabaseType;
import pl.lokos.core.database.SqlDialect;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RtpCooldownRepositoryTest {
    @TempDir Path temp;

    @Test void survivingSqlRestartAndLateWriteCannotShortenCooldown() throws Exception {
        DatabaseExecutor database = new DatabaseExecutor() {
            @Override public SqlDialect dialect() { return new SqlDialect(DatabaseType.SQLITE); }
            @Override public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> operation) {
                try (var connection = DriverManager.getConnection("jdbc:sqlite:" + temp.resolve("rtp.db"))) {
                    return CompletableFuture.completedFuture(operation.run(connection));
                } catch (Exception failure) {
                    return CompletableFuture.failedFuture(failure);
                }
            }
        };
        String ddl;
        try (var input = getClass().getResourceAsStream("/db/migration/sqlite/V187__public_rtp_cooldown.sql")) {
            ddl = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        database.query(connection -> {
            try (var statement = connection.createStatement()) {
                statement.execute(ddl);
            }
            return null;
        }).join();
        UUID player = UUID.randomUUID();
        var repository = new RtpCooldownRepository(database);
        assertEquals(0L, repository.availableAt(player).join());
        repository.markSuccess(player, 200_000).join();
        var reopened = new RtpCooldownRepository(database);
        reopened.markSuccess(player, 170_000).join();
        assertEquals(200_000L, reopened.availableAt(player).join());
        assertEquals(0L, reopened.availableAt(UUID.randomUUID()).join());
    }
}
