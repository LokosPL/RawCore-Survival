package pl.lokos.core.onboarding;

import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import pl.lokos.core.database.DatabaseExecutor;

/** One starter kit per player UUID and edition. */
public final class StarterKitRepository {
    /** PENDING: promised, not yet confirmed in the player's saved inventory; NONE: played before the kit existed. */
    public enum State { PENDING, DELIVERED, NONE }
    private final DatabaseExecutor database;
    public StarterKitRepository(DatabaseExecutor database){this.database=database;}

    /**
     * Decides once and for ever who gets the kit in this edition. A player who already played here before the kit was
     * switched on is written down as NONE, so an update never hands starter tools to the whole server.
     * @param firstPlayed when the player first entered this world, 0 for a brand-new player
     */
    public CompletableFuture<State> claim(UUID player,int edition,long firstPlayed,long now){
        return database.query("starter_kit_claim",sql->{
            String insert=database.dialect().sqlite()?"INSERT OR IGNORE":"INSERT IGNORE";
            try(var enable=sql.prepareStatement(insert+" INTO core_starter_kit_editions(edition_number,enabled_at) VALUES(?,?)")){
                enable.setInt(1,edition);enable.setLong(2,now);enable.executeUpdate();
            }
            long enabledAt;
            try(var read=sql.prepareStatement("SELECT enabled_at FROM core_starter_kit_editions WHERE edition_number=?")){
                read.setInt(1,edition);
                try(var rows=read.executeQuery()){if(!rows.next())throw new SQLException("Brak daty zestawu startowego.");enabledAt=rows.getLong(1);}
            }
            State wanted=firstPlayed>0&&firstPlayed<enabledAt?State.NONE:State.PENDING;
            try(var write=sql.prepareStatement(insert+" INTO core_starter_kits(player_uuid,edition_number,kit_state,created_at) VALUES(?,?,?,?)")){
                write.setString(1,player.toString());write.setInt(2,edition);write.setString(3,wanted.name());write.setLong(4,now);write.executeUpdate();
            }
            try(var read=sql.prepareStatement("SELECT kit_state FROM core_starter_kits WHERE player_uuid=? AND edition_number=?")){
                read.setString(1,player.toString());read.setInt(2,edition);
                try(var rows=read.executeQuery()){if(!rows.next())throw new SQLException("Nie zapisano zestawu startowego.");return State.valueOf(rows.getString(1));}
            }
        });
    }
    public CompletableFuture<Void> delivered(UUID player,int edition,long now){
        return database.query("starter_kit_delivered",sql->{
            try(var write=sql.prepareStatement("UPDATE core_starter_kits SET kit_state='DELIVERED',delivered_at=? WHERE player_uuid=? AND edition_number=? AND kit_state='PENDING'")){
                write.setLong(1,now);write.setString(2,player.toString());write.setInt(3,edition);write.executeUpdate();return null;
            }
        });
    }
}
