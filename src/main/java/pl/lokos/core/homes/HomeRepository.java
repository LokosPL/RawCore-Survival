package pl.lokos.core.homes;

import pl.lokos.core.database.DatabaseExecutor;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Owner-locked home slots. Names never grant access to another player's coordinates. */
public final class HomeRepository {
    public record Home(UUID owner,String name,int slot,UUID world,double x,double y,double z,float yaw,float pitch,long updated){
        public Home{key(name);if(owner==null||world==null||slot<1||slot>3||!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)||!Float.isFinite(yaw)||!Float.isFinite(pitch)||Math.abs(x)>30_000_000||Math.abs(z)>30_000_000)throw new IllegalArgumentException("Nieprawidłowy dom.");}
    }
    private final DatabaseExecutor db;
    public HomeRepository(DatabaseExecutor db){this.db=Objects.requireNonNull(db);}
    public static String key(String name){
        if(name==null||!name.matches("[A-Za-z0-9_ąćęłńóśźżĄĆĘŁŃÓŚŹŻ-]{1,24}"))throw new IllegalArgumentException("Nazwa domu: 1–24 litery, cyfry, _ lub -.");
        return name.toLowerCase(Locale.ROOT);
    }
    private void lock(Connection c,UUID owner)throws SQLException{
        try(var p=c.prepareStatement((db.dialect().sqlite()?"INSERT OR IGNORE":"INSERT IGNORE")+" INTO core_home_accounts(player_uuid) VALUES(?)")){p.setString(1,owner.toString());p.executeUpdate();}
        try(var p=c.prepareStatement("SELECT player_uuid FROM core_home_accounts WHERE player_uuid=?"+(db.dialect().sqlite()?"":" FOR UPDATE"))){p.setString(1,owner.toString());try(var r=p.executeQuery()){if(!r.next())throw new SQLException("Brak konta domów.");}}
    }
    private List<Home> list(Connection c,UUID owner)throws SQLException{
        var result=new ArrayList<Home>();
        try(var p=c.prepareStatement("SELECT home_name,slot_number,world_uuid,x,y,z,yaw,pitch,updated_at FROM core_player_homes WHERE player_uuid=? ORDER BY slot_number")){
            p.setString(1,owner.toString());try(var r=p.executeQuery()){while(r.next())result.add(new Home(owner,r.getString(1),r.getInt(2),UUID.fromString(r.getString(3)),r.getDouble(4),r.getDouble(5),r.getDouble(6),r.getFloat(7),r.getFloat(8),r.getLong(9)));}
        }return List.copyOf(result);
    }
    public CompletableFuture<List<Home>> list(UUID owner){return db.query("homes:list",c->list(c,owner));}
    public CompletableFuture<List<Home>> save(UUID owner,String name,UUID world,double x,double y,double z,float yaw,float pitch,boolean premium){
        key(name);new Home(owner,name,1,world,x,y,z,yaw,pitch,0);
        return db.query("homes:save",c->{boolean auto=c.getAutoCommit();c.setAutoCommit(false);try{
            lock(c,owner);List<Home> homes=list(c,owner);int limit=pl.lokos.core.premium.PremiumBenefits.tier(c,owner,System.currentTimeMillis()).homes();Home old=homes.stream().filter(h->key(h.name()).equals(key(name))).findFirst().orElse(null);
            int slot=old==null?java.util.stream.IntStream.rangeClosed(1,limit).filter(i->homes.stream().noneMatch(h->h.slot()==i)).findFirst().orElse(0):old.slot();
            if(slot==0||slot>limit){if(limit==1)throw new pl.lokos.core.premium.PremiumRequirement.Required(pl.lokos.core.premium.PremiumRequirement.HOMES);throw new IllegalArgumentException(limit>=3?"Masz już 3 domy. Usuń jeden w /dom.":"Masz już "+limit+" domy. Trzeci dom daje Premium Plus i Premium Pro (/premium).");}
            try(var p=c.prepareStatement("DELETE FROM core_player_homes WHERE player_uuid=? AND name_key=?")){p.setString(1,owner.toString());p.setString(2,key(name));p.executeUpdate();}
            try(var p=c.prepareStatement("INSERT INTO core_player_homes(player_uuid,name_key,home_name,slot_number,world_uuid,x,y,z,yaw,pitch,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)")){
                p.setString(1,owner.toString());p.setString(2,key(name));p.setString(3,name);p.setInt(4,slot);p.setString(5,world.toString());p.setDouble(6,x);p.setDouble(7,y);p.setDouble(8,z);p.setFloat(9,yaw);p.setFloat(10,pitch);p.setLong(11,Math.max(System.currentTimeMillis(),old==null?0:old.updated()+1));p.executeUpdate();}
            var result=list(c,owner);c.commit();return result;
        }catch(SQLException|RuntimeException e){c.rollback();throw e;}finally{c.setAutoCommit(auto);}});
    }
    public CompletableFuture<List<Home>> delete(UUID owner,Home expected){
        if(!owner.equals(expected.owner()))return CompletableFuture.failedFuture(new IllegalArgumentException("To nie jest Twój dom."));
        return db.query("homes:delete",c->{boolean auto=c.getAutoCommit();c.setAutoCommit(false);try{
            lock(c,owner);try(var p=c.prepareStatement("DELETE FROM core_player_homes WHERE player_uuid=? AND name_key=? AND updated_at=?")){
                p.setString(1,owner.toString());p.setString(2,key(expected.name()));p.setLong(3,expected.updated());if(p.executeUpdate()!=1)throw new IllegalArgumentException("Dom zmienił się. Otwórz menu ponownie.");}
            var result=list(c,owner);c.commit();return result;
        }catch(SQLException|RuntimeException e){c.rollback();throw e;}finally{c.setAutoCommit(auto);}});
    }
}
