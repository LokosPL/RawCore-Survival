package pl.lokos.core.backup;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pl.lokos.core.database.*;

import java.sql.*;
import java.util.UUID;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** SQLite mirrors the atomic statements used by production MySQL/MariaDB. */
class DeathRemainsClaimRepositoryTest {
    private Connection connection;
    private DeathRemainsClaimRepository repository;
    private final UUID owner=UUID.fromString("11111111-1111-1111-1111-111111111111");
    private final UUID death=UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final long NOW=2_000_000L;

    @BeforeEach void createDatabase() throws Exception {
        connection=DriverManager.getConnection("jdbc:sqlite::memory:");
        try(Statement s=connection.createStatement()){
            s.execute("""
                    CREATE TABLE core_death_records (
                      death_id TEXT PRIMARY KEY,player_uuid TEXT NOT NULL,
                      restore_state TEXT NOT NULL,keep_inventory INTEGER NOT NULL,
                      occurred_at INTEGER NOT NULL)
                    """);
            s.execute("""
                    CREATE TABLE core_inventory_restore_locks (
                      player_uuid TEXT PRIMARY KEY,snapshot_id TEXT NOT NULL)
                    """);
            s.execute("""
                    CREATE TABLE core_death_restore_audit (
                      death_id TEXT PRIMARY KEY,target_uuid TEXT NOT NULL,
                      administrator_uuid TEXT NOT NULL,requested_at INTEGER NOT NULL,
                      finished_at INTEGER NOT NULL,status TEXT NOT NULL)
                    """);
        }
        DatabaseExecutor executor=new DatabaseExecutor(){
            @Override public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> operation){
                try{return CompletableFuture.completedFuture(operation.run(connection));}
                catch(SQLException error){return CompletableFuture.failedFuture(error);}
            }
            @Override public SqlDialect dialect(){return new SqlDialect(DatabaseType.SQLITE);}
        };
        repository=new DeathRemainsClaimRepository(executor);
    }

    @AfterEach void cleanup() throws Exception {connection.close();}

    private void death(String status,boolean keepInventory,long happened) throws Exception {
        try(PreparedStatement p=connection.prepareStatement(
                "INSERT INTO core_death_records VALUES(?,?,?,?,?)")){
            p.setString(1,death.toString());
            p.setString(2,owner.toString());
            p.setString(3,status);
            p.setBoolean(4,keepInventory);
            p.setLong(5,happened);
            p.executeUpdate();
        }
    }

    private String sqlValue(String query)throws SQLException{
        try(Statement p=connection.createStatement();ResultSet rs=p.executeQuery(query)){
            return rs.next()?rs.getString(1):null;
        }
    }

    private String status()throws Exception{
        return sqlValue("SELECT restore_state FROM core_death_records");
    }

    @Test void reserveThenCompleteIsExactlyOnce()throws Exception {
        death("ESCROWED",false,NOW-1000);
        assertTrue(repository.reserve(death,owner,NOW).join());
        assertEquals(DeathRemainsClaimRepository.RESERVED,status());
        assertEquals(owner.toString(),sqlValue("SELECT player_uuid FROM core_inventory_restore_locks"));
        assertEquals(DeathRemainsClaimRepository.RESERVED,
                sqlValue("SELECT status FROM core_death_restore_audit"));
        assertFalse(repository.reserve(death,owner,NOW+100).join());
        assertTrue(repository.complete(death,owner,NOW+200).join());
        assertEquals(DeathRemainsClaimRepository.DELIVERED,status());
        assertNull(sqlValue("SELECT player_uuid FROM core_inventory_restore_locks"));
        assertEquals(DeathRemainsClaimRepository.DELIVERED,
                sqlValue("SELECT status FROM core_death_restore_audit"));
        assertFalse(repository.complete(death,owner,NOW+300).join());
    }

    @Test void ordinaryDropsAreNotClaimableAndLockRollsBack()throws Exception {
        death("READ_ONLY",false,NOW-1000);
        assertFalse(repository.reserve(death,owner,NOW).join());
        assertEquals("READ_ONLY",status());
        assertNull(sqlValue("SELECT player_uuid FROM core_inventory_restore_locks"));
    }

    @Test void keepInventoryCannotBeEscrowClaimed()throws Exception{
        death("ESCROWED",true,NOW-1000);
        assertFalse(repository.reserve(death,owner,NOW).join());
        assertNull(sqlValue("SELECT status FROM core_death_restore_audit"));
    }

    @Test void expiredDeathCannotBeClaimed()throws Exception{
        death("ESCROWED",false,NOW-DeathRemainsWindow.TTL_MILLIS-1);
        assertFalse(repository.reserve(death,owner,NOW).join());
    }

    @Test void adminRestoreMutexBlocksClaim()throws Exception{
        death("ESCROWED",false,NOW-1000);
        try(PreparedStatement p=connection.prepareStatement(
                "INSERT INTO core_inventory_restore_locks VALUES(?,?)")){
            p.setString(1,owner.toString());
            p.setString(2,UUID.randomUUID().toString());
            p.executeUpdate();
        }
        assertFalse(repository.reserve(death,owner,NOW).join());
        assertEquals("ESCROWED",status());
    }

    @Test void auditCollisionRollsBackEntireReservation()throws Exception{
        death("ESCROWED",false,NOW-1000);
        try(PreparedStatement p=connection.prepareStatement(
                "INSERT INTO core_death_restore_audit VALUES(?,?,?,?,0,?)")){
            p.setString(1,death.toString());
            p.setString(2,owner.toString());
            p.setString(3,owner.toString());
            p.setLong(4,NOW-2000);
            p.setString(5,"OLD");
            p.executeUpdate();
        }
        assertThrows(CompletionException.class,()->repository.reserve(death,owner,NOW).join());
        assertEquals("ESCROWED",status());
        assertNull(sqlValue("SELECT snapshot_id FROM core_inventory_restore_locks"));
    }

    @Test void restartedHeadMustHideAfterStaffBackupRestore()throws Exception{
        death("RESTORED",false,NOW-1000);
        assertEquals(java.util.Set.of(death),repository.settledRecent(NOW).join(),
                "An escrow consumed by staff restore must not offer owner claim");
    }

    @Test void inFlightStaffRestoreAlsoHidesTheHead()throws Exception{
        death("RESTORING",false,NOW-1000);
        assertEquals(java.util.Set.of(death),repository.settledRecent(NOW).join());
        assertFalse(repository.reserve(death,owner,NOW).join(),
                "A competing owner claim must not bypass a staff restore");
    }

    @Test void readOnlyAndStillEscrowedRemainVisible()throws Exception{
        death("READ_ONLY",false,NOW-1000);
        assertTrue(repository.settledRecent(NOW).join().isEmpty());
    }

    @Test void unconsumedEscrowIsNotHiddenByReconciliation()throws Exception{
        death("ESCROWED",false,NOW-1000);
        assertTrue(repository.settledRecent(NOW).join().isEmpty(),
                "Only consumed leases can hide the escrow claim UI");
    }

    @Test void expiredStaffRestoreDoesNotLeaveAnActiveHead()throws Exception{
        death("RESTORED",false,NOW-DeathRemainsWindow.TTL_MILLIS-1);
        assertTrue(repository.settledRecent(NOW).join().isEmpty());
    }

    @Test void restartHidesReservedAndDeliveredHeads()throws Exception{
        death("ESCROWED",false,NOW-1000);
        assertTrue(repository.settledRecent(NOW).join().isEmpty());
        assertTrue(repository.reserve(death,owner,NOW).join());
        assertEquals(java.util.Set.of(death),repository.settledRecent(NOW).join());
        assertTrue(repository.complete(death,owner,NOW+200).join());
        assertEquals(java.util.Set.of(death),repository.settledRecent(NOW+300).join());
        assertTrue(repository.settledRecent(NOW+DeathRemainsWindow.TTL_MILLIS+100)
                .join().isEmpty());
    }

    @Test void diagnosticsListOnlyUnresolvedClaimAndBoundTheQuery()throws Exception{
        death("ESCROWED",false,NOW-1000);
        assertTrue(repository.unresolvedClaims(5).join().isEmpty());
        assertTrue(repository.reserve(death,owner,NOW).join());
        var entries=repository.unresolvedClaims(5).join();
        assertEquals(1,entries.size());
        assertEquals(death,entries.getFirst().death());
        assertEquals(owner,entries.getFirst().owner());
        assertEquals(NOW,entries.getFirst().requestedAt());
        assertThrows(CompletionException.class,()->repository.unresolvedClaims(0).join());
        assertThrows(CompletionException.class,()->repository.unresolvedClaims(26).join());
        assertTrue(repository.complete(death,owner,NOW+50).join());
        assertTrue(repository.unresolvedClaims(5).join().isEmpty());
    }

    @Test void unresolvedReservationPersistsForManualReview()throws Exception{
        death("ESCROWED",false,NOW-1000);
        assertTrue(repository.reserve(death,owner,NOW).join());
        assertEquals(1,repository.unresolvedCount().join());
        // A crash between SQL reservation and Paper inventory apply does not
        // revert REMAINS_RESERVED and never enables a second claim.
        assertFalse(repository.reserve(death,owner,NOW+100).join());
        assertEquals(1,repository.unresolvedCount().join());
    }

    @Test void spawnPickupUsesTheSameLeaseForBothStores()throws Exception {
        long window=DeathRemainsWindow.PICKUP_MILLIS;
        // Ten minutes after the death: too late for the head, fine at spawn, and only once.
        death("ESCROWED",false,NOW-600_000);
        assertFalse(repository.reserve(death,owner,NOW).join());
        assertFalse(repository.reserve(death,owner,NOW,window,"READ_ONLY").join());
        assertTrue(repository.reserve(death,owner,NOW,window,"ESCROWED").join());
        assertFalse(repository.reserve(death,owner,NOW,window,"ESCROWED").join());
        assertTrue(repository.complete(death,owner,NOW).join());
    }
    @Test void lootOfAHeadlessDeathIsNotPaidAfterABackupRestore()throws Exception {
        death("RESTORED",false,NOW-1000);
        assertFalse(repository.reserve(death,owner,NOW,DeathRemainsWindow.PICKUP_MILLIS,"READ_ONLY").join());
        try(Statement s=connection.createStatement()){s.execute("UPDATE core_death_records SET restore_state='READ_ONLY'");}
        assertTrue(repository.reserve(death,owner,NOW,DeathRemainsWindow.PICKUP_MILLIS,"READ_ONLY").join());
        assertEquals(DeathRemainsClaimRepository.RESERVED,status());
    }
}
