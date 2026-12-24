package pl.lokos.core.quests;

import com.google.gson.Gson;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.*;
import java.nio.file.Path;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** After 50/50 there is still work for the rest of a long edition. */
class MasterOrdersTest {
    @TempDir Path folder;

    @Test void goalsChangeEveryDayAndPayLikeTheHardestOrders() {
        long noon = LocalDate.of(2027, 1, 10).atTime(12, 0).atZone(QuestRules.ZONE).toInstant().toEpochMilli();
        for (var patron : QuestCatalog.Patron.values()) {
            var goals = new HashSet<List<QuestCatalog.Goal>>();
            for (int day = 0; day < 3; day++) {
                var task = QuestCatalog.task(patron, QuestRules.masterNumber(patron, noon + day * QuestRules.DAY), true);
                assertEquals(5, task.tier());
                goals.add(task.goals());
                long pay = QuestRules.reward(task, true, false, 100);
                assertTrue(pay >= 12_000 && pay <= 85_000, patron + ": " + pay);
            }
            assertEquals(3, goals.size(), patron.title());
        }
    }

    @Test void aMasterTakesOrdersBesideTheNextNpcWithinTheDailyLimit() throws Exception {
        String url = "jdbc:sqlite:" + folder.resolve("master.db");
        Flyway.configure().table("core_schema_history").dataSource(url, "", "").locations("classpath:db/migration/sqlite").load().migrate();
        DatabaseExecutor db = new DatabaseExecutor() {
            public SqlDialect dialect() { return new SqlDialect(DatabaseType.SQLITE); }
            public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> op) {
                try (var c = DriverManager.getConnection(url)) { return CompletableFuture.completedFuture(op.run(c)); }
                catch (SQLException | RuntimeException e) { return CompletableFuture.failedFuture(e); }
            }
        };
        UUID id = UUID.randomUUID();
        var repo = new QuestRepository(db);
        repo.join(id, "Mistrz", QuestCatalog.Patron.FARMER).join();
        var account = new QuestData.Account();
        account.player = id.toString(); account.name = "Mistrz"; account.patron = "farmer";
        account.stats(QuestCatalog.Patron.DRWAL).completed = account.stats(QuestCatalog.Patron.DRWAL).highestCompleted = 50;
        sql(db, "UPDATE core_quest_accounts SET payload_json=? WHERE player_uuid=?", new Gson().toJson(account), id.toString());

        var job = repo.accept(offer(id), UUID.randomUUID()).join().job();
        assertTrue(job.master && job.bonus);
        assertEquals("drwal", job.patron);
        assertEquals(100, job.member(id).recoveryPercent);
        var board = repo.dropMaster(id, "Mistrz", job.id).join();
        assertNull(board.job());
        assertEquals("farmer", board.account().patron, "praca u kolejnego NPC zostaje");
        assertEquals(50, board.account().stats(QuestCatalog.Patron.DRWAL).completed);

        String day = QuestRules.day(System.currentTimeMillis());
        sql(db, "INSERT INTO core_quest_player_day(player_uuid,day_key,bonus_count) VALUES(?,?,2)", id.toString(), day);
        repo.dropMaster(id, "Mistrz", repo.accept(offer(id), UUID.randomUUID()).join().job().id).join();
        sql(db, "UPDATE core_quest_player_day SET bonus_count=? WHERE player_uuid=?", String.valueOf(QuestRules.MASTER_DAILY), id.toString());
        assertThrows(CompletionException.class, () -> repo.accept(offer(id), UUID.randomUUID()).join());

        // The last order of the day is paid once, keeps 50/50 and does not end the work at the next NPC.
        sql(db, "UPDATE core_quest_player_day SET bonus_count=2 WHERE player_uuid=?", id.toString());
        var last = repo.accept(offer(id), UUID.randomUUID()).join().job();
        var member = last.member(id);
        for (var goal : last.goalsFor(member)) member.progress.put(goal.key(), goal.target());
        member.finishedAt = member.handedAt = System.currentTimeMillis(); member.itemsDelivered = true;
        sql(db, "UPDATE core_quest_jobs SET payload_json=? WHERE job_id=?", new Gson().toJson(last), last.id);
        var pay = repo.payouts(last, false);
        var before = new pl.lokos.core.economy.EconomyState(Map.of(id.toString(), new pl.lokos.core.economy.EconomyState.Account("Mistrz", 0, 100)), List.of(), List.of());
        var after = before.change(id, "Mistrz", false, pay.get(id), false, "quest:pay:" + last.id, "QUEST", System.currentTimeMillis());
        db.query(c -> { c.setAutoCommit(false); repo.settle(last.id, pay, false, Map.of(), System.currentTimeMillis()).write(c, before, after); c.commit(); return null; }).join();
        var done = repo.load(id, "Mistrz").join();
        assertNull(done.job());
        assertEquals("farmer", done.account().patron);
        assertEquals(50, done.account().stats(QuestCatalog.Patron.DRWAL).completed);
        assertThrows(CompletionException.class, () -> repo.accept(offer(id), UUID.randomUUID()).join(), "następne zlecenie dopiero jutro");
        // Somebody without 50/50 cannot use the same door.
        var wedkarz = new QuestRepository.Offer(id, "Mistrz", QuestCatalog.Patron.WEDKARZ, null, null, "", true, false, 1, night(QuestCatalog.Patron.WEDKARZ), System.currentTimeMillis());
        assertThrows(CompletionException.class, () -> repo.accept(wedkarz, UUID.randomUUID()).join());
    }
    private static int night(QuestCatalog.Patron patron) {
        var night = QuestRules.active(System.currentTimeMillis());
        return night != null && night.patron() == patron ? night.multiplier() : 100;
    }
    private static QuestRepository.Offer offer(UUID id) {
        long at = System.currentTimeMillis();
        return new QuestRepository.Offer(id, "Mistrz", QuestCatalog.Patron.DRWAL, null, null, "", true, false,
                QuestRules.masterNumber(QuestCatalog.Patron.DRWAL, at), night(QuestCatalog.Patron.DRWAL), at);
    }
    private static void sql(DatabaseExecutor db, String text, String... values) {
        assertEquals(1, db.query(c -> { try (var p = c.prepareStatement(text)) {
            for (int i = 0; i < values.length; i++) p.setString(i + 1, values[i]);
            return p.executeUpdate();
        } }).join());
    }
}
