package pl.lokos.core.journey;

import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyState;
import pl.lokos.core.events.StateFile;

public final class CaravanRepository {
    private final DatabaseExecutor db;private final SettlementRepository settlements;
    public CaravanRepository(DatabaseExecutor db){this.db=db;settlements=new SettlementRepository(db);}
    private pl.lokos.core.journey.events.SettlementEventRepository events(){return new pl.lokos.core.journey.events.SettlementEventRepository(db,pl.lokos.core.config.GeneralConfig.active().eventDevelopment());}
    private String lock(){return db.dialect().sqlite()?"":" FOR UPDATE";}
    @FunctionalInterface private interface Work<T>{T run(Connection c)throws SQLException;}
    private <T>T tx(Connection c,Work<T> work)throws SQLException{
        boolean auto=c.getAutoCommit();c.setAutoCommit(false);try{T out=work.run(c);c.commit();return out;}catch(SQLException|RuntimeException e){c.rollback();throw e;}finally{c.setAutoCommit(auto);}
    }
    private Caravan read(ResultSet r)throws SQLException{return new Caravan(UUID.fromString(r.getString("delivery_id")),UUID.fromString(r.getString("player_uuid")),r.getString("last_name"),r.getString("plot_id"),UUID.fromString(r.getString("world_uuid")),r.getDouble("home_x"),r.getDouble("home_y"),r.getDouble("home_z"),r.getDouble("target_x"),r.getDouble("target_y"),r.getDouble("target_z"),r.getString("run_state"),r.getLong("bounty_cents"),r.getLong("refund_cents"),r.getInt("channel_seconds"),r.getLong("started_at"),r.getLong("expires_at"));}
    private Caravan row(Connection c,UUID id,UUID player)throws SQLException{
        try(var p=c.prepareStatement("SELECT * FROM core_journey_caravans WHERE delivery_id=? AND player_uuid=?"+lock())){p.setString(1,id.toString());p.setString(2,player.toString());try(var r=p.executeQuery()){if(!r.next())throw new IllegalArgumentException("Brak dostawy.");return read(r);}}
    }
    public CompletableFuture<Void> ready(){return db.query(c->{try(var s=c.createStatement();var r=s.executeQuery("SELECT delivery_id FROM core_journey_caravans WHERE 1=0")){}return null;});}
    public CompletableFuture<Caravan> active(UUID player){return db.query(c->{try(var p=c.prepareStatement("SELECT * FROM core_journey_caravans WHERE active_player=?")){
        p.setString(1,player.toString());try(var r=p.executeQuery()){return r.next()?read(r):null;}
    }});}
    public CompletableFuture<Void> start(Caravan v){return start(v,null);}
    public CompletableFuture<Void> start(Caravan v,UUID eventProject){return db.query(c->tx(c,sql->{
        if(eventProject!=null){
            if(db.dialect().sqlite())try(var p=sql.prepareStatement("UPDATE core_journey_caravans SET audit_note=audit_note WHERE delivery_id=?")){p.setString(1,v.id().toString());p.executeUpdate();}
            events().reserveCaravan(sql,eventProject,v);
        }
        Settlement s=settlements.row(sql,v.plot(),true);
        if(s==null||s.level()<1||s.stock()<50||s.treasury()<s.bounty()||v.bounty()!=s.bounty()||v.channel()!=s.channel()||v.refund()!=v.bounty()*(s.focus().equals("WATCH")?75:50)/100||!v.state().equals("OUTBOUND")||v.expires()-v.started()!=Caravan.DURATION||Math.hypot(v.targetX()-v.homeX(),v.targetZ()-v.homeZ())<128)
            throw new IllegalArgumentException("Brak zapasów, skarbca lub właściwej trasy.");
        try(var p=sql.prepareStatement("SELECT COUNT(*) FROM core_journey_caravans WHERE plot_id=? AND day_key=?")){
            p.setString(1,s.plot());p.setString(2,SurvivalProgress.day(v.started()));try(var r=p.executeQuery()){r.next();if(r.getInt(1)>=s.dailyRuns())throw new IllegalArgumentException("Wykorzystano dzienny limit dostaw osady.");}
        }
        try(var p=sql.prepareStatement("UPDATE core_journey_settlements SET stock_units=stock_units-50,treasury_cents=treasury_cents-? WHERE plot_id=?")){p.setLong(1,v.bounty());p.setString(2,s.plot());p.executeUpdate();}
        try(var p=sql.prepareStatement("INSERT INTO core_journey_caravans(delivery_id,player_uuid,last_name,plot_id,active_player,active_plot,world_uuid,home_x,home_y,home_z,target_x,target_y,target_z,run_state,bounty_cents,refund_cents,channel_seconds,day_key,started_at,expires_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,'OUTBOUND',?,?,?,?,?,?)")){
            p.setString(1,v.id().toString());p.setString(2,v.player().toString());p.setString(3,v.name());p.setString(4,v.plot());p.setString(5,v.player().toString());p.setString(6,v.plot());p.setString(7,v.world().toString());p.setDouble(8,v.homeX());p.setDouble(9,v.homeY());p.setDouble(10,v.homeZ());p.setDouble(11,v.targetX());p.setDouble(12,v.targetY());p.setDouble(13,v.targetZ());p.setLong(14,v.bounty());p.setLong(15,v.refund());p.setInt(16,v.channel());p.setString(17,SurvivalProgress.day(v.started()));p.setLong(18,v.started());p.setLong(19,v.expires());p.executeUpdate();
        }return null;
    }));}
    public CompletableFuture<Caravan> advance(UUID id,UUID player,String expected,long now){return db.query(c->tx(c,sql->{
        Caravan v=row(sql,id,player);if(!v.running()||!v.state().equals(expected)||now>=v.expires())throw new IllegalArgumentException("Dostawa jest nieaktualna.");
        boolean finish=v.state().equals("RETURN");String target=finish?"ARRIVED":"RETURN";
        try(var p=sql.prepareStatement("UPDATE core_journey_caravans SET run_state=?"+(finish?",active_player=NULL,active_plot=NULL":"")+" WHERE delivery_id=?")){p.setString(1,target);p.setString(2,id.toString());p.executeUpdate();}
        return row(sql,id,player);
    }));}
    private void fail(Connection c,Caravan value,String reason)throws SQLException{
        // Lock the plot before the run, matching a new reservation's lock order.
        settlements.row(c,value.plot(),true);Caravan v=row(c,value.id(),value.player());if(!v.running())return;
        try(var p=c.prepareStatement("UPDATE core_journey_settlements SET treasury_cents=treasury_cents+? WHERE plot_id=?")){p.setLong(1,v.refund());p.setString(2,v.plot());p.executeUpdate();}
        try(var p=c.prepareStatement("UPDATE core_journey_caravans SET run_state='FAILED',active_player=NULL,active_plot=NULL,audit_note=? WHERE delivery_id=?")){p.setString(1,reason);p.setString(2,v.id().toString());p.executeUpdate();}
        events().caravanState(c,v.id(),"FAILED");
    }
    public CompletableFuture<Void> failRun(UUID id,UUID player,String reason){return db.query(c->tx(c,sql->{
        Caravan value=null;try(var p=sql.prepareStatement("SELECT * FROM core_journey_caravans WHERE delivery_id=? AND player_uuid=?")){p.setString(1,id.toString());p.setString(2,player.toString());try(var r=p.executeQuery()){if(r.next())value=read(r);}}
        if(value!=null)fail(sql,value,reason);return null;
    }));}
    public CompletableFuture<Void> failActive(UUID player,String reason){return db.query(c->tx(c,sql->{
        Caravan value=null;try(var p=sql.prepareStatement("SELECT * FROM core_journey_caravans WHERE active_player=?")){p.setString(1,player.toString());try(var r=p.executeQuery()){if(r.next())value=read(r);}}
        if(value!=null)fail(sql,value,reason);return null;
    }));}
    public CompletableFuture<List<Caravan>> due(long now){return db.query(c->tx(c,sql->{
        var expired=new ArrayList<Caravan>();try(var p=sql.prepareStatement("SELECT * FROM core_journey_caravans WHERE run_state IN ('OUTBOUND','RETURN') AND expires_at<=? ORDER BY expires_at LIMIT 50")){
            p.setLong(1,now);try(var r=p.executeQuery()){while(r.next())expired.add(read(r));}
        }for(var v:expired)fail(sql,v,"Upłynął czas");
        var rows=new ArrayList<Caravan>();try(var p=sql.prepareStatement("SELECT * FROM core_journey_caravans WHERE run_state='ARRIVED' ORDER BY started_at LIMIT 50");var r=p.executeQuery()){while(r.next())rows.add(read(r));}return List.copyOf(rows);
    }));}
    public StateFile.SqlChangeHook<EconomyState> reward(UUID id,UUID player,long now){return (c,before,after)->{
        Caravan observed;
        try(var p=c.prepareStatement("SELECT * FROM core_journey_caravans WHERE delivery_id=? AND player_uuid=?")){
            p.setString(1,id.toString());p.setString(2,player.toString());try(var r=p.executeQuery()){if(!r.next())throw new IllegalArgumentException("Brak dostawy.");observed=read(r);}
        }
        new SurvivalProgressRepository(db).lockActivityContext(c,player,observed.name(),now);
        settlements.row(c,observed.plot(),true);
        Caravan v=row(c,id,player);if(!v.state().equals("ARRIVED")||after.account(player).moneyCents()-before.account(player).moneyCents()!=v.bounty())throw new IllegalArgumentException("Rozliczenie dostawy.");
        try(var p=c.prepareStatement("UPDATE core_journey_caravans SET run_state='DONE' WHERE delivery_id=?")){p.setString(1,id.toString());p.executeUpdate();}
        new SurvivalProgressRepository(db).completedActivity(c,player,v.name(),"caravan",1,now);
        events().caravanState(c,id,"DONE");
    };}
}
