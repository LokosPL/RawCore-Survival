package pl.lokos.core.anticheat.packet;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Assumptions;
import pl.lokos.core.database.*;

import java.nio.file.Path;
import java.sql.*;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/** Calls the actual PacketAcSettings.reload() using JDBC, not parse() fixtures. */
class PacketAcSettingsIntegrationTest {
    @TempDir Path folder;
    private static class Db implements DatabaseExecutor {
        final String url,user,password;
        final boolean sqlite;
        Db(String url,String user,String password,boolean sqlite){
            this.url=url;this.user=user;this.password=password;this.sqlite=sqlite;
        }
        @Override public SqlDialect dialect(){
            return new SqlDialect(sqlite?DatabaseType.SQLITE:DatabaseType.MYSQL);
        }
        @Override public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> op){
            try(Connection c=DriverManager.getConnection(url,user,password)){
                return CompletableFuture.completedFuture(op.run(c));
            }catch(SQLException|RuntimeException e){
                return CompletableFuture.failedFuture(e);
            }
        }
        void execute(String sql){
            query(c->{try(Statement stmt=c.createStatement()){stmt.executeUpdate(sql);}return null;}).join();
        }
        void migrate(){
            Flyway.configure().dataSource(url,user,password)
                    .table("core_schema_history")
                    .locations("classpath:db/migration/"+(sqlite?"sqlite":"mysql"))
                    .load().migrate();
        }
    }

    private void runScenario(Db db){
        db.migrate();
        PacketAcSettings settings=new PacketAcSettings(db);
        settings.reload().join();
        assertEquals(false,settings.fly().enforcementEnabled(),
                "Fresh installations must only observe");
        assertFalse(settings.packetIpBansEnabled(),"IP-wide punishment must be OFF by default.");
        assertEquals(.03,settings.fly().deviation(),.0001);
        assertEquals(4,settings.motion("INVENTORYMOVE").consecutive());
        db.execute("UPDATE anticheat_settings SET `value`='0.11',updated_at=10001 "
                +"WHERE check_name='FLY' AND `key`='deviation'");
        db.execute("UPDATE anticheat_settings SET `value`='7',updated_at=10002 "
                +"WHERE check_name='INVENTORYMOVE' AND `key`='consecutive'");
        db.execute("UPDATE anticheat_settings SET `value`='221',updated_at=10003 "
                +"WHERE check_name='TIMER' AND `key`='balance_ms'");
        settings.reload().join();
        assertEquals(.11,settings.fly().deviation(),.0001);
        assertEquals(7,settings.motion("INVENTORYMOVE").consecutive());
        assertEquals(221,settings.timer().balanceThresholdMs(),.0001);
        // A legacy SQL row containing true must not silently re-enable sanctions.
        db.execute("UPDATE anticheat_settings SET `value`='true',updated_at=20001 "
                +"WHERE check_name='GLOBAL' AND `key`='enforcement_enabled'");
        settings.reload().join();
        assertFalse(settings.fly().enforcementEnabled());
        // Human-approved, audited enablement: receipt matches exact updated_at.
        db.query(c->{
            boolean auto=c.getAutoCommit();c.setAutoCommit(false);
            try{
                try(PreparedStatement update=c.prepareStatement(
                        "UPDATE anticheat_settings SET `value`='true',updated_at=? "
                        +"WHERE check_name='GLOBAL' AND `key`='enforcement_enabled'")){
                    update.setLong(1,20002);assertEquals(1,update.executeUpdate());
                }
                try(PreparedStatement audit=c.prepareStatement(
                        "INSERT INTO anticheat_enforcement_audit "
                        +"(setting_updated_at,enabled,actor,reason,approved_at) VALUES(?,1,?,?,?)")){
                    audit.setLong(1,20002);audit.setString(2,"QA-Admin");
                    audit.setString(3,"Staging only, explicit review");
                    audit.setLong(4,20002);audit.executeUpdate();
                }
                c.commit();
            }catch(Exception e){c.rollback();throw e;}finally{c.setAutoCommit(auto);}
            return null;
        }).join();
        settings.reload().join();
        assertTrue(settings.fly().enforcementEnabled());
        db.execute("UPDATE anticheat_settings SET `value`='false',updated_at=20003 "
                +"WHERE check_name='GLOBAL' AND `key`='enforcement_enabled'");
        settings.reload().join();
        assertFalse(settings.fly().enforcementEnabled());
        // Even a raw SQL 'true' for IP does NOT activate without a separate audit.
        db.execute("UPDATE anticheat_settings SET `value`='true',updated_at=20004 "
                +"WHERE check_name='GLOBAL' AND `key`='packet_ip_bans_enabled'");
        settings.reload().join();
        assertFalse(settings.packetIpBansEnabled());
        // An existing GLOBAL approval (or an unscoped audit row) cannot
        // be silently reused as a new IP-wide permission.
        db.execute("INSERT INTO anticheat_enforcement_audit "
                +"(setting_updated_at,enabled,actor,reason,approved_at) "
                +"VALUES(20004,1,'QA-Admin','Not approved for IP',20004)");
        settings.reload().join();
        assertFalse(settings.packetIpBansEnabled());
        db.query(c->{
            boolean auto=c.getAutoCommit();c.setAutoCommit(false);
            try{
                try(PreparedStatement update=c.prepareStatement(
                        "UPDATE anticheat_settings SET `value`='true',updated_at=20005 "
                        +"WHERE check_name='GLOBAL' AND `key`='packet_ip_bans_enabled'")){
                    assertEquals(1,update.executeUpdate());
                }
                try(PreparedStatement audit=c.prepareStatement(
                        "INSERT INTO anticheat_enforcement_audit "
                        +"(setting_updated_at,enabled,actor,reason,approved_at) VALUES(?,1,?,?,?)")){
                    audit.setLong(1,20005);audit.setString(2,"QA-Admin");
                    audit.setString(3,"Staging-only IP approval [GLOBAL.packet_ip_bans_enabled]");
                    audit.setLong(4,20005);audit.executeUpdate();
                }
                c.commit();
            }catch(Exception error){c.rollback();throw error;}finally{c.setAutoCommit(auto);}
            return null;
        }).join();
        settings.reload().join();
        assertTrue(settings.packetIpBansEnabled());
        // Enabling IP without GLOBAL enforcement still performs NO sanctions.
        assertFalse(settings.fly().enforcementEnabled());
        db.execute("UPDATE anticheat_settings SET `value`='false',updated_at=20006 "
                +"WHERE check_name='GLOBAL' AND `key`='packet_ip_bans_enabled'");
        settings.reload().join();
        assertFalse(settings.packetIpBansEnabled());
    }

    @Test void sqliteReloadReadsUpdatedThresholdsAndAuditedOptIn(){
        runScenario(new Db("jdbc:sqlite:"+folder.resolve("ac-settings.sqlite").toAbsolutePath(),"","",true));
    }
    @Test void mysqlReloadReadsUpdatedThresholdsWhenConfigured(){
        String url=System.getenv("RAWCORE_TEST_MYSQL_URL");
        Assumptions.assumeTrue(url!=null&&!url.isBlank(),
                "Set RAWCORE_TEST_MYSQL_URL for an EMPTY disposable MySQL schema");
        runScenario(new Db(url,System.getenv().getOrDefault("RAWCORE_TEST_MYSQL_USER",""),
                System.getenv().getOrDefault("RAWCORE_TEST_MYSQL_PASSWORD",""),false));
    }
}
