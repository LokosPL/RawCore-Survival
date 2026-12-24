package pl.lokos.core.goals;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyState;
import pl.lokos.core.events.StateFile;
import pl.lokos.core.goals.GoalRules.Day;
import pl.lokos.core.goals.GoalRules.Tier;
import pl.lokos.core.goals.GoalRules.Track;
import pl.lokos.core.rewards.KeyInbox;

/** Progress is derived from the game's own counters, SQL only keeps where a day started and what was already paid. */
public final class GoalRepository {
    public record Snapshot(Day day, int week, int fullDays, Set<Tier> paid) {}
    private final DatabaseExecutor db;
    public GoalRepository(DatabaseExecutor db) { this.db = db; }
    private String insert() { return db.dialect().sqlite() ? "INSERT OR IGNORE" : "INSERT IGNORE"; }
    private String lock() { return db.dialect().sqlite() ? "" : " FOR UPDATE"; }

    /** Today's tasks; the first call of a day fixes their starting counters. */
    public CompletableFuture<Snapshot> load(UUID player, String day, Map<Track, Long> now) {
        var fresh = Day.fresh(player, day, now);
        return db.query(c -> {
            try (var p = c.prepareStatement(insert() + " INTO core_goal_days(player_uuid,day_key,tasks,done_mask,swapped) VALUES(?,?,?,0,0)")) {
                p.setString(1, player.toString()); p.setString(2, day); p.setString(3, fresh.write()); p.executeUpdate();
            }
            return snapshot(c, player, day);
        });
    }
    private Snapshot snapshot(Connection c, UUID player, String day) throws SQLException {
        var paid = new HashSet<Tier>();
        try (var p = c.prepareStatement("SELECT track,tier FROM core_goal_tiers WHERE player_uuid=?")) {
            p.setString(1, player.toString());
            try (var r = p.executeQuery()) { while (r.next()) paid.add(new Tier(Track.valueOf(r.getString(1)), r.getInt(2))); }
        }
        return new Snapshot(day(c, player, day, false), full(c, player, GoalRules.monday(day)), full(c, player, ""), Set.copyOf(paid));
    }
    private Day day(Connection c, UUID player, String day, boolean locked) throws SQLException {
        try (var p = c.prepareStatement("SELECT tasks,done_mask,swapped FROM core_goal_days WHERE player_uuid=? AND day_key=?" + (locked ? lock() : ""))) {
            p.setString(1, player.toString()); p.setString(2, day);
            try (var r = p.executeQuery()) {
                if (!r.next()) throw new SQLException("Brak zadań dnia");
                return Day.read(day, r.getString(1), r.getInt(2), r.getInt(3) != 0);
            }
        }
    }
    /** Days with all three tasks since {@code from}. ISO dates sort like text. */
    private static int full(Connection c, UUID player, String from) throws SQLException {
        try (var p = c.prepareStatement("SELECT COUNT(*) FROM core_goal_days WHERE player_uuid=? AND done_mask=7 AND day_key>=?")) {
            p.setString(1, player.toString()); p.setString(2, from);
            try (var r = p.executeQuery()) { r.next(); return r.getInt(1); }
        }
    }
    public CompletableFuture<Snapshot> swap(UUID player, String day, int task, Map<Track, Long> now) {
        return db.query(c -> tx(c, sql -> {
            var next = day(sql, player, day, true).swap(player, task, now);
            try (var p = sql.prepareStatement("UPDATE core_goal_days SET tasks=?,swapped=1 WHERE player_uuid=? AND day_key=?")) {
                p.setString(1, next.write()); p.setString(2, player.toString()); p.setString(3, day); p.executeUpdate();
            }
            return snapshot(sql, player, day);
        }));
    }
    /** Runs in the commit that pays for the task: the task, the key for the whole day and the key for the week at once. */
    public StateFile.SqlChangeHook<EconomyState> finish(UUID player, String day, int task, Track track, AtomicReference<Snapshot> result) {
        return (c, before, after) -> {
            if (after.account(player).moneyCents() - before.account(player).moneyCents() != GoalRules.TASK_CENTS) throw new SQLException("Zapłata za zadanie dnia");
            var old = day(c, player, day, true);
            if (old.done(task) || old.tracks().get(task) != track) throw new SQLException("Zadanie dnia jest już rozliczone");
            int done = old.done() | 1 << task;
            try (var p = c.prepareStatement("UPDATE core_goal_days SET done_mask=? WHERE player_uuid=? AND day_key=?")) {
                p.setInt(1, done); p.setString(2, player.toString()); p.setString(3, day); p.executeUpdate();
            }
            if (done == 7) {
                KeyInbox.creditInTransaction(c, db.dialect().sqlite(), player, GoalRules.DAY_KEY, 1);
                if (full(c, player, GoalRules.monday(day)) == GoalRules.WEEK_GOAL) KeyInbox.creditInTransaction(c, db.dialect().sqlite(), player, GoalRules.WEEK_KEY, 1);
            }
            result.set(snapshot(c, player, day));
        };
    }
    /** Pays reached achievements; every tier has one receipt, so a repeated call gives nothing. */
    public CompletableFuture<List<Tier>> pay(UUID player, List<Tier> due) {
        return db.query(c -> tx(c, sql -> {
            var paid = new ArrayList<Tier>();
            for (Tier tier : due) {
                try (var p = sql.prepareStatement(insert() + " INTO core_goal_tiers(player_uuid,track,tier,claimed_at) VALUES(?,?,?,?)")) {
                    p.setString(1, player.toString()); p.setString(2, tier.track().name()); p.setInt(3, tier.number()); p.setLong(4, System.currentTimeMillis());
                    if (p.executeUpdate() != 1) continue;
                }
                var reward = GoalRules.reward(tier.number());
                KeyInbox.creditInTransaction(sql, db.dialect().sqlite(), player, reward.key(), reward.amount());
                paid.add(tier);
            }
            return List.copyOf(paid);
        }));
    }
    private interface Work<T> { T run(Connection c) throws SQLException; }
    private static <T> T tx(Connection c, Work<T> work) throws SQLException {
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try { T value = work.run(c); c.commit(); return value; }
        catch (SQLException | RuntimeException error) { c.rollback(); throw error; }
        finally { c.setAutoCommit(auto); }
    }
}
