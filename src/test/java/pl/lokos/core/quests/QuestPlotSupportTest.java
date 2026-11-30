package pl.lokos.core.quests;

import com.google.gson.Gson;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.lokos.core.database.*;
import pl.lokos.core.plots.PlotsState;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import static org.junit.jupiter.api.Assertions.*;

class QuestPlotSupportTest {
    @TempDir Path folder;
    @Test void acceptedContractSnapshotsExtraTimeWithoutRepricingMoneyAndKeepsItAfterPlotLoss()throws Exception{
        String url="jdbc:sqlite:"+folder.resolve("quest.db");
        Flyway.configure().table("core_schema_history").dataSource(url,"","").locations("classpath:db/migration/sqlite").load().migrate();
        DatabaseExecutor db=new DatabaseExecutor(){
            public SqlDialect dialect(){return new SqlDialect(DatabaseType.SQLITE);}
            public <T>CompletableFuture<T> query(DatabaseManager.SqlOperation<T> op){try(var c=DriverManager.getConnection(url)){return CompletableFuture.completedFuture(op.run(c));}catch(SQLException|RuntimeException e){return CompletableFuture.failedFuture(e);}}
        };
        UUID id=UUID.randomUUID();long now=System.currentTimeMillis();var original=PlotsState.Plot.initial(id,"Tester",UUID.randomUUID(),1000,70,1000,now);
        var p=new PlotsState.Plot(original.id(),original.owner(),original.ownerName(),original.world(),original.x(),original.y(),original.z(),0,1,0,5,0,now+86_400_000L,Map.of(),Map.of(),Map.of(),null,20);
        db.query(c->{try(var q=c.prepareStatement("INSERT INTO core_state_documents VALUES('PlotsState','root',?,0,?)")){q.setString(1,new Gson().toJson(new PlotsState(Map.of(p.id(),p))));q.setLong(2,now);q.executeUpdate();}return null;}).join();
        var repo=new QuestRepository(db);repo.join(id,"Tester",QuestCatalog.Patron.FARMER).join();
        long at=System.currentTimeMillis();var night=QuestRules.active(at);int multiplier=night!=null&&night.patron()==QuestCatalog.Patron.FARMER?night.multiplier():100;
        var offer=new QuestRepository.Offer(id,"Tester",QuestCatalog.Patron.FARMER,null,null,"",false,false,1,multiplier,at);
        var job=repo.accept(offer,UUID.randomUUID()).join().job();
        assertEquals(5,job.expeditionSupport);assertEquals(30*3_600_000L,job.deadline-job.acceptedAt);
        assertEquals(QuestRules.reward(QuestCatalog.task(QuestCatalog.Patron.FARMER,1,false),false,false,multiplier),job.member(id).quote);
        db.query(c->{try(var q=c.createStatement()){q.executeUpdate("DELETE FROM core_state_documents WHERE module='PlotsState'");}return null;}).join();
        var restored=repo.load(id,"Tester").join().job();assertEquals(job.deadline,restored.deadline);assertEquals(5,restored.expeditionSupport);
    }
    @Test void legacyJobsKeepTheirOriginalDeadline(){
        var old=new Gson().fromJson("{\"id\":\"old\",\"acceptedAt\":10,\"deadline\":1000}",QuestData.Job.class);
        assertEquals(0,old.expeditionSupport);assertEquals(1000,old.deadline);
    }
}
