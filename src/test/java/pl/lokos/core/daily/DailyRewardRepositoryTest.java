package pl.lokos.core.daily;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.*;
import pl.lokos.core.economy.*;
import pl.lokos.core.events.StateFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class DailyRewardRepositoryTest {
    private static final long FIRST = 1_800_000_000_000L;
    @TempDir Path directory;
    private SqliteEconomyFixture db;
    private DailyRewardRepository repo;
    private StateFile<EconomyState> economy;
    private final AtomicLong clock = new AtomicLong(FIRST);
    private final UUID player = UUID.randomUUID();
    @BeforeEach void setup() throws Exception {
        db = new SqliteEconomyFixture(directory.resolve("daily.db"));
        migrate("V106__reward_quarantine.sql"); migrate("V120__daily_rewards.sql"); migrate("V121__daily_wallet_bonus.sql");
        repo = new DailyRewardRepository(db, clock::get);
        repo.load(player).join();
        economy = db.economy(directory, new EconomyState()); economy.ready().join();
    }
    @AfterEach void close() { if (economy != null) economy.close(); }
    private void migrate(String name) throws Exception {
        try (var in = getClass().getClassLoader().getResourceAsStream("db/migration/sqlite/" + name)) {
            assertNotNull(in);
            for (String sql : new String(in.readAllBytes(), StandardCharsets.UTF_8).split(";")) if (!sql.isBlank()) db.execute(sql);
        }
    }
    private void day(int day) { clock.set(FIRST + (day - 1L) * DailyRewardRules.DAY); }
    private long count(String table) { return db.number("SELECT COUNT(*) FROM " + table); }
    private List<byte[]> payload(int day) { return DailyRewardCatalog.get(day).items().stream().map(r -> new byte[]{1, 2, 3}).toList(); }
    private CompletableFuture<Void> pay(long cycle, int day, long wallet) {
        var bundle = DailyRewardCatalog.get(day);
        String tx = "daily:" + DailyRewardRepository.receipt(player, cycle, day);
        return economy.updateCommitted(old -> {
            var next = old;
            if (bundle.moneyCents() > 0) next = next.change(player, "Tester", false, bundle.moneyCents(), false, tx, "DAILY", clock.get());
            if (wallet > 0) next = next.change(player, "Tester", true, wallet, false, tx, "DAILY_BONUS", clock.get());
            return next;
        }, repo.claimHook(player, cycle, day, payload(day), wallet));
    }
    private DailyRewardRepository.Claim claim(int day) {
        var before = repo.load(player).join();
        if (before.status(day, clock.get()) == DailyRewardRules.Status.CLAIMED) return new DailyRewardRepository.Claim(before, false);
        var bundle = DailyRewardCatalog.get(day);
        long wallet = before.walletBonusClaimed() ? 0 : bundle.walletCents();
        if (bundle.moneyCents() == 0 && wallet == 0) return repo.claim(player, before.cycle(), day, payload(day)).join();
        pay(before.cycle(), day, wallet).join();
        return new DailyRewardRepository.Claim(repo.load(player).join(), true);
    }
    @Test void firstDayIsImmediatelyAvailableButLoginDoesNotIssueAnyReward() {
        var snapshot = repo.load(player).join();
        assertEquals(DailyRewardRules.Status.AVAILABLE, snapshot.status(1, clock.get()));
        assertEquals(0, count("core_daily_claims")); assertEquals(0, count("core_pass_deliveries"));
        assertEquals(0, count("core_economy_ledger"));
    }
    @Test void relogAndRepositoryRecreationDoNotRestartTheTimer() {
        long first = repo.load(player).join().firstSeen(); day(8);
        repo = new DailyRewardRepository(db, clock::get);
        var view = repo.load(player).join();
        assertEquals(first, view.firstSeen()); assertEquals(DailyRewardRules.Status.AVAILABLE, view.status(8, clock.get()));
        for (int d = 1; d <= 7; d++) assertEquals(DailyRewardRules.Status.MISSED, view.status(d, clock.get()));
        assertEquals(1, count("core_daily_accounts"));
    }
    @Test void futureMissedAndStaleCycleClaimsMintNothing() {
        assertThrows(CompletionException.class, () -> repo.claim(player, 0, 2, payload(2)).join());
        day(2);
        assertThrows(CompletionException.class, () -> repo.claim(player, 0, 1, payload(1)).join());
        assertThrows(CompletionException.class, () -> pay(0, 3, 0).join());
        day(32);
        assertThrows(CompletionException.class, () -> repo.claim(player, 0, 1, payload(1)).join());
        assertEquals(0, count("core_daily_claims")); assertEquals(0, count("core_pass_deliveries"));
        assertEquals(0, count("core_economy_ledger")); assertEquals(0, economy.get().account(player).moneyCents());
    }
    @Test void itemReceiptAndPayloadCommitTogetherAndReplayOnlyOnce() {
        assertTrue(claim(1).changed()); assertFalse(claim(1).changed());
        assertEquals(1, count("core_daily_claims")); assertEquals(1, count("core_pass_deliveries"));
        assertEquals(0, db.number("SELECT delivery_state FROM core_pass_deliveries"));
        assertArrayEquals(new byte[]{1, 2, 3}, db.query(c -> { try (var p = c.createStatement(); var r = p.executeQuery("SELECT item_payload FROM core_pass_deliveries")) { r.next(); return r.getBytes(1); } }).join());
    }
    @Test void failedInboxWriteRollsBackTheClaimAndAllowsAnHonestRetry() {
        db.execute("CREATE TRIGGER deny_daily BEFORE INSERT ON core_pass_deliveries BEGIN SELECT RAISE(ABORT,'injected'); END");
        assertThrows(CompletionException.class, () -> claim(1));
        assertEquals(0, count("core_daily_claims")); assertEquals(0, count("core_pass_deliveries"));
        db.execute("DROP TRIGGER deny_daily"); assertTrue(claim(1).changed());
    }
    @Test void moneyAndKeyBundleIsPaidDirectlyAndPreservesExistingReservations() {
        db.execute("INSERT INTO core_key_inbox(player_uuid,crate_type,amount,reserved_amount,reservation_id) VALUES('" + player + "','zwykla',7,2,'keep')");
        day(8); claim(8); claim(8);
        assertEquals(8, db.number("SELECT amount FROM core_key_inbox"));
        assertEquals(2, db.number("SELECT reserved_amount FROM core_key_inbox"));
        assertEquals(5000, economy.get().account(player).moneyCents());
        assertEquals(0, economy.get().account(player).walletCents());
        assertEquals(1, count("core_economy_ledger")); assertEquals(0, count("core_daily_cash_deliveries"));
    }
    @Test void moneyAndItemsCommitTogetherWithoutAnInboxCashVoucher() {
        day(3); claim(3);
        assertEquals(5000, economy.get().account(player).moneyCents());
        assertEquals(1, count("core_pass_deliveries")); assertTrue(repo.pendingCash(player).join().isEmpty());
        assertEquals(1, count("core_daily_claims"));
    }
    @Test void mixedBundleFailureRollsBackMoneyLedgerReceiptAndItems() {
        day(3); db.execute("CREATE TRIGGER deny_daily BEFORE INSERT ON core_pass_deliveries BEGIN SELECT RAISE(ABORT,'injected'); END");
        assertThrows(CompletionException.class, () -> claim(3));
        assertEquals(0, economy.get().account(player).moneyCents()); assertEquals(0, count("core_economy_ledger"));
        assertEquals(0, count("core_daily_claims")); assertEquals(0, count("core_pass_deliveries"));
        db.execute("DROP TRIGGER deny_daily"); claim(3); assertEquals(5000, economy.get().account(player).moneyCents());
    }
    @Test void failedKeyDeliveryDoesNotPartiallyPayMoney() {
        day(8); db.execute("CREATE TRIGGER deny_key BEFORE INSERT ON core_key_inbox BEGIN SELECT RAISE(ABORT,'injected'); END");
        assertThrows(CompletionException.class, () -> claim(8));
        assertEquals(0, economy.get().account(player).moneyCents()); assertEquals(0, count("core_economy_ledger"));
        assertEquals(0, count("core_daily_claims")); assertEquals(0, count("core_key_inbox"));
    }
    @Test void financialDayCannotBeClaimedThroughTheNonFinancialSqlPath() {
        day(7); assertThrows(CompletionException.class, () -> repo.claim(player, 0, 7, payload(7)).join());
        day(25); assertThrows(CompletionException.class, () -> repo.claim(player, 0, 25, payload(25)).join());
        assertEquals(0, count("core_daily_claims")); assertEquals(0, count("core_daily_wallet_bonus"));
    }
    @Test void itemshopBonusIsFiveZlotyOncePerPlayerAcrossCyclesAndRestarts() throws Exception {
        day(25); claim(25); assertEquals(500, economy.get().account(player).walletCents());
        assertEquals(1, count("core_daily_wallet_bonus")); assertTrue(repo.load(player).join().walletBonusClaimed());
        economy.close(); economy = db.economy(directory, new EconomyState()); economy.ready().join();
        repo = new DailyRewardRepository(db, clock::get);
        day(56); claim(25);
        assertEquals(500, economy.get().account(player).walletCents()); assertEquals(1, count("core_daily_wallet_bonus"));
        assertEquals(2, count("core_daily_claims")); assertEquals(2, count("core_pass_deliveries"));
        assertEquals(1, count("core_economy_ledger"));
    }
    @Test void skippedBonusHasNoBackdatedPayoutButCanBeEarnedInALaterCycle() {
        day(26); assertThrows(CompletionException.class, () -> claim(25));
        assertEquals(0, economy.get().account(player).walletCents());
        day(56); claim(25); assertEquals(500, economy.get().account(player).walletCents());
    }
    @Test void failedWalletBundleDoesNotConsumeTheLifetimeBonus() {
        day(25); db.execute("CREATE TRIGGER deny_daily BEFORE INSERT ON core_pass_deliveries BEGIN SELECT RAISE(ABORT,'injected'); END");
        assertThrows(CompletionException.class, () -> claim(25));
        assertEquals(0, economy.get().account(player).walletCents()); assertEquals(0, count("core_daily_wallet_bonus"));
        assertEquals(0, count("core_daily_claims")); assertEquals(0, count("core_economy_ledger"));
        db.execute("DROP TRIGGER deny_daily"); claim(25); assertEquals(500, economy.get().account(player).walletCents());
    }
    @Test void forgedSecondWalletBonusRollsBackTheNewCycleClaim() {
        day(25); claim(25); day(56);
        assertThrows(CompletionException.class, () -> pay(1, 25, 500).join());
        assertEquals(500, economy.get().account(player).walletCents());
        assertEquals(1, count("core_daily_claims")); assertEquals(1, count("core_daily_wallet_bonus"));
        claim(25); assertEquals(2, count("core_daily_claims"));
    }
    @Test void wrongCurrencyAmountOrOwnerCannotMintDailyMoney() {
        day(7); var hook = repo.claimHook(player, 0, 7, payload(7), 0); UUID other = UUID.randomUUID();
        assertThrows(CompletionException.class, () -> economy.updateCommitted(old -> old.change(other, "Other", false, 10_000, false, "wrong-owner"), hook).join());
        assertThrows(CompletionException.class, () -> economy.updateCommitted(old -> old.change(player, "Tester", false, 9_999, false, "wrong-amount"), hook).join());
        assertEquals(0, count("core_economy_ledger")); assertEquals(0, count("core_daily_claims"));
    }
    @Test void replayAfterEconomyDeduplicationExpiresStillCannotMintMoney() {
        day(7); claim(7);
        economy.updateCommitted(old -> new EconomyState(old.accounts(), List.of(), old.ledger())).join();
        assertThrows(CompletionException.class, () -> pay(0, 7, 0).join());
        assertEquals(10_000, economy.get().account(player).moneyCents()); assertEquals(1, count("core_daily_claims"));
    }
    @Test void fullCyclePaysExactlyOneThousandDollarsAndTheSecondCycleCannotRepeatItemshopBonus() {
        for (int d = 1; d <= 31; d++) { day(d); claim(d); }
        assertEquals(100_000, economy.get().account(player).moneyCents()); assertEquals(500, economy.get().account(player).walletCents());
        assertEquals(31, count("core_daily_claims")); assertEquals(3, db.number("SELECT SUM(amount) FROM core_key_inbox"));
        for (int d = 1; d <= 31; d++) { day(31 + d); claim(d); }
        assertEquals(200_000, economy.get().account(player).moneyCents()); assertEquals(500, economy.get().account(player).walletCents());
        assertEquals(62, count("core_daily_claims")); assertEquals(6, db.number("SELECT SUM(amount) FROM core_key_inbox"));
    }
    @Test void legacySmallCashDeliveryRemainsClaimableOnlyOnce() {
        UUID receipt = UUID.randomUUID();
        db.execute("INSERT INTO core_daily_cash_deliveries(delivery_id,player_uuid,day_number,amount_cents,created_at) VALUES('" + receipt + "','" + player + "',7,100,1)");
        var cash = repo.pendingCash(player).join().getFirst();
        var hook = repo.cashHook(player, cash);
        economy.updateCommitted(old -> old.change(player, "Tester", false, cash.cents(), false, "daily:" + cash.id(), "DAILY", clock.get()), hook).join();
        assertTrue(repo.pendingCash(player).join().isEmpty()); assertEquals(100, economy.get().account(player).moneyCents());
        assertThrows(CompletionException.class, () -> economy.updateCommitted(old -> old.change(player, "Tester", false, 100, false, "other-id"), hook).join());
        assertEquals(100, economy.get().account(player).moneyCents());
    }
    @Test void newCycleDoesNotReplayEarlierDailyReceipts() {
        claim(1); day(32);
        assertEquals(0, repo.load(player).join().claimed()); claim(1);
        assertEquals(2, count("core_daily_claims")); assertEquals(2, count("core_pass_deliveries"));
    }
    @Test void lostCommitAcknowledgementIsSafeAfterRepositoryRecreation() {
        AtomicBoolean lost = new AtomicBoolean();
        DatabaseExecutor uncertain = new DatabaseExecutor() {
            public SqlDialect dialect() { return db.dialect(); }
            public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> work) {
                return db.query(work).thenApply(result -> {
                    if (lost.compareAndSet(false, true)) throw new CompletionException(new SQLException("Lost COMMIT ACK"));
                    return result;
                });
            }
        };
        var first = new DailyRewardRepository(uncertain, clock::get);
        assertThrows(CompletionException.class, () -> first.claim(player, 0, 1, payload(1)).join());
        assertFalse(new DailyRewardRepository(db, clock::get).claim(player, 0, 1, payload(1)).join().changed());
        assertEquals(1, count("core_pass_deliveries"));
    }
    @Test void parallelFinancialClicksCanCommitOnlyOneBundle() throws Exception {
        day(8); List<CompletableFuture<?>> calls = new ArrayList<>();
        for (int i = 0; i < 16; i++) calls.add(pay(0, 8, 0).handle((v, error) -> null));
        CompletableFuture.allOf(calls.toArray(CompletableFuture[]::new)).get(15, TimeUnit.SECONDS);
        assertEquals(1, count("core_daily_claims")); assertEquals(1, db.number("SELECT amount FROM core_key_inbox"));
        assertEquals(5000, economy.get().account(player).moneyCents()); assertEquals(1, count("core_economy_ledger"));
    }
}
