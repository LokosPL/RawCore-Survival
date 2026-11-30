package pl.lokos.core.quests;

import com.google.gson.Gson;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.database.DatabaseManager;

import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static pl.lokos.core.quests.QuestData.*;

/** Real SQLite transactions with the production repository; no Paper server or mocked journal. */
class CartographerRepositoryTest {
    private static final Gson JSON=new Gson();
    @TempDir Path directory;
    private final UUID player=UUID.randomUUID(),world=UUID.randomUUID();
    private final String jobId=UUID.randomUUID().toString();
    private final CartographerProgress.Sector sector=new CartographerProgress.Sector(world,-1,2);
    private Account account;
    private Job job;
    private Db db;
    private QuestRepository repository;

    private final class Db implements DatabaseExecutor {
        Connection open() throws SQLException {return DriverManager.getConnection("jdbc:sqlite:"+directory.resolve("map.db"));}
        @Override public <T> CompletableFuture<T> query(DatabaseManager.SqlOperation<T> operation){
            try(Connection connection=open()){return CompletableFuture.completedFuture(operation.run(connection));}
            catch(SQLException|RuntimeException error){return CompletableFuture.failedFuture(error);}
        }
    }
    @BeforeEach void setup() throws Exception {
        db=new Db();repository=new QuestRepository(db);
        account=new Account();account.player=player.toString();account.name="KartografTest";
        account.patron="kartograf";account.active=jobId;account.revision=7;
        job=new Job();job.id=jobId;job.patron="kartograf";job.revision=11;job.acceptedAt=1000;
        job.goals=List.of(new QuestCatalog.Goal("explore_any","Nowe sektory","MAP",3));
        Member member=new Member();member.player=player.toString();member.name=account.name;member.progress.put("explore_any",1);job.members.add(member);
        try(Connection c=db.open();Statement s=c.createStatement()){
            s.execute("CREATE TABLE core_quest_accounts(player_uuid TEXT PRIMARY KEY,payload_json TEXT NOT NULL,revision INTEGER NOT NULL)");
            s.execute("CREATE TABLE core_quest_jobs(job_id TEXT PRIMARY KEY,payload_json TEXT NOT NULL,revision INTEGER NOT NULL,job_state TEXT NOT NULL)");
            s.execute("CREATE TABLE core_quest_actions(event_id TEXT PRIMARY KEY,job_id TEXT NOT NULL,created_at INTEGER NOT NULL)");
            try(var p=c.prepareStatement("INSERT INTO core_quest_accounts VALUES(?,?,?)")){
                p.setString(1,player.toString());p.setString(2,JSON.toJson(account));p.setLong(3,account.revision);p.executeUpdate();
            }
            try(var p=c.prepareStatement("INSERT INTO core_quest_jobs VALUES(?,?,?,?)")){
                p.setString(1,jobId);p.setString(2,JSON.toJson(job));p.setLong(3,job.revision);p.setString(4,job.state);p.executeUpdate();
            }
        }
    }
    private String event(){return jobId+":"+player+":"+world+":-1:2:explore_any";}
    private void insert(Connection c,String event,long at) throws SQLException {
        try(var p=c.prepareStatement("INSERT INTO core_quest_actions VALUES(?,?,?)")){
            p.setString(1,event);p.setString(2,jobId);p.setLong(3,at);p.executeUpdate();
        }
    }
    private void insert(String event,long at) throws SQLException {try(Connection c=db.open()){insert(c,event,at);}}
    private void saveJob(Connection c) throws SQLException {
        try(var p=c.prepareStatement("UPDATE core_quest_jobs SET payload_json=?,revision=?,job_state=? WHERE job_id=?")){
            p.setString(1,JSON.toJson(job));p.setLong(2,job.revision);p.setString(3,job.state);p.setString(4,jobId);p.executeUpdate();
        }
    }
    private long scalar(String query) throws SQLException {
        try(Connection c=db.open();Statement s=c.createStatement();ResultSet r=s.executeQuery(query)){assertTrue(r.next());return r.getLong(1);}
    }

