package pl.lokos.core.backup;

import pl.lokos.core.database.DatabaseExecutor;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * Durable player death history and one-time audited rollback leases. SQL never deserializes Bukkit items;
 * the Paper main thread creates the complete opaque inventory snapshot before
 * handing immutable bytes to this asynchronous repository.
 */
public final class DeathRecordRepository {
    public record Capture(UUID id, UUID player, String playerName, long occurredAt,
                          UUID world, String worldName, int x, int y, int z,
                          String cause, String killerType, String killerName,
                          boolean keepInventory, int itemSlots, byte[] inventoryBytes) {
        public Capture {
            Objects.requireNonNull(id);
            Objects.requireNonNull(player);
            Objects.requireNonNull(world);
            Objects.requireNonNull(inventoryBytes);
            if(occurredAt<=0 || itemSlots<0 || inventoryBytes.length==0)
                throw new IllegalArgumentException("Invalid death snapshot");
            inventoryBytes=inventoryBytes.clone();
        }
        @Override public byte[] inventoryBytes(){return inventoryBytes.clone();}
    }
    public record Summary(UUID id, long occurredAt, UUID world, String worldName,
                          int x, int y, int z, String cause, String killerType,
                          String killerName, boolean keepInventory,
                          int itemSlots, String restoreState) {}

    private final DatabaseExecutor database;
    public DeathRecordRepository(DatabaseExecutor database){
        this.database=Objects.requireNonNull(database);
    }

