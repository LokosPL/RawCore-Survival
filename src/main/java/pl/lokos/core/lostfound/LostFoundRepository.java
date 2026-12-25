package pl.lokos.core.lostfound;

import pl.lokos.core.database.DatabaseExecutor;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** World entity UUID is the permanent receipt, even after its payload leaves the public chest.
 * A crash can restore an old world entity; pickup guards consult this tombstone before releasing it.
 * Public withdrawal and the existing /odbierz entitlement are committed together. */
public final class LostFoundRepository {
    public record Entry(UUID id,byte[] payload,String label,int amount) {
        public Entry{payload=payload.clone();}public byte[] payload(){return payload.clone();}
    }
    /** Immutable snapshot taken on the Paper thread; JDBC never touches live entities. */
    public record Candidate(UUID id,byte[] payload,String label,int amount,long now,
                            String mergeKey,int stackLimit) {
        public Candidate(UUID id,byte[] payload,String label,int amount,long now){
            this(id,payload,label,amount,now,"",99);
        }
        public Candidate {
            Objects.requireNonNull(id);
            payload=Objects.requireNonNull(payload).clone();
            mergeKey=mergeKey==null?"":mergeKey;
            if(payload.length<1||payload.length>49152||amount<1||amount>99
                    ||label==null||label.length()>160
                    ||(!mergeKey.isEmpty()&&!mergeKey.matches("[0-9a-f]{64}"))
                    ||stackLimit<1||stackLimit>99||amount>stackLimit)
                throw new IllegalArgumentException("Niepoprawny depozyt.");
        }
        @Override public byte[] payload(){return payload.clone();}
    }
    private static final class Pool {
        final UUID id;final int before;final int limit;final boolean created;
        int count;
        Pool(UUID id,int count,int limit,boolean created){
            this.id=id;this.count=count;before=count;this.limit=limit;this.created=created;
        }
    }
    private record Insert(Candidate item,boolean active){}
    public record Reserved(UUID id,UUID owner,String label,int amount,long time){}
    /** Limit both serialization work on Paper and SQL write contention. */
    public static final int CAPTURE_BATCH_LIMIT=32;
    public record Site(UUID id,UUID world,int x,int y,int z){}
    public record Stats(long stacks,long items){}
    // core_pass_deliveries.track is VARCHAR(8) in both V49 schemas. A longer
    // literal silently worked in SQLite but fails on strict MySQL/MariaDB.
    public static final String DELIVERY_TRACK="LOST";
    private final DatabaseExecutor db;
    public LostFoundRepository(DatabaseExecutor db){this.db=Objects.requireNonNull(db);}
    @FunctionalInterface interface Work<T>{T run(Connection c)throws SQLException;}
    private <T>T transaction(Connection c,Work<T> work)throws SQLException{
        boolean auto=c.getAutoCommit();c.setAutoCommit(false);
        try{T result=work.run(c);c.commit();return result;}
        catch(SQLException|RuntimeException e){c.rollback();throw e;}finally{c.setAutoCommit(auto);}
    }
    private String lock(){return db.dialect().sqlite()?"":" FOR UPDATE";}
    public CompletableFuture<Void> ready(){return db.query(c->{
        try(var p=c.prepareStatement("SELECT entity_uuid FROM core_lost_found_items WHERE 1=0")){p.executeQuery().close();}
        try(var p=c.prepareStatement("SELECT site_id FROM core_lost_found_sites WHERE 1=0")){p.executeQuery().close();}
        return null;
    });}
    /** CAPTURED is already authoritative. Caller freezes the entity until SQL ACK.
     * Historical singular callers reuse the same atomic batch code path. */
    public CompletableFuture<Boolean> capture(UUID entity,byte[] payload,String label,int amount,long now,int maximum){
        Candidate item=new Candidate(entity,payload,label,amount,now);
        return captureBatch(List.of(item),maximum).thenApply(rows->rows.get(entity));
    }
    /**
     * One capacity lock and one transaction for up to 32 drops, instead of up
     * to 128 simultaneous single-item transactions every second.
     * A row that was captured previously is always acknowledged, including
     * after pickup, so restored world entities can never produce a second payout.
     * If any insert fails, the entire batch rolls back and the caller keeps
     * all corresponding world items frozen until a durable retry.
     */
    public CompletableFuture<Map<UUID,Boolean>> captureBatch(Collection<Candidate> candidates,int maximum){
        Objects.requireNonNull(candidates);
        List<Candidate> batch=List.copyOf(candidates);
        if(maximum<1||batch.size()>CAPTURE_BATCH_LIMIT)
            throw new IllegalArgumentException("Niepoprawny limit depozytu lub paczki SQL.");
        if(batch.isEmpty())return CompletableFuture.completedFuture(Map.of());
        Set<UUID> ids=new HashSet<>();
        for(Candidate item:batch)
            if(!ids.add(item.id()))throw new IllegalArgumentException("Powtórzony UUID w paczce depozytu.");
        return db.query("lost-found:capture-batch",c->transaction(c,sql->{
            lockCapacity(sql);
            Set<UUID> existing=new HashSet<>();
            String placeholders=String.join(",",Collections.nCopies(batch.size(),"?"));
            try(var p=sql.prepareStatement("SELECT entity_uuid FROM core_lost_found_items WHERE entity_uuid IN ("+placeholders+")")){
                int n=1;for(Candidate item:batch)p.setString(n++,item.id().toString());
                try(var r=p.executeQuery()){
                    while(r.next())existing.add(UUID.fromString(r.getString(1)));
                }
            }
            int available;
            try(var p=sql.prepareStatement(
                    "SELECT COUNT(*) FROM core_lost_found_items WHERE item_state IN (0,3)");
                var r=p.executeQuery()){
                r.next();available=(int)Math.max(0L,(long)maximum-r.getLong(1));
            }
            Map<String,List<Pool>> pools=new HashMap<>();
            List<String> keys=batch.stream().map(Candidate::mergeKey)
                    .filter(k->!k.isEmpty()).distinct().toList();
            if(!keys.isEmpty()){
                try(var p=sql.prepareStatement(
                        "SELECT entity_uuid,merge_key,item_amount,stack_limit "+
                        "FROM core_lost_found_items WHERE item_state=0 AND merge_key IN ("+
                        String.join(",",Collections.nCopies(keys.size(),"?"))+")"+lock())){
                    for(int i=0;i<keys.size();i++)p.setString(i+1,keys.get(i));
                    try(var r=p.executeQuery()){
                        while(r.next()){
                            pools.computeIfAbsent(r.getString(2),ignored->new ArrayList<>()).add(
                                    new Pool(UUID.fromString(r.getString(1)),r.getInt(3),r.getInt(4),false));
                        }
                    }
                }
            }
            var results=new HashMap<UUID,Boolean>();
            var inserted=new ArrayList<Insert>();
            for(Candidate item:batch){
                if(existing.contains(item.id())){results.put(item.id(),true);continue;}
                List<Pool> same=item.mergeKey().isEmpty()?List.of()
                        :pools.computeIfAbsent(item.mergeKey(),ignored->new ArrayList<>());
                int room=0;
                for(Pool pool:same)if(pool.limit==item.stackLimit())
                    room+=Math.max(0,pool.limit-pool.count);
                if(room<item.amount()&&available==0){
                    results.put(item.id(),false);continue;
                }
                int remaining=item.amount();
                for(Pool pool:same){
                    if(pool.limit!=item.stackLimit())continue;
                    int count=Math.min(remaining,Math.max(0,pool.limit-pool.count));
                    pool.count+=count;remaining-=count;
                    if(remaining==0)break;
                }
                if(remaining>0){
                    available--;
                    var added=new Pool(item.id(),remaining,item.stackLimit(),true);
                    if(!item.mergeKey().isEmpty())same.add(added);
                    inserted.add(new Insert(item,true));
                }else inserted.add(new Insert(item,false));
                results.put(item.id(),true);
            }
            // One capacity lock holds until COMMIT. Original entity UUIDs never
            // disappear, including those merged entirely into another stack.
            for(List<Pool> list:pools.values())for(Pool pool:list){
                if(pool.created||pool.count==pool.before)continue;
                try(var p=sql.prepareStatement("UPDATE core_lost_found_items SET item_amount=? "+
                        "WHERE entity_uuid=? AND item_state=0 AND item_amount=?")){
                    p.setInt(1,pool.count);p.setString(2,pool.id.toString());
                    p.setInt(3,pool.before);
                    if(p.executeUpdate()!=1)throw new SQLException("Równoczesna zmiana stosu depozytu.");
                }
            }
            try(var p=sql.prepareStatement(
                    "INSERT INTO core_lost_found_items(entity_uuid,item_payload,item_label,item_amount,item_state,created_at,merge_key,stack_limit) "+
                    "VALUES(?,?,?,?,?,?,?,?)")){
                for(Insert entry:inserted){
                    Candidate item=entry.item();
                    int count=item.amount();
                    if(entry.active()&&!item.mergeKey().isEmpty()){
                        for(Pool pool:pools.get(item.mergeKey()))
                            if(pool.created&&pool.id.equals(item.id())){count=pool.count;break;}
                    }
                    p.setString(1,item.id().toString());
                    p.setBytes(2,entry.active()?item.payload():null);
                    p.setString(3,item.label());
                    p.setInt(4,count);
                    p.setInt(5,entry.active()?0:2);
                    p.setLong(6,item.now());
                    p.setString(7,entry.active()&&!item.mergeKey().isEmpty()?item.mergeKey():null);
                    p.setInt(8,item.stackLimit());
                    p.addBatch();
                }
                if(!inserted.isEmpty())checkBatchResults(p.executeBatch(),inserted.size());
            }
            return Map.copyOf(results);
        }));
    }
    private void lockCapacity(Connection sql)throws SQLException{
        try(var p=sql.prepareStatement(
                "UPDATE core_lost_found_capacity SET revision=revision+1 WHERE singleton_key=1")){
            if(p.executeUpdate()==1)return;
        }
        // The single lock row is gone (an edition reset empties this table): put it back and lock again.
        restoreCapacityRow(sql);
        try(var p=sql.prepareStatement(
                "UPDATE core_lost_found_capacity SET revision=revision+1 WHERE singleton_key=1")){
            if(p.executeUpdate()!=1)throw new SQLException("Brak blokady pojemności depozytu.");
        }
    }
    private static void restoreCapacityRow(Connection sql)throws SQLException{
        try(var p=sql.prepareStatement("SELECT 1 FROM core_lost_found_capacity WHERE singleton_key=1");
            var r=p.executeQuery()){
            if(r.next())return;
        }
        try(var p=sql.prepareStatement("INSERT INTO core_lost_found_capacity(singleton_key,revision) VALUES(1,0)")){
            p.executeUpdate();
        }catch(SQLException raced){
            // Another writer inserted it first; the following UPDATE finds the row.
        }
    }
    private static void checkBatchResults(int[] results,int expected)throws SQLException{
        if(results.length!=expected)throw new SQLException("Niepełna paczka zapisu depozytu.");
        for(int changed:results)
            if(changed==0||changed==Statement.EXECUTE_FAILED)
                throw new SQLException("Nie zapisano wszystkich pozycji depozytu.");
    }

