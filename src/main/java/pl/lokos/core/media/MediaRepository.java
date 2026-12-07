package pl.lokos.core.media;

import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.premium.PremiumTier;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** SQL of the Media giveaway pack: claimed once per edition, a pool, gifts logged forever. */
public final class MediaRepository {
    private final DatabaseExecutor db;

    public MediaRepository(DatabaseExecutor db) {
        this.db = Objects.requireNonNull(db);
    }

    private boolean sqlite() { return db.dialect().sqlite(); }

    /** Whether the player holds an active Media rank right now (read in the caller's transaction). */
    static boolean media(Connection c, UUID player, long now) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "SELECT 1 FROM core_effective_rank_grants WHERE player_uuid=? AND LOWER(rank_name)='media' AND (expires_at IS NULL OR expires_at<=0 OR expires_at>?)")) {
            p.setString(1, player.toString());
            p.setLong(2, now);
            try (ResultSet r = p.executeQuery()) { return r.next(); }
        }
    }

    public record Pool(boolean claimed, Map<MediaGift, Integer> left) {}

    public CompletableFuture<Pool> pool(UUID player) {
        return db.query("media:pool", c -> {
            boolean claimed;
            try (PreparedStatement p = c.prepareStatement("SELECT 1 FROM core_media_kits WHERE player_uuid=?")) {
                p.setString(1, player.toString());
                try (ResultSet r = p.executeQuery()) { claimed = r.next(); }
            }
            Map<MediaGift, Integer> left = new EnumMap<>(MediaGift.class);
            try (PreparedStatement p = c.prepareStatement("SELECT item,amount FROM core_media_pool WHERE player_uuid=?")) {
                p.setString(1, player.toString());
                try (ResultSet r = p.executeQuery()) {
                    while (r.next()) {
                        MediaGift gift = MediaGift.byId(r.getString(1));
                        if (gift != null) left.put(gift, Math.max(0, r.getInt(2)));
                    }
                }
            }
            return new Pool(claimed, left);
        });
    }

    private <T> T tx(Connection c, SqlWork<T> work) throws SQLException {
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            T result = work.run(c);
            c.commit();
            return result;
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(auto);
        }
    }

    private interface SqlWork<T> { T run(Connection c) throws SQLException; }

    /** Opens this edition's pack into the pool. Fails when it was opened already or the rank is gone. */
    public CompletableFuture<Void> claimKit(UUID player) {
        return db.query("media:kit", c -> tx(c, sql -> {
            long now = System.currentTimeMillis();
            if (!media(sql, player, now)) throw new IllegalArgumentException("Pakiet jest tylko dla rangi Media.");
            try (PreparedStatement p = sql.prepareStatement("SELECT 1 FROM core_media_kits WHERE player_uuid=?")) {
                p.setString(1, player.toString());
                try (ResultSet r = p.executeQuery()) {
                    if (r.next()) throw new IllegalArgumentException("Pakiet na tę edycję został już odebrany.");
                }
            }
            // The primary key also stops a second claim racing this one.
            try (PreparedStatement p = sql.prepareStatement("INSERT INTO core_media_kits(player_uuid,claimed_at) VALUES(?,?)")) {
                p.setString(1, player.toString());
                p.setLong(2, now);
                p.executeUpdate();
            }
            for (MediaGift gift : MediaGift.values()) {
                try (PreparedStatement p = sql.prepareStatement("DELETE FROM core_media_pool WHERE player_uuid=? AND item=?")) {
                    p.setString(1, player.toString());
                    p.setString(2, gift.id());
                    p.executeUpdate();
                }
                try (PreparedStatement p = sql.prepareStatement("INSERT INTO core_media_pool(player_uuid,item,amount) VALUES(?,?,?)")) {
                    p.setString(1, player.toString());
                    p.setString(2, gift.id());
                    p.setInt(3, gift.amount());
                    p.executeUpdate();
                }
            }
            return null;
        }));
    }

    /**
     * Gives one piece to another player in one transaction: checks the Media rank, refuses the Media player
     * themselves, takes the piece from the pool and logs the gift. Keys go straight to the target's /odbierz and
     * Premium Plus time is granted right away (PremiumTier.plan); a Premium voucher is issued by the caller after
     * this commits ({@link #refund} gives the piece back if that fails).
     */
    public CompletableFuture<UUID> give(UUID media, UUID target, MediaGift gift) {
        return db.query("media:give", c -> tx(c, sql -> {
            long now = System.currentTimeMillis();
            if (media.equals(target)) throw new IllegalArgumentException("Pakietu Media nie można użyć na własnym koncie.");
            if (!media(sql, media, now)) throw new IllegalArgumentException("Rozdawać może tylko aktywna ranga Media.");
            try (PreparedStatement p = sql.prepareStatement(
                    "UPDATE core_media_pool SET amount=amount-1 WHERE player_uuid=? AND item=? AND amount>0")) {
                p.setString(1, media.toString());
                p.setString(2, gift.id());
                if (p.executeUpdate() != 1) throw new IllegalArgumentException("Nie masz już: " + gift.title() + ".");
            }
            if (gift.key() != null) pl.lokos.core.rewards.KeyInbox.creditInTransaction(sql, sqlite(), target, gift.key(), 1);
            if (gift == MediaGift.PLUS_7D) grantPlus(sql, target, now);
            UUID id = UUID.randomUUID();
            try (PreparedStatement p = sql.prepareStatement(
                    "INSERT INTO core_media_gifts(gift_id,media_uuid,target_uuid,item,created_at) VALUES(?,?,?,?,?)")) {
                p.setString(1, id.toString());
                p.setString(2, media.toString());
                p.setString(3, target.toString());
                p.setString(4, gift.id());
                p.setLong(5, now);
                p.executeUpdate();
            }
            return id;
        }));
    }

    private void grantPlus(Connection c, UUID target, long now) throws SQLException {
        String rank = null;
        Long expires = null;
        try (PreparedStatement p = c.prepareStatement("SELECT rank_name,expires_at FROM core_player_ranks WHERE player_uuid=?"
                + (sqlite() ? "" : " FOR UPDATE"))) {
            p.setString(1, target.toString());
            try (ResultSet r = p.executeQuery()) {
                if (r.next()) {
                    rank = r.getString(1);
                    long value = r.getLong(2);
                    if (!r.wasNull()) expires = value;
                }
            }
        }
        var plan = PremiumTier.plan(rank, expires, PremiumTier.parseSku(PremiumTier.PLUS.sku(1)), now);
        if (plan.outcome() == PremiumTier.PlanOutcome.BLOCKED)
            throw new IllegalArgumentException("Ten gracz nie może teraz dostać Premium Plus: " + plan.reason());
        try (PreparedStatement p = c.prepareStatement(db.dialect().grant())) {
            p.setString(1, target.toString());
            p.setString(2, plan.rank());
            if (plan.expiresAt() == null) p.setNull(3, Types.BIGINT);
            else p.setLong(3, plan.expiresAt());
            if (p.executeUpdate() < 1) throw new SQLException("Nie nadano Premium Plus.");
        }
    }

    /** Gives a piece back to the pool after a gift that could not be delivered. */
    public CompletableFuture<Void> refund(UUID media, MediaGift gift, UUID giftId) {
        return db.query("media:refund", c -> tx(c, sql -> {
            try (PreparedStatement p = sql.prepareStatement("DELETE FROM core_media_gifts WHERE gift_id=?")) {
                p.setString(1, giftId.toString());
                if (p.executeUpdate() != 1) return null;
            }
            try (PreparedStatement p = sql.prepareStatement(
                    "UPDATE core_media_pool SET amount=amount+1 WHERE player_uuid=? AND item=?")) {
                p.setString(1, media.toString());
                p.setString(2, gift.id());
                p.executeUpdate();
            }
            return null;
        }));
    }
}
