package pl.lokos.core.production;

import org.junit.jupiter.api.Test;
import java.util.HashMap;
import static org.junit.jupiter.api.Assertions.*;

class RawStoneRulesTest {
    @Test void refuellingCostsSeveralCoalButNeverMoreThanTheGeneratorDigs(){
        int[] cost={4,6,8,10,12};
        for(int tier=1;tier<=5;tier++){
            assertEquals(cost[tier-1],RawStoneRules.coal(tier));
            for(RawStoneModule module:RawStoneModule.values())
                assertTrue(module.hourly(tier,"COAL")/2>RawStoneRules.coal(tier),module+" "+tier);
        }
    }
    @Test void exactBasisPointsAndBoundedCombo(){
        var counts=new HashMap<String,Integer>();
        for(int i=0;i<10000;i++){
            int draw=i;
            String material=RawStoneRules.draw(new java.util.Random(0){
                @Override public int nextInt(int bound){assertEquals(10_000,bound);return draw;}
            });
            counts.merge(material,1,Integer::sum);
        }
        assertEquals(8920,counts.get(""));
        assertEquals(400,counts.get("COPPER_INGOT"));
        assertEquals(10,counts.get("DIAMOND"));
        assertFalse(counts.containsKey("RAWSTONE_FRAGMENT"));
        assertEquals(0,RawStoneRules.bonus(99,0));
        assertEquals(1,RawStoneRules.bonus(100,9));
        assertEquals(0,RawStoneRules.bonus(100,10));
        assertEquals(40,RawStoneRules.tier(5).ticks());
    }
}