    public CompletableFuture<UUID> record(Capture capture){
        return save(capture,false);
    }
    /** A committed drop-suppressed escrow has independently verified local custody. */
    public CompletableFuture<UUID> recordEscrow(Capture capture){
        if(capture.keepInventory())
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("KeepInventory can never be escrowed"));
        return save(capture,true);
    }
    private CompletableFuture<UUID> save(Capture capture,boolean escrow){
        Objects.requireNonNull(capture);
        return database.query(connection->{
            String keyword=database.dialect().sqlite()?"INSERT OR IGNORE":"INSERT IGNORE";
            try(PreparedStatement statement=connection.prepareStatement(keyword+"""
                     INTO core_death_records
                    (death_id,player_uuid,player_name,occurred_at,world_uuid,world_name,
                     x,y,z,cause,killer_type,killer_name,keep_inventory,item_slots,
                     inventory_bytes,restore_state)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """)){
                statement.setString(1,capture.id().toString());
                statement.setString(2,capture.player().toString());
                statement.setString(3,capture.playerName());
                statement.setLong(4,capture.occurredAt());
                statement.setString(5,capture.world().toString());
                statement.setString(6,capture.worldName());
                statement.setInt(7,capture.x());
                statement.setInt(8,capture.y());
                statement.setInt(9,capture.z());
                statement.setString(10,capture.cause());
                statement.setString(11,capture.killerType());
                statement.setString(12,capture.killerName());
                statement.setBoolean(13,capture.keepInventory());
                statement.setInt(14,capture.itemSlots());
                statement.setBytes(15,capture.inventoryBytes());
                statement.setString(16,escrow?"ESCROWED":"READ_ONLY");
                int added=statement.executeUpdate();

                // Exact duplicate history is safe to replay from the local outbox.
                // Only matching escrow evidence upgrades READ_ONLY; a used lease stays closed.
                if(added==0)try(PreparedStatement check=connection.prepareStatement(
                        "SELECT restore_state,inventory_bytes,player_uuid FROM core_death_records WHERE death_id=?")){
                    check.setString(1,capture.id().toString());
                    try(ResultSet rs=check.executeQuery()){
                        if(!rs.next()||!capture.player().toString().equals(rs.getString(3))||!java.util.Arrays.equals(capture.inventoryBytes(),rs.getBytes(2)))
                            throw new SQLException("Escrow receipt collision");
                    }
                }
                if(escrow)try(var upgrade=connection.prepareStatement("UPDATE core_death_records SET restore_state='ESCROWED' WHERE death_id=? AND player_uuid=? AND restore_state='READ_ONLY' AND keep_inventory=0")){
                    upgrade.setString(1,capture.id().toString());upgrade.setString(2,capture.player().toString());upgrade.executeUpdate();
                }
            }
            return capture.id();
        });
    }

    /**
     * Called only by the LIVE death event after its escrow SQL insert.
     * A legacy .escrow replay must NOT call this: it may be months old and
     * has never been authorized for automatic publication in public /smieci.
     * A failure leaves the death safely in owner escrow for staff review.
     */
    public CompletableFuture<Boolean> markHeadEscrowEligible(
            UUID death,UUID owner,long occurredAt){
        Objects.requireNonNull(death);Objects.requireNonNull(owner);
        return database.query("death:head-transfer-eligibility",c->{
            String insert=database.dialect().sqlite()?"INSERT OR IGNORE":"INSERT IGNORE";
            try(var mark=c.prepareStatement(insert+
                    " INTO core_death_lost_found_eligible "+
                    "(death_id,owner_uuid,occurred_at,marked_at) "+
                    "SELECT death_id,player_uuid,occurred_at,? FROM core_death_records "+
                    "WHERE death_id=? AND player_uuid=? AND occurred_at=? "+
                    "AND restore_state='ESCROWED' AND keep_inventory=0 AND item_slots>0")){
                mark.setLong(1,System.currentTimeMillis());
                mark.setString(2,death.toString());mark.setString(3,owner.toString());
                mark.setLong(4,occurredAt);
                return mark.executeUpdate()==1;
            }
        });
    }

    /** Read only escrow still safely held after 180s, including after restart.
     * Never infer custody from READ_ONLY or RESTORING records.
     */
    public record ExpiredEscrow(UUID death,UUID owner,long occurredAt,int slots,byte[] inventory){
        public ExpiredEscrow{inventory=inventory.clone();}
        @Override public byte[] inventory(){return inventory.clone();}
    }
    public CompletableFuture<List<ExpiredEscrow>> expiredEscrows(long now,int limit){
        return expiredEscrows(now,limit,0);
    }
    /** Page through permanently-held rows so one bad .escrow cannot starve later deaths. */
    public CompletableFuture<List<ExpiredEscrow>> expiredEscrows(long now,int limit,int offset){
        if(limit<1||limit>16||offset<0||offset>250_000)
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("Invalid expired escrow batch"));
        return database.background("death:expired-escrow-audit",c->{
            List<ExpiredEscrow> result=new ArrayList<>();
            try(var p=c.prepareStatement(
                    "SELECT d.death_id,d.player_uuid,d.occurred_at,d.item_slots,d.inventory_bytes "+
                    "FROM core_death_records d "+
                    "JOIN core_death_lost_found_eligible e ON e.death_id=d.death_id "+
                    "AND e.owner_uuid=d.player_uuid AND e.occurred_at=d.occurred_at "+
                    "WHERE d.restore_state='ESCROWED' "+
                    "AND d.keep_inventory=0 AND d.item_slots>0 AND d.occurred_at<=? "+
                    "ORDER BY d.occurred_at,d.death_id LIMIT ? OFFSET ?")){
                p.setLong(1,now-DeathRemainsWindow.TTL_MILLIS);p.setInt(2,limit);p.setInt(3,offset);
                try(var rows=p.executeQuery()){
                    while(rows.next())result.add(new ExpiredEscrow(
                            UUID.fromString(rows.getString(1)),
                            UUID.fromString(rows.getString(2)),
                            rows.getLong(3),rows.getInt(4),rows.getBytes(5)));
                }
            }
            return List.copyOf(result);
        });
    }

    public CompletableFuture<UUID> findRecentPlayer(String name){
        if(name==null||!name.matches("[A-Za-z0-9_]{3,16}"))
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid name"));
        return database.query(connection->{
            try(PreparedStatement statement=connection.prepareStatement("""
                    SELECT player_uuid FROM core_death_records
                    WHERE LOWER(player_name)=LOWER(?)
                    ORDER BY occurred_at DESC,death_id DESC LIMIT 1
                    """)){
                statement.setString(1,name);
                try(ResultSet row=statement.executeQuery()){
                    return row.next()?UUID.fromString(row.getString(1)):null;
                }
            }
        });
    }

    public CompletableFuture<List<Summary>> latest(UUID player,int page){
        Objects.requireNonNull(player);
        if(page<0||page>2000)return CompletableFuture.failedFuture(
                new IllegalArgumentException("Invalid page"));
        return database.query(connection->{
            List<Summary> entries=new ArrayList<>();
            try(PreparedStatement statement=connection.prepareStatement("""
                    SELECT death_id,occurred_at,world_uuid,world_name,x,y,z,cause,
                           killer_type,killer_name,keep_inventory,item_slots,restore_state
                    FROM core_death_records WHERE player_uuid=?
                    ORDER BY occurred_at DESC,death_id DESC LIMIT 45 OFFSET ?
                    """)){
                statement.setString(1,player.toString());
                statement.setInt(2,page*45);
                try(ResultSet row=statement.executeQuery()){
                    while(row.next())entries.add(new Summary(
                            UUID.fromString(row.getString(1)),row.getLong(2),
                            UUID.fromString(row.getString(3)),row.getString(4),
                            row.getInt(5),row.getInt(6),row.getInt(7),
                            row.getString(8),row.getString(9),row.getString(10),
                            row.getBoolean(11),row.getInt(12),row.getString(13)));
                }
            }
            return List.copyOf(entries);
        });
    }
    /** Custody of one death for /glowkadiag; null when SQL has no such record. */
    public CompletableFuture<String> restoreState(UUID death){
        return database.query("death:diagnostic-state",c->{
            try(var p=c.prepareStatement("SELECT restore_state FROM core_death_records WHERE death_id=?")){
                p.setString(1,death.toString());
                try(ResultSet row=p.executeQuery()){return row.next()?row.getString(1):null;}
            }
        });
    }
    /** Read-only byte retrieval; item components are decoded on the Paper thread. */
    public CompletableFuture<byte[]> inventory(UUID deathId,UUID target){
        Objects.requireNonNull(deathId);Objects.requireNonNull(target);
        return database.query(connection->{
            try(PreparedStatement p=connection.prepareStatement("""
                    SELECT inventory_bytes FROM core_death_records
                    WHERE death_id=? AND player_uuid=?
                    AND restore_state IN ('READ_ONLY','ESCROWED','RESTORING','RESTORED',
                          'REMAINS_RESERVED','REMAINS_DELIVERED')
                    """)){
                p.setString(1,deathId.toString());
                p.setString(2,target.toString());
                try(ResultSet row=p.executeQuery()){
                    return row.next()?row.getBytes(1):null;
                }
            }
        });
    }


    /**
     * Atomic one-time lease BEFORE creating any real inventory items.
     * If SQL, Minecraft or server crashes after this, restore stays locked
     * for explicit staff reconciliation; never grant a second copy.
     */
    public CompletableFuture<Boolean> beginRestore(UUID death,UUID target,
                                                    UUID administrator,long now){
        Objects.requireNonNull(death);Objects.requireNonNull(target);
        Objects.requireNonNull(administrator);
        if(now<=0)return CompletableFuture.failedFuture(
                new IllegalArgumentException("Invalid restore time"));
        return database.query(connection->{
            boolean auto=connection.getAutoCommit();
            connection.setAutoCommit(false);
            try{
                String insert=database.dialect().sqlite()?"INSERT OR IGNORE":"INSERT IGNORE";
                try(var lock=connection.prepareStatement(insert+" INTO core_inventory_restore_locks(player_uuid,snapshot_id) VALUES(?,?)")){
                    lock.setString(1,target.toString());lock.setString(2,death.toString());
                    if(lock.executeUpdate()!=1){connection.rollback();return false;}
                }
                int count;
                try(PreparedStatement update=connection.prepareStatement("""
                        UPDATE core_death_records SET restore_state='RESTORING'
                        WHERE death_id=? AND player_uuid=?
                          AND restore_state IN ('READ_ONLY','ESCROWED')
                        """)){
                    update.setString(1,death.toString());
                    update.setString(2,target.toString());
                    count=update.executeUpdate();
                }
                if(count!=1){connection.rollback();return false;}
                try(PreparedStatement audit=connection.prepareStatement("""
                        INSERT INTO core_death_restore_audit(
                            death_id,target_uuid,administrator_uuid,requested_at,
                            finished_at,status) VALUES(?,?,?,?,0,'RESTORING')
                        """)){
                    audit.setString(1,death.toString());
                    audit.setString(2,target.toString());
                    audit.setString(3,administrator.toString());
                    audit.setLong(4,now);
                    if(audit.executeUpdate()!=1)throw new SQLException("No restore audit");
                }
                connection.commit();
                return true;
            }catch(SQLException|RuntimeException failure){
                connection.rollback();throw failure;
            }finally{connection.setAutoCommit(auto);}
        });
    }
    /**
     * Crash-safe operations remain in RESTORING until an administrator checks
     * the durable SQL audit and local .claimed receipt. Never automatically
     * unlock them: a grant might already have reached the player's inventory.
     */
    public CompletableFuture<Integer> restoringCount(){
        return database.query(connection->{
            try(var query=connection.prepareStatement(
                    "SELECT COUNT(*) FROM core_death_records WHERE restore_state='RESTORING'");
                var results=query.executeQuery()){
                return results.next()?results.getInt(1):0;
            }
        });
    }

    /** Operator-only diagnostics for claims left locked after a crash.
     * Never changes RESTORING to ESCROWED, and never automatically pays items. */
    public record UnresolvedRestore(UUID death,UUID target,UUID administrator,long requestedAt){}

    public CompletableFuture<List<UnresolvedRestore>> unresolvedRestores(int limit){
        if(limit<1||limit>25)
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("Invalid backup diagnostic limit"));
        return database.query(connection->{
            List<UnresolvedRestore> results=new ArrayList<>();
            try(var query=connection.prepareStatement("""
                    SELECT r.death_id,r.target_uuid,r.administrator_uuid,r.requested_at
                    FROM core_death_restore_audit r
                    JOIN core_death_records d ON d.death_id=r.death_id
                    WHERE d.restore_state='RESTORING' AND r.status='RESTORING'
                    ORDER BY r.requested_at DESC LIMIT ?
                    """)){
                query.setInt(1,limit);
                try(var rows=query.executeQuery()){
                    while(rows.next())results.add(new UnresolvedRestore(
                            UUID.fromString(rows.getString(1)),
                            UUID.fromString(rows.getString(2)),
                            UUID.fromString(rows.getString(3)),rows.getLong(4)));
                }
            }
            return List.copyOf(results);
        });
    }

    public CompletableFuture<UnresolvedRestore> unresolved(UUID death){
        return database.query(c->{try(var q=c.prepareStatement("SELECT r.target_uuid,r.administrator_uuid,r.requested_at FROM core_death_restore_audit r JOIN core_death_records d ON d.death_id=r.death_id WHERE d.death_id=? AND d.restore_state='RESTORING' AND r.status='RESTORING'")){
            q.setString(1,death.toString());try(var rs=q.executeQuery()){return rs.next()?new UnresolvedRestore(death,UUID.fromString(rs.getString(1)),UUID.fromString(rs.getString(2)),rs.getLong(3)):null;}
        }});
    }

    /** Full before-image is also discoverable through /backup lista, not only on disk. */
    public CompletableFuture<UUID> beforeRestore(UUID death,UUID target,String name,byte[] inventory){
        byte[] bytes=inventory.clone();UUID id=UUID.randomUUID();long now=System.currentTimeMillis();
        return database.query(c->{
            int edition;
            try(var q=c.prepareStatement("SELECT edition_number FROM core_edition_control");var rs=q.executeQuery()){
                if(!rs.next())throw new SQLException("No edition for before-image");edition=rs.getInt(1);
            }
            try(var q=c.prepareStatement("INSERT INTO core_inventory_snapshots(snapshot_id,player_uuid,player_name,edition_number,created_at,reason,inventory_bytes,restore_state) VALUES(?,?,?,?,?,?,?,'READY')")){
                q.setString(1,id.toString());q.setString(2,target.toString());q.setString(3,name);
                q.setInt(4,edition);q.setLong(5,now);q.setString(6,"BEFORE_DEATH_RESTORE:"+death);
                q.setBytes(7,bytes);if(q.executeUpdate()!=1)throw new SQLException("Before-image not written");
            }
            return id;
        });
    }

    /** Reuse an unresolved lease; legacy leases also acquire the shared inventory mutex. */
    public CompletableFuture<Boolean> recoverRestore(UUID death,UUID target){
        return database.query(c->{
            boolean auto=c.getAutoCommit();c.setAutoCommit(false);
            try{
                try(var q=c.prepareStatement("SELECT death_id FROM core_death_records WHERE death_id=? AND player_uuid=? AND restore_state='RESTORING'")){
                    q.setString(1,death.toString());q.setString(2,target.toString());
                    try(var rs=q.executeQuery()){if(!rs.next()){c.rollback();return false;}}
                }
                String insert=database.dialect().sqlite()?"INSERT OR IGNORE":"INSERT IGNORE";
                try(var q=c.prepareStatement(insert+" INTO core_inventory_restore_locks(player_uuid,snapshot_id) VALUES(?,?)")){
                    q.setString(1,target.toString());q.setString(2,death.toString());q.executeUpdate();
                }
                try(var q=c.prepareStatement("SELECT snapshot_id FROM core_inventory_restore_locks WHERE player_uuid=?")){
                    q.setString(1,target.toString());try(var rs=q.executeQuery()){
                        if(!rs.next()||!death.toString().equals(rs.getString(1))){c.rollback();return false;}
                    }
                }
                c.commit();return true;
            }catch(SQLException|RuntimeException failure){c.rollback();throw failure;}
            finally{c.setAutoCommit(auto);}
        });
    }

    public CompletableFuture<Boolean> finishRestore(UUID death,UUID target,long now){
        Objects.requireNonNull(death);Objects.requireNonNull(target);
        return database.query(connection->{
            boolean auto=connection.getAutoCommit();
            connection.setAutoCommit(false);
            try{
                int changed;
                try(PreparedStatement update=connection.prepareStatement("""
                        UPDATE core_death_records SET restore_state='RESTORED'
                        WHERE death_id=? AND player_uuid=? AND restore_state='RESTORING'
                        """)){
                    update.setString(1,death.toString());
                    update.setString(2,target.toString());
                    changed=update.executeUpdate();
                }
                if(changed!=1){connection.rollback();return false;}
                try(PreparedStatement audit=connection.prepareStatement("""
                        UPDATE core_death_restore_audit
                           SET status='RESTORED',finished_at=?
                         WHERE death_id=? AND target_uuid=? AND status='RESTORING'
                        """)){
                    audit.setLong(1,now);
                    audit.setString(2,death.toString());
                    audit.setString(3,target.toString());
                    if(audit.executeUpdate()!=1)throw new SQLException("No completed audit");
                }
                try(var lock=connection.prepareStatement("DELETE FROM core_inventory_restore_locks WHERE player_uuid=? AND snapshot_id=?")){
                    lock.setString(1,target.toString());lock.setString(2,death.toString());lock.executeUpdate();
                }
                connection.commit();return true;
            }catch(SQLException|RuntimeException failure){
                connection.rollback();throw failure;
            }finally{connection.setAutoCommit(auto);}
        });
    }

}
