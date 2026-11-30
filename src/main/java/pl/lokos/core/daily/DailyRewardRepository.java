package pl.lokos.core.daily;

import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyState;
import pl.lokos.core.events.StateFile;
import pl.lokos.core.crates.CrateType;
import pl.lokos.core.rewards.KeyInbox;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;

/** SQL owns the clock anchor, unique daily receipt and its durable inbox delivery. */
public final class DailyRewardRepository {
    public record Snapshot(long firstSeen, long cycle, long claimed, boolean walletBonusClaimed) {
        public DailyRewardRules.Status status(int day, long now) {
            return DailyRewardRules.status(firstSeen, cycle, day, claimed, now);
        }
    }
    public record Claim(Snapshot snapshot, boolean changed) {}
    public record Cash(UUID id, int day, long cents) {}
    private final DatabaseExecutor db;
    private final LongSupplier clock;
    public DailyRewardRepository(DatabaseExecutor db) { this(db, System::currentTimeMillis); }
    DailyRewardRepository(DatabaseExecutor db, LongSupplier clock) {
        this.db = Objects.requireNonNull(db); this.clock = Objects.requireNonNull(clock);
    }
    public CompletableFuture<Void> ready() {
        return db.query(c -> {
            try (var p = c.prepareStatement("SELECT first_seen_at FROM core_daily_accounts LIMIT 1"); var r = p.executeQuery()) { }
            try (var p = c.prepareStatement("SELECT player_uuid FROM core_daily_wallet_bonus LIMIT 1"); var r = p.executeQuery()) { }
            return null;
        });
    }
    @FunctionalInterface private interface Work<T> { T run(Connection c) throws SQLException; }
    private <T> T transaction(Connection c, Work<T> work) throws SQLException {
        boolean auto = c.getAutoCommit(), reusable = true;
        c.setAutoCommit(false);
        try { T result = work.run(c); c.commit(); return result; }
        catch (SQLException | RuntimeException error) {
            try { c.rollback(); }
            catch (SQLException rollback) {
                reusable = false; error.addSuppressed(rollback);
                try { c.abort(Runnable::run); } catch (SQLException abort) { error.addSuppressed(abort); }
            }
            throw error;
        } finally { if (reusable) c.setAutoCommit(auto); }
    }
    private long account(Connection c, UUID player, long now) throws SQLException {
        if (now <= 0) throw new SQLException("Nieprawidłowy zegar nagród.");
        try (var p = c.prepareStatement((db.dialect().sqlite() ? "INSERT OR IGNORE" : "INSERT IGNORE")
                + " INTO core_daily_accounts(player_uuid,first_seen_at) VALUES(?,?)")) {
            p.setString(1, player.toString()); p.setLong(2, now); p.executeUpdate();
        }
        try (var p = c.prepareStatement("SELECT first_seen_at FROM core_daily_accounts WHERE player_uuid=?"
                + (db.dialect().sqlite() ? "" : " FOR UPDATE"))) {
            p.setString(1, player.toString());
            try (var r = p.executeQuery()) {
                if (!r.next() || r.getLong(1) <= 0) throw new SQLException("Brak początku cyklu nagród.");
                return r.getLong(1);
            }
        }
    }
    private Snapshot snapshot(Connection c, UUID player, long first, long now) throws SQLException {
        long cycle = DailyRewardRules.cycle(first, now), mask = 0;
        try (var p = c.prepareStatement("SELECT day_number FROM core_daily_claims WHERE player_uuid=? AND cycle_number=?")) {
            p.setString(1, player.toString()); p.setLong(2, cycle);
            try (var r = p.executeQuery()) {
                while (r.next()) {
                    int day = r.getInt(1);
                    if (day < 1 || day > 31) throw new SQLException("Uszkodzone pokwitowanie dnia.");
                    mask |= 1L << (day - 1);
                }
            }
        }
        return new Snapshot(first, cycle, mask, walletBonusClaimed(c, player));
    }
    private boolean walletBonusClaimed(Connection c, UUID player) throws SQLException {
        try (var p = c.prepareStatement("SELECT player_uuid FROM core_daily_wallet_bonus WHERE player_uuid=?")) {
            p.setString(1, player.toString());
            try (var r = p.executeQuery()) { return r.next(); }
        }
    }
    /** Called after accepting the network grant. INSERT never moves the anchor. */
    public CompletableFuture<Snapshot> load(UUID player) {
        Objects.requireNonNull(player);
        return db.query("daily:load", c -> transaction(c, sql -> {
            long now = clock.getAsLong();
            return snapshot(sql, player, account(sql, player, now), now);
        }));
    }
    public static UUID receipt(UUID player, long cycle, int day) {
        return UUID.nameUUIDFromBytes(("rawcore:daily:" + player + ":" + cycle + ":" + day).getBytes(StandardCharsets.UTF_8));
    }
    private static List<byte[]> payloads(int day, List<byte[]> supplied) {
        Objects.requireNonNull(supplied);
        if (supplied.size() != DailyRewardCatalog.get(day).items().size())
            throw new IllegalArgumentException("Niepełna przesyłka codziennych nagród.");
        return supplied.stream().map(bytes -> {
            if (bytes == null || bytes.length == 0 || bytes.length > 65536)
                throw new IllegalArgumentException("Brak nagrody przedmiotowej.");
            return bytes.clone();
        }).toList();
    }
    /** Item-only days use SQL directly. Currency bundles must use claimHook with the ledger. */
    public CompletableFuture<Claim> claim(UUID player, long expectedCycle, int day, List<byte[]> supplied) {
        Objects.requireNonNull(player);
        var bytes = payloads(day, supplied);
        return db.query("daily:claim", c -> transaction(c,
                sql -> writeClaim(sql, player, expectedCycle, day, bytes, 0, 0)));
    }
    /** Captures immutable Paper-serialized payloads; never touches Bukkit from SQL threads. */
    public StateFile.SqlChangeHook<EconomyState> claimHook(UUID player, long expectedCycle, int day,
                                                         List<byte[]> supplied, long walletCents) {
        Objects.requireNonNull(player);
        var bytes = payloads(day, supplied);
        var bundle = DailyRewardCatalog.get(day);
        if (walletCents != 0 && walletCents != bundle.walletCents())
            throw new IllegalArgumentException("Nieprawidłowy bonus ItemShop.");
        return (c, before, after) -> {
            if (after.account(player).moneyCents() - before.account(player).moneyCents() != bundle.moneyCents()
                    || after.account(player).walletCents() - before.account(player).walletCents() != walletCents)
                throw new SQLException("Niezgodne kwoty codziennej nagrody.");
            Claim claim = writeClaim(c, player, expectedCycle, day, bytes, bundle.moneyCents(), walletCents);
            if (!claim.changed()) throw new SQLException("Ten dzień został już odebrany.");
        };
    }
    private Claim writeClaim(Connection sql, UUID player, long expectedCycle, int day, List<byte[]> bytes,
                             long paidMoney, long paidWallet) throws SQLException {
        long now = clock.getAsLong(), first = account(sql, player, now);
        Snapshot before = snapshot(sql, player, first, now);
        if (before.cycle() != expectedCycle) throw new SQLException("Rozpoczął się nowy cykl. Odśwież menu.");
        var state = before.status(day, now);
        if (state == DailyRewardRules.Status.CLAIMED) return new Claim(before, false);
        if (state != DailyRewardRules.Status.AVAILABLE) throw new SQLException("Nagroda nie jest teraz dostępna.");
        var bundle = DailyRewardCatalog.get(day);
        long wallet = before.walletBonusClaimed() ? 0 : bundle.walletCents();
        if (paidMoney != bundle.moneyCents() || paidWallet != wallet)
            throw new SQLException("Pakiet wymaga potwierdzonej wypłaty do salda. Odśwież kalendarz.");
        UUID delivery = receipt(player, before.cycle(), day);
        try (var p = sql.prepareStatement("INSERT INTO core_daily_claims(player_uuid,cycle_number,day_number,catalog_version,delivery_id,claimed_at) VALUES(?,?,?,?,?,?)")) {
            p.setString(1, player.toString()); p.setLong(2, before.cycle()); p.setInt(3, day);
            p.setInt(4, DailyRewardCatalog.VERSION); p.setString(5, delivery.toString()); p.setLong(6, now); p.executeUpdate();
        }
        int item = 0;
        for (var reward : bundle.rewards()) {
            switch (reward.kind()) {
                case KEY -> KeyInbox.creditInTransaction(sql, db.dialect().sqlite(), player,
                        Objects.requireNonNull(CrateType.parse(reward.key())), reward.amount());
                case ITEM -> {
                    UUID id = item == 0 ? delivery : UUID.nameUUIDFromBytes((delivery + ":item:" + item).getBytes(StandardCharsets.UTF_8));
                    try (var p = sql.prepareStatement("INSERT INTO core_pass_deliveries(delivery_id,season_id,player_uuid,level_number,track,item_payload,created_at,item_label) VALUES(?,'DAILY',?,?,'DAILY',?,?,?)")) {
                        p.setString(1, id.toString()); p.setString(2, player.toString()); p.setInt(3, day);
                        p.setBytes(4, bytes.get(item++)); p.setLong(5, now); p.setString(6, reward.label()); p.executeUpdate();
                    }
                }
                case WALLET -> {
                    if (wallet > 0) try (var p = sql.prepareStatement("INSERT INTO core_daily_wallet_bonus(player_uuid,delivery_id,amount_cents,awarded_at) VALUES(?,?,?,?)")) {
                        p.setString(1, player.toString()); p.setString(2, delivery.toString());
                        p.setLong(3, wallet); p.setLong(4, now); p.executeUpdate();
                    }
                }
                case MONEY -> { /* Already applied by the same StateFile SQL transaction. */ }
            }
        }
        return new Claim(new Snapshot(first, before.cycle(), before.claimed() | (1L << (day - 1)),
                before.walletBonusClaimed() || wallet > 0), true);
    }
    public CompletableFuture<List<Cash>> pendingCash(UUID player) {
        return db.query("daily:cash-inbox", c -> {
            List<Cash> out = new ArrayList<>();
            try (var p = c.prepareStatement("SELECT delivery_id,day_number,amount_cents FROM core_daily_cash_deliveries WHERE player_uuid=? AND claimed_at=0 ORDER BY created_at,delivery_id")) {
                p.setString(1, player.toString());
                try (var r = p.executeQuery()) {
                    while (r.next()) {
                        long cents = r.getLong(3);
                        if (cents < 1 || cents > 200) throw new SQLException("Nieprawidłowa kwota nagrody dziennej.");
                        out.add(new Cash(UUID.fromString(r.getString(1)), r.getInt(2), cents));
                    }
                }
            }
            return List.copyOf(out);
        });
    }
    /** The receipt and MONEY ledger commit together; never issue a physical money voucher. */
    public StateFile.SqlChangeHook<EconomyState> cashHook(UUID player, Cash cash) {
        return (c, before, after) -> {
            if (cash.cents() < 1 || cash.cents() > 200
                    || after.account(player).moneyCents() - before.account(player).moneyCents() != cash.cents()
                    || after.account(player).walletCents() != before.account(player).walletCents())
                throw new SQLException("Niezgodna wypłata nagrody dziennej.");
            long now = clock.getAsLong();
            if (now <= 0) throw new SQLException("Nieprawidłowy zegar wypłaty.");
            try (var p = c.prepareStatement("UPDATE core_daily_cash_deliveries SET claimed_at=? WHERE delivery_id=? AND player_uuid=? AND amount_cents=? AND claimed_at=0")) {
                p.setLong(1, now); p.setString(2, cash.id().toString());
                p.setString(3, player.toString()); p.setLong(4, cash.cents());
                if (p.executeUpdate() != 1) throw new SQLException("Ta nagroda została już wypłacona.");
            }
        };
    }
}
