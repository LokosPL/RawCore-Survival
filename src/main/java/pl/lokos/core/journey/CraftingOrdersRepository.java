package pl.lokos.core.journey;

import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyState;
import pl.lokos.core.events.StateFile;

/** Escrow is withdrawn at creation; completion credits 95%, cancellation refunds 100%. */
public final class CraftingOrdersRepository {
    public record Order(UUID id,UUID buyer,String buyerName,String recipe,long price,long expires,String state,
                        String seller,String sellerName,String product,byte[] payload,long created){
        public Order{payload=payload==null?null:payload.clone();}public byte[] payload(){return payload==null?null:payload.clone();}
    }
    public record Product(UUID id,String recipe,byte[] payload){
        public Product{payload=payload.clone();}public byte[] payload(){return payload.clone();}
    }
    private final DatabaseExecutor db;
    public CraftingOrdersRepository(DatabaseExecutor db){this.db=db;}
    public static long price(String recipe){var r=WorkshopRecipes.get(recipe);if(r.output().startsWith("relic:"))throw new IllegalArgumentException("Relikty są osobistymi próbami.");return Math.max(100_000,r.fee()*3);}
    public static long payout(long price){return price-price/20;}
    private String lock(){return db.dialect().sqlite()?"":" FOR UPDATE";}
    @FunctionalInterface private interface Work<T>{T run(Connection c)throws SQLException;}
    private <T>T tx(Connection c,Work<T> work)throws SQLException{
        boolean auto=c.getAutoCommit();c.setAutoCommit(false);
        try{T value=work.run(c);c.commit();return value;}catch(SQLException|RuntimeException error){c.rollback();throw error;}finally{c.setAutoCommit(auto);}
    }
    public CompletableFuture<Void> ready(){return db.query(c->{try(var s=c.createStatement();var r=s.executeQuery("SELECT order_id FROM core_journey_orders WHERE 1=0")){}return null;});}
    private void profileLock(Connection c,UUID player)throws SQLException{
        try(var p=c.prepareStatement("SELECT player_uuid FROM core_survival_progress WHERE player_uuid=?"+lock())){p.setString(1,player.toString());try(var r=p.executeQuery()){if(!r.next())throw new IllegalArgumentException("Najpierw otwórz przygodę.");}}
    }
    private Order read(ResultSet r)throws SQLException{return new Order(UUID.fromString(r.getString("order_id")),UUID.fromString(r.getString("buyer_uuid")),r.getString("buyer_name"),r.getString("recipe_id"),r.getLong("price_cents"),r.getLong("expires_at"),r.getString("order_state"),r.getString("seller_uuid"),r.getString("seller_name"),r.getString("product_uuid"),r.getBytes("item_payload"),r.getLong("created_at"));}
    private Order row(Connection c,UUID id,String expected)throws SQLException{
        try(var p=c.prepareStatement("SELECT * FROM core_journey_orders WHERE order_id=?"+lock())){p.setString(1,id.toString());try(var r=p.executeQuery()){
            if(!r.next())throw new IllegalArgumentException("Brak zamówienia.");Order o=read(r);if(!o.state.equals(expected))throw new IllegalArgumentException("Stan zamówienia zmienił się.");return o;
        }}
    }
    private void state(Connection c,Order old,String target)throws SQLException{
        try(var p=c.prepareStatement("UPDATE core_journey_orders SET order_state=? WHERE order_id=? AND order_state=?")){
            p.setString(1,target);p.setString(2,old.id.toString());p.setString(3,old.state);if(p.executeUpdate()!=1)throw new SQLException("Równoczesna zmiana zamówienia.");
        }
    }
    public StateFile.SqlChangeHook<EconomyState> create(UUID id,UUID buyer,String name,String recipe,long now){return (c,before,after)->{
        long price=price(recipe);if(before.account(buyer).moneyCents()-after.account(buyer).moneyCents()!=price)throw new IllegalArgumentException("Escrow zamówienia.");
        profileLock(c,buyer);
        try(var p=c.prepareStatement("SELECT COUNT(*) FROM core_journey_orders WHERE buyer_uuid=? AND order_state NOT IN ('DONE','REFUNDED')")){
            p.setString(1,buyer.toString());try(var r=p.executeQuery()){r.next();if(r.getInt(1)>=3)throw new IllegalArgumentException("Maksymalnie trzy otwarte zamówienia.");}
        }
        try(var p=c.prepareStatement("INSERT INTO core_journey_orders(order_id,buyer_uuid,buyer_name,recipe_id,price_cents,expires_at,order_state,created_at) VALUES(?,?,?,?,?,?,'OPEN',?)")){
            p.setString(1,id.toString());p.setString(2,buyer.toString());p.setString(3,name);p.setString(4,recipe);p.setLong(5,price);p.setLong(6,now+48*3_600_000L);p.setLong(7,now);p.executeUpdate();
        }
    };}
    public CompletableFuture<List<Order>> list(UUID viewer,boolean mine,int offset,long now){return db.query(c->{
        var rows=new ArrayList<Order>();String where=mine?"buyer_uuid=?":"order_state='OPEN' AND expires_at>?";
        try(var p=c.prepareStatement("SELECT * FROM core_journey_orders WHERE "+where+" ORDER BY created_at DESC,order_id LIMIT 22 OFFSET ?")){
            if(mine)p.setString(1,viewer.toString());else p.setLong(1,now);p.setInt(2,Math.max(0,offset));try(var r=p.executeQuery()){while(r.next())rows.add(read(r));}
        }return List.copyOf(rows);
    });}
    public CompletableFuture<Product> product(UUID id){return db.query(c->{try(var p=c.prepareStatement("SELECT recipe_id,output_payload FROM core_journey_operations WHERE operation_id=? AND operation_state='DONE'")){
        p.setString(1,id.toString());try(var r=p.executeQuery()){if(!r.next())throw new IllegalArgumentException("To nie jest gotowy wyrób warsztatu.");return new Product(id,r.getString(1),r.getBytes(2));}
    }});}
    public CompletableFuture<Void> prepare(UUID order,UUID seller,String name,Product product,long now){return db.query(c->tx(c,sql->{
        profileLock(sql,seller);Order o=row(sql,order,"OPEN");
        if(o.buyer.equals(seller)||o.expires<=now||!o.recipe.equals(product.recipe))throw new IllegalArgumentException("Nie można wykonać tego zamówienia.");
        try(var p=sql.prepareStatement("SELECT order_id FROM core_journey_orders WHERE seller_uuid=? AND order_state IN ('PREPARED','INPUTS','REVIEW')")){
            p.setString(1,seller.toString());try(var r=p.executeQuery()){if(r.next())throw new IllegalArgumentException("Dokończ poprzednią dostawę.");}
        }
        try(var p=sql.prepareStatement("SELECT output_payload,recipe_id FROM core_journey_operations WHERE operation_id=? AND operation_state='DONE'")){
            p.setString(1,product.id.toString());try(var r=p.executeQuery()){
                if(!r.next()||!r.getString(2).equals(o.recipe)||!Arrays.equals(r.getBytes(1),product.payload))throw new IllegalArgumentException("Produkt warsztatu zmienił się.");
            }
        }
        try(var p=sql.prepareStatement("INSERT INTO core_journey_product_spends(product_uuid,order_id) VALUES(?,?)")){p.setString(1,product.id.toString());p.setString(2,order.toString());p.executeUpdate();}
        try(var p=sql.prepareStatement("UPDATE core_journey_orders SET order_state='PREPARED',seller_uuid=?,seller_name=?,product_uuid=?,item_payload=? WHERE order_id=? AND order_state='OPEN'")){
            p.setString(1,seller.toString());p.setString(2,name);p.setString(3,product.id.toString());p.setBytes(4,product.payload);p.setString(5,order.toString());if(p.executeUpdate()!=1)throw new SQLException("Zamówienie zostało zajęte.");
        }return null;
    }));}
    public CompletableFuture<Void> acknowledge(UUID id,UUID seller,String outcome,long now){
        if(!Set.of("INPUTS","CANCELLED","REVIEW").contains(outcome))return CompletableFuture.failedFuture(new IllegalArgumentException("Stan dostawy."));
        return db.query(c->tx(c,sql->{Order o=row(sql,id,"PREPARED");if(!o.seller.equals(seller.toString()))throw new IllegalArgumentException("Wykonawca.");
            if(!outcome.equals("CANCELLED")){state(sql,o,outcome);return null;}
            try(var p=sql.prepareStatement("DELETE FROM core_journey_product_spends WHERE order_id=?")){p.setString(1,id.toString());p.executeUpdate();}
            try(var p=sql.prepareStatement("UPDATE core_journey_orders SET order_state=?,seller_uuid='',seller_name='',product_uuid='',item_payload=NULL WHERE order_id=? AND order_state='PREPARED'")){
                p.setString(1,o.expires<=now?"REFUND_DUE":"OPEN");p.setString(2,id.toString());if(p.executeUpdate()!=1)throw new SQLException("Równoczesna zmiana dostawy.");
            }return null;
        }));
    }
    public StateFile.SqlChangeHook<EconomyState> settle(UUID id,UUID seller){return (c,before,after)->{
        Order o=row(c,id,"INPUTS");if(!o.seller.equals(seller.toString())||after.account(seller).moneyCents()-before.account(seller).moneyCents()!=payout(o.price))throw new IllegalArgumentException("Wypłata wykonawcy.");
        UUID delivery=UUID.nameUUIDFromBytes(("order:"+id).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try(var p=c.prepareStatement("INSERT INTO core_pass_deliveries(delivery_id,season_id,player_uuid,level_number,track,item_payload,created_at) VALUES(?,'journey',?,0,'JOURNEY',?,?)")){
            p.setString(1,delivery.toString());p.setString(2,o.buyer.toString());p.setBytes(3,o.payload);p.setLong(4,System.currentTimeMillis());p.executeUpdate();
        }state(c,o,"DONE");
    };}
    public StateFile.SqlChangeHook<EconomyState> cancel(UUID id,UUID buyer,boolean expiry){return (c,before,after)->{
        Order o=row(c,id,expiry?"REFUND_DUE":"OPEN");
        if(!o.buyer.equals(buyer)||after.account(buyer).moneyCents()-before.account(buyer).moneyCents()!=o.price)throw new IllegalArgumentException("Zwrot zamówienia.");state(c,o,"REFUNDED");
    };}
    public CompletableFuture<List<Order>> due(UUID seller,long now){return db.query(c->tx(c,sql->{
        if(seller==null)try(var p=sql.prepareStatement("UPDATE core_journey_orders SET order_state='REFUND_DUE' WHERE order_state='OPEN' AND expires_at<=?")){p.setLong(1,now);p.executeUpdate();}
        String where=seller==null?"order_state IN ('INPUTS','REFUND_DUE')":"seller_uuid=? AND order_state='PREPARED'";
        var rows=new ArrayList<Order>();try(var p=sql.prepareStatement("SELECT * FROM core_journey_orders WHERE "+where+" ORDER BY created_at LIMIT 50")){
            if(seller!=null)p.setString(1,seller.toString());try(var r=p.executeQuery()){while(r.next())rows.add(read(r));}
        }return List.copyOf(rows);
    }));}
}
