package pl.lokos.core.market;

import org.junit.jupiter.api.Test;
import pl.lokos.core.premium.PremiumTier;
import pl.lokos.core.quests.QuestAssignment;
import pl.lokos.core.quests.QuestCatalog;
import pl.lokos.core.quests.QuestData;
import pl.lokos.core.quests.QuestInventory;
import pl.lokos.core.quests.QuestRules;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ShopEconomyFloorTest {
    @Test void protectedBaseRemainsAboveTheCashOutAfterTheLargestDiscount(){
        for(var product:BuildingShopCatalog.products()){
            long floor=ShopEconomyFloor.maximumResale(product.material());
            long safe=ShopEconomyFloor.safeBase(product.material(),1);
            assertTrue((safe*70+50)/100>floor,product.material());
            assertTrue(product.baseCents()>=safe,product.material());
        }
        assertEquals(0,ShopEconomyFloor.maximumResale(null));
        assertEquals(0,ShopEconomyFloor.maximumResale("UNKNOWN_ITEM"));
    }

    @Test void conversionValuesCoverRawWoodCropsAndReversibleStorage(){
        assertTrue(ShopEconomyFloor.maximumResale("OAK_LOG")>=4*ShopEconomyFloor.maximumResale("OAK_PLANKS"));
        assertTrue(ShopEconomyFloor.maximumResale("OAK_PLANKS")>=2*ShopEconomyFloor.maximumResale("STICK"));
        assertTrue(ShopEconomyFloor.maximumResale("HAY_BLOCK")>=9*ShopEconomyFloor.maximumResale("WHEAT"));
        assertTrue(ShopEconomyFloor.maximumResale("DIRT")>=4*WeeklyDemand.maximumUnitCents("CLAY_BALL"));
        assertTrue(ShopEconomyFloor.maximumResale("COPPER_BLOCK")>=9*WeeklyDemand.maximumUnitCents("COPPER_INGOT"));
        assertTrue(ShopEconomyFloor.maximumResale("GLASS")>=WeeklyDemand.maximumUnitCents("GLASS"));
        assertTrue(ShopEconomyFloor.maximumResale("BOOKSHELF")>=3*WeeklyDemand.maximumUnitCents("BOOK"));
        assertTrue(ShopEconomyFloor.maximumResale("SNOW_BLOCK")>=4*WeeklyDemand.maximumUnitCents("SNOWBALL"));
    }

    @Test void preparedNpcMaterialsAreIncludedAlongsideTheUnlimitedDemandCeiling(){
        assertTrue(ShopEconomyFloor.preparedNpcUnitValue("OAK_LOG")>0);
        assertTrue(ShopEconomyFloor.preparedNpcUnitValue("WHEAT")>0);
        for(var resource:WeeklyDemand.ALL_RESOURCES){
            assertTrue(ShopEconomyFloor.maximumResale(resource.material())>=WeeklyDemand.maximumUnitCents(resource.material()),resource.material());
            assertTrue(ShopEconomyFloor.maximumResale(resource.material())>=ShopEconomyFloor.preparedNpcUnitValue(resource.material()),resource.material());
        }
        assertEquals(ShopEconomyFloor.maximumResale("OAK_LOG"),ShopEconomyFloor.maximumResale("minecraft:oak_log"));
    }

    @Test void teamPersonalQuotasDoNotReceiveTwoFullRewardsForHalfTheInputs(){
        int rank=java.util.Arrays.stream(PremiumTier.values()).mapToInt(PremiumTier::questPercent).max().orElseThrow();
        for(var patron:List.of(QuestCatalog.Patron.DRWAL,QuestCatalog.Patron.FARMER)){
            int night=100;
            for(int day=0;day<5;day++)for(var window:QuestRules.night(LocalDate.of(2026,1,5).plusDays(day)))
                if(window.patron()==patron)night=Math.max(night,window.multiplier());
            for(int number=1;number<=50;number++)for(boolean bonus:List.of(false,true)){
                var task=pl.lokos.core.quests.QuestEconomy.withoutStart(QuestCatalog.task(patron,number,bonus));
                long full=QuestRules.reward(task,bonus,true,night)*rank/100;
                var job=new QuestData.Job();job.goals=task.goals();
                UUID leader=UUID.randomUUID();
                var first=new QuestData.Member();first.player=leader.toString();job.members.add(first);
                var second=new QuestData.Member();second.player=UUID.randomUUID().toString();job.members.add(second);
                QuestAssignment.assign(job,leader);
                long sum=0;
                for(var member:job.members){
                    long personal=QuestRules.payable(QuestAssignment.quote(job,member,full),false,false,true);
                    sum+=personal;
                    long protectedInputs=0;
                    for(var goal:job.goalsFor(member)){
                        String material=QuestInventory.accepted(goal).iterator().next();
                        protectedInputs+=goal.target()*ShopEconomyFloor.preparedNpcUnitValue(material);
                    }
                    assertTrue(protectedInputs>=personal,patron+" "+number+" needs its own personal-input floor");
                }
                assertTrue(sum<=QuestRules.payable(full,false,false,true));
            }
        }
    }
}
