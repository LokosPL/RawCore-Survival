package pl.lokos.core.backup;

import pl.lokos.core.database.DatabaseExecutor;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Serializes a one-time owner claim with the EXISTING administrative restore
 * system. Reservation and the shared inventory mutex commit atomically.
 *
 * No automatic replay after reservation: a failed or interrupted grant stays
 * REMAINS_RESERVED for staff reconciliation. Ordinary READ_ONLY deaths and
 * keepInventory deaths can never enter this state.
 */
public final class DeathRemainsClaimRepository {
    public static final String RESERVED="REMAINS_RESERVED";
    public static final String DELIVERED="REMAINS_DELIVERED";
    private final DatabaseExecutor database;

    public DeathRemainsClaimRepository(DatabaseExecutor database){
        this.database=Objects.requireNonNull(database);
    }

    public CompletableFuture<Boolean> reserve(UUID death,UUID owner,long now){
        return reserve(death,owner,now,DeathRemainsWindow.TTL_MILLIS,"ESCROWED");
    }
    /**
     * {@code custody} is where the items are: ESCROWED (the vault) or READ_ONLY (the head's loot store, whose entry
     * is withdrawn right after this succeeds). Either way the same row, audit key and player lock as /backup.
     */
    public CompletableFuture<Boolean> reserve(UUID death,UUID owner,long now,long window,String custody){
        if(window<DeathRemainsWindow.TTL_MILLIS||!java.util.Set.of("ESCROWED","READ_ONLY").contains(custody))
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid claim window"));
        Objects.requireNonNull(death);
        Objects.requireNonNull(owner);
        if(now<=DeathRemainsWindow.TTL_MILLIS)
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid claim timestamp"));
        return database.query("death-remains:reserve",c->{
            boolean auto=c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                // Shared player-level lock blocks admin restores and every
                // other inventory rollback while this grant is in flight.
                String insert=database.dialect().sqlite()?"INSERT OR IGNORE":"INSERT IGNORE";
                try(PreparedStatement lock=c.prepareStatement(insert+
                        " INTO core_inventory_restore_locks(player_uuid,snapshot_id) VALUES(?,?)")){
                    lock.setString(1,owner.toString());
                    lock.setString(2,death.toString());
                    if(lock.executeUpdate()!=1){
                        c.rollback();return false;
                    }
                }
                try(PreparedStatement update=c.prepareStatement("""
                        UPDATE core_death_records SET restore_state=?
                        WHERE death_id=? AND player_uuid=? AND restore_state=?
                          AND keep_inventory=0 AND occurred_at>? AND occurred_at<=?
                        """)){
                    update.setString(1,RESERVED);
                    update.setString(2,death.toString());
                    update.setString(3,owner.toString());
                    update.setString(4,custody);
                    update.setLong(5,now-window);
                    update.setLong(6,now);
                    if(update.executeUpdate()!=1){
                        c.rollback();return false;
                    }
                }
                // Same PRIMARY KEY death_id used by staff backup grants.
                // An existing audit must abort the entire transaction.
                try(PreparedStatement audit=c.prepareStatement("""
                        INSERT INTO core_death_restore_audit
                          (death_id,target_uuid,administrator_uuid,requested_at,
                           finished_at,status)
                        VALUES(?,?,?,?,0,?)
                        """)){
                    audit.setString(1,death.toString());
                    audit.setString(2,owner.toString());
                    audit.setString(3,owner.toString());
                    audit.setLong(4,now);
                    audit.setString(5,RESERVED);
                    if(audit.executeUpdate()!=1)throw new SQLException("No remains reservation audit");
                }
                c.commit();
                return true;
            }catch(SQLException|RuntimeException problem){
                c.rollback();throw problem;
            }finally{c.setAutoCommit(auto);}
        });
    }

    /**
     * May run ONLY after Paper has applied, verified, and saved the inventory.
     * A failed SQL completion NEVER permits another item grant.
     */
    public CompletableFuture<Boolean> complete(UUID death,UUID owner,long now){
        Objects.requireNonNull(death);
        Objects.requireNonNull(owner);
        return database.query("death-remains:complete",c->{
            boolean auto=c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                int updated;
                try(PreparedStatement update=c.prepareStatement("""
                        UPDATE core_death_records SET restore_state=?
                        WHERE death_id=? AND player_uuid=? AND restore_state=?
                        """)){
                    update.setString(1,DELIVERED);
                    update.setString(2,death.toString());
                    update.setString(3,owner.toString());
                    update.setString(4,RESERVED);
                    updated=update.executeUpdate();
                }
                if(updated!=1){c.rollback();return false;}
                try(PreparedStatement audit=c.prepareStatement("""
                        UPDATE core_death_restore_audit SET status=?,finished_at=?
                        WHERE death_id=? AND target_uuid=? AND status=?
                        """)){
                    audit.setString(1,DELIVERED);
                    audit.setLong(2,now);
                    audit.setString(3,death.toString());
                    audit.setString(4,owner.toString());
                    audit.setString(5,RESERVED);
                    if(audit.executeUpdate()!=1)throw new SQLException("Missing pending claim audit");
                }
                try(PreparedStatement release=c.prepareStatement("""
                        DELETE FROM core_inventory_restore_locks
                        WHERE player_uuid=? AND snapshot_id=?
                        """)){
                    release.setString(1,owner.toString());
                    release.setString(2,death.toString());
                    if(release.executeUpdate()!=1)throw new SQLException("Missing pending inventory mutex");
                }
                c.commit();
                return true;
            }catch(SQLException|RuntimeException problem){
                c.rollback();throw problem;
            }finally{c.setAutoCommit(auto);}
        });
    }

    /**
     * At startup the SQL custody may already be consumed by EITHER an owner
     * claim (REMAINS_*) or an administrative restore (RESTORING/RESTORED).
     * Hide the stale visual from StateFile in both cases: no misleading
     * claim button, no loss of the immutable death history.
     * Constrain this read to the 180-second visual lifetime.
     */
    public CompletableFuture<java.util.Set<UUID>> settledRecent(long now){
        if(now<DeathRemainsWindow.TTL_MILLIS)
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("Invalid clock"));
        return database.query("death-remains:settled",c->{
            java.util.Set<UUID> result=new java.util.HashSet<>();
            try(PreparedStatement query=c.prepareStatement("""
                    SELECT death_id FROM core_death_records
                    WHERE restore_state IN (?,?,?,?,?)
                      AND occurred_at>=? AND occurred_at<=?
                    LIMIT 512
                    """)){
                query.setString(1,RESERVED);
                query.setString(2,DELIVERED);
                // An administrator may have reserved/restored the same death.
                // Such escrow is no longer claimable even if the cosmetic
                // StateFile still contains the original head after a restart.
                query.setString(3,"RESTORING");
                query.setString(4,"RESTORED");
                // An expired escrow published into /smieci must never
                // reappear as a claimable death head on process restart.
                query.setString(5,"LOST_FOUND");
                query.setLong(6,now-DeathRemainsWindow.TTL_MILLIS);
                query.setLong(7,now);
                try(var rows=query.executeQuery()){
                    while(rows.next())result.add(UUID.fromString(rows.getString(1)));
                }
            }
            return java.util.Set.copyOf(result);
        });
    }
    /** Staff-only diagnostics called from /backup status. Read-only SQL.
     * Never treats the audit row alone as proof that items were granted.
     */
    public record PendingClaim(UUID death,UUID owner,long requestedAt){}

    public CompletableFuture<java.util.List<PendingClaim>> unresolvedClaims(int limit){
        if(limit<1||limit>25)
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                    "Invalid death-claim diagnostic limit"));
        return database.query("death-remains:pending-list",c->{
            java.util.List<PendingClaim> results=new java.util.ArrayList<>();
            try(PreparedStatement query=c.prepareStatement("""
                    SELECT a.death_id,a.target_uuid,a.requested_at
                    FROM core_death_restore_audit a
                    JOIN core_death_records d ON d.death_id=a.death_id
                    WHERE d.restore_state=? AND a.status=?
                    ORDER BY a.requested_at DESC LIMIT ?
                    """)){
                query.setString(1,RESERVED);
                query.setString(2,RESERVED);
                query.setInt(3,limit);
                try(var rows=query.executeQuery()){
                    while(rows.next()){
                        results.add(new PendingClaim(
                                UUID.fromString(rows.getString(1)),
                                UUID.fromString(rows.getString(2)),
                                rows.getLong(3)));
                    }
                }
            }
            return java.util.List.copyOf(results);
        });
    }

    public CompletableFuture<Integer> unresolvedCount(){
        return database.query("death-remains:unresolved",c->{
            try(PreparedStatement check=c.prepareStatement("""
                    SELECT COUNT(*) FROM core_death_records WHERE restore_state=?
                    """)){
                check.setString(1,RESERVED);
                try(var result=check.executeQuery()){
                    return result.next()?result.getInt(1):0;
                }
            }
        });
    }
}
