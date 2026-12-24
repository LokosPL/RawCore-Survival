package pl.lokos.core.journey;

import com.google.gson.Gson;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyState;
import pl.lokos.core.economy.IncomeBudget;
import pl.lokos.core.events.StateFile;

public final class ExpeditionRepository {
    private static final Gson JSON=new Gson();private final DatabaseExecutor db;
    public ExpeditionRepository(DatabaseExecutor db){this.db=db;}
    private String lock(){return db.dialect().sqlite()?"":" FOR UPDATE";}
    private String insert(){return db.dialect().sqlite()?"INSERT OR IGNORE":"INSERT IGNORE";}
    @FunctionalInterface private interface Work<T>{T run(Connection c)throws SQLException;}
    private <T>T tx(Connection c,Work<T> work)throws SQLException{
        boolean auto=c.getAutoCommit();c.setAutoCommit(false);try{T out=work.run(c);c.commit();return out;}catch(SQLException|RuntimeException e){c.rollback();throw e;}finally{c.setAutoCommit(auto);}
    }
    public CompletableFuture<Void> ready(){return db.query(c->{try(var s=c.createStatement();var r=s.executeQuery("SELECT session_id FROM core_journey_expeditions WHERE 1=0")){}return null;});}
    private Expedition read(ResultSet r)throws SQLException{return new Expedition(UUID.fromString(r.getString("session_id")),UUID.fromString(r.getString("player_uuid")),r.getString("last_name"),UUID.fromString(r.getString("world_uuid")),r.getDouble("camp_x"),r.getDouble("camp_y"),r.getDouble("camp_z"),List.of(JSON.fromJson(r.getString("route_json"),Expedition.Point[].class)),r.getInt("route_step"),r.getInt("kill_points"),r.getString("session_state"),r.getLong("started_at"),r.getLong("expires_at"),r.getBytes("reward_payload"),r.getLong("revision"));}
    private Expedition row(Connection c,UUID id,UUID player,String state)throws SQLException{
        try(var p=c.prepareStatement("SELECT * FROM core_journey_expeditions WHERE session_id=? AND player_uuid=?"+lock())){p.setString(1,id.toString());p.setString(2,player.toString());try(var r=p.executeQuery()){
            if(!r.next())throw new IllegalArgumentException("Brak wyprawy.");Expedition e=read(r);if(!e.state().equals(state))throw new IllegalArgumentException("Wyprawa jest rozliczona.");return e;
        }}
    }
    public CompletableFuture<Expedition> active(UUID player){return db.query(c->{try(var p=c.prepareStatement("SELECT * FROM core_journey_expeditions WHERE active_player=?")){
        p.setString(1,player.toString());try(var r=p.executeQuery()){return r.next()?read(r):null;}
    }});}
    public StateFile.SqlChangeHook<EconomyState> start(Expedition e){return (c,before,after)->{
        if(before.account(e.player()).moneyCents()-after.account(e.player()).moneyCents()!=Expedition.FEE||!e.state().equals("RUNNING")||e.step()!=0||e.kills()!=0||e.route().size()!=3||e.expires()-e.started()!=Expedition.DURATION)throw new IllegalArgumentException("Rezerwacja wyprawy.");
        try(var p=c.prepareStatement("SELECT player_uuid FROM core_survival_progress WHERE player_uuid=?"+lock())){
            p.setString(1,e.player().toString());try(var r=p.executeQuery()){if(!r.next())throw new IllegalArgumentException("Brak profilu.");}
        }
        try(var p=c.prepareStatement("SELECT COUNT(*) FROM core_journey_expeditions WHERE player_uuid=? AND day_key=?")){
            p.setString(1,e.player().toString());p.setString(2,SurvivalProgress.day(e.started()));try(var r=p.executeQuery()){r.next();if(r.getInt(1)>=Expedition.DAILY)throw new IllegalArgumentException("Limit trzech wypraw dziennie.");}
        }
        IncomeBudget.reserve(c,"expedition:"+e.id(),e.player(),Expedition.REWARD-Expedition.FEE,e.started());
        try(var p=c.prepareStatement("INSERT INTO core_journey_expeditions(session_id,player_uuid,active_player,last_name,day_key,world_uuid,camp_x,camp_y,camp_z,route_json,session_state,started_at,expires_at,reward_payload,budget_reserved) VALUES(?,?,?,?,?,?,?,?,?,?,'RUNNING',?,?,?,1)")){
            p.setString(1,e.id().toString());p.setString(2,e.player().toString());p.setString(3,e.player().toString());p.setString(4,e.name());p.setString(5,SurvivalProgress.day(e.started()));p.setString(6,e.world().toString());p.setDouble(7,e.campX());p.setDouble(8,e.campY());p.setDouble(9,e.campZ());p.setString(10,JSON.toJson(e.route()));p.setLong(11,e.started());p.setLong(12,e.expires());p.setBytes(13,e.reward());p.executeUpdate();
        }
    };}
    public CompletableFuture<Expedition> checkpoint(UUID id,UUID player,int expected,long now){return db.query(c->tx(c,sql->{
        Expedition e=row(sql,id,player,"RUNNING");if(!e.running(now)||e.step()!=expected||expected>=3)throw new IllegalArgumentException("Punkt wyprawy jest nieaktualny.");
        try(var p=sql.prepareStatement("UPDATE core_journey_expeditions SET route_step=route_step+1,revision=revision+1 WHERE session_id=?")){p.setString(1,id.toString());p.executeUpdate();}return row(sql,id,player,"RUNNING");
    }));}
    public CompletableFuture<Expedition> encounter(UUID id,UUID player,String source,int points,long now){
        if(source==null||source.length()>100||!source.matches("[A-Za-z0-9_:.-]+")||points<1||points>5)return CompletableFuture.failedFuture(new IllegalArgumentException("Spotkanie wyprawy."));
        return db.query(c->tx(c,sql->{Expedition e=row(sql,id,player,"RUNNING");if(!e.running(now))throw new IllegalArgumentException("Wyprawa wygasła.");if(e.kills()>=50)return e;
            try(var p=sql.prepareStatement(insert()+" INTO core_journey_expedition_encounters(session_id,source_id) VALUES(?,?)")){
                p.setString(1,id.toString());p.setString(2,source);if(p.executeUpdate()==0)return e;
            }
            try(var p=sql.prepareStatement("UPDATE core_journey_expeditions SET kill_points=?,revision=revision+1 WHERE session_id=?")){p.setInt(1,Math.min(50,e.kills()+points));p.setString(2,id.toString());p.executeUpdate();}return row(sql,id,player,"RUNNING");
        }));
    }
    public CompletableFuture<Void> extract(UUID id,UUID player,long now){return db.query(c->tx(c,sql->{
        Expedition e=row(sql,id,player,"RUNNING");if(!e.running(now)||!e.objectives())throw new IllegalArgumentException("Nie ukończono celów wyprawy.");
        try(var p=sql.prepareStatement("UPDATE core_journey_expeditions SET session_state='EXTRACTED',active_player=NULL,revision=revision+1 WHERE session_id=?")){p.setString(1,id.toString());p.executeUpdate();}
        new SurvivalProgressRepository(db).completedActivity(sql,player,e.name(),"expedition",1,now);return null;
    }));}
    public CompletableFuture<Void> failActive(UUID player,String reason){return db.query(c->tx(c,sql->{
        var ids=new ArrayList<String>();
        try(var p=sql.prepareStatement("SELECT session_id FROM core_journey_expeditions WHERE active_player=? AND session_state='RUNNING'"+lock())){
            p.setString(1,player.toString());try(var r=p.executeQuery()){while(r.next())ids.add(r.getString(1));}
        }
        try(var p=sql.prepareStatement("UPDATE core_journey_expeditions SET session_state='FAILED',active_player=NULL,revision=revision+1,audit_note=? WHERE active_player=? AND session_state='RUNNING'")){
            p.setString(1,reason);p.setString(2,player.toString());p.executeUpdate();
        }for(String id:ids)IncomeBudget.release(sql,"expedition:"+id);return null;
    }));}
    public CompletableFuture<Void> fail(UUID id,UUID player,String reason){return db.query(c->tx(c,sql->{
        try(var p=sql.prepareStatement("UPDATE core_journey_expeditions SET session_state='FAILED',active_player=NULL,revision=revision+1,audit_note=? WHERE session_id=? AND player_uuid=? AND session_state='RUNNING'")){
            p.setString(1,reason);p.setString(2,id.toString());p.setString(3,player.toString());if(p.executeUpdate()==1)IncomeBudget.release(sql,"expedition:"+id);
        }return null;
    }));}
    public CompletableFuture<List<Expedition>> due(long now){return db.query(c->tx(c,sql->{
        var expired=new ArrayList<String>();
        try(var p=sql.prepareStatement("SELECT session_id FROM core_journey_expeditions WHERE session_state='RUNNING' AND expires_at<=?"+lock())){
            p.setLong(1,now);try(var r=p.executeQuery()){while(r.next())expired.add(r.getString(1));}
        }
        try(var p=sql.prepareStatement("UPDATE core_journey_expeditions SET session_state='FAILED',active_player=NULL,revision=revision+1,audit_note='Upłynął czas' WHERE session_state='RUNNING' AND expires_at<=?")){p.setLong(1,now);p.executeUpdate();}
        for(String id:expired)IncomeBudget.release(sql,"expedition:"+id);
        var rows=new ArrayList<Expedition>();try(var p=sql.prepareStatement("SELECT * FROM core_journey_expeditions WHERE session_state='EXTRACTED' ORDER BY started_at LIMIT 50");var r=p.executeQuery()){while(r.next())rows.add(read(r));}return List.copyOf(rows);
    }));}
    public StateFile.SqlChangeHook<EconomyState> reward(UUID id,UUID player,long now){return (c,before,after)->{
        Expedition e=row(c,id,player,"EXTRACTED");if(after.account(player).moneyCents()-before.account(player).moneyCents()!=Expedition.REWARD)throw new IllegalArgumentException("Nagroda wyprawy.");
        boolean funded;
        try(var p=c.prepareStatement("SELECT budget_reserved FROM core_journey_expeditions WHERE session_id=?")){
            p.setString(1,id.toString());try(var r=p.executeQuery()){if(!r.next())throw new SQLException("Brak rezerwacji wyprawy.");funded=r.getInt(1)==1;}
        }
        IncomeBudget.consume(c,"expedition:"+id,player,Expedition.REWARD-Expedition.FEE,now,!funded);
        UUID delivery=UUID.nameUUIDFromBytes(("expedition:"+id).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try(var p=c.prepareStatement("INSERT INTO core_pass_deliveries(delivery_id,season_id,player_uuid,level_number,track,item_payload,created_at) VALUES(?,'journey',?,0,'JOURNEY',?,?)")){
            p.setString(1,delivery.toString());p.setString(2,player.toString());p.setBytes(3,e.reward());p.setLong(4,now);p.executeUpdate();
        }
        try(var p=c.prepareStatement("UPDATE core_journey_expeditions SET session_state='DONE',revision=revision+1 WHERE session_id=?")){p.setString(1,id.toString());p.executeUpdate();}
    };}
}
