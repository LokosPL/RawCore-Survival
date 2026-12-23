package pl.lokos.core.rtp;

import pl.lokos.core.database.DatabaseExecutor;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

final class RtpCooldownRepository {
    private final DatabaseExecutor database;

    RtpCooldownRepository(DatabaseExecutor database) { this.database = database; }

    CompletableFuture<Long> availableAt(UUID player) {
        return database.query("rtp_public_read", connection -> {
            try (var query = connection.prepareStatement("SELECT available_at FROM core_public_rtp WHERE player_uuid=?")) {
                query.setString(1, player.toString());
                try (var rows = query.executeQuery()) { return rows.next() ? rows.getLong(1) : 0L; }
            }
        });
    }

    CompletableFuture<Void> markSuccess(UUID player, long until) {
        String sql = database.dialect().sqlite()
                ? "INSERT INTO core_public_rtp (player_uuid,available_at) VALUES (?,?) ON CONFLICT(player_uuid) DO UPDATE SET available_at=MAX(available_at,excluded.available_at)"
                : "INSERT INTO core_public_rtp (player_uuid,available_at) VALUES (?,?) ON DUPLICATE KEY UPDATE available_at=GREATEST(available_at,VALUES(available_at))";
        return database.query("rtp_public_write", connection -> {
            try (var write = connection.prepareStatement(sql)) {
                write.setString(1, player.toString());
                write.setLong(2, until);
                write.executeUpdate();
                return null;
            }
        });
    }
}
