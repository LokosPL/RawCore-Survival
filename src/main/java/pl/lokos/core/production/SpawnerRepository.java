package pl.lokos.core.production;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import pl.lokos.core.database.DatabaseExecutor;

final class SpawnerRepository {
    record Position(UUID world, int x, int y, int z) {}
    record Device(UUID serial, UUID holder, SpawnerCatalog mob, String plot, String owner, Position position, int level, long spawned, boolean paused) {
        Device(UUID serial,UUID holder,SpawnerCatalog mob,String plot,String owner,Position position){this(serial,holder,mob,plot,owner,position,1,0,false);}
        Device withLevel(int value){return new Device(serial,holder,mob,plot,owner,position,value,spawned,paused);}
        Device withSpawned(long value){return new Device(serial,holder,mob,plot,owner,position,level,value,paused);}
        Device withPaused(boolean value){return new Device(serial,holder,mob,plot,owner,position,level,spawned,value);}
    }
    private final DatabaseExecutor database;
    SpawnerRepository(DatabaseExecutor database) { this.database = database; }

    void issue(Connection sql, UUID serial, UUID holder, SpawnerCatalog mob) throws SQLException {
        try(var insert=sql.prepareStatement("INSERT INTO core_purchased_spawners(serial,holder_uuid,mob) VALUES(?,?,?)")){
            insert.setString(1,serial.toString());
            insert.setString(2,holder.toString());
            insert.setString(3,mob.name());
            if(insert.executeUpdate()!=1)throw new SQLException("Spawner issuance failed");
        }
    }

    CompletableFuture<List<Device>> placed() {
        return database.query("spawner_placed",sql->{
            List<Device> result=new ArrayList<>();
            try(var query=sql.prepareStatement("SELECT serial,holder_uuid,mob,plot_id,plot_owner,world_uuid,block_x,block_y,block_z,spawner_level,spawned_mobs,paused FROM core_purchased_spawners WHERE world_uuid<>''");
                var rows=query.executeQuery()){
                while(rows.next())result.add(new Device(UUID.fromString(rows.getString(1)),UUID.fromString(rows.getString(2)),
                        SpawnerCatalog.valueOf(rows.getString(3)),rows.getString(4),rows.getString(5),
                        new Position(UUID.fromString(rows.getString(6)),rows.getInt(7),rows.getInt(8),rows.getInt(9)),
                        Math.clamp(rows.getInt(10),1,SpawnerCatalog.MAX_LEVEL),rows.getLong(11),rows.getInt(12)!=0));
            }
            return List.copyOf(result);
        });
    }

    /**
     * Whoever holds the token places it: it may be a gift, a market purchase or taken from the shared warehouse. The
     * serial can stand in one place only, so a copied item still never becomes a second spawner.
     */
    CompletableFuture<Boolean> place(Device device) {
        return database.query("spawner_place",sql->{
            var at=device.position();
            try(var update=sql.prepareStatement("UPDATE core_purchased_spawners SET plot_id=?,plot_owner=?,world_uuid=?,block_x=?,block_y=?,block_z=?,holder_uuid=? WHERE serial=? AND mob=? AND world_uuid=''")){
                update.setString(1,device.plot()); update.setString(2,device.owner());
                update.setString(3,at.world().toString()); update.setInt(4,at.x()); update.setInt(5,at.y()); update.setInt(6,at.z());
                update.setString(7,device.holder().toString()); update.setString(8,device.serial().toString()); update.setString(9,device.mob().name());
                return update.executeUpdate()==1;
            }
        });
    }

