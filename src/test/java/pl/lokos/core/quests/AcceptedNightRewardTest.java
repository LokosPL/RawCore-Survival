package pl.lokos.core.quests;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import pl.lokos.core.events.SeasonCalendar;
import pl.lokos.core.pass.BattlePassRules;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AcceptedNightRewardTest {
    @Test void seasonalNewContractsLimitMoneyWhileKeepingThePublishedPassMultiplier(){
        for(var season:SeasonCalendar.year(2026))for(var date:season.start().datesUntil(season.end()).toList()){
            for(var night:QuestRules.night(date)){
                assertEquals(night,QuestRules.active(night.starts()));
                assertEquals(night,QuestRules.active(night.ends()-1));
                var task=QuestCatalog.task(night.patron(),1,false);
                assertEquals(task.rewardCents()*Math.min(night.multiplier(),150)/100,
                        QuestRules.reward(task,false,false,night.multiplier()));
                int base=QuestPassRules.baseUnits(false);
                assertEquals(base*night.multiplier()/100,BattlePassRules.award(base,false,0,0,false,0,
                        100,false,QuestPassRules.nightPercent(night.multiplier())));
            }
        }
    }
    @Test void persistedContractKeepsItsMultiplierAfterNightOrSeasonEnds(){
        var job=new QuestData.Job();job.nightMultiplier=250;
        var restored=new Gson().fromJson(new Gson().toJson(job),QuestData.Job.class);
        assertNull(QuestRules.active(LocalDate.of(2026,11,2).atTime(12,0).atZone(QuestRules.ZONE).toInstant().toEpochMilli()));
        assertEquals(250,QuestPassRules.nightPercent(restored.nightMultiplier));
        assertEquals(5000,BattlePassRules.award(2000,false,0,0,false,0,100,false,
                QuestPassRules.nightPercent(restored.nightMultiplier)));
    }
    @Test void daytimeContractDoesNotAcquireTheCurrentNpcNightBonus(){
        var accepted=new QuestData.Job();accepted.nightMultiplier=100;
        var night=QuestRules.night(LocalDate.of(2026,10,31)).getLast();
        assertNotNull(QuestRules.active(night.starts()));
        assertEquals(2000,BattlePassRules.award(2000,false,0,0,false,0,100,false,
                QuestPassRules.nightPercent(accepted.nightMultiplier)));
    }
    @Test void legacyAcceptedMultipliersRemainCompatibleAndInvalidValuesFailClosed(){
        for(int legacy=1;legacy<=5;legacy++)assertEquals(legacy*100,QuestPassRules.nightPercent(legacy));
        for(int percent:List.of(100,150,200,250,300,400,500))assertEquals(percent,QuestPassRules.nightPercent(percent));
        for(int invalid:List.of(Integer.MIN_VALUE,-1073741819,-1,0,6,50,350,1000,Integer.MAX_VALUE))
            assertThrows(IllegalArgumentException.class,()->QuestPassRules.nightPercent(invalid));
    }
    @Test void fourNightWindowsUseTheExactPublishedClockAndDailyPatronRotation(){
        var date=LocalDate.of(2026,10,31);var windows=QuestRules.night(date);
        assertEquals(List.of(150,200,250,300),windows.stream().map(QuestRules.Night::multiplier).toList());
        for(int i=0;i<4;i++){
            var night=windows.get(i);
            assertEquals(date.atTime(22,0).plusHours(i*2L).atZone(QuestRules.ZONE).toInstant().toEpochMilli(),night.starts());
            assertEquals(date.atTime(22,0).plusHours((i+1)*2L).atZone(QuestRules.ZONE).toInstant().toEpochMilli(),night.ends());
            if(i<3)assertEquals(windows.get(i+1),QuestRules.active(night.ends()));
        }
        assertNull(QuestRules.active(windows.getLast().ends()));
        assertNotEquals(windows.getFirst().patron(),QuestRules.night(date.plusDays(1)).getFirst().patron());
    }
    @Test void persistedAcceptedMemberQuoteIsPaidWithoutRepricingAfterTheBalanceChange(){
        var task=QuestCatalog.task(QuestCatalog.Patron.FARMER,1,false);
        var job=new QuestData.Job();job.patron=QuestCatalog.Patron.FARMER.id();
        job.nightMultiplier=300;job.bonus=true;job.goals=task.goals();job.deadline=100_000;
        var member=new QuestData.Member();UUID player=UUID.randomUUID();member.player=player.toString();
        member.name="Player";member.quote=12_345;member.fullQuote=12_345;
        member.finishedAt=50_000;member.handedAt=50_001;member.itemsDelivered=true;
        for(var goal:job.goals)member.progress.put(goal.key(),goal.target());
        job.members.add(member);
        var restored=new Gson().fromJson(new Gson().toJson(job),QuestData.Job.class);
        var noDatabase=new pl.lokos.core.database.DatabaseExecutor(){
            @Override public <T>java.util.concurrent.CompletableFuture<T> query(
                    pl.lokos.core.database.DatabaseManager.SqlOperation<T> operation){
                throw new AssertionError("Reading an accepted quote must not access a database");
            }
        };
        assertEquals(Map.of(player,12_345L),new QuestRepository(noDatabase).payouts(restored,false));
        assertNotEquals(12_345,QuestRules.reward(task,true,false,restored.nightMultiplier));
    }
}
