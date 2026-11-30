package pl.lokos.core.rtp;

import pl.lokos.core.database.DatabaseExecutor;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * Persistent write-ahead ledger for RTP. Every party member is locked before
 * moving any entity. A crash or ambiguous SQL result leaves a lock intact,
 * requiring explicit operator reconciliation instead of a blind replay.
 */
public final class RtpTransferJournal {
    public record Member(UUID player,UUID originWorld,
                         double fromX,double fromY,double fromZ,
                         float fromYaw,float fromPitch,
                         UUID destinationWorld,
                         double toX,double toY,double toZ) {
        public Member {
            Objects.requireNonNull(player);Objects.requireNonNull(originWorld);
            Objects.requireNonNull(destinationWorld);
            for(double value:new double[]{fromX,fromY,fromZ,toX,toY,toZ})
                if(!Double.isFinite(value))throw new IllegalArgumentException("Coordinates must be finite");
        }
    }
    public record Pending(UUID transfer,UUID pad,UUID player,
                          UUID fromWorld,double fromX,double fromY,double fromZ,
                          UUID toWorld,double toX,double toY,double toZ,long startedAt){}
    private final DatabaseExecutor database;
    public RtpTransferJournal(DatabaseExecutor database){
        this.database=Objects.requireNonNull(database);
    }
    /**
     * Atomic SQL registration, including exclusive per-player locks.
     * Duplicate UUIDs and stale pad IDs must fail without partial inserts.
     */
    public CompletableFuture<Void> begin(UUID transfer,UUID pad,List<Member> members){
        Objects.requireNonNull(transfer);Objects.requireNonNull(pad);
        if(members==null||members.isEmpty()||members.size()>25)
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid RTP party"));
        List<Member> party=List.copyOf(members);
        if(party.stream().map(Member::player).distinct().count()!=party.size())
            return CompletableFuture.failedFuture(new IllegalArgumentException("Duplicate party member"));
        return database.query(c->{
            boolean previous=c.getAutoCommit();
            c.setAutoCommit(false);
            try{
                try(PreparedStatement active=c.prepareStatement(
                        "SELECT pad_id FROM core_rtp_pads WHERE pad_id=? AND status='ACTIVE'")){
                    active.setString(1,pad.toString());
                    try(ResultSet rs=active.executeQuery()){
                        if(!rs.next())throw new SQLException("RTP pad is no longer active");
                    }
                }
                long now=System.currentTimeMillis();
                try(PreparedStatement lock=c.prepareStatement("""
                        INSERT INTO core_rtp_transfer_locks(player_uuid,transfer_id)
                        VALUES(?,?)
                        """);
                    PreparedStatement record=c.prepareStatement("""
                        INSERT INTO core_rtp_transfers(
                          transfer_id,pad_id,player_uuid,origin_world,origin_x,origin_y,origin_z,
                          origin_yaw,origin_pitch,destination_world,destination_x,
                          destination_y,destination_z,status,started_at,finished_at)
                        VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,'PENDING',?,0)
                        """)){
                    for(Member member:party){
                        lock.setString(1,member.player().toString());
                        lock.setString(2,transfer.toString());
                        if(lock.executeUpdate()!=1)throw new SQLException("RTP lock rejected");
                        record.setString(1,transfer.toString());
                        record.setString(2,pad.toString());
                        record.setString(3,member.player().toString());
                        record.setString(4,member.originWorld().toString());
                        record.setDouble(5,member.fromX());
                        record.setDouble(6,member.fromY());
                        record.setDouble(7,member.fromZ());
                        record.setFloat(8,member.fromYaw());
                        record.setFloat(9,member.fromPitch());
                        record.setString(10,member.destinationWorld().toString());
                        record.setDouble(11,member.toX());
                        record.setDouble(12,member.toY());
                        record.setDouble(13,member.toZ());
                        record.setLong(14,now);
                        if(record.executeUpdate()!=1)throw new SQLException("RTP journal rejected");
                    }
                }
                c.commit();
                return null;
            }catch(SQLException|RuntimeException failure){
                try{c.rollback();}
                catch(SQLException rollback){failure.addSuppressed(rollback);}
                throw failure;
            }finally{
                c.setAutoCommit(previous);
            }
        });
    }
    /**
     * Finish only after every teleport succeeded OR after every moved player
     * was conclusively rolled back. Never call on an uncertain outcome.
     */
    public CompletableFuture<Boolean> finish(UUID transfer,boolean completed){
        Objects.requireNonNull(transfer);
        return database.query(c->{
            boolean previous=c.getAutoCommit();
            c.setAutoCommit(false);
            try{
                int updated;
                try(PreparedStatement p=c.prepareStatement("""
                        UPDATE core_rtp_transfers SET status=?,finished_at=?
                        WHERE transfer_id=? AND status='PENDING'
                        """)){
                    p.setString(1,completed?"COMPLETED":"CANCELLED");
                    p.setLong(2,System.currentTimeMillis());
                    p.setString(3,transfer.toString());
                    updated=p.executeUpdate();
                }
                if(updated==0){c.rollback();return false;}
                try(PreparedStatement p=c.prepareStatement("""
                        DELETE FROM core_rtp_transfer_locks WHERE transfer_id=?
                        """)){
                    p.setString(1,transfer.toString());
                    if(p.executeUpdate()!=updated)
                        throw new SQLException("Incomplete RTP lock release");
                }
                c.commit();return true;
            }catch(SQLException|RuntimeException failure){
                try{c.rollback();}
                catch(SQLException rollback){failure.addSuppressed(rollback);}
                throw failure;
            }finally{c.setAutoCommit(previous);}
        });
    }
    /** Recovery is manual by design: never infer a successful rollback from SQL. */
    public CompletableFuture<List<Pending>> unresolved(int max){
        if(max<1||max>200)return CompletableFuture.failedFuture(
                new IllegalArgumentException("Invalid limit"));
        return database.query(c->{
            List<Pending> list=new ArrayList<>();
            try(PreparedStatement p=c.prepareStatement("""
                    SELECT transfer_id,pad_id,player_uuid,origin_world,
                           origin_x,origin_y,origin_z,destination_world,
                           destination_x,destination_y,destination_z,started_at
                    FROM core_rtp_transfers WHERE status='PENDING'
                    ORDER BY started_at LIMIT ?
                    """)){
                p.setInt(1,max);
                try(ResultSet rs=p.executeQuery()){
                    while(rs.next())list.add(new Pending(
                            UUID.fromString(rs.getString(1)),UUID.fromString(rs.getString(2)),
                            UUID.fromString(rs.getString(3)),UUID.fromString(rs.getString(4)),
                            rs.getDouble(5),rs.getDouble(6),rs.getDouble(7),
                            UUID.fromString(rs.getString(8)),
                            rs.getDouble(9),rs.getDouble(10),rs.getDouble(11),rs.getLong(12)));
                }
            }
            return List.copyOf(list);
        });
    }
}