    /** No limit/age predicate: even a much older entity restored from a world backup is spent. */
    public CompletableFuture<Set<UUID>> captured(Collection<UUID> entities){
        var ids=List.copyOf(entities);if(ids.isEmpty())return CompletableFuture.completedFuture(Set.of());
        if(ids.size()>128)throw new IllegalArgumentException("Za duża paczka identyfikatorów.");
        return db.background("lost-found:world-recovery",c->{var found=new HashSet<UUID>();
            try(var p=c.prepareStatement("SELECT entity_uuid FROM core_lost_found_items WHERE entity_uuid IN ("+String.join(",",Collections.nCopies(ids.size(),"?"))+")")){
                for(int i=0;i<ids.size();i++)p.setString(i+1,ids.get(i).toString());
                try(var r=p.executeQuery()){while(r.next())found.add(UUID.fromString(r.getString(1)));}
            }return Set.copyOf(found);
        });
    }
    /** Bounded runtime upgrade of pre-V129 payloads; item codecs remain on Paper's thread. */
    public CompletableFuture<List<Entry>> legacyStacks(){
        return db.background("lost-found:legacy-stacks",c->{
            var rows=new ArrayList<Entry>();
            try(var p=c.prepareStatement("SELECT entity_uuid,item_payload,item_label,item_amount "+
                    "FROM core_lost_found_items WHERE item_state=0 AND merge_key IS NULL "+
                    "ORDER BY created_at,entity_uuid LIMIT 32");var r=p.executeQuery()){
                while(r.next())rows.add(new Entry(UUID.fromString(r.getString(1)),r.getBytes(2),r.getString(3),r.getInt(4)));
            }
            return List.copyOf(rows);
        });
    }
    /** Compare the exact snapshot under lock. Concurrent takes never get resurrected. */
    public CompletableFuture<Void> indexLegacyStacks(List<Candidate> candidates){
        List<Candidate> batch=List.copyOf(candidates);
        if(batch.size()>CAPTURE_BATCH_LIMIT)throw new IllegalArgumentException("Za duża paczka indeksowania.");
        return db.query("lost-found:index-legacy",c->transaction(c,sql->{
            lockCapacity(sql);
            for(Candidate item:batch){
                try(var p=sql.prepareStatement("SELECT item_payload,item_amount FROM core_lost_found_items "+
                        "WHERE entity_uuid=? AND item_state=0 AND merge_key IS NULL"+lock())){
                    p.setString(1,item.id().toString());
                    try(var r=p.executeQuery()){
                        if(!r.next()||r.getInt(2)!=item.amount()||!Arrays.equals(r.getBytes(1),item.payload()))continue;
                    }
                }
                int remaining=item.amount();
                if(!item.mergeKey().isEmpty()){
                    var targets=new ArrayList<Entry>();
                    try(var p=sql.prepareStatement("SELECT entity_uuid,item_payload,item_label,item_amount "+
                            "FROM core_lost_found_items WHERE item_state=0 AND merge_key=? AND stack_limit=? "+
                            "AND item_amount<stack_limit AND entity_uuid<>? ORDER BY created_at,entity_uuid LIMIT 32"+lock())){
                        p.setString(1,item.mergeKey());p.setInt(2,item.stackLimit());p.setString(3,item.id().toString());
                        try(var r=p.executeQuery()){
                            while(r.next())targets.add(new Entry(UUID.fromString(r.getString(1)),r.getBytes(2),r.getString(3),r.getInt(4)));
                        }
                    }
                    for(Entry target:targets){
                        int add=Math.min(remaining,item.stackLimit()-target.amount());
                        if(add==0)continue;
                        try(var p=sql.prepareStatement("UPDATE core_lost_found_items SET item_amount=item_amount+? "+
                                "WHERE entity_uuid=? AND item_state=0 AND item_amount=?")){
                            p.setInt(1,add);p.setString(2,target.id().toString());p.setInt(3,target.amount());
                            if(p.executeUpdate()!=1)throw new SQLException("Równoczesna zmiana starego stosu.");
                        }
                        remaining-=add;if(remaining==0)break;
                    }
                }
                try(var p=sql.prepareStatement("UPDATE core_lost_found_items SET merge_key=?,stack_limit=?,item_amount=?,"+
                        "item_state=?,item_payload=CASE WHEN ?=0 THEN NULL ELSE item_payload END "+
                        "WHERE entity_uuid=? AND item_state=0 AND merge_key IS NULL")){
                    p.setString(1,item.mergeKey());p.setInt(2,item.stackLimit());
                    p.setInt(3,remaining==0?item.amount():remaining);p.setInt(4,remaining==0?2:0);
                    p.setInt(5,remaining);p.setString(6,item.id().toString());
                    if(p.executeUpdate()!=1)throw new SQLException("Nie zindeksowano starego stosu.");
                }
            }
            return null;
        }));
    }
    public CompletableFuture<List<Entry>> page(int page){
        int bounded=Math.max(0,Math.min(2222,page));
        return db.background("lost-found:page",c->{var rows=new ArrayList<Entry>();
            try(var p=c.prepareStatement("SELECT entity_uuid,item_payload,item_label,item_amount FROM core_lost_found_items WHERE item_state=0 ORDER BY created_at,entity_uuid LIMIT 46 OFFSET ?")){
                p.setInt(1,bounded*45);try(var r=p.executeQuery()){while(r.next())rows.add(new Entry(UUID.fromString(r.getString(1)),r.getBytes(2),r.getString(3),r.getInt(4)));}
            }return List.copyOf(rows);
        });
    }
    /**
     * Public stacks older than {@code cutoff} leave the chest for good (at most {@code limit} per call).
     * Pending deposits (state 3) and claim receipts (state 1) are never touched.
     */
    public CompletableFuture<Integer> expire(long cutoff,int limit){return db.background("lost-found:expire",c->transaction(c,sql->{
        lockCapacity(sql);
        List<String> ids=new ArrayList<>();
        try(var p=sql.prepareStatement("SELECT entity_uuid FROM core_lost_found_items WHERE item_state=0 AND created_at<? ORDER BY created_at LIMIT ?")){
            p.setLong(1,cutoff);p.setInt(2,limit);
            try(var r=p.executeQuery()){while(r.next())ids.add(r.getString(1));}
        }
        int removed=0;
        try(var p=sql.prepareStatement("DELETE FROM core_lost_found_items WHERE entity_uuid=? AND item_state=0 AND created_at<?")){
            for(String id:ids){p.setString(1,id);p.setLong(2,cutoff);removed+=p.executeUpdate();}
        }
        return removed;
    }));}
    public CompletableFuture<Stats> stats(){return db.background("lost-found:stats",c->{
        try(var s=c.createStatement();var r=s.executeQuery("SELECT COUNT(*),COALESCE(SUM(item_amount),0) FROM core_lost_found_items WHERE item_state=0")){
            r.next();return new Stats(r.getLong(1),r.getLong(2));}
    });}
    /** Legacy single-stack method retained for existing receipts and tests. */
    public CompletableFuture<UUID> take(UUID entity,UUID player,long now){
        return take(entity,player,now,-1,-1,null);
    }
    /** Whole stack or right-click half. Payload is serialized on the Paper thread,
     * amount/count and ownership are checked again under a row lock.
     */
    public CompletableFuture<UUID> take(UUID entity,UUID player,long now,
                                         int expectedCount,int countToTake,byte[] issuedPayload){
        return take(entity,player,null,now,expectedCount,countToTake,issuedPayload);
    }
    /** @param name whose ranking of finds grows with it; null when nobody's does */
    public CompletableFuture<UUID> take(UUID entity,UUID player,String name,long now,
                                         int expectedCount,int countToTake,byte[] issuedPayload){
        Objects.requireNonNull(entity);Objects.requireNonNull(player);
        if(expectedCount==0||expectedCount>99||countToTake>99
                ||countToTake>0&&issuedPayload==null)
            throw new IllegalArgumentException("Niepoprawny rozmiar stosu.");
        if(issuedPayload!=null&&(issuedPayload.length<1||issuedPayload.length>49152))
            throw new IllegalArgumentException("Niepoprawne bajty przedmiotu.");
        final byte[] snapshot=issuedPayload==null?null:issuedPayload.clone();
        return db.query("lost-found:withdraw",c->transaction(c,sql->{
            // Acquire SQLite's write reservation before reading. MySQL row
            // locks protect each pooled stack from concurrent clicks/merges.
            if(db.dialect().sqlite())lockCapacity(sql);
            int stored,donated;String label;byte[] payload;String claimed;int state;
            try(var p=sql.prepareStatement(
                    "SELECT item_state,claimed_by,item_payload,item_label,item_amount,donated_amount FROM core_lost_found_items "+
                    "WHERE entity_uuid=?"+lock())){
                p.setString(1,entity.toString());
                try(var r=p.executeQuery()){
                    if(!r.next())return null;
                    state=r.getInt(1);claimed=r.getString(2);payload=r.getBytes(3);
                    label=r.getString(4);stored=r.getInt(5);donated=r.getInt(6);
                }
            }
            UUID oldDelivery=UUID.nameUUIDFromBytes(
                    ("lost-found:"+entity).getBytes(StandardCharsets.UTF_8));
            if(state!=0)return state==1&&player.toString().equals(claimed)?oldDelivery:null;
            if(expectedCount>0&&expectedCount!=stored)return null; // stale GUI: retry refresh
            if(stored<1)return null;
            int amount=countToTake<1?stored:countToTake;
            if(amount<1||amount>stored)return null;
            UUID delivery=amount==stored?oldDelivery:UUID.randomUUID();
            int affected;
            if(amount==stored){
                try(var p=sql.prepareStatement("UPDATE core_lost_found_items "+
                        "SET item_state=1,claimed_by=?,claimed_at=?,item_payload=NULL "+
                        "WHERE entity_uuid=? AND item_state=0 AND item_amount=?")){
                    p.setString(1,player.toString());p.setLong(2,now);
                    p.setString(3,entity.toString());p.setInt(4,stored);
                    affected=p.executeUpdate();
                }
            }else{
                try(var p=sql.prepareStatement("UPDATE core_lost_found_items SET item_amount=item_amount-?,donated_amount=? "+
                        "WHERE entity_uuid=? AND item_state=0 AND item_amount=?")){
                    p.setInt(1,amount);p.setInt(2,Math.max(0,donated-amount));p.setString(3,entity.toString());p.setInt(4,stored);
                    affected=p.executeUpdate();
                }
            }
            if(affected!=1)return null;
            try(var p=sql.prepareStatement(
                    "INSERT INTO core_pass_deliveries(delivery_id,season_id,player_uuid,level_number,track,item_payload,item_label,created_at) "+
                    "VALUES(?,'lost-found',?,0,'LOST',?,?,?)")){
                p.setString(1,delivery.toString());p.setString(2,player.toString());
                p.setBytes(3,snapshot==null?payload:snapshot);
                p.setString(4,label);p.setLong(5,now);p.executeUpdate();
            }
            if(name!=null)pl.lokos.core.rankings.TrashFinds.add(sql,db.dialect().sqlite(),player,name,pl.lokos.core.rankings.TrashFinds.found(amount,donated),now);
            return delivery;
        }));
    }
    /** Phase 1: durable but invisible escrow. Do not remove the player's item
     * until this transaction commits. Pending deposits are manually auditable.
     */
    public CompletableFuture<UUID> reserveDeposit(UUID owner,UUID depositId,
                 byte[] payload,String label,int amount,long now,
                 String mergeKey,int stackLimit,int maximum){
        Candidate snapshot=new Candidate(depositId,payload,label,amount,now,mergeKey,stackLimit);
        if(maximum<1)throw new IllegalArgumentException("Niepoprawna pojemność.");
        Objects.requireNonNull(owner);
        return db.query("lost-found:reserve-deposit",c->transaction(c,sql->{
            lockCapacity(sql);
            long occupied;
            try(var p=sql.prepareStatement("SELECT COUNT(*) FROM core_lost_found_items WHERE item_state IN (0,3)");
                var r=p.executeQuery()){r.next();occupied=r.getLong(1);}
            if(occupied>=maximum)
                throw new IllegalArgumentException("Skrzynia jest pełna — brak wolnych stosów.");
            try(var p=sql.prepareStatement(
                    "INSERT INTO core_lost_found_items(entity_uuid,item_payload,item_label,item_amount,item_state,created_at,claimed_by,merge_key,stack_limit) "+
                    "VALUES(?,?,?,?,3,?,?,?,?)")){
                p.setString(1,snapshot.id().toString());p.setBytes(2,snapshot.payload());
                p.setString(3,snapshot.label());p.setInt(4,snapshot.amount());
                p.setLong(5,snapshot.now());p.setString(6,owner.toString());
                p.setString(7,snapshot.mergeKey().isEmpty()?null:snapshot.mergeKey());
                p.setInt(8,snapshot.stackLimit());p.executeUpdate();
            }
            return depositId;
        }));
    }