    @Test void committedJournalIsIsolatedToTheCurrentMemberAndJob() throws Exception {
        insert(event(),1100);
        insert(event().replace(player.toString(),UUID.randomUUID().toString()),1100);
        // A row from another job cannot become this job's proof even if its source matches.
        try(Connection c=db.open();var p=c.prepareStatement("INSERT INTO core_quest_actions VALUES(?,?,?)")){
            p.setString(1,event().replace(":-1:2:",":0:2:"));p.setString(2,UUID.randomUUID().toString());p.setLong(3,1100);p.executeUpdate();
        }
        var view=repository.cartography(player).join();
        assertTrue(view.visited(sector));assertEquals(1,view.credited().size());
        assertFalse(view.visited(new CartographerProgress.Sector(world,0,2)));
    }
    @Test void positiveCounterWithoutJournalLeavesTheSectorNeutral(){
        var view=repository.cartography(player).join();
        assertEquals(1,view.progress().get("explore_any"));assertFalse(view.visited(sector));
    }
    @Test void newlyCommittedProgressAppearsInTheNextSnapshot() throws Exception {
        job.member(player).progress.put("explore_any",0);
        try(Connection c=db.open()){saveJob(c);}
        var before=repository.cartography(player).join();assertFalse(before.visited(sector));
        try(Connection c=db.open()){
            c.setAutoCommit(false);job.member(player).progress.put("explore_any",1);job.revision++;
            saveJob(c);insert(c,event(),1100);c.commit();
        }
        var after=repository.cartography(player).join();
        assertTrue(after.visited(sector));assertTrue(after.revision()>before.revision());
        assertFalse(before.visited(sector));
    }
    @Test void rolledBackObservationNeverTurnsTheSectorGreen() throws Exception {
        job.member(player).progress.put("explore_any",0);
        try(Connection c=db.open()){saveJob(c);}
        try(Connection c=db.open()){
            c.setAutoCommit(false);job.member(player).progress.put("explore_any",1);job.revision++;
            saveJob(c);insert(c,event(),1100);c.rollback();
        }
        var view=repository.cartography(player).join();
        assertFalse(view.visited(sector));assertEquals(0,view.progress().get("explore_any"));
        assertEquals(0,scalar("SELECT COUNT(*) FROM core_quest_actions"));
    }
    @Test void repositoryRecreationRetainsCommittedVisits() throws Exception {
        insert(event(),1100);
        assertTrue(new QuestRepository(new Db()).cartography(player).join().visited(sector));
    }
    @Test void inactiveOrMissingAccountsGetNoOverlayAndAreNotCreated() throws Exception {
        job.state="DONE";try(Connection c=db.open()){saveJob(c);}
        assertNull(repository.cartography(player).join());
        assertNull(repository.cartography(UUID.randomUUID()).join());
        assertEquals(1,scalar("SELECT COUNT(*) FROM core_quest_accounts"));
    }
    @Test void oldRowsAndReadsCannotChangeProgressOrRewards() throws Exception {
        insert(event(),999);
        var view=repository.cartography(player).join();
        assertFalse(view.visited(sector));
        assertEquals(7,scalar("SELECT revision FROM core_quest_accounts"));
        assertEquals(11,scalar("SELECT revision FROM core_quest_jobs"));
        assertEquals(1,scalar("SELECT COUNT(*) FROM core_quest_actions"));
        try(Connection c=db.open();Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT payload_json FROM core_quest_jobs")){
            assertTrue(r.next());assertEquals(JSON.toJson(job),r.getString(1));
        }
    }
    @Test void sqlFailureIsNotReplacedWithInventedVisits() throws Exception {
        try(Connection c=db.open();Statement s=c.createStatement()){s.execute("DROP TABLE core_quest_actions");}
        CompletionException failure=assertThrows(CompletionException.class,()->repository.cartography(player).join());
        assertInstanceOf(SQLException.class,failure.getCause());
        assertEquals(11,scalar("SELECT revision FROM core_quest_jobs"));
    }
}