    /** The first placing of a bought spawner: it is registered together with its place, under a new number. */
    CompletableFuture<Boolean> placeNew(Device device) {
        return database.query("spawner_place_new",sql->{
            var at=device.position();
            try(var insert=sql.prepareStatement("INSERT INTO core_purchased_spawners(serial,holder_uuid,mob,plot_id,plot_owner,world_uuid,block_x,block_y,block_z) VALUES(?,?,?,?,?,?,?,?,?)")){
                insert.setString(1,device.serial().toString());insert.setString(2,device.holder().toString());insert.setString(3,device.mob().name());
                insert.setString(4,device.plot());insert.setString(5,device.owner());
                insert.setString(6,at.world().toString());insert.setInt(7,at.x());insert.setInt(8,at.y());insert.setInt(9,at.z());
                return insert.executeUpdate()==1;
            }
        });
    }
    /** The block could not be set, so the player still holds the bought item and its number never existed. */
    CompletableFuture<Boolean> forget(Device device) {
        return database.query("spawner_forget",sql->{
            try(var delete=sql.prepareStatement("DELETE FROM core_purchased_spawners WHERE serial=?")){
                delete.setString(1,device.serial().toString());
                return delete.executeUpdate()==1;
            }
        });
    }

    /** Level, statistics and pause belong to the serial, so they come back with a spawner placed again. */
    CompletableFuture<Device> stored(Device device) {
        return database.query("spawner_stored",sql->{
            try(var read=sql.prepareStatement("SELECT spawner_level,spawned_mobs,paused FROM core_purchased_spawners WHERE serial=?")){
                read.setString(1,device.serial().toString());
                try(var rows=read.executeQuery()){
                    if(!rows.next())throw new SQLException("Spawner disappeared after placing");
                    return device.withLevel(Math.clamp(rows.getInt(1),1,SpawnerCatalog.MAX_LEVEL)).withSpawned(rows.getLong(2)).withPaused(rows.getInt(3)!=0);
                }
            }
        });
    }
    /** Joins the payment's transaction: a second click or a stale menu finds another level and rolls the payment back. */
    static void upgrade(Connection sql,UUID serial,int from) throws SQLException {
        try(var update=sql.prepareStatement("UPDATE core_purchased_spawners SET spawner_level=? WHERE serial=? AND spawner_level=? AND world_uuid<>''")){
            update.setInt(1,from+1);update.setString(2,serial.toString());update.setInt(3,from);
            if(update.executeUpdate()!=1)throw new SQLException("Spawner level is no longer current");
        }
    }
    CompletableFuture<Boolean> pause(UUID serial,boolean paused) {
        return database.query("spawner_pause",sql->{
            try(var update=sql.prepareStatement("UPDATE core_purchased_spawners SET paused=? WHERE serial=?")){
                update.setInt(1,paused?1:0);update.setString(2,serial.toString());
                return update.executeUpdate()==1;
            }
        });
    }
    CompletableFuture<Void> count(java.util.Map<UUID,Integer> spawned) {
        return database.query("spawner_count",sql->{
            try(var update=sql.prepareStatement("UPDATE core_purchased_spawners SET spawned_mobs=spawned_mobs+? WHERE serial=?")){
                for(var entry:spawned.entrySet()){update.setInt(1,entry.getValue());update.setString(2,entry.getKey().toString());update.addBatch();}
                update.executeBatch();
                return null;
            }
        });
    }

    @FunctionalInterface interface Delivery { void deliver(Connection connection) throws SQLException; }

    CompletableFuture<Boolean> release(Device device, UUID token, UUID owner, Delivery delivery) {
        return database.query("spawner_release",sql->{
            sql.setAutoCommit(false);
            try {
                boolean released=clear(sql,device,token,owner);
                if(released&&delivery!=null)delivery.deliver(sql);
                sql.commit();
                return released;
            }catch(SQLException|RuntimeException failure){
                sql.rollback();
                throw failure;
            }finally{
                sql.setAutoCommit(true);
            }
        });
    }

    private boolean clear(Connection sql,Device device,UUID token,UUID owner) throws SQLException {
            try(var update=sql.prepareStatement("UPDATE core_purchased_spawners SET serial=?,holder_uuid=?,plot_id='',plot_owner='',world_uuid='',block_x=0,block_y=0,block_z=0 WHERE serial=? AND world_uuid=? AND block_x=? AND block_y=? AND block_z=?")){
                update.setString(1,token.toString()); update.setString(2,owner.toString());
                update.setString(3,device.serial().toString()); update.setString(4,device.position().world().toString());
                update.setInt(5,device.position().x()); update.setInt(6,device.position().y()); update.setInt(7,device.position().z());
                return update.executeUpdate()==1;
            }
    }
}