    /** May only be called before mutating player inventory. */
    public CompletableFuture<Boolean> cancelDeposit(UUID owner,UUID depositId){
        return db.query("lost-found:cancel-deposit",c->{
            try(var p=c.prepareStatement(
                    "DELETE FROM core_lost_found_items "+
                    "WHERE entity_uuid=? AND claimed_by=? AND item_state=3")){
                p.setString(1,depositId.toString());p.setString(2,owner.toString());
                return p.executeUpdate()==1;
            }
        });
    }

    /** Phase 2 after removing the item and saving player.dat:
     * SQL makes the stack public, merging only ordinary identical items.
     * Pending state=3 remains permanently recoverable on error/crash.
     */
    public CompletableFuture<Boolean> publishDeposit(UUID owner,UUID depositId){
        return db.query("lost-found:publish-deposit",c->transaction(c,sql->{
            lockCapacity(sql);
            int amount,stackLimit;String fingerprint;
            try(var p=sql.prepareStatement(
                    "SELECT item_amount,merge_key,stack_limit FROM core_lost_found_items "+
                    "WHERE entity_uuid=? AND claimed_by=? AND item_state=3"+lock())){
                p.setString(1,depositId.toString());p.setString(2,owner.toString());
                try(var r=p.executeQuery()){
                    if(!r.next())return false;
                    amount=r.getInt(1);fingerprint=r.getString(2);stackLimit=r.getInt(3);
                }
            }
            int remaining=amount;
            if(fingerprint!=null&&!fingerprint.isBlank()){
                try(var p=sql.prepareStatement(
                        "SELECT entity_uuid,item_amount FROM core_lost_found_items "+
                        "WHERE item_state=0 AND merge_key=? AND stack_limit=? ORDER BY created_at,entity_uuid"+lock())){
                    p.setString(1,fingerprint);p.setInt(2,stackLimit);
                    try(var r=p.executeQuery()){
                        while(r.next()&&remaining>0){
                            int old=r.getInt(2),add=Math.min(remaining,Math.max(0,stackLimit-old));
                            if(add==0)continue;
                            try(var u=sql.prepareStatement(
                                    "UPDATE core_lost_found_items SET item_amount=?,donated_amount=donated_amount+? "+
                                    "WHERE entity_uuid=? AND item_state=0 AND item_amount=?")){
                                u.setInt(1,old+add);u.setInt(2,add);u.setString(3,r.getString(1));u.setInt(4,old);
                                if(u.executeUpdate()!=1)throw new SQLException("Nie scalono stosu.");
                            }
                            remaining-=add;
                        }
                    }
                }
            }
            int state=remaining==0?2:0;
            try(var p=sql.prepareStatement(
                    "UPDATE core_lost_found_items SET item_state=?,item_amount=?,donated_amount=?, "+
                    "item_payload=CASE WHEN ?=2 THEN NULL ELSE item_payload END, "+
                    "claimed_by=NULL,claimed_at=? WHERE entity_uuid=? AND claimed_by=? AND item_state=3")){
                p.setInt(1,state);p.setInt(2,remaining==0?amount:remaining);p.setInt(3,remaining);
                p.setInt(4,state);p.setLong(5,System.currentTimeMillis());
                p.setString(6,depositId.toString());p.setString(7,owner.toString());
                if(p.executeUpdate()!=1)throw new SQLException("Nie zatwierdzono depozytu.");
            }
            return true;
        }));
    }

