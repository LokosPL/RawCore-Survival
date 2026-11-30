package pl.lokos.core.auth;

import pl.lokos.core.database.DatabaseExecutor;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Only a SQL-committed Discord reward can create a player notice. */
public final class DiscordRewardNoticeRepository {
    public record Notice(UUID id,DiscordStatusRewards.Choice choice){}
    private final DatabaseExecutor db;
    public DiscordRewardNoticeRepository(DatabaseExecutor db){this.db=Objects.requireNonNull(db);}

    public CompletableFuture<List<Notice>> pending(UUID owner){
        Objects.requireNonNull(owner);
        return db.background("discord-reward:pending",connection->{
            List<Notice> result=new ArrayList<>();
            try(var p=connection.prepareStatement(
                    "SELECT claim_id,reward_kind FROM core_discord_reward_notices "+
                    "WHERE minecraft_uuid=? AND delivered_at IS NULL "+
                    "ORDER BY awarded_at,claim_id LIMIT 10")){
                p.setString(1,owner.toString());
                try(var rows=p.executeQuery()){
                    while(rows.next()){
                        result.add(new Notice(UUID.fromString(rows.getString(1)),
                                DiscordStatusRewards.Choice.valueOf(rows.getString(2))));
                    }
                }
            }
            return List.copyOf(result);
        });
    }

    /** Acknowledgements are per player and cannot issue or modify rewards. */
    public CompletableFuture<Void> acknowledge(UUID owner,Collection<UUID> notices){
        Objects.requireNonNull(owner);List<UUID> copy=List.copyOf(notices);
        if(copy.size()>10)throw new IllegalArgumentException("Too many notices");
        if(copy.isEmpty())return CompletableFuture.completedFuture(null);
        return db.background("discord-reward:ack",connection->{
            try(var p=connection.prepareStatement(
                    "UPDATE core_discord_reward_notices SET delivered_at=? "+
                    "WHERE claim_id=? AND minecraft_uuid=? AND delivered_at IS NULL")){
                long now=System.currentTimeMillis();
                for(UUID id:copy){
                    p.setLong(1,now);
                    p.setString(2,id.toString());
                    p.setString(3,owner.toString());
                    p.addBatch();
                }
                p.executeBatch();
            }
            return null;
        });
    }
}
