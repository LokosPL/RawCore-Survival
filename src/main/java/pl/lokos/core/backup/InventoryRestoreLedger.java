package pl.lokos.core.backup;

import pl.lokos.core.database.DatabaseExecutor;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Per-player restore mutex and one-shot receipt commit in one SQL transaction. */
public final class InventoryRestoreLedger {
    private final DatabaseExecutor db;
    public InventoryRestoreLedger(DatabaseExecutor db){this.db=Objects.requireNonNull(db);}

    public CompletableFuture<Boolean> claim(UUID snapshot,UUID target,UUID staff,int edition){
        return db.query(c->{
            boolean auto=c.getAutoCommit();c.setAutoCommit(false);
            try{
                if(!insertLock(c,snapshot,target)){c.rollback();return false;}
                try(var p=c.prepareStatement("UPDATE core_inventory_snapshots SET restore_state='LOCKED',restored_by=?,restored_at=? WHERE snapshot_id=? AND player_uuid=? AND edition_number=? AND restore_state='READY'")){
                    p.setString(1,staff.toString());p.setLong(2,System.currentTimeMillis());
                    p.setString(3,snapshot.toString());p.setString(4,target.toString());p.setInt(5,edition);
                    if(p.executeUpdate()!=1){c.rollback();return false;}
                }
                c.commit();return true;
            }catch(SQLException|RuntimeException failure){c.rollback();throw failure;}
            finally{c.setAutoCommit(auto);}
        });
    }
    private boolean insertLock(Connection c,UUID snapshot,UUID target)throws SQLException{
        String insert=db.dialect().sqlite()?"INSERT OR IGNORE":"INSERT IGNORE";
        try(var p=c.prepareStatement(insert+" INTO core_inventory_restore_locks(player_uuid,snapshot_id) VALUES(?,?)")){
            p.setString(1,target.toString());p.setString(2,snapshot.toString());return p.executeUpdate()==1;
        }
    }
    public record Locked(UUID snapshot,UUID target,UUID staff,int edition,byte[] bytes){
        public Locked{bytes=bytes.clone();}
        @Override public byte[] bytes(){return bytes.clone();}
    }
    public CompletableFuture<Locked> locked(UUID snapshot,int edition){
        return db.query(c->{
            try(var q=c.prepareStatement("SELECT player_uuid,restored_by,inventory_bytes FROM core_inventory_snapshots WHERE snapshot_id=? AND edition_number=? AND restore_state='LOCKED'")){
                q.setString(1,snapshot.toString());q.setInt(2,edition);
                try(var rs=q.executeQuery()){
                    return rs.next()?new Locked(snapshot,UUID.fromString(rs.getString(1)),
                            UUID.fromString(rs.getString(2)),edition,rs.getBytes(3)):null;
                }
            }
        });
    }
    /** Recovery reuses its own mutex and cannot overlap another inventory operation. */
    public CompletableFuture<Boolean> recover(UUID snapshot,UUID target,int edition){
        return db.query(c->{
            boolean auto=c.getAutoCommit();c.setAutoCommit(false);
            try{
                try(var q=c.prepareStatement("SELECT snapshot_id FROM core_inventory_snapshots WHERE snapshot_id=? AND player_uuid=? AND edition_number=? AND restore_state='LOCKED'")){
                    q.setString(1,snapshot.toString());q.setString(2,target.toString());q.setInt(3,edition);
                    try(var rs=q.executeQuery()){if(!rs.next()){c.rollback();return false;}}
                }
                insertLock(c,snapshot,target);
                try(var q=c.prepareStatement("SELECT snapshot_id FROM core_inventory_restore_locks WHERE player_uuid=?")){
                    q.setString(1,target.toString());try(var rs=q.executeQuery()){
                        if(!rs.next()||!snapshot.toString().equals(rs.getString(1))){c.rollback();return false;}
                    }
                }
                c.commit();return true;
            }catch(SQLException|RuntimeException failure){c.rollback();throw failure;}
            finally{c.setAutoCommit(auto);}
        });
    }
    public CompletableFuture<Boolean> finish(UUID snapshot,UUID target){
        return db.query(c->{
            boolean auto=c.getAutoCommit();c.setAutoCommit(false);
            try{
                try(var p=c.prepareStatement("UPDATE core_inventory_snapshots SET restore_state='RESTORED' WHERE snapshot_id=? AND player_uuid=? AND restore_state='LOCKED'")){
                    p.setString(1,snapshot.toString());p.setString(2,target.toString());
                    if(p.executeUpdate()!=1){c.rollback();return false;}
                }
                try(var p=c.prepareStatement("DELETE FROM core_inventory_restore_locks WHERE player_uuid=? AND snapshot_id=?")){
                    p.setString(1,target.toString());p.setString(2,snapshot.toString());
                    if(p.executeUpdate()!=1)throw new SQLException("Restore player lock missing");
                }
                c.commit();return true;
            }catch(SQLException|RuntimeException failure){c.rollback();throw failure;}
            finally{c.setAutoCommit(auto);}
        });
    }
}