    /** A death is one logical deposit; its slots have deterministic child UUIDs. */
    public record DeathSlot(int slot,byte[] payload,String label,int amount){
        public DeathSlot{
            if(slot<0||slot>53||payload==null||payload.length<1||payload.length>49152
                    ||label==null||label.isBlank()||label.length()>160||amount<1||amount>99)
                throw new IllegalArgumentException("Invalid death escrow slot");
            payload=payload.clone();
        }
        public byte[] payload(){return payload.clone();}
        public UUID itemId(UUID death){
            return UUID.nameUUIDFromBytes(("death-lostfound:"+death+":"+slot)
                    .getBytes(StandardCharsets.UTF_8));
        }
    }
    public enum DeathTransfer {COMMITTED,ALREADY,FULL,LOCKED}
    /**
     * A single JDBC transaction covers ALL per-slot reserveDeposit -> publishDeposit
     * operations and the exclusive ESCROWED -> LOST_FOUND custody transition.
     * The logical depositId is the exact death UUID. A crash before COMMIT changes
     * nothing; a crash after COMMIT cannot create a second set of items.
     * READ_ONLY deaths (whose items already dropped) can never be transferred.
     */
    public CompletableFuture<DeathTransfer> transferExpiredDeath(
            UUID death,UUID owner,byte[] inventory,List<DeathSlot> slots,
            long occurredAt,long now,int maximum){
        Objects.requireNonNull(death);Objects.requireNonNull(owner);
        Objects.requireNonNull(inventory);Objects.requireNonNull(slots);
        byte[] sealed=inventory.clone();
        List<DeathSlot> items=List.copyOf(slots);
        if(items.isEmpty()||items.size()>54||maximum<1||now<occurredAt
                ||now-occurredAt<180_000L)
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid death transfer"));
        Set<Integer> positions=new HashSet<>();
        for(DeathSlot item:items)if(!positions.add(item.slot()))
            return CompletableFuture.failedFuture(new IllegalArgumentException("Duplicate death slot"));
        return db.query("lost-found:death-escrow-transfer",c->transaction(c,sql->{
            lockCapacity(sql); // serializes with all ordinary LostFound captures/takes
            try(var done=sql.prepareStatement(
                    "SELECT death_id FROM core_death_lost_found_transfers WHERE death_id=?"+lock())){
                done.setString(1,death.toString());
                try(var rows=done.executeQuery()){if(rows.next())return DeathTransfer.ALREADY;}
            }
            // Never expose a historical ESCROWED snapshot to a public chest.
            // The exact LIVE death event had to mark this death eligible.
            try(var permitted=sql.prepareStatement(
                    "SELECT death_id FROM core_death_lost_found_eligible "+
                    "WHERE death_id=? AND owner_uuid=? AND occurred_at=?"+lock())){
                permitted.setString(1,death.toString());
                permitted.setString(2,owner.toString());
                permitted.setLong(3,occurredAt);
                try(var row=permitted.executeQuery()){
                    if(!row.next())return DeathTransfer.LOCKED;
                }
            }
            byte[] stored;String state;boolean keep;long actualTime;
            try(var row=sql.prepareStatement(
                    "SELECT inventory_bytes,restore_state,keep_inventory,occurred_at "+
                    "FROM core_death_records WHERE death_id=? AND player_uuid=?"+lock())){
                row.setString(1,death.toString());row.setString(2,owner.toString());
                try(var result=row.executeQuery()){
                    if(!result.next())return DeathTransfer.LOCKED;
                    stored=result.getBytes(1);state=result.getString(2);
                    keep=result.getBoolean(3);actualTime=result.getLong(4);
                }
            }
            if(!"ESCROWED".equals(state)||keep||actualTime!=occurredAt
                    ||!Arrays.equals(stored,sealed))return DeathTransfer.LOCKED;
            try(var check=sql.prepareStatement(
                    "SELECT death_id FROM core_death_restore_audit WHERE death_id=?"+lock())){
                check.setString(1,death.toString());
                try(var existing=check.executeQuery()){if(existing.next())return DeathTransfer.LOCKED;}
            }
            long count;
            try(var capacity=sql.prepareStatement(
                    "SELECT COUNT(*) FROM core_lost_found_items WHERE item_state IN (0,3)");
                var rows=capacity.executeQuery()){rows.next();count=rows.getLong(1);}
            if(count+items.size()>maximum)return DeathTransfer.FULL;
            // Each reserve is intentionally invisible until publish within THIS transaction.
            try(var reserve=sql.prepareStatement(
                    "INSERT INTO core_lost_found_items "+
                    "(entity_uuid,item_payload,item_label,item_amount,item_state,created_at,claimed_by,stack_limit) "+
                    "VALUES(?,?,?,?,3,?,?,?)");
                var publish=sql.prepareStatement(
                    "UPDATE core_lost_found_items SET item_state=0,claimed_by=NULL,claimed_at=? "+
                    "WHERE entity_uuid=? AND claimed_by=? AND item_state=3")){
                for(DeathSlot item:items){
                    reserve.setString(1,item.itemId(death).toString());reserve.setBytes(2,item.payload());
                    reserve.setString(3,item.label());reserve.setInt(4,item.amount());
                    reserve.setLong(5,now);reserve.setString(6,owner.toString());
                    reserve.setInt(7,Math.max(1,item.amount()));
                    if(reserve.executeUpdate()!=1)throw new SQLException("Death reserve failed");
                    publish.setLong(1,now);publish.setString(2,item.itemId(death).toString());
                    publish.setString(3,owner.toString());
                    if(publish.executeUpdate()!=1)throw new SQLException("Death publish failed");
                }
            }
            try(var update=sql.prepareStatement(
                    "UPDATE core_death_records SET restore_state='LOST_FOUND' "+
                    "WHERE death_id=? AND player_uuid=? AND restore_state='ESCROWED' "+
                    "AND keep_inventory=0 AND occurred_at=?")){
                update.setString(1,death.toString());update.setString(2,owner.toString());
                update.setLong(3,occurredAt);
                if(update.executeUpdate()!=1)throw new SQLException("Death custody moved during transfer");
            }
            try(var audit=sql.prepareStatement(
                    "INSERT INTO core_death_lost_found_transfers "+
                    "(death_id,deposit_id,owner_uuid,stack_count,transferred_at,status) "+
                    "VALUES(?,?,?,?,?,'PUBLISHED')")){
                audit.setString(1,death.toString());audit.setString(2,death.toString());
                audit.setString(3,owner.toString());audit.setInt(4,items.size());
                audit.setLong(5,now);
                if(audit.executeUpdate()!=1)throw new SQLException("Death transfer audit failed");
            }
            // Forensic audit of each published stack, in the SAME transaction.
            try(var slotAudit=sql.prepareStatement(
                    "INSERT INTO core_death_lost_found_slots "+
                    "(death_id,slot_index,entity_uuid,item_amount) VALUES(?,?,?,?)")){
                for(DeathSlot item:items){
                    slotAudit.setString(1,death.toString());slotAudit.setInt(2,item.slot());
                    slotAudit.setString(3,item.itemId(death).toString());
                    slotAudit.setInt(4,item.amount());
                    slotAudit.addBatch();
                }
                checkBatchResults(slotAudit.executeBatch(),items.size());
            }
            return DeathTransfer.COMMITTED;
        }));
    }

