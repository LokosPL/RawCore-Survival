package pl.lokos.core.quests;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class Angler2212Test {
    @Test void catalogueHasWeightsAndAllFourRarities(){
        var rng=new Random(14);
        var species=AnglerSpecies.ALL;
        assertEquals(120,species.stream().map(AnglerSpecies::name).distinct().count());
        Set<Integer> drawn=new HashSet<>();
        for(int i=0;i<100000;i++)drawn.add(AnglerSpecies.draw(rng));
        assertEquals(120,drawn.size());
        for(var fish:species){
            int grams=fish.weigh(rng);assertTrue(grams>0&&grams<=fish.maximum());
        }
        assertEquals("10 kg 5 g",AnglerSpecies.weight(10005));
        assertEquals("999 g",AnglerSpecies.weight(999));
    }
    @Test void requiresRealWeightAboveTenKilogramsAndOneFishOnly(){
        var goals=QuestCatalog.task(QuestCatalog.Patron.WEDKARZ,5).goals();
        var small=new QuestInventory.Slot("COD",1,false,10000);
        var large=new QuestInventory.Slot("COD",1,false,10001);
        assertFalse(QuestInventory.plan(goals,List.of(small)).complete());
        assertFalse(QuestInventory.validCost(goals,Map.of("COD",1)));
        var plan=QuestInventory.plan(goals,List.of(small,large));
        assertTrue(plan.complete());assertTrue(QuestInventory.validCost(goals,plan.cost()));
        assertArrayEquals(new int[]{1,0},plan.remaining());
        for(int n=1;n<=50;n++)assertTrue(QuestCatalog.task(QuestCatalog.Patron.WEDKARZ,n).rewardCents()>0);
    }
}
