package pl.lokos.core.auth;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.*;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import static org.junit.jupiter.api.Assertions.*;

class DiscordRewardNoticeRepositoryTest {
    @TempDir Path folder;
    private static final class SqliteDb implements DatabaseExecutor {
        final String url;
        SqliteDb(Path path){url="jdbc:sqlite:"+path.toAbsolutePath();}
        public SqlDialect dialect(){return new SqlDialect(DatabaseType.SQLITE);}
        public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> operation){
            try(var c=DriverManager.getConnection(url)){
                return CompletableFuture.completedFuture(operation.run(c));
            }catch(SQLException|RuntimeException error){return CompletableFuture.failedFuture(error);}
        }
    }
    @Test void noticesRemainPendingForOfflineRecipientsAndAckOnlyTheirOwnClaims(){
        SqliteDb db=new SqliteDb(folder.resolve("discord-notices.db"));
        Flyway.configure().dataSource(db.url,"","").table("core_schema_history")
                .locations("classpath:db/migration/sqlite").load().migrate();
        var notices=new DiscordRewardNoticeRepository(db);
        UUID owner=UUID.randomUUID(),other=UUID.randomUUID(),claim=UUID.randomUUID();
        db.query(c->{try(var p=c.prepareStatement(
                "INSERT INTO core_discord_reward_notices(claim_id,minecraft_uuid,reward_kind,awarded_at,delivered_at) VALUES(?,?,?,?,NULL)")){
            p.setString(1,claim.toString());p.setString(2,owner.toString());
            p.setString(3,DiscordStatusRewards.Choice.SPECIAL_KEY.name());
            p.setLong(4,1000);p.executeUpdate();
        }return null;}).join();
        assertEquals(List.of(new DiscordRewardNoticeRepository.Notice(claim,DiscordStatusRewards.Choice.SPECIAL_KEY)),
                notices.pending(owner).join());
        assertTrue(notices.pending(other).join().isEmpty());
        notices.acknowledge(other,List.of(claim)).join();
        assertEquals(1,notices.pending(owner).join().size(),"Another account cannot consume the claim");
        notices.acknowledge(owner,List.of(claim)).join();
        assertTrue(notices.pending(owner).join().isEmpty());
        notices.acknowledge(owner,List.of(claim)).join();
        assertTrue(notices.pending(owner).join().isEmpty());
    }
    @Test void eachNotificationTextUsesTheCorrectClaimDestination(){
        String key=DiscordRewardNoticeService.subtitle(DiscordStatusRewards.Choice.SPECIAL_KEY);
        String premium=DiscordRewardNoticeService.subtitle(DiscordStatusRewards.Choice.PREMIUM_3D);
        assertTrue(key.contains("/odbierz"));
        assertFalse(key.contains("/premium"));
        assertTrue(premium.contains("/premium"));
        assertFalse(premium.contains("/odbierz"));
        assertTrue(DiscordRewardNoticeService.chat(DiscordStatusRewards.Choice.SPECIAL_KEY).contains("Klucz Specjalny"));
    }
}