    /** Admin audit: escrow state=3 is NEVER automatically replayed or deleted. */
    public CompletableFuture<List<Reserved>> reservedDeposits(){
        return db.background("lost-found:deposit-audit",c->{
            var rows=new ArrayList<Reserved>();
            try(var p=c.prepareStatement(
                    "SELECT entity_uuid,claimed_by,item_label,item_amount,created_at "+
                    "FROM core_lost_found_items WHERE item_state=3 ORDER BY created_at LIMIT 25");
                var r=p.executeQuery()){
                while(r.next())rows.add(new Reserved(UUID.fromString(r.getString(1)),
                        UUID.fromString(r.getString(2)),r.getString(3),r.getInt(4),r.getLong(5)));
            }
            return List.copyOf(rows);
        });
    }

    public CompletableFuture<List<Site>> sites(){return db.background("lost-found:sites",c->{var rows=new ArrayList<Site>();
        try(var s=c.createStatement();var r=s.executeQuery("SELECT site_id,world_uuid,x,y,z FROM core_lost_found_sites")){
            while(r.next())rows.add(new Site(UUID.fromString(r.getString(1)),UUID.fromString(r.getString(2)),r.getInt(3),r.getInt(4),r.getInt(5)));}
        return List.copyOf(rows);
    });}
    public CompletableFuture<Void> place(Site site){return db.query(c->transaction(c,sql->{
        try(var p=sql.prepareStatement("UPDATE core_lost_found_capacity SET revision=revision+1 WHERE singleton_key=1")){
            if(p.executeUpdate()!=1)restoreCapacityRow(sql);
        }
        try(var s=sql.createStatement();var r=s.executeQuery("SELECT COUNT(*) FROM core_lost_found_sites")){r.next();if(r.getInt(1)>=16)throw new SQLException("Limit 16 skrzyń depozytu.");}
        try(var p=sql.prepareStatement("INSERT INTO core_lost_found_sites(site_id,world_uuid,x,y,z) VALUES(?,?,?,?,?)")){
            p.setString(1,site.id().toString());p.setString(2,site.world().toString());p.setInt(3,site.x());p.setInt(4,site.y());p.setInt(5,site.z());p.executeUpdate();}return null;
    }));}
    public CompletableFuture<Void> remove(UUID site){return db.query(c->{try(var p=c.prepareStatement("DELETE FROM core_lost_found_sites WHERE site_id=?")){p.setString(1,site.toString());p.executeUpdate();}return null;});}
}
