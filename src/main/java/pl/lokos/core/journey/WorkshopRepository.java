package pl.lokos.core.journey;

import com.google.gson.Gson;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyState;
import pl.lokos.core.abyss.AbyssReactors;
import pl.lokos.core.events.StateFile;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** SQL operation journal. Inventory receipts reconcile PREPARED; uncertainty is never replayed. */
public final class WorkshopRepository {
    public record Operation(UUID id,UUID player,String name,String plot,String recipe,String parent,String state,
                            List<String> inputs,byte[] output,long fee,int energy,long created){
        public Operation{inputs=List.copyOf(inputs);output=output.clone();}
        public byte[] output(){return output.clone();}
        public Operation state(String value){return new Operation(id,player,name,plot,recipe,parent,value,inputs,output,fee,energy,created);}
    }
    private static final Gson JSON=new Gson();
    private final DatabaseExecutor db;
    private final SurvivalProgressRepository journey;
    public WorkshopRepository(DatabaseExecutor db){this.db=db;this.journey=new SurvivalProgressRepository(db);}
    private pl.lokos.core.journey.events.SettlementEventRepository eventProjects(){return new pl.lokos.core.journey.events.SettlementEventRepository(db,pl.lokos.core.config.GeneralConfig.active().eventDevelopment());}
    private String lock(){return db.dialect().sqlite()?"":" FOR UPDATE";}
    @FunctionalInterface private interface Work<T>{T run(Connection c)throws SQLException;}
    private <T>T tx(Connection c,Work<T> work)throws SQLException{
        boolean auto=c.getAutoCommit();c.setAutoCommit(false);
        try{T value=work.run(c);c.commit();return value;}catch(SQLException|RuntimeException error){c.rollback();throw error;}
        finally{c.setAutoCommit(auto);}
    }
    public CompletableFuture<Void> ready(){return db.query(c->{try(var s=c.createStatement();var r=s.executeQuery("SELECT operation_id FROM core_journey_operations WHERE 1=0")){}return null;});}
    public CompletableFuture<Void> prepare(Operation op){
        return db.query(c->tx(c,sql->{
            WorkshopRecipes.Recipe recipe=WorkshopRecipes.get(op.recipe);
            boolean event=pl.lokos.core.journey.events.EventWorkshopCatalog.get(op.recipe)!=null;
            if(event&&db.dialect().sqlite())try(var p=sql.prepareStatement("UPDATE core_journey_operations SET audit_note=audit_note WHERE operation_id=?")){p.setString(1,op.id.toString());p.executeUpdate();}
            if(!op.state.equals("PREPARED")||op.fee!=recipe.fee()||op.energy!=new SettlementRepository(db).energy(sql,op.plot,recipe.energy(),System.currentTimeMillis())||op.inputs.isEmpty()
                    ||op.inputs.size()>36||op.output.length<1||op.output.length>100_000)throw new IllegalArgumentException("Dane warsztatu.");
            try(var p=sql.prepareStatement("SELECT payload_json FROM core_survival_progress WHERE player_uuid=?"+lock())){
                p.setString(1,op.player.toString());try(var r=p.executeQuery()){
                    if(!r.next())throw new IllegalArgumentException("Brak profilu prób.");SurvivalProgress profile=JSON.fromJson(r.getString(1),SurvivalProgress.class);
                    if(!recipe.available(profile))throw new IllegalArgumentException("Nie spełniasz wymaganych prób.");
                    if(event){
                        if(!pl.lokos.core.config.GeneralConfig.active().eventIntegration().enabled())throw new IllegalArgumentException("Integracja eventów jest wyłączona.");
                        eventProjects().reserveCraft(sql,op.id,op.player,op.name,op.plot,op.recipe,profile);
                    }
                }
            }
            try(var p=sql.prepareStatement("SELECT operation_id FROM core_journey_operations WHERE player_uuid=? AND operation_state NOT IN ('DONE','CANCELLED')")){
                p.setString(1,op.player.toString());try(var r=p.executeQuery()){if(r.next())throw new IllegalArgumentException("Masz nierozliczoną pracę.");}
            }
            if(!op.parent.isEmpty())try(var p=sql.prepareStatement("INSERT INTO core_journey_relic_spends(relic_uuid,operation_id) VALUES(?,?)")){
                UUID.fromString(op.parent);p.setString(1,op.parent);p.setString(2,op.id.toString());p.executeUpdate();
            }
            try(var p=sql.prepareStatement("INSERT INTO core_journey_operations(operation_id,player_uuid,last_name,plot_id,recipe_id,parent_relic,operation_state,input_json,output_payload,fee_cents,energy_cost,created_at) VALUES(?,?,?,?,?,?,'PREPARED',?,?,?,?,?)")){
                p.setString(1,op.id.toString());p.setString(2,op.player.toString());p.setString(3,op.name);p.setString(4,op.plot);p.setString(5,op.recipe);p.setString(6,op.parent);
                p.setString(7,JSON.toJson(op.inputs));p.setBytes(8,op.output);p.setLong(9,op.fee);p.setInt(10,op.energy);p.setLong(11,op.created);p.executeUpdate();
            }return null;
        }));
    }
    private Operation read(ResultSet r)throws SQLException{
        return new Operation(UUID.fromString(r.getString("operation_id")),UUID.fromString(r.getString("player_uuid")),r.getString("last_name"),r.getString("plot_id"),r.getString("recipe_id"),r.getString("parent_relic"),r.getString("operation_state"),
                List.of(JSON.fromJson(r.getString("input_json"),String[].class)),r.getBytes("output_payload"),r.getLong("fee_cents"),r.getInt("energy_cost"),r.getLong("created_at"));
    }
    private Operation row(Connection c,UUID id,UUID player,String expected)throws SQLException{
        try(var p=c.prepareStatement("SELECT * FROM core_journey_operations WHERE operation_id=? AND player_uuid=?"+lock())){
            p.setString(1,id.toString());p.setString(2,player.toString());try(var r=p.executeQuery()){
                if(!r.next())throw new IllegalArgumentException("Brak operacji warsztatu.");
                Operation op=read(r);if(!op.state.equals(expected))throw new IllegalArgumentException("Operacja jest już rozliczona lub wymaga kontroli.");return op;
            }
        }
    }
    private void state(Connection c,Operation op,String target,String note)throws SQLException{
        try(var p=c.prepareStatement("UPDATE core_journey_operations SET operation_state=?,audit_note=? WHERE operation_id=? AND operation_state=?")){
            p.setString(1,target);p.setString(2,note);p.setString(3,op.id.toString());p.setString(4,op.state);
            if(p.executeUpdate()!=1)throw new SQLException("Równoczesna zmiana warsztatu.");
        }
    }
    private void release(Connection c,Operation op)throws SQLException{
        try(var p=c.prepareStatement("DELETE FROM core_journey_relic_spends WHERE operation_id=?")){p.setString(1,op.id.toString());p.executeUpdate();}
        eventProjects().releaseCraft(c,op.id);
    }
    public CompletableFuture<List<Operation>> pending(UUID player){return db.query(c->{
        var result=new ArrayList<Operation>();try(var p=c.prepareStatement("SELECT * FROM core_journey_operations WHERE player_uuid=? AND operation_state NOT IN ('DONE','CANCELLED') ORDER BY created_at LIMIT 10")){
            p.setString(1,player.toString());try(var r=p.executeQuery()){while(r.next())result.add(read(r));}
        }return List.copyOf(result);
    });}
    /** Only PREPARED has no SQL money/energy side effects. */
    public CompletableFuture<Void> acknowledge(UUID op,UUID player,String target){
        if(!Set.of("INPUTS","CANCELLED","REVIEW").contains(target))return CompletableFuture.failedFuture(new IllegalArgumentException("Stan operacji."));
        return db.query(c->tx(c,sql->{Operation old=row(sql,op,player,"PREPARED");state(sql,old,target,"inventory receipt: "+target);if(target.equals("CANCELLED"))release(sql,old);return null;}));
    }
    public StateFile.SqlChangeHook<EconomyState> pay(UUID op,UUID player){return (c,before,after)->{
        Operation old=row(c,op,player,"INPUTS");
        if(before.account(player).moneyCents()-after.account(player).moneyCents()!=old.fee)throw new IllegalArgumentException("Kwota warsztatu.");
        state(c,old,"PAID","");
    };}
    public StateFile.SqlChangeHook<AbyssReactors> finish(UUID op,UUID player){return (c,before,after)->{
        Operation old=row(c,op,player,"PAID");WorkshopRecipes.Recipe recipe=WorkshopRecipes.get(old.recipe);
        var reactor=before.get(old.plot);var result=after.get(old.plot);
        if(reactor==null||result==null||reactor.energy()-result.energy()!=old.energy||reactor.level()<recipe.level()||!reactor.module().equals(recipe.module()))throw new IllegalArgumentException("Stanowisko zmieniło się.");
        var config=pl.lokos.core.config.GeneralConfig.active();
        var bridge=new pl.lokos.core.events.integration.EventProgressBridge(db,config.eventIntegration(),config.eventContracts(),config.eventDevelopment());
        long now=System.currentTimeMillis();bridge.prepareProducer(c,player,old.name,now);
        pl.lokos.core.plots.PlotMembershipProjection.member(c,db.dialect().sqlite(),player,old.plot,true);
        if(pl.lokos.core.journey.events.EventWorkshopCatalog.get(old.recipe)!=null)eventProjects().finishCraft(c,op,player,old.plot);
        // The original profile/campaign/stock effect precedes the new project consumer.
        deliver(c,old,0,old.output);journey.workshopCompleted(c,player,old.name,now,old.plot);
        bridge.confirmDuring(c,player,old.name,"workshop:"+op,
                pl.lokos.core.events.integration.EventActivityKind.METEOR_WORKSHOP_COMPLETED,Map.of("recipe",old.recipe,"plot",old.plot));
        state(c,old,"DONE","");
    };}
    private void deliver(Connection c,Operation op,int part,byte[] payload)throws SQLException{
        UUID receipt=UUID.nameUUIDFromBytes(("workshop:"+op.id+":"+part).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try(var p=c.prepareStatement("INSERT INTO core_pass_deliveries(delivery_id,season_id,player_uuid,level_number,track,item_payload,created_at) VALUES(?,'journey',?,0,'JOURNEY',?,?)")){
            p.setString(1,receipt.toString());p.setString(2,op.player.toString());p.setBytes(3,payload);p.setLong(4,System.currentTimeMillis());p.executeUpdate();
        }
    }
    private void refund(Connection c,Operation old)throws SQLException{
        int part=1;for(String item:old.inputs)deliver(c,old,part++,Base64.getDecoder().decode(item));
        state(c,old,"CANCELLED","Materiały zwrócono do /odbierz");release(c,old);
    }
    public CompletableFuture<Void> cancelUnpaid(UUID op,UUID player){return db.query(c->tx(c,sql->{refund(sql,row(sql,op,player,"INPUTS"));return null;}));}
    public StateFile.SqlChangeHook<EconomyState> cancelPaid(UUID op,UUID player){return (c,before,after)->{
        Operation old=row(c,op,player,"PAID");
        if(after.account(player).moneyCents()-before.account(player).moneyCents()!=old.fee)throw new IllegalArgumentException("Kwota zwrotu.");
        refund(c,old);
    };}
}
